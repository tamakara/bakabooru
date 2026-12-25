from __future__ import annotations

import fnmatch
import logging
import shutil
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable

from huggingface_hub import HfApi, hf_hub_download
from tqdm import tqdm

from app.adapters.base import ModelSpec
from app.core.settings import settings

logger = logging.getLogger(__name__)

COMPLETE_MARKER = ".complete"
DEFAULT_HF_ENDPOINT = "https://huggingface.co"


def normalize_hf_endpoint(raw: str | None) -> str:
    candidate = (raw or "").strip().rstrip("/")
    if not candidate:
        candidate = (settings.HF_ENDPOINT or "").strip().rstrip("/")
    if not candidate:
        return DEFAULT_HF_ENDPOINT
    if not candidate.startswith(("http://", "https://")):
        raise ValueError(f"无效的模型镜像地址（缺少 http:// 或 https:// 协议）: {candidate}")
    return candidate


def format_download_error(exc: Exception, endpoint: str) -> str:
    msg = str(exc) or exc.__class__.__name__
    lower = msg.lower()
    if "timed out" in lower or "timeout" in lower or "connect" in lower or "ssl" in lower or "eof" in lower:
        return f"连接模型仓库失败（{endpoint}），请检查网络或切换至国内镜像源（https://hf-mirror.com）。详情：{msg}"
    if "404" in lower or "not found" in lower:
        return f"模型仓库或文件不存在（{endpoint}）：{msg}"
    if "401" in lower or "403" in lower or "gated" in lower or "unauthorized" in lower:
        return (
            f"访问模型仓库被拒绝（{endpoint}），该模型为受限仓库，"
            "请先在 Hugging Face 页面同意模型协议并在「基础设置」中配置只读 HF Token。"
        )
    return f"下载失败（{endpoint}）：{msg}"


def resolve_effective_endpoint(spec: ModelSpec, endpoint: str) -> str:
    """
    Mirrors like hf-mirror.com redirect gated repositories (HTTP 308) to huggingface.co,
    which causes HTTP clients (httpx) to strip Authorization headers across origins and fail
    with 401 on xet/LFS token endpoints. Use the official endpoint directly for gated repos.
    """
    if spec.requires_auth and endpoint != DEFAULT_HF_ENDPOINT:
        logger.info(
            "Model %s requires authentication; using %s directly instead of mirror %s to preserve auth headers",
            spec.id,
            DEFAULT_HF_ENDPOINT,
            endpoint,
        )
        return DEFAULT_HF_ENDPOINT
    return endpoint


def make_progress_tqdm(on_file_bytes: Callable[[int], None]) -> type[tqdm]:
    """Create a silent tqdm subclass that forwards exact chunk byte progress to a callback."""

    class _CallbackTqdm(tqdm):
        def __init__(self, *args: Any, **kwargs: Any):
            kwargs["disable"] = False
            kwargs.pop("file", None)
            super().__init__(*args, **kwargs)
            if self.n:
                on_file_bytes(max(0, int(self.n)))

        def update(self, n: float | None = 1) -> bool | None:
            result = super().update(n)
            on_file_bytes(max(0, int(self.n)))
            return result

        def display(self, msg: str | None = None, pos: int | None = None) -> None:
            return None

    return _CallbackTqdm


@dataclass
class DownloadProgress:
    state: str = "IDLE"  # NOT_INSTALLED | DOWNLOADING | READY | FAILED
    downloaded_bytes: int = 0
    total_bytes: int = 0
    percent: float = 0.0
    current_file: str | None = None
    error: str | None = None


class ModelDownloader:
    """Manages local model directories and asynchronous downloads with real-time chunk progress."""

    def __init__(self, cache_dir: Path | None = None):
        self._cache_dir = cache_dir or settings.MODEL_CACHE_DIR
        self._lock = threading.Lock()
        self._progress: dict[str, DownloadProgress] = {}

    def model_dir(self, model_id: str) -> Path:
        return self._cache_dir / model_id

    def is_downloaded(self, spec: ModelSpec) -> bool:
        target = self.model_dir(spec.id)
        if not (target / COMPLETE_MARKER).is_file():
            return False
        return all((target / rel).is_file() for rel in spec.required_files)

    def get_progress(self, spec: ModelSpec) -> DownloadProgress:
        with self._lock:
            prog = self._progress.get(spec.id)
            if prog is not None and prog.state in ("DOWNLOADING", "FAILED"):
                return DownloadProgress(
                    state=prog.state,
                    downloaded_bytes=prog.downloaded_bytes,
                    total_bytes=prog.total_bytes,
                    percent=prog.percent,
                    current_file=prog.current_file,
                    error=prog.error,
                )
        if self.is_downloaded(spec):
            return DownloadProgress(state="READY", percent=100.0)
        return DownloadProgress(state="NOT_INSTALLED", percent=0.0)

    def start_download(
        self,
        spec: ModelSpec,
        hf_endpoint: str | None = None,
        hf_token: str | None = None,
        on_complete: Callable[[str], None] | None = None,
    ) -> DownloadProgress:
        if self.is_downloaded(spec):
            if on_complete:
                on_complete(spec.id)
            return DownloadProgress(state="READY", percent=100.0)

        endpoint = resolve_effective_endpoint(spec, normalize_hf_endpoint(hf_endpoint))
        token = (hf_token or "").strip() or None
        if spec.requires_auth and not token:
            raise ValueError(
                "该模型为受限仓库，请先在「基础设置」中配置只读 Hugging Face Token，并确认已在 Hugging Face 页面同意模型协议。"
            )

        with self._lock:
            current = self._progress.get(spec.id)
            if current and current.state == "DOWNLOADING":
                return current
            prog = DownloadProgress(state="DOWNLOADING", percent=0.0)
            self._progress[spec.id] = prog

        thread = threading.Thread(
            target=self._run_download,
            args=(spec, endpoint, token, on_complete),
            daemon=True,
        )
        thread.start()
        return prog

    def delete_artifacts(self, model_id: str) -> None:
        with self._lock:
            prog = self._progress.get(model_id)
            if prog and prog.state == "DOWNLOADING":
                raise RuntimeError(f"模型 {model_id} 正在下载中，请稍后再删除")
            self._progress.pop(model_id, None)
        target = self.model_dir(model_id)
        if target.exists():
            shutil.rmtree(target, ignore_errors=True)

    def _run_download(
        self,
        spec: ModelSpec,
        endpoint: str,
        token: str | None,
        on_complete: Callable[[str], None] | None,
    ) -> None:
        target = self.model_dir(spec.id)
        target.mkdir(parents=True, exist_ok=True)
        marker = target / COMPLETE_MARKER
        if marker.exists():
            marker.unlink(missing_ok=True)

        try:
            api = HfApi(endpoint=endpoint, token=token)
            info = api.model_info(repo_id=spec.repo_id, files_metadata=True, token=token)
            matched_files: list[tuple[str, int]] = []
            for sibling in info.siblings or []:
                rfilename = sibling.rfilename
                if any(fnmatch.fnmatch(rfilename, pat) for pat in spec.allow_patterns):
                    matched_files.append((rfilename, int(sibling.size or 0)))

            if not matched_files:
                raise RuntimeError(f"仓库 {spec.repo_id} 中未匹配到模型文件")

            total_bytes = sum(size for _, size in matched_files)
            with self._lock:
                self._progress[spec.id].total_bytes = total_bytes

            completed_bytes = 0
            for index, (filename, file_size) in enumerate(matched_files):
                with self._lock:
                    self._progress[spec.id].current_file = filename

                def _on_chunk(
                    file_done: int,
                    base_done: int = completed_bytes,
                    fsize: int = file_size,
                    idx: int = index,
                ) -> None:
                    bounded = min(file_done, fsize) if fsize > 0 else file_done
                    cur = base_done + bounded
                    pct = (
                        (cur / total_bytes * 100.0)
                        if total_bytes > 0
                        else (idx / len(matched_files) * 100.0)
                    )
                    with self._lock:
                        p = self._progress.get(spec.id)
                        if p and p.state == "DOWNLOADING":
                            p.downloaded_bytes = cur
                            p.percent = round(min(pct, 99.9), 1)

                hf_hub_download(
                    repo_id=spec.repo_id,
                    filename=filename,
                    local_dir=str(target),
                    endpoint=endpoint,
                    token=token,
                    tqdm_class=make_progress_tqdm(_on_chunk),
                )

                completed_bytes += file_size
                pct = (
                    (completed_bytes / total_bytes * 100.0)
                    if total_bytes > 0
                    else ((index + 1) / len(matched_files) * 100.0)
                )
                with self._lock:
                    p = self._progress[spec.id]
                    p.downloaded_bytes = completed_bytes
                    p.percent = round(min(pct, 99.9), 1)

            missing = [rel for rel in spec.required_files if not (target / rel).is_file()]
            if missing:
                raise RuntimeError(f"下载完成但缺少关键文件: {missing}")

            marker.write_text("ok\n", encoding="utf-8")
            with self._lock:
                self._progress[spec.id] = DownloadProgress(
                    state="READY",
                    downloaded_bytes=total_bytes,
                    total_bytes=total_bytes,
                    percent=100.0,
                )
            logger.info("Model %s downloaded successfully from %s", spec.id, endpoint)
            if on_complete:
                try:
                    on_complete(spec.id)
                except Exception:
                    logger.warning("Post-download callback failed for %s", spec.id, exc_info=True)
        except Exception as exc:
            friendly = format_download_error(exc, endpoint)
            logger.error("Failed to download model %s from %s: %s", spec.id, endpoint, exc)
            with self._lock:
                self._progress[spec.id] = DownloadProgress(
                    state="FAILED",
                    error=friendly,
                )
