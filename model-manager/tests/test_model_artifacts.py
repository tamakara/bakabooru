import json
from types import SimpleNamespace

from app.core.model_manager import MODEL_CATALOG, ModelManager
from app.core.settings import settings


def test_clip_snapshot_with_current_cached_files_is_partial(monkeypatch, tmp_path):
    snapshot = tmp_path / "models--Xenova--clip-vit-base-patch32" / "snapshots" / "revision"
    for relative in ("preprocessor_config.json", "onnx/text_model.onnx", "onnx/vision_model.onnx"):
        file = snapshot / relative
        file.parent.mkdir(parents=True, exist_ok=True)
        file.touch()
    monkeypatch.setattr(settings, "MODEL_CACHE_DIR", tmp_path)

    manager = ModelManager.__new__(ModelManager)
    assert manager.artifact_state("clip-vit-base-patch32") == "PARTIAL"
    assert manager.artifact_ready("clip-vit-base-patch32") is False


def test_clip_snapshot_is_ready_only_when_all_required_files_share_snapshot(monkeypatch, tmp_path):
    snapshot = tmp_path / "models--Xenova--clip-vit-base-patch32" / "snapshots" / "revision"
    for relative in MODEL_CATALOG["clip-vit-base-patch32"]["files"]:
        file = snapshot / relative
        file.parent.mkdir(parents=True, exist_ok=True)
        file.touch()
    monkeypatch.setattr(settings, "MODEL_CACHE_DIR", tmp_path)

    manager = ModelManager.__new__(ModelManager)
    assert manager.artifact_state("clip-vit-base-patch32") == "READY"
    assert manager.artifact_ready("clip-vit-base-patch32") is True


def test_clip_processor_builds_components_without_auto_image_processor(monkeypatch, tmp_path):
    (tmp_path / "preprocessor_config.json").write_text(json.dumps({
        "do_resize": True,
        "size": {"shortest_edge": 224},
        "image_mean": [0.48, 0.45, 0.40],
        "image_processor_type": "unsupported-by-auto-loader",
    }), encoding="utf-8")
    constructed = {}

    class FakeImageProcessor:
        def __init__(self, **config):
            constructed["image_config"] = config

    class FakeTokenizer:
        @classmethod
        def from_pretrained(cls, path, **kwargs):
            constructed["tokenizer"] = (path, kwargs)
            return "tokenizer"

    class FakeProcessor:
        def __init__(self, **components):
            constructed["components"] = components

    monkeypatch.setitem(__import__("sys").modules, "transformers", SimpleNamespace(
        CLIPImageProcessor=FakeImageProcessor,
        CLIPProcessor=FakeProcessor,
        CLIPTokenizer=FakeTokenizer,
    ))

    ModelManager._create_clip_processor(tmp_path)

    assert constructed["image_config"] == {
        "do_resize": True,
        "size": {"shortest_edge": 224},
        "image_mean": [0.48, 0.45, 0.40],
    }
    assert constructed["tokenizer"] == (str(tmp_path), {"local_files_only": True})
    assert constructed["components"]["tokenizer"] == "tokenizer"
