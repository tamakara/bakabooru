from pathlib import Path
from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    """Runtime settings for stateless inference engine."""

    MODEL_CACHE_DIR: Path = Path("/model_cache")

    # auto: prefer CUDA if available, otherwise fall back to CPU.
    DEVICE: str = "auto"

    # 0 = auto (CUDA -> 2, CPU -> 1); set positive integer to override.
    MAX_CONCURRENCY: int = 0

    # Optional default Hugging Face mirror endpoint (e.g. https://hf-mirror.com)
    HF_ENDPOINT: str = ""

    # Optional comma-separated model IDs to pre-load on startup if already downloaded.
    PRELOAD_MODELS: str = ""

    model_config = {
        "extra": "ignore",
    }


settings = Settings()
