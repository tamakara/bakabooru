from __future__ import annotations

import json
import logging
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image

from app.adapters.base import BaseTaggerAdapter, ModelSpec

logger = logging.getLogger(__name__)


class CamieTaggerV2Adapter(BaseTaggerAdapter):
    """ONNX adapter for Camie Tagger V2 (auto GPU/CPU)."""

    def __init__(self, spec: ModelSpec, model_dir: Path, providers: list[str]):
        super().__init__(spec, model_dir, providers)
        model_path = model_dir / "camie-tagger-v2.onnx"
        metadata_path = model_dir / "camie-tagger-v2-metadata.json"
        if not model_path.is_file() or not metadata_path.is_file():
            raise FileNotFoundError(f"Camie Tagger files missing in {model_dir}")

        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        mapping = metadata["dataset_info"]["tag_mapping"]
        self._idx_to_tag: dict[str, str] = mapping["idx_to_tag"]
        self._img_size: int = int(metadata["model_info"]["img_size"])
        self._mean = np.array([0.485, 0.456, 0.406], dtype=np.float32).reshape(1, 1, 3)
        self._std = np.array([0.229, 0.224, 0.225], dtype=np.float32).reshape(1, 1, 3)

        sess_options = ort.SessionOptions()
        sess_options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self._session = ort.InferenceSession(str(model_path), sess_options=sess_options, providers=providers)
        self._input_name = self._session.get_inputs()[0].name
        logger.info("Loaded CamieTaggerV2Adapter on %s", self._session.get_providers()[0])

    def _preprocess(self, image: Image.Image) -> np.ndarray:
        if image.mode != "RGB":
            if image.mode == "RGBA":
                bg = Image.new("RGB", image.size, (255, 255, 255))
                bg.paste(image, mask=image.split()[3])
                image = bg
            else:
                image = image.convert("RGB")

        w, h = image.size
        ratio = w / h
        if ratio > 1:
            new_w = self._img_size
            new_h = max(1, int(new_w / ratio))
        else:
            new_h = self._img_size
            new_w = max(1, int(new_h * ratio))

        resized = image.resize((new_w, new_h), Image.Resampling.LANCZOS)
        canvas = Image.new("RGB", (self._img_size, self._img_size), (124, 116, 104))
        canvas.paste(resized, ((self._img_size - new_w) // 2, (self._img_size - new_h) // 2))

        arr = np.asarray(canvas, dtype=np.float32) / 255.0
        arr = (arr - self._mean) / self._std
        arr = arr.transpose(2, 0, 1)
        return np.expand_dims(arr, axis=0)

    def predict_tags(self, image: Image.Image, threshold: float = 0.61) -> dict[str, float]:
        input_tensor = self._preprocess(image)
        outputs = self._session.run(None, {self._input_name: input_tensor})
        logits = outputs[1] if len(outputs) >= 2 else outputs[0]
        probs = 1.0 / (1.0 + np.exp(-logits[0]))

        indices = np.where(probs >= threshold)[0]
        if len(indices) < 5:
            indices = np.argsort(probs)[-5:][::-1]

        results: dict[str, float] = {}
        for idx in indices:
            tag_name = self._idx_to_tag.get(str(int(idx)))
            if tag_name:
                results[tag_name] = float(probs[idx])
        return results

    def close(self) -> None:
        self._session = None
