from __future__ import annotations

from contextlib import asynccontextmanager
import logging
import os

# Guard against empty HF_ENDPOINT env vars passed by Docker Compose
if os.environ.get("HF_ENDPOINT", None) == "":
    os.environ.pop("HF_ENDPOINT", None)

from fastapi import FastAPI
from fastapi.responses import JSONResponse

from app.api.analysis import router as analysis_router
from app.api.embeddings import router as embeddings_router
from app.api.models import router as models_router
from app.registry.manager import registry

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")


@asynccontextmanager
async def lifespan(_: FastAPI):
    registry.startup()
    yield
    registry.shutdown()


app = FastAPI(
    title="BaKaBooru Inference Engine",
    description="Stateless multi-model ONNX inference and model lifecycle service",
    version="2.0.0",
    lifespan=lifespan,
)

app.include_router(models_router)
app.include_router(analysis_router)
app.include_router(embeddings_router)


@app.get("/health")
def health():
    if not registry.ready:
        return JSONResponse(
            status_code=503,
            content={
                "status": "unhealthy",
                "device": registry.device,
                "error": registry.init_error or "Model registry not initialized",
            },
        )
    models = registry.list_models()
    return {
        "status": "ok",
        "device": registry.device,
        "loadedModels": [m["id"] for m in models if m["loaded"]],
        "downloadedModels": [m["id"] for m in models if m["state"] == "READY"],
    }
