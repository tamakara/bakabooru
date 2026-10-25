import asyncio
from contextlib import asynccontextmanager
import logging

from app.core.config_client import get_settings

_semaphores: dict[str, asyncio.Semaphore] = {}
_concurrency: dict[str, int] = {}
_active: dict[str, str | None] = {"TAGGER": None, "CLIP": None}


def _set_model_concurrency(model_id: str, value: int) -> None:
    value = max(1, min(value, 64))
    if _concurrency.get(model_id) != value:
        _concurrency[model_id] = value
        _semaphores[model_id] = asyncio.Semaphore(value)


def refresh_concurrency_from_backend() -> bool:
    keys = ["model.active-tagger-id", "model.active-clip-id"]
    current = get_settings(keys, {key: None for key in keys})
    active_tagger = current.get(keys[0])
    active_clip = current.get(keys[1])
    model_ids = {item for item in (active_tagger, active_clip) if item}
    if not model_ids:
        return False
    values = get_settings(
        [f"inference.concurrency.{model_id}" for model_id in model_ids],
        {f"inference.concurrency.{model_id}": "1" for model_id in model_ids},
    )
    for model_id in model_ids:
        try:
            _set_model_concurrency(model_id, int(values.get(f"inference.concurrency.{model_id}") or 1))
        except (TypeError, ValueError):
            logging.getLogger(__name__).warning("Invalid concurrency for model %s", model_id)
    _active["TAGGER"] = active_tagger
    _active["CLIP"] = active_clip
    return True


def configure_from_settings() -> None:
    try:
        refresh_concurrency_from_backend()
    except Exception:
        logging.getLogger(__name__).warning("Unable to load inference settings", exc_info=True)


def active_model(model_type: str) -> str | None:
    return _active.get(model_type)


async def refresh_runtime_settings() -> None:
    while True:
        await asyncio.sleep(10)
        try:
            refresh_concurrency_from_backend()
        except Exception:
            logging.getLogger(__name__).warning("Unable to refresh inference settings", exc_info=True)


@asynccontextmanager
async def inference_slot(model_id: str | None = None, model_type: str = "CLIP"):
    selected = model_id or active_model(model_type)
    if selected is None:
        yield
        return
    semaphore = _semaphores.setdefault(selected, asyncio.Semaphore(_concurrency.get(selected, 1)))
    await semaphore.acquire()
    try:
        yield
    finally:
        semaphore.release()
