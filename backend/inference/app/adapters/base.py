from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from pathlib import Path
from typing import Literal

import numpy as np
from PIL import Image

ModelType = Literal["EMBEDDING", "TAGGER"]


@dataclass(frozen=True)
class PredictedTag:
    name: str
    score: float
    category: str = "general"


@dataclass(frozen=True)
class ModelSpec:
    id: str
    name: str
    type: ModelType
    repo_id: str
    adapter: str
    description: str
    languages: list[str]
    vram_hint: str
    dimension: int | None = None
    default_threshold: float | None = None
    requires_auth: bool = False
    allow_patterns: list[str] = field(default_factory=list)
    required_files: list[str] = field(default_factory=list)
    options: dict[str, object] = field(default_factory=dict)

    @property
    def huggingface_url(self) -> str:
        return f"https://huggingface.co/{self.repo_id}"


class BaseModelAdapter(ABC):
    def __init__(self, spec: ModelSpec, model_dir: Path, providers: list[str]):
        self.spec = spec
        self.model_dir = model_dir
        self.providers = providers

    @abstractmethod
    def close(self) -> None:
        """Release underlying ONNX sessions and memory."""


class BaseEmbeddingAdapter(BaseModelAdapter):
    @abstractmethod
    def encode_text(self, text: str) -> np.ndarray:
        """Return an L2-normalized 1D float32 embedding vector."""

    @abstractmethod
    def encode_image(self, image: Image.Image) -> np.ndarray:
        """Return an L2-normalized 1D float32 embedding vector."""

    def encode_images(self, images: list[Image.Image]) -> list[np.ndarray]:
        """Return L2-normalized 1D float32 vectors for a batch of images."""
        return [self.encode_image(img) for img in images]


class BaseTaggerAdapter(BaseModelAdapter):
    @abstractmethod
    def predict_tags(self, image: Image.Image, threshold: float = 0.55) -> list[PredictedTag]:
        """Return list of predicted tags with confidence scores and normalized categories."""

    def predict_tags_batch(self, images: list[Image.Image], threshold: float = 0.55) -> list[list[PredictedTag]]:
        """Return predicted tags for a batch of images."""
        return [self.predict_tags(img, threshold=threshold) for img in images]
