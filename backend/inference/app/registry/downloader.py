from __future__ import annotations

import fnmatch
import logging
import shutil
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from huggingface_hub import HfApi, hf_hub_download

from app.adapters.base import ModelSpec
from app.core.settings import settings

logger = logging.getLogger(__name__)

COMPLETE_MARKER = ".complete"


@dataclass
class DownloadProgress:
    state: str = "IDLE"  # IDLE | DOWNLOADING | READY | FAILED
    downloaded_bytes: int = 0
    total_bytes: int = 0
    percent: float = 0.0
    current_file: str | None = None
    error: str | None = None


class ModelDownloader:
    """Manages local model directories and asynchronous downloads with progress tracking."""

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
        on_complete: Callable[[str], None] | None = None,
    ) -> DownloadProgress:
        if self.is_downloaded(spec):
            if on_complete:
                on_complete(spec.id)
            return DownloadProgress(state="READY", percent=100.0)

        with self._lock:
            current = self._progress.get(spec.id)
            if current and current.state == "DOWNLOADING":
                return current
            prog = DownloadProgress(state="DOWNLOADING", percent=0.0)
            self._progress[spec.id] = prog

        endpoint = (hf_endpoint or settings.HF_ENDPOINT or "").strip() or None
        thread = threading.Thread(
            target=self._run_download,
            args=(spec, endpoint, on_complete),
            daemon=True,
        )
        thread.start()
        return prog

    def delete_artifacts(self, model_id: str) -> None:
        with self._lock:
            prog = self._progress.get(model_id)
            if prog and prog.state == "DOWNLOADING":
                raise RuntimeError(f"Model {model_id} is currently downloading")
            self._progress.pop(model_id, None)
        target = self.model_dir(model_id)
        if target.exists():
            shutil.rmtree(target, ignore_errors=True)

    def _run_download(
        self,
        spec: ModelSpec,
        endpoint: str | None,
        on_complete: Callable[[str], None] | None,
    ) -> None:
        target = self.model_dir(spec.id)
        target.mkdir(parents=True, exist_ok=True)
        marker = target / COMPLETE_MARKER
        if marker.exists():
            marker.unlink(missing_ok=True)

        try:
            api = HfApi(endpoint=endpoint)
            info = api.model_info(repo_id=spec.repo_id, files_metadata=True)
            matched_files: list[tuple[str, int]] = []
            for sibling in info.siblings or []:
                rfilename = sibling.rfilename
                if any(fnmatch.fnmatch(rfilename, pat) for pat in spec.allow_patterns):
                    matched_files.append((rfilename, int(sibling.size or 0)))

            if not matched_files:
                raise RuntimeError(f"No matching files found in {spec.repo_id}")

            total_bytes = sum(size for _, size in matched_files)
            with self._lock:
                self._progress[spec.id].total_bytes = total_bytes

            completed_bytes = 0
            for index, (filename, file_size) in enumerate(matched_files):
                with self._lock:
                    self._progress[spec.id].current_file = filename

                stop_poll = threading.Event()

                def _poll_file(fname: str = filename, base_done: int = completed_bytes, fsize: int = file_size) -> None:
                    dest = target / fname
                    while not stop_poll.wait(0.4):
                        partial = 0
                        if dest.is_file():
                            partial = dest.stat().st_size
                        else:
                            # Hugging Face stores temporary .incomplete files under .cache/huggingface/download/
                            cache_dl = target / ".cache" / "huggingface" / "download"
                            if cache_dl.is_dir():
                                for inc in cache_dl.rglob("*.incomplete"):
                                    try:
                                        partial = max(partial, inc.stat().st_size)
                                    except OSError:
                                        pass
                        cur = base_done + min(partial, fsize) if fsize > 0 else base_done
                        pct = (cur / total_bytes * 100.0) if total_bytes > 0 else (index / len(matched_files) * 100.0)
                        with self._lock:
                            p = self._progress.get(spec.id)
                            if p and p.state == "DOWNLOADING":
                                p.downloaded_bytes = cur
                                p.percent = round(min(pct, 99.5), 1)

                poller = threading.Thread(target=_poll_file, daemon=True)
                poller.start()
                try:
                    hf_hub_download(
                        repo_id=spec.repo_id,
                        filename=filename,
                        local_dir=str(target),
                        endpoint=endpoint,
                    )
                finally:
                    stop_poll.set()
                    poller.join(timeout=1.0)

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
                raise RuntimeError(f"Download finished but required files are missing: {missing}")

            marker.write_text("ok\n", encoding="utf-8")
            with self._lock:
                self._progress[spec.id] = DownloadProgress(
                    state="READY",
                    downloaded_bytes=total_bytes,
                    total_bytes=total_bytes,
                    percent=100.0,
                )
            logger.info("Model %s downloaded successfully", spec.id)
            if on_complete:
                try:
                    on_complete(spec.id)
                except Exception:
                    logger.warning("Post-download callback failed for %s", spec.id, exc_info=True)
        except Exception as exc:
            logger.error("Failed to download model %s: %s", spec.id, exc)
            with self._lock:
                self._progress[spec.id] = DownloadProgress(
                    state="FAILED",
                    error=str(exc),
                )
