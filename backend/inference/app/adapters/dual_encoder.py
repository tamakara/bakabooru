from __future__ import annotations

import json
import logging
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image
from transformers import AutoImageProcessor, AutoTokenizer, CLIPImageProcessor

from app.adapters.base import BaseEmbeddingAdapter, ModelSpec

logger = logging.getLogger(__name__)

_CLIP_IMAGE_PROCESSOR_KEYS = {
    "do_resize",
    "size",
    "resample",
    "do_center_crop",
    "crop_size",
    "do_rescale",
    "rescale_factor",
    "do_normalize",
    "do_convert_rgb",
    "image_mean",
    "image_std",
}


def _load_image_processor(model_dir: Path):
    try:
        return AutoImageProcessor.from_pretrained(str(model_dir), local_files_only=True)
    except ValueError:
        # Older Xenova/Transformers.js CLIP repos omit `image_processor_type` in preprocessor_config.json
        cfg_path = model_dir / "preprocessor_config.json"
        if not cfg_path.is_file():
            raise
        raw = json.loads(cfg_path.read_text(encoding="utf-8"))
        filtered = {k: v for k, v in raw.items() if k in _CLIP_IMAGE_PROCESSOR_KEYS}
        logger.info("Falling back to CLIPImageProcessor for %s", model_dir.name)
        return CLIPImageProcessor(**filtered)


def _l2_normalize(vec: np.ndarray) -> np.ndarray:
    arr = np.asarray(vec, dtype=np.float32)
    if arr.ndim == 3:
        arr = arr.mean(axis=1)
    if arr.ndim == 2:
        arr = arr[0]
    norm = float(np.linalg.norm(arr))
    if norm > 0.0:
        arr = arr / norm
    return arr


def _select_embedding_output(outputs: list[np.ndarray], output_names: list[str], preferred: tuple[str, ...]) -> np.ndarray:
    name_to_arr = dict(zip(output_names, outputs))
    for name in preferred:
        if name in name_to_arr:
            return name_to_arr[name]
    for arr in outputs:
        if arr.ndim == 2:
            return arr
    return outputs[0]


class DualEncoderOnnxAdapter(BaseEmbeddingAdapter):
    """Generic ONNX dual-encoder adapter supporting CLIP and SigLIP/SigLIP 2."""

    def __init__(self, spec: ModelSpec, model_dir: Path, providers: list[str]):
        super().__init__(spec, model_dir, providers)
        vision_rel = str(spec.options.get("vision_onnx", "onnx/vision_model.onnx"))
        text_rel = str(spec.options.get("text_onnx", "onnx/text_model.onnx"))
        vision_path = model_dir / vision_rel
        text_path = model_dir / text_rel
        if not vision_path.is_file() or not text_path.is_file():
            raise FileNotFoundError(f"ONNX files missing in {model_dir}: {vision_rel}, {text_rel}")

        sess_options = ort.SessionOptions()
        sess_options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL

        self._tokenizer = AutoTokenizer.from_pretrained(str(model_dir), local_files_only=True)
        self._image_processor = _load_image_processor(model_dir)
        self._text_session = ort.InferenceSession(str(text_path), sess_options=sess_options, providers=providers)
        self._vision_session = ort.InferenceSession(str(vision_path), sess_options=sess_options, providers=providers)

        self._text_input_names = {inp.name for inp in self._text_session.get_inputs()}
        self._text_output_names = [out.name for out in self._text_session.get_outputs()]
        self._vision_input_names = {inp.name for inp in self._vision_session.get_inputs()}
        self._vision_output_names = [out.name for out in self._vision_session.get_outputs()]

        self._max_length = int(spec.options.get("max_length", 77))
        self._padding = spec.options.get("padding", True)
        self._lowercase = bool(spec.options.get("lowercase", False))

        logger.info(
            "Loaded DualEncoderOnnxAdapter %s on %s (text_inputs=%s, vision_inputs=%s)",
            spec.id,
            self._vision_session.get_providers()[0],
            sorted(self._text_input_names),
            sorted(self._vision_input_names),
        )

    def encode_text(self, text: str) -> np.ndarray:
        query = text.strip()
        if self._lowercase:
            query = query.lower()
        encoded = self._tokenizer(
            [query],
            return_tensors="np",
            padding=self._padding,
            truncation=True,
            max_length=self._max_length,
        )
        ort_inputs: dict[str, np.ndarray] = {}
        for name in self._text_input_names:
            if name in encoded:
                ort_inputs[name] = encoded[name].astype(np.int64)
            elif name == "attention_mask":
                ort_inputs[name] = np.ones_like(encoded["input_ids"], dtype=np.int64)
        outputs = self._text_session.run(None, ort_inputs)
        raw = _select_embedding_output(outputs, self._text_output_names, ("text_embeds", "pooler_output", "sentence_embedding"))
        return _l2_normalize(raw)

    def encode_image(self, image: Image.Image) -> np.ndarray:
        rgb = image.convert("RGB") if image.mode != "RGB" else image
        processed = self._image_processor(images=rgb, return_tensors="np")
        pixel_values = processed["pixel_values"].astype(np.float32)
        input_name = "pixel_values" if "pixel_values" in self._vision_input_names else next(iter(self._vision_input_names))
        outputs = self._vision_session.run(None, {input_name: pixel_values})
        raw = _select_embedding_output(outputs, self._vision_output_names, ("image_embeds", "pooler_output"))
        return _l2_normalize(raw)

    def close(self) -> None:
        self._text_session = None
        self._vision_session = None
        self._tokenizer = None
        self._image_processor = None
