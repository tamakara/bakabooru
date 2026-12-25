from __future__ import annotations

import logging
import onnxruntime as ort

logger = logging.getLogger(__name__)


def resolve_ort_providers(device_pref: str = "auto") -> tuple[str, list[str]]:
    """Resolve ONNX Runtime execution providers with graceful CPU fallback."""
    pref = (device_pref or "auto").strip().lower()
    available = ort.get_available_providers()
    has_cuda = "CUDAExecutionProvider" in available

    if pref == "cpu":
        return "cpu", ["CPUExecutionProvider"]

    if pref == "cuda":
        if not has_cuda:
            raise RuntimeError(
                f"CUDA was explicitly requested but CUDAExecutionProvider is unavailable (available={available})"
            )
        return "cuda", ["CUDAExecutionProvider", "CPUExecutionProvider"]

    # auto
    if has_cuda:
        return "cuda", ["CUDAExecutionProvider", "CPUExecutionProvider"]
    logger.warning("CUDAExecutionProvider unavailable; falling back to CPUExecutionProvider")
    return "cpu", ["CPUExecutionProvider"]
