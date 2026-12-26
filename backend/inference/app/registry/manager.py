from __future__ import annotations

import gc
import logging
import threading
from pathlib import Path
from typing import Any

from app.adapters.base import BaseEmbeddingAdapter, BaseModelAdapter, BaseTaggerAdapter, ModelSpec
from app.adapters.cl_tagger_v2 import ClTaggerV2Adapter
from app.adapters.dual_encoder import DualEncoderOnnxAdapter
from app.core.concurrency import get_model_runtime_counts
from app.core.device import resolve_ort_providers
from app.core.metrics import get_directory_size_bytes, get_gpu_memory_info, get_process_rss_bytes
from app.core.settings import settings
from app.registry.catalog import MODEL_CATALOG
from app.registry.downloader import ModelDownloader

logger = logging.getLogger(__name__)


class ModelRegistry:
    """Thread-safe async hot-loading model registry (one loaded model per type to save VRAM)."""

    def __init__(self, cache_dir: Path | None = None):
        self._cache_dir = cache_dir or settings.MODEL_CACHE_DIR
        self._downloader = ModelDownloader(self._cache_dir)
        self._state_lock = threading.RLock()
        # Separate load locks per model type so EMBEDDING and TAGGER can load concurrently
        self._type_locks: dict[str, threading.RLock] = {
            "EMBEDDING": threading.RLock(),
            "TAGGER": threading.RLock(),
        }
        self._loaded: dict[str, BaseModelAdapter] = {}
        self._load_states: dict[str, str] = {}  # UNLOADED | LOADING | LOADED | FAILED
        self._load_errors: dict[str, str] = {}
        self._runtime_memory_bytes: dict[str, int] = {}
        self._device: str = "cpu"
        self._providers: list[str] = ["CPUExecutionProvider"]
        self._ready: bool = False
        self._init_error: str | None = None

    @property
    def device(self) -> str:
        return self._device

    @property
    def ready(self) -> bool:
        return self._ready

    @property
    def init_error(self) -> str | None:
        return self._init_error

    def startup(self) -> None:
        with self._state_lock:
            self._cache_dir.mkdir(parents=True, exist_ok=True)
            try:
                self._device, self._providers = resolve_ort_providers(settings.DEVICE)
                self._ready = True
                self._init_error = None
                logger.info("ModelRegistry initialized (device=%s, providers=%s)", self._device, self._providers)
            except Exception as exc:
                self._init_error = str(exc)
                self._ready = False
                logger.error("Failed to initialize ONNX Runtime providers: %s", exc)
                return

            preload_ids = [m.strip() for m in settings.PRELOAD_MODELS.split(",") if m.strip()]
            for model_id in preload_ids:
                if model_id in MODEL_CATALOG and self._downloader.is_downloaded(MODEL_CATALOG[model_id]):
                    self.start_load(model_id)

    def shutdown(self) -> None:
        with self._state_lock:
            for adapter in list(self._loaded.values()):
                adapter.close()
            self._loaded.clear()
            self._load_states.clear()
            self._load_errors.clear()
            gc.collect()

    def get_spec(self, model_id: str) -> ModelSpec:
        spec = MODEL_CATALOG.get(model_id)
        if spec is None:
            raise KeyError(f"Unknown model: {model_id}")
        return spec

    def get_runtime_info(self) -> dict[str, Any]:
        gpu = get_gpu_memory_info() if self._device == "cuda" else None
        return {
            "device": self._device,
            "gpuName": gpu["gpuName"] if gpu else None,
            "vramUsedBytes": gpu["vramUsedBytes"] if gpu else 0,
            "vramTotalBytes": gpu["vramTotalBytes"] if gpu else 0,
            "processRssBytes": get_process_rss_bytes(),
        }

    def list_models(self) -> list[dict[str, Any]]:
        items: list[dict[str, Any]] = []
        with self._state_lock:
            loaded_ids = set(self._loaded.keys())
            load_states = dict(self._load_states)
            load_errors = dict(self._load_errors)
            mem_bytes = dict(self._runtime_memory_bytes)
        for spec in MODEL_CATALOG.values():
            prog = self._downloader.get_progress(spec)
            loaded = spec.id in loaded_ids
            load_state = "LOADED" if loaded else load_states.get(spec.id, "UNLOADED")
            active_reqs, queued_reqs = get_model_runtime_counts(spec.id)
            disk_bytes = get_directory_size_bytes(self._downloader.model_dir(spec.id)) if prog.state == "READY" else 0
            items.append(
                {
                    "id": spec.id,
                    "name": spec.name,
                    "type": spec.type,
                    "dimension": spec.dimension,
                    "defaultThreshold": spec.default_threshold,
                    "requiresAuth": spec.requires_auth,
                    "description": spec.description,
                    "languages": spec.languages,
                    "vramHint": spec.vram_hint,
                    "huggingFaceUrl": spec.huggingface_url,
                    "state": prog.state,
                    "loaded": loaded,
                    "loadState": load_state,
                    "loadError": load_errors.get(spec.id),
                    "downloadProgress": prog.percent,
                    "downloadedBytes": prog.downloaded_bytes,
                    "totalBytes": prog.total_bytes,
                    "currentFile": prog.current_file,
                    "errorMessage": prog.error,
                    "diskBytes": disk_bytes,
                    "runtimeMemoryBytes": mem_bytes.get(spec.id, 0) if loaded else 0,
                    "activeRequests": active_reqs,
                    "queuedRequests": queued_reqs,
                }
            )
        return items

    def get_model_info(self, model_id: str) -> dict[str, Any]:
        self.get_spec(model_id)
        return next(item for item in self.list_models() if item["id"] == model_id)

    def start_download(
        self,
        model_id: str,
        hf_token: str | None = None,
        auto_load: bool = False,
    ) -> dict[str, Any]:
        spec = self.get_spec(model_id)
        callback = (lambda mid: self.start_load(mid)) if auto_load else None
        self._downloader.start_download(spec, hf_token=hf_token, on_complete=callback)
        return self.get_model_info(model_id)

    def start_load(self, model_id: str) -> dict[str, Any]:
        """Trigger asynchronous background loading so UI 'Enable' returns immediately."""
        spec = self.get_spec(model_id)
        if not self._downloader.is_downloaded(spec):
            raise RuntimeError(f"模型 {spec.name} 尚未下载完成")

        with self._state_lock:
            if model_id in self._loaded:
                self._load_states[model_id] = "LOADED"
                self._load_errors.pop(model_id, None)
                return self.get_model_info(model_id)
            if self._load_states.get(model_id) == "LOADING":
                return self.get_model_info(model_id)
            self._load_states[model_id] = "LOADING"
            self._load_errors.pop(model_id, None)

        threading.Thread(target=self._background_load, args=(model_id,), daemon=True).start()
        return self.get_model_info(model_id)

    def _background_load(self, model_id: str) -> None:
        try:
            self.load(model_id)
        except Exception as exc:
            logger.error("Async load failed for model %s: %s", model_id, exc)

    def load(self, model_id: str) -> dict[str, Any]:
        spec = self.get_spec(model_id)
        if not self._downloader.is_downloaded(spec):
            raise RuntimeError(f"模型 {spec.name} 尚未下载完成")

        type_lock = self._type_locks.setdefault(spec.type, threading.RLock())
        with type_lock:
            with self._state_lock:
                if model_id in self._loaded:
                    self._load_states[model_id] = "LOADED"
                    self._load_errors.pop(model_id, None)
                    return self.get_model_info(model_id)
                self._load_states[model_id] = "LOADING"
                self._load_errors.pop(model_id, None)

            # Measure memory delta around adapter instantiation to report real VRAM/RAM footprint
            mem_before = self._sample_device_memory_bytes()
            try:
                adapter = self._instantiate_adapter(spec)
            except Exception as first_exc:
                if self._is_memory_error(first_exc) and self._unload_other_same_type(spec.type, model_id):
                    logger.warning(
                        "Retrying load for %s after freeing VRAM from previous %s model",
                        model_id,
                        spec.type,
                    )
                    mem_before = self._sample_device_memory_bytes()
                    try:
                        adapter = self._instantiate_adapter(spec)
                    except Exception as retry_exc:
                        with self._state_lock:
                            self._load_states[model_id] = "FAILED"
                            self._load_errors[model_id] = f"模型加载失败：{retry_exc}"
                        raise
                else:
                    with self._state_lock:
                        self._load_states[model_id] = "FAILED"
                        self._load_errors[model_id] = f"模型加载失败：{first_exc}"
                    raise

            mem_after = self._sample_device_memory_bytes()
            delta_bytes = max(0, mem_after - mem_before)

            # Atomic swap: activate the new adapter and release previous same-type models to keep VRAM lean.
            with self._state_lock:
                self._loaded[model_id] = adapter
                self._load_states[model_id] = "LOADED"
                self._load_errors.pop(model_id, None)
                self._runtime_memory_bytes[model_id] = delta_bytes
            self._unload_other_same_type(spec.type, model_id)
        return self.get_model_info(model_id)

    def _sample_device_memory_bytes(self) -> int:
        if self._device == "cuda":
            gpu = get_gpu_memory_info(force_refresh=True)
            if gpu:
                return int(gpu["vramUsedBytes"])
        return get_process_rss_bytes()

    def _unload_other_same_type(self, model_type: str, keep_model_id: str) -> bool:
        unloaded_any = False
        with self._state_lock:
            for other_id, other_adapter in list(self._loaded.items()):
                if other_adapter.spec.type == model_type and other_id != keep_model_id:
                    logger.info("Unloading previous %s model %s to free VRAM", model_type, other_id)
                    other_adapter.close()
                    del self._loaded[other_id]
                    self._load_states[other_id] = "UNLOADED"
                    self._runtime_memory_bytes.pop(other_id, None)
                    unloaded_any = True
        if unloaded_any:
            gc.collect()
        return unloaded_any

    @staticmethod
    def _is_memory_error(exc: Exception) -> bool:
        msg = str(exc).lower()
        return any(token in msg for token in ("out of memory", "cuda", "alloc", "bfcarena", "memory"))

    def unload(self, model_id: str) -> dict[str, Any]:
        spec = self.get_spec(model_id)
        type_lock = self._type_locks.setdefault(spec.type, threading.RLock())
        with type_lock:
            with self._state_lock:
                adapter = self._loaded.pop(model_id, None)
                if adapter is not None:
                    adapter.close()
                    gc.collect()
                self._load_states[model_id] = "UNLOADED"
                self._load_errors.pop(model_id, None)
                self._runtime_memory_bytes.pop(model_id, None)
        return self.get_model_info(model_id)

    def delete_model(self, model_id: str) -> dict[str, Any]:
        self.get_spec(model_id)
        self.unload(model_id)
        self._downloader.delete_artifacts(model_id)
        return self.get_model_info(model_id)

    def get_embedding_adapter(self, model_id: str) -> BaseEmbeddingAdapter:
        spec = self.get_spec(model_id)
        if spec.type != "EMBEDDING":
            raise ValueError(f"Model {model_id} is not an EMBEDDING model")
        with self._state_lock:
            adapter = self._loaded.get(model_id)
        if adapter is not None:
            return adapter  # type: ignore[return-value]
        with self._type_locks["EMBEDDING"]:
            with self._state_lock:
                adapter = self._loaded.get(model_id)
            if adapter is None:
                self.load(model_id)
                with self._state_lock:
                    adapter = self._loaded[model_id]
            return adapter  # type: ignore[return-value]

    def get_tagger_adapter(self, model_id: str) -> BaseTaggerAdapter:
        spec = self.get_spec(model_id)
        if spec.type != "TAGGER":
            raise ValueError(f"Model {model_id} is not a TAGGER model")
        with self._state_lock:
            adapter = self._loaded.get(model_id)
        if adapter is not None:
            return adapter  # type: ignore[return-value]
        with self._type_locks["TAGGER"]:
            with self._state_lock:
                adapter = self._loaded.get(model_id)
            if adapter is None:
                self.load(model_id)
                with self._state_lock:
                    adapter = self._loaded[model_id]
            return adapter  # type: ignore[return-value]

    def _instantiate_adapter(self, spec: ModelSpec) -> BaseModelAdapter:
        model_dir = self._downloader.model_dir(spec.id)
        if spec.adapter == "dual_encoder":
            return DualEncoderOnnxAdapter(spec, model_dir, self._providers)
        if spec.adapter == "cl_tagger_v2":
            return ClTaggerV2Adapter(spec, model_dir, self._providers)
        raise ValueError(f"Unsupported adapter: {spec.adapter}")


registry = ModelRegistry()
