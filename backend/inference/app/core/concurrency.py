from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager

from app.core.settings import settings

_semaphores: dict[str, asyncio.Semaphore] = {}
_active_counts: dict[str, int] = {}
_queued_counts: dict[str, int] = {}


def default_concurrency(active_device: str) -> int:
    if settings.MAX_CONCURRENCY > 0:
        return max(1, min(settings.MAX_CONCURRENCY, 16))
    return 2 if active_device == "cuda" else 1


def get_model_runtime_counts(model_id: str) -> tuple[int, int]:
    """Return (active_requests, queued_requests) currently inside inference_slot for model_id."""
    return _active_counts.get(model_id, 0), _queued_counts.get(model_id, 0)


@asynccontextmanager
async def inference_slot(model_id: str, active_device: str):
    limit = default_concurrency(active_device)
    sem = _semaphores.get(model_id)
    if sem is None:
        sem = asyncio.Semaphore(limit)
        _semaphores[model_id] = sem

    _queued_counts[model_id] = _queued_counts.get(model_id, 0) + 1
    try:
        async with sem:
            _queued_counts[model_id] = max(0, _queued_counts.get(model_id, 1) - 1)
            _active_counts[model_id] = _active_counts.get(model_id, 0) + 1
            try:
                yield
            finally:
                _active_counts[model_id] = max(0, _active_counts.get(model_id, 1) - 1)
    except BaseException:
        # If cancelled while still waiting for semaphore, decrement queued count
        if _queued_counts.get(model_id, 0) > 0:
            _queued_counts[model_id] = max(0, _queued_counts[model_id] - 1)
        raise
