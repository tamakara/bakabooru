"""模型管理模块 - 负责加载和管理所有AI模型"""
import json
import threading
import time
from pathlib import Path
from typing import Any, Optional

import numpy as np

from app.core.settings import settings

# HuggingFace CLIP ONNX 模型与处理器仓库。
# 统一使用单一来源，避免同时维护 PyTorch 和 ONNX 两套模型。
CLIP_REPO = "Xenova/clip-vit-base-patch32"

MODEL_CATALOG = {
    "camie-tagger-v2": {
        "name": "Camie Tagger V2", "type": "TAGGER",
        "dimension": None, "capabilities": ["TAGS"], "repo": "Camais03/camie-tagger-v2",
        "huggingFaceUrl": "https://huggingface.co/Camais03/camie-tagger-v2",
        "files": ["camie-tagger-v2.onnx", "camie-tagger-v2-metadata.json"],
    },
    "clip-vit-base-patch32": {
        "name": "CLIP ViT-B/32", "type": "CLIP",
        "dimension": 512, "capabilities": ["IMAGE_EMBEDDING", "TEXT_EMBEDDING"], "repo": CLIP_REPO,
        "huggingFaceUrl": "https://huggingface.co/Xenova/clip-vit-base-patch32",
        "files": [
            "onnx/text_model.onnx", "onnx/vision_model.onnx",
            "preprocessor_config.json", "tokenizer_config.json", "vocab.json", "merges.txt",
        ],
    },
}


class ModelManager:
    """单例模式的模型管理器，负责加载和缓存所有模型"""

    _instance: Optional["ModelManager"] = None

    def __new__(cls):
        if cls._instance is None:
            cls._instance = super().__new__(cls)
            cls._instance._initialized = False
        return cls._instance

    def __init__(self):
        if self._initialized:
            return
        self._initialized = True

        self._clip_text_session = None
        self._clip_vision_session = None
        self._clip_processor = None
        self._camie_tagger = None
        self._device = settings.DEVICE
        self._ort_providers = []
        self._ready = False
        self._initialization_error: str | None = None
        self._initialization_attempted = False
        self._lock = threading.Lock()
        self._download_states: dict[str, str] = {}
        self._download_errors: dict[str, str] = {}

    @property
    def device(self) -> str:
        return self._device

    @property
    def ready(self) -> bool:
        return self._ready

    @property
    def initialization_error(self) -> str | None:
        return self._initialization_error

    def ensure_model(self, model_id: str) -> None:
        """Ensure the requested model was loaded during startup."""
        definition = MODEL_CATALOG.get(model_id)
        if definition is None:
            raise ValueError(f"Unknown model: {model_id}")
        loaded = self._camie_tagger is not None if definition["type"] == "TAGGER" else (
            self._clip_text_session is not None
            and self._clip_vision_session is not None
            and self._clip_processor is not None
        )
        if not loaded:
            raise RuntimeError(f"Model {model_id} was not initialized at startup")

    def configure(self, device_mode: str | None = None, cache_dir: str | None = None) -> None:
        if device_mode and device_mode != "cuda":
            raise ValueError("AI service is fixed to CUDA")

    def catalog(self) -> list[dict[str, Any]]:
        result = []
        for model_id, definition in MODEL_CATALOG.items():
            state = self._download_states.get(model_id)
            if state is None:
                state = "READY" if self._is_initialized(model_id) else (
                    "RESTART_REQUIRED" if self.artifact_ready(model_id) else self.artifact_state(model_id)
                )
            item = {"id": model_id, **{k: v for k, v in definition.items() if k not in ("repo", "files")},
                    "artifactState": state}
            if model_id in self._download_errors:
                item["errorMessage"] = self._download_errors[model_id]
            result.append(item)
        return result

    def _is_initialized(self, model_id: str) -> bool:
        definition = MODEL_CATALOG[model_id]
        if definition["type"] == "TAGGER":
            return self._camie_tagger is not None
        return (self._clip_text_session is not None
                and self._clip_vision_session is not None
                and self._clip_processor is not None)

    def artifact_ready(self, model_id: str) -> bool:
        definition = MODEL_CATALOG.get(model_id)
        if not definition:
            return False
        cache = settings.MODEL_CACHE_DIR
        if definition["type"] == "CLIP":
            snapshots = cache.glob("models--Xenova--clip-vit-base-patch32/snapshots/*")
            return any(snapshot.is_dir() and all((snapshot / filename).is_file() for filename in definition["files"])
                       for snapshot in snapshots)
        def exists(filename: str) -> bool:
            normalized = filename.replace("\\", "/").lstrip("/")
            return any(
                path.name == normalized
                or path.as_posix().replace("\\", "/").endswith("/" + normalized)
                for path in cache.rglob("*")
                if path.is_file()
            )
        return all(exists(filename) for filename in definition["files"])

    def artifact_state(self, model_id: str) -> str:
        definition = MODEL_CATALOG[model_id]
        cache = settings.MODEL_CACHE_DIR
        if definition["type"] == "CLIP":
            snapshots = list(cache.glob("models--Xenova--clip-vit-base-patch32/snapshots/*"))
            present = max((sum((snapshot / filename).is_file() for filename in definition["files"])
                           for snapshot in snapshots if snapshot.is_dir()), default=0)
            if present == len(definition["files"]): return "READY"
            if present: return "PARTIAL"
            return "NOT_INSTALLED"
        present = 0
        for filename in definition["files"]:
            normalized = filename.replace("\\", "/").lstrip("/")
            if any(path.name == normalized or path.as_posix().replace("\\", "/").endswith("/" + normalized)
                   for path in cache.rglob("*") if path.is_file()):
                present += 1
        if present == len(definition["files"]):
            return "READY"
        if present:
            return "PARTIAL"
        return "NOT_INSTALLED"

    def start_download(self, model_id: str) -> dict[str, Any]:
        if model_id not in MODEL_CATALOG:
            raise ValueError(f"Unknown model: {model_id}")
        if self.artifact_ready(model_id):
            self._download_states[model_id] = "READY" if self._is_initialized(model_id) else "RESTART_REQUIRED"
            return next(item for item in self.catalog() if item["id"] == model_id)
        if self._download_states.get(model_id) == "DOWNLOADING":
            return next(item for item in self.catalog() if item["id"] == model_id)
        self._download_states[model_id] = "DOWNLOADING"
        threading.Thread(target=self._download, args=(model_id,), daemon=True).start()
        return next(item for item in self.catalog() if item["id"] == model_id)

    def _download(self, model_id: str) -> None:
        try:
            from huggingface_hub import hf_hub_download, snapshot_download
            definition = MODEL_CATALOG[model_id]
            settings.MODEL_CACHE_DIR.mkdir(parents=True, exist_ok=True)
            if definition["type"] == "CLIP":
                snapshot_download(repo_id=definition["repo"], allow_patterns=definition["files"],
                                  cache_dir=str(settings.MODEL_CACHE_DIR))
            else:
                for filename in definition["files"]:
                    hf_hub_download(repo_id=definition["repo"], filename=filename,
                                    cache_dir=str(settings.MODEL_CACHE_DIR))
            if not self.artifact_ready(model_id):
                raise RuntimeError("Download completed but required model files are still missing")
            self._download_states[model_id] = "RESTART_REQUIRED"
            self._download_errors.pop(model_id, None)
        except Exception as error:
            self._download_states[model_id] = "FAILED"
            self._download_errors[model_id] = str(error)

    def load_all(self):
        """启动时预加载所有模型，加载完成后设置 ready 标志"""
        with self._lock:
            if self._initialization_attempted:
                return
            self._initialization_attempted = True
            start = time.time()
            print("开始预加载所有模型...")
            try:
                settings.MODEL_CACHE_DIR.mkdir(parents=True, exist_ok=True)
                if self._device != "cuda":
                    raise RuntimeError("AI service requires CUDA")
                self._ort_providers = self._get_ort_providers()
                if self.artifact_ready("camie-tagger-v2"):
                    self._load_camie_tagger(local_only=True)
                if self.artifact_ready("clip-vit-base-patch32"):
                    self._load_clip(local_only=True)
                elif self.artifact_state("clip-vit-base-patch32") == "PARTIAL":
                    self.start_download("clip-vit-base-patch32")
                self._ready = True
                elapsed = time.time() - start
                initialized = [item["id"] for item in self.catalog() if item["artifactState"] == "READY"]
                if initialized:
                    print(f"模型预加载完成，耗时 {elapsed:.1f}s: {', '.join(initialized)}")
                else:
                    print(f"CUDA 已就绪，未发现已下载模型（耗时 {elapsed:.1f}s）")
            except Exception as e:
                elapsed = time.time() - start
                print(f"模型预加载失败（耗时 {elapsed:.1f}s）: {e}")
                import traceback
                self._initialization_error = str(e)
                traceback.print_exc()

    def _get_ort_providers(self) -> list:
        """获取 ONNX Runtime 的执行提供器列表"""
        import onnxruntime as ort

        providers = []
        if self._device == "cuda":
            # 检查 CUDA provider 是否可用
            available = ort.get_available_providers()
            if "CUDAExecutionProvider" in available:
                providers.append("CUDAExecutionProvider")
            else:
                print("错误: CUDA 不可用，无法初始化 GPU 推理")
        if "CUDAExecutionProvider" not in providers:
            raise RuntimeError("CUDAExecutionProvider is required but unavailable")
        return providers

    @property
    def clip_text_session(self) -> Any:
        """CLIP 文本编码器 ONNX session（需先调用 load_all）"""
        return self._clip_text_session

    @property
    def clip_vision_session(self) -> Any:
        """CLIP 图像编码器 ONNX session（需先调用 load_all）"""
        return self._clip_vision_session

    @property
    def clip_processor(self) -> Any:
        """CLIP 处理器（需先调用 load_all）"""
        return self._clip_processor

    @property
    def camie_tagger(self):
        """CamieTagger（需先调用 load_all）"""
        return self._camie_tagger

    def _load_clip(self, local_only: bool = False):
        """加载 CLIP 模型（使用 ONNX Runtime 加速）"""
        import onnxruntime as ort
        from huggingface_hub import snapshot_download
        from transformers import CLIPImageProcessor, CLIPProcessor, CLIPTokenizer

        print(f"正在加载 CLIP ONNX 模型: {CLIP_REPO}...")
        cache_dir = str(settings.MODEL_CACHE_DIR)

        snapshot = snapshot_download(
            repo_id=CLIP_REPO,
            allow_patterns=MODEL_CATALOG["clip-vit-base-patch32"]["files"],
            cache_dir=cache_dir,
            local_files_only=local_only,
        )
        text_model_path = str(Path(snapshot) / "onnx/text_model.onnx")
        vision_model_path = str(Path(snapshot) / "onnx/vision_model.onnx")

        clip_processor = self._create_clip_processor(snapshot, local_only)

        # Only publish the model after both sessions and the processor initialize.
        sess_options = ort.SessionOptions()
        sess_options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL

        clip_text_session = ort.InferenceSession(
            text_model_path,
            sess_options=sess_options,
            providers=self._ort_providers
        )
        clip_vision_session = ort.InferenceSession(
            vision_model_path,
            sess_options=sess_options,
            providers=self._ort_providers
        )

        self._clip_text_session = clip_text_session
        self._clip_vision_session = clip_vision_session
        self._clip_processor = clip_processor

        active_provider = clip_text_session.get_providers()[0]
        print(f"CLIP ONNX 模型加载完成，使用: {active_provider}")

    @staticmethod
    def _create_clip_processor(snapshot: str | Path, local_only: bool = True) -> Any:
        from transformers import CLIPImageProcessor, CLIPProcessor, CLIPTokenizer

        processor_config_path = Path(snapshot) / "preprocessor_config.json"
        processor_config = json.loads(processor_config_path.read_text(encoding="utf-8"))
        image_processor_keys = {
            "do_resize", "size", "resample", "do_center_crop", "crop_size",
            "do_rescale", "rescale_factor", "do_normalize", "do_convert_rgb", "image_mean", "image_std",
        }
        image_processor_config = {
            key: value for key, value in processor_config.items() if key in image_processor_keys
        }
        image_processor = CLIPImageProcessor(**image_processor_config)
        tokenizer = CLIPTokenizer.from_pretrained(str(snapshot), local_files_only=local_only)
        return CLIPProcessor(
            image_processor=image_processor,
            tokenizer=tokenizer,
        )

    def _load_camie_tagger(self, local_only: bool = False):
        """加载 CamieTagger"""
        from app.models.camie_tagger import CamieTagger
        print("正在加载 CamieTagger...")
        self._camie_tagger = CamieTagger(
            device=self._device,
            cache_dir=settings.MODEL_CACHE_DIR, local_only=local_only
        )
        print("CamieTagger 加载完成")

    def encode_text_clip(self, text: str, model_id: str = "clip-vit-base-patch32") -> np.ndarray:
        """使用 CLIP 编码文本，返回归一化的特征向量"""
        self.ensure_model(model_id)
        inputs = self.clip_processor(text=[text], return_tensors="np", padding=True)

        # 转换为 numpy 用于 ONNX 推理
        ort_inputs = {
            "input_ids": inputs["input_ids"].astype(np.int64),
        }
        outputs = self.clip_text_session.run(None, ort_inputs)
        text_embeds = outputs[0]  # text_embeds

        # 归一化
        text_embeds = text_embeds / np.linalg.norm(text_embeds, axis=-1, keepdims=True)
        return text_embeds

    def encode_image_clip(self, image, model_id: str = "clip-vit-base-patch32") -> np.ndarray:
        """使用 CLIP 编码图像，返回归一化的特征向量"""
        self.ensure_model(model_id)
        inputs = self.clip_processor(images=image, return_tensors="np")

        # 转换为 numpy 用于 ONNX 推理
        ort_inputs = {
            "pixel_values": inputs["pixel_values"].astype(np.float32),
        }
        outputs = self.clip_vision_session.run(None, ort_inputs)
        image_embeds = outputs[0]  # image_embeds

        # 归一化
        image_embeds = image_embeds / np.linalg.norm(image_embeds, axis=-1, keepdims=True)
        return image_embeds

# 全局单例
model_manager = ModelManager()
