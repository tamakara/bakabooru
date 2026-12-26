from __future__ import annotations

from io import BytesIO
from pathlib import Path

import numpy as np
from fastapi.testclient import TestClient
from PIL import Image

from app.adapters.base import BaseEmbeddingAdapter, ModelSpec
from app.main import app
from app.registry.catalog import MODEL_CATALOG
from app.registry.downloader import (
    COMPLETE_MARKER,
    format_download_error,
    make_progress_tqdm,
)
from app.registry.manager import ModelRegistry, registry


class FakeEmbeddingAdapter(BaseEmbeddingAdapter):
    def __init__(self, spec, model_dir, providers):
        super().__init__(spec, model_dir, providers)
        self.closed = False

    def encode_text(self, text: str) -> np.ndarray:
        dim = self.spec.dimension or 768
        vec = np.ones(dim, dtype=np.float32)
        return vec / np.linalg.norm(vec)

    def encode_image(self, image) -> np.ndarray:
        dim = self.spec.dimension or 768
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


def _dummy_second_embedding_spec() -> ModelSpec:
    return ModelSpec(
        id="dummy-embedding-alt",
        name="Dummy Alt",
        type="EMBEDDING",
        repo_id="example/dummy-alt",
        adapter="dual_encoder",
        description="test alt model",
        languages=["en"],
        vram_hint="~0.5 GB",
        dimension=512,
        allow_patterns=["onnx/vision_model.onnx"],
        required_files=["onnx/vision_model.onnx"],
    )


def test_hot_load_unloads_previous_same_type_model(tmp_path: Path, monkeypatch):
    monkeypatch.setitem(MODEL_CATALOG, "dummy-embedding-alt", _dummy_second_embedding_spec())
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

    _mark_downloaded(tmp_path, "dummy-embedding-alt")
    _mark_downloaded(tmp_path, "siglip2-base-patch16-224")

    info1 = reg.load("dummy-embedding-alt")
    assert info1["loaded"] is True
    assert info1["state"] == "READY"

    info2 = reg.load("siglip2-base-patch16-224")
    assert info2["loaded"] is True
    assert created["dummy-embedding-alt"].closed is True
    assert reg.get_model_info("dummy-embedding-alt")["loaded"] is False


def test_stateless_vector_endpoint_accepts_uploaded_image(tmp_path: Path, monkeypatch):
    spec = MODEL_CATALOG["siglip2-base-patch16-224"]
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
        params={"model_id": "siglip2-base-patch16-224"},
        files={"file": ("sample.png", buf.getvalue(), "image/png")},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["model_id"] == "siglip2-base-patch16-224"
    assert body["dimension"] == 768
    assert len(body["embedding"]) == 768


def test_friendly_download_errors():
    timeout_err = format_download_error(TimeoutError("connect timed out"))
    assert "huggingface.co" in timeout_err
    auth_err = format_download_error(RuntimeError("401 Unauthorized: gated repo"))
    assert "HF Token" in auth_err


def test_progress_tqdm_reports_chunk_bytes():
    seen: list[int] = []
    TqdmCls = make_progress_tqdm(seen.append)
    with TqdmCls(total=1000) as bar:
        bar.update(250)
        bar.update(350)
        bar.update(400)
    assert seen == [250, 600, 1000]


def test_failed_load_preserves_existing_loaded_model(tmp_path: Path, monkeypatch):
    monkeypatch.setitem(MODEL_CATALOG, "dummy-embedding-alt", _dummy_second_embedding_spec())
    reg = ModelRegistry(cache_dir=tmp_path)
    reg._ready = True
    reg._device = "cpu"
    reg._providers = ["CPUExecutionProvider"]

    created: dict[str, FakeEmbeddingAdapter] = {}

    def fake_instantiate(spec):
        if spec.id == "siglip2-base-patch16-224":
            raise ValueError("corrupted onnx weights")
        adapter = FakeEmbeddingAdapter(spec, tmp_path / spec.id, ["CPUExecutionProvider"])
        created[spec.id] = adapter
        return adapter

    monkeypatch.setattr(reg, "_instantiate_adapter", fake_instantiate)
    _mark_downloaded(tmp_path, "dummy-embedding-alt")
    _mark_downloaded(tmp_path, "siglip2-base-patch16-224")

    reg.load("dummy-embedding-alt")
    assert reg.get_model_info("dummy-embedding-alt")["loaded"] is True

    try:
        reg.load("siglip2-base-patch16-224")
        assert False, "expected load failure"
    except ValueError:
        pass

    assert created["dummy-embedding-alt"].closed is False
    assert reg.get_model_info("dummy-embedding-alt")["loaded"] is True
    failed_info = reg.get_model_info("siglip2-base-patch16-224")
    assert failed_info["loadState"] == "FAILED"
    assert "corrupted onnx weights" in (failed_info["loadError"] or "")


def test_cl_tagger_v2_preprocessing_normalization_and_api(tmp_path: Path, monkeypatch):
    from app.adapters.base import BaseTaggerAdapter, PredictedTag
    from app.adapters.cl_tagger_v2 import ClTaggerV2Adapter

    assert ClTaggerV2Adapter._normalize_tag("long hair", "General") == ("long_hair", "general")
    assert ClTaggerV2Adapter._normalize_tag("explicit", "Rating") == ("rating_explicit", "rating")
    assert ClTaggerV2Adapter._normalize_tag("best quality", "Quality") == ("best_quality", "quality")

    class FakeTagger(BaseTaggerAdapter):
        def predict_tags(self, image, threshold: float = 0.55):
            return [
                PredictedTag(name="1girl", score=0.95, category="general"),
                PredictedTag(name="hatsune_miku", score=0.88, category="character"),
                PredictedTag(name="rating_general", score=0.92, category="rating"),
            ]

        def close(self) -> None:
            pass

    spec = MODEL_CATALOG["cl-tagger-v2"]
    assert spec.requires_auth is True
    assert spec.default_threshold == 0.55

    monkeypatch.setattr(registry, "get_tagger_adapter", lambda mid: FakeTagger(spec, tmp_path, ["CPUExecutionProvider"]))
    registry._ready = True
    registry._device = "cpu"

    buf = BytesIO()
    Image.new("RGBA", (64, 32), color=(100, 150, 200, 128)).save(buf, format="PNG")
    client = TestClient(app)
    resp = client.post(
        "/v1/images/tags",
        params={"model_id": "cl-tagger-v2", "threshold": 0.55},
        files={"file": ("sample.png", buf.getvalue(), "image/png")},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["model_id"] == "cl-tagger-v2"
    assert len(body["tags"]) == 3
    assert body["tags"][1]["name"] == "hatsune_miku"
    assert body["tags"][1]["category"] == "character"


def test_batch_vector_and_tag_endpoints_isolate_corrupted_images(tmp_path: Path, monkeypatch):
    from app.adapters.base import BaseTaggerAdapter, PredictedTag

    emb_spec = MODEL_CATALOG["siglip2-base-patch16-224"]
    tag_spec = MODEL_CATALOG["cl-tagger-v2"]

    class FakeTagger(BaseTaggerAdapter):
        def predict_tags(self, image, threshold: float = 0.55):
            return [PredictedTag(name="1girl", score=0.95, category="general")]

        def close(self) -> None:
            pass

    monkeypatch.setattr(registry, "get_embedding_adapter", lambda mid: FakeEmbeddingAdapter(emb_spec, tmp_path, ["CPUExecutionProvider"]))
    monkeypatch.setattr(registry, "get_tagger_adapter", lambda mid: FakeTagger(tag_spec, tmp_path, ["CPUExecutionProvider"]))
    registry._ready = True
    registry._device = "cpu"

    buf = BytesIO()
    Image.new("RGB", (32, 32), color=(50, 100, 150)).save(buf, format="PNG")
    good_bytes = buf.getvalue()

    client = TestClient(app)

    vec_resp = client.post(
        "/v1/images/vectors/batch",
        params={"model_id": "siglip2-base-patch16-224"},
        files=[
            ("files", ("ok1.png", good_bytes, "image/png")),
            ("files", ("bad.png", b"not-an-image", "image/png")),
            ("files", ("ok2.png", good_bytes, "image/png")),
        ],
    )
    assert vec_resp.status_code == 200
    vbody = vec_resp.json()
    assert vbody["dimension"] == 768
    assert len(vbody["items"]) == 3
    assert len(vbody["items"][0]["embedding"]) == 768
    assert vbody["items"][1]["embedding"] is None
    assert vbody["items"][1]["error"] is not None
    assert len(vbody["items"][2]["embedding"]) == 768

    tag_resp = client.post(
        "/v1/images/tags/batch",
        params={"model_id": "cl-tagger-v2", "threshold": 0.55},
        files=[
            ("files", ("ok1.png", good_bytes, "image/png")),
            ("files", ("bad.png", b"broken", "image/png")),
        ],
    )
    assert tag_resp.status_code == 200
    tbody = tag_resp.json()
    assert len(tbody["items"]) == 2
    assert tbody["items"][0]["tags"][0]["name"] == "1girl"
    assert tbody["items"][1]["tags"] is None
    assert tbody["items"][1]["error"] is not None
