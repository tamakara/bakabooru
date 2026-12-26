from __future__ import annotations

import json
import logging
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image

from app.adapters.base import BaseTaggerAdapter, ModelSpec, PredictedTag

logger = logging.getLogger(__name__)


class ClTaggerV2Adapter(BaseTaggerAdapter):
    """ONNX adapter for cella110n/cl_tagger_v2 (SigLIP2 SoViT-400m/14 @384px)."""

    def __init__(self, spec: ModelSpec, model_dir: Path, providers: list[str]):
        super().__init__(spec, model_dir, providers)
        model_rel = str(spec.options.get("model_onnx", "v2_00/model.onnx"))
        vocab_rel = str(spec.options.get("vocabulary_json", "v2_00/model_vocabulary.json"))
        self._img_size = int(spec.options.get("img_size", 384))

        model_path = model_dir / model_rel
        vocab_path = model_dir / vocab_rel
        if not model_path.is_file() or not vocab_path.is_file():
            raise FileNotFoundError(f"CL Tagger v2 files missing in {model_dir}: {model_rel}, {vocab_rel}")

        vocab = json.loads(vocab_path.read_text(encoding="utf-8"))
        self._idx_to_tag: dict[str, str] = vocab["idx_to_tag"]
        self._tag_to_category: dict[str, str] = vocab.get("tag_to_category", {})

        sess_options = ort.SessionOptions()
        sess_options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self._session = ort.InferenceSession(str(model_path), sess_options=sess_options, providers=providers)
        self._input_name = self._session.get_inputs()[0].name
        self._output_name = self._session.get_outputs()[0].name
        logger.info(
            "Loaded ClTaggerV2Adapter %s on %s (vocab=%d)",
            spec.id,
            self._session.get_providers()[0],
            len(self._idx_to_tag),
        )

    def _preprocess_single(self, image: Image.Image) -> np.ndarray:
        if image.mode != "RGB":
            if image.mode == "RGBA":
                bg = Image.new("RGB", image.size, (255, 255, 255))
                bg.paste(image, mask=image.split()[3])
                image = bg
            else:
                image = image.convert("RGB")

        resized = image.resize((self._img_size, self._img_size), Image.Resampling.BICUBIC)
        arr = (np.asarray(resized, dtype=np.float32) / 255.0 - 0.5) / 0.5
        return arr.transpose(2, 0, 1)

    def _decode_logits(self, logits: np.ndarray, threshold: float) -> list[PredictedTag]:
        probs = 1.0 / (1.0 + np.exp(-np.clip(logits, -88.0, 88.0)))

        indices = np.where(probs >= threshold)[0]
        if len(indices) == 0:
            # Gentle fallback so an image still receives top confident tags if threshold is slightly high
            top = np.argsort(probs)[-3:][::-1]
            indices = np.array([i for i in top if probs[i] >= 0.1], dtype=np.int64)
        else:
            indices = indices[np.argsort(probs[indices])[::-1]]

        results: list[PredictedTag] = []
        seen: set[str] = set()
        for idx in indices:
            raw_tag = self._idx_to_tag.get(str(int(idx)))
            if not raw_tag:
                continue
            raw_cat = self._tag_to_category.get(raw_tag, "General")
            norm_name, norm_cat = self._normalize_tag(raw_tag, raw_cat)
            if norm_name and norm_name not in seen:
                seen.add(norm_name)
                results.append(PredictedTag(name=norm_name, score=float(probs[idx]), category=norm_cat))
        return results

    @staticmethod
    def _normalize_tag(raw_name: str, raw_category: str) -> tuple[str, str]:
        category = (raw_category or "general").strip().lower()
        name = raw_name.strip().replace(" ", "_")
        if category == "rating" and not name.startswith("rating_"):
            name = f"rating_{name}"
        return name, category

    def predict_tags(self, image: Image.Image, threshold: float = 0.55) -> list[PredictedTag]:
        return self.predict_tags_batch([image], threshold=threshold)[0]

    def predict_tags_batch(self, images: list[Image.Image], threshold: float = 0.55) -> list[list[PredictedTag]]:
        if not images:
            return []
        batch_pixels = np.stack([self._preprocess_single(img) for img in images], axis=0)
        try:
            batch_logits = self._session.run([self._output_name], {self._input_name: batch_pixels})[0]
            return [self._decode_logits(batch_logits[i], threshold) for i in range(len(images))]
        except Exception as exc:
            if len(images) == 1:
                raise
            logger.warning("Batch tagger inference failed for %s (%s), falling back to single-item", self.spec.id, exc)
            out: list[list[PredictedTag]] = []
            for i in range(len(images)):
                logits = self._session.run([self._output_name], {self._input_name: batch_pixels[i : i + 1]})[0][0]
                out.append(self._decode_logits(logits, threshold))
            return out

    def close(self) -> None:
        self._session = None
