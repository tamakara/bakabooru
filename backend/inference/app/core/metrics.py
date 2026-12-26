from __future__ import annotations

import logging
import subprocess
import time
from pathlib import Path
from typing import Any

logger = logging.getLogger(__name__)

_GPU_CACHE_TTL_SEC = 2.0
_gpu_cache_ts: float = 0.0
_gpu_cache_val: dict[str, Any] | None = None


def get_process_rss_bytes() -> int:
    """Return current process RSS memory in bytes (Linux /proc/self/status)."""
    status_path = Path("/proc/self/status")
    if not status_path.is_file():
        return 0
    try:
        for line in status_path.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("VmRSS:"):
                parts = line.split()
                if len(parts) >= 2:
                    return int(parts[1]) * 1024
    except Exception:
        return 0
    return 0


def get_gpu_memory_info(force_refresh: bool = False) -> dict[str, Any] | None:
    """Query primary NVIDIA GPU name and VRAM usage via nvidia-smi (cached briefly)."""
    global _gpu_cache_ts, _gpu_cache_val
    now = time.monotonic()
    if not force_refresh and (now - _gpu_cache_ts) < _GPU_CACHE_TTL_SEC:
        return _gpu_cache_val

    result: dict[str, Any] | None = None
    try:
        proc = subprocess.run(
            [
                "nvidia-smi",
                "--query-gpu=name,memory.used,memory.total",
                "--format=csv,noheader,nounits",
            ],
            capture_output=True,
            text=True,
            timeout=1.5,
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            first_line = proc.stdout.strip().splitlines()[0]
            parts = [p.strip() for p in first_line.split(",")]
            if len(parts) >= 3:
                name = parts[0]
                used_mb = float(parts[1])
                total_mb = float(parts[2])
                result = {
                    "gpuName": name,
                    "vramUsedBytes": int(used_mb * 1024 * 1024),
                    "vramTotalBytes": int(total_mb * 1024 * 1024),
                }
    except Exception as exc:
        logger.debug("nvidia-smi unavailable: %s", exc)
        result = None

    _gpu_cache_ts = now
    _gpu_cache_val = result
    return result


def get_directory_size_bytes(path: Path) -> int:
    """Compute total disk usage of downloaded model files (excluding hidden cache metadata)."""
    if not path.is_dir():
        return 0
    total = 0
    try:
        for item in path.rglob("*"):
            if item.is_file() and ".cache" not in item.parts:
                try:
                    total += item.stat().st_size
                except OSError:
                    continue
    except OSError:
        return 0
    return total
