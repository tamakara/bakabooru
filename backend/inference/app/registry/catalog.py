from __future__ import annotations

from app.adapters.base import ModelSpec

MODEL_CATALOG: dict[str, ModelSpec] = {
    "siglip2-base-patch16-224": ModelSpec(
        id="siglip2-base-patch16-224",
        name="SigLIP 2 Base (多语言)",
        type="EMBEDDING",
        repo_id="onnx-community/siglip2-base-patch16-224-ONNX",
        adapter="dual_encoder",
        description="支持中英文多语言语义搜图与以图搜图，综合检索精度高（推荐默认）",
        languages=["中文", "English", "多语言"],
        vram_hint="~1.5 GB",
        dimension=768,
        allow_patterns=[
            "config.json",
            "preprocessor_config.json",
            "tokenizer.json",
            "tokenizer_config.json",
            "special_tokens_map.json",
            "tokenizer.model",
            "onnx/vision_model.onnx",
            "onnx/vision_model.onnx_data",
            "onnx/text_model.onnx",
            "onnx/text_model.onnx_data",
        ],
        required_files=[
            "preprocessor_config.json",
            "onnx/vision_model.onnx",
            "onnx/text_model.onnx",
        ],
        options={
            "vision_onnx": "onnx/vision_model.onnx",
            "text_onnx": "onnx/text_model.onnx",
            "max_length": 64,
            "padding": "max_length",
            "lowercase": True,
        },
    ),
    "cl-tagger-v2": ModelSpec(
        id="cl-tagger-v2",
        name="CL Tagger v2 (v2.00)",
        type="TAGGER",
        repo_id="cella110n/cl_tagger_v2",
        adapter="cl_tagger_v2",
        description="基于 SigLIP 2 SoViT-400m 的新一代多标签分类器，覆盖 10.6 万角色、作品与属性标签（需配置 HF Token）",
        languages=["Tags"],
        vram_hint="~2.4 GB",
        dimension=None,
        default_threshold=0.55,
        requires_auth=True,
        allow_patterns=[
            "v2_00/model.onnx",
            "v2_00/model.onnx.data",
            "v2_00/model_vocabulary.json",
            "v2_00/model_metadata.json",
        ],
        required_files=[
            "v2_00/model.onnx",
            "v2_00/model.onnx.data",
            "v2_00/model_vocabulary.json",
        ],
        options={
            "model_onnx": "v2_00/model.onnx",
            "vocabulary_json": "v2_00/model_vocabulary.json",
            "img_size": 384,
        },
    ),
}
