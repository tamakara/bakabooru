from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager

from app.core.settings import settings

_semaphores: dict[str, asyncio.Semaphore] = {}


def default_concurrency(active_device: str) -> int:
    if settings.MAX_CONCURRENCY > 0:
        return max(1, min(settings.MAX_CONCURRENCY, 16))
    return 2 if active_device == "cuda" else 1


@asynccontextmanager
async def inference_slot(model_id: str, active_device: str):
    limit = default_concurrency(active_device)
    sem = _semaphores.get(model_id)
    if sem is None:
        sem = asyncio.Semaphore(limit)
        _semaphores[model_id] = sem
    async with sem:
        yield
