from __future__ import annotations

from io import BytesIO
from pathlib import Path

import numpy as np
from fastapi.testclient import TestClient
from PIL import Image

from app.adapters.base import BaseEmbeddingAdapter
from app.main import app
from app.registry.catalog import MODEL_CATALOG
from app.registry.downloader import (
    COMPLETE_MARKER,
    DEFAULT_HF_ENDPOINT,
    format_download_error,
    make_progress_tqdm,
    normalize_hf_endpoint,
)
from app.registry.manager import ModelRegistry, registry


class FakeEmbeddingAdapter(BaseEmbeddingAdapter):
    def __init__(self, spec, model_dir, providers):
        super().__init__(spec, model_dir, providers)
        self.closed = False

    def encode_text(self, text: str) -> np.ndarray:
        dim = self.spec.dimension or 512
        vec = np.ones(dim, dtype=np.float32)
        return vec / np.linalg.norm(vec)

    def encode_image(self, image) -> np.ndarray:
        dim = self.spec.dimension or 512
        vec = np.ones(dim, dtype=np.float32)
        return vec / np.linalg.norm(vec)

    def close(self) -> None:
        self.closed = True


def _mark_downloaded(cache_dir: Path, model_id: str) -> None:
    spec = MODEL_CATALOG[model_id]
    mdir = cache_dir / model_id
    for rel in spec.required_files:
        p = mdir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(b"stub")
    (mdir / COMPLETE_MARKER).write_text("ok\n", encoding="utf-8")


def test_hot_load_unloads_previous_same_type_model(tmp_path: Path, monkeypatch):
    reg = ModelRegistry(cache_dir=tmp_path)
    reg._ready = True
    reg._device = "cpu"
    reg._providers = ["CPUExecutionProvider"]

    created: dict[str, FakeEmbeddingAdapter] = {}

    def fake_instantiate(spec):
        adapter = FakeEmbeddingAdapter(spec, tmp_path / spec.id, ["CPUExecutionProvider"])
        created[spec.id] = adapter
        return adapter

    monkeypatch.setattr(reg, "_instantiate_adapter", fake_instantiate)

    _mark_downloaded(tmp_path, "clip-vit-base-patch32")
    _mark_downloaded(tmp_path, "siglip2-base-patch16-224")

    info1 = reg.load("clip-vit-base-patch32")
    assert info1["loaded"] is True
    assert info1["state"] == "READY"

    info2 = reg.load("siglip2-base-patch16-224")
    assert info2["loaded"] is True
    assert created["clip-vit-base-patch32"].closed is True
    assert reg.get_model_info("clip-vit-base-patch32")["loaded"] is False


def test_stateless_vector_endpoint_accepts_uploaded_image(tmp_path: Path, monkeypatch):
    spec = MODEL_CATALOG["clip-vit-base-patch32"]
    fake_adapter = FakeEmbeddingAdapter(spec, tmp_path, ["CPUExecutionProvider"])
    monkeypatch.setattr(registry, "get_embedding_adapter", lambda mid: fake_adapter)
    registry._ready = True
    registry._device = "cpu"

    buf = BytesIO()
    Image.new("RGB", (32, 32), color=(10, 20, 30)).save(buf, format="PNG")
    buf.seek(0)

    client = TestClient(app)
    resp = client.post(
        "/v1/images/vectors",
        params={"model_id": "clip-vit-base-patch32"},
        files={"file": ("sample.png", buf.getvalue(), "image/png")},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["model_id"] == "clip-vit-base-patch32"
    assert body["dimension"] == 512
    assert len(body["embedding"]) == 512


def test_normalize_hf_endpoint_and_friendly_errors(monkeypatch):
    from app.core.settings import settings

    monkeypatch.setattr(settings, "HF_ENDPOINT", "")
    assert normalize_hf_endpoint(None) == DEFAULT_HF_ENDPOINT
    assert normalize_hf_endpoint("") == DEFAULT_HF_ENDPOINT
    assert normalize_hf_endpoint("https://hf-mirror.com/") == "https://hf-mirror.com"
    err = format_download_error(TimeoutError("connect timed out"), DEFAULT_HF_ENDPOINT)
    assert "hf-mirror.com" in err


def test_progress_tqdm_reports_chunk_bytes():
    seen: list[int] = []
    TqdmCls = make_progress_tqdm(seen.append)
    with TqdmCls(total=1000) as bar:
        bar.update(250)
        bar.update(350)
        bar.update(400)
    assert seen == [250, 600, 1000]


