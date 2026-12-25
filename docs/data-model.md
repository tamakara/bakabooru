# 数据模型

数据库使用 PostgreSQL 16，启用 `vector`（pgvector）和 `pg_trgm` 扩展。迁移脚本位于 `backend/src/main/resources/db/migration/`：

- `V1__init_schema.sql`：核心业务表、三元组文本索引、多模型部分表达式 HNSW 索引与默认系统偏好。
- `V2__seed_tags.sql`：预置标签字典（供自动标签模型匹配）。

## ER 概览

```mermaid
erDiagram
    images ||--o{ image_tag_relation : has
    tags ||--o{ image_tag_relation : classifies
    images ||--o{ image_embeddings : stores
    images ||--o{ analysis_jobs : schedules

    images {
        bigint id PK
        text hash UK
        text title
        text file_name
        text status
    }
    tags {
        bigint id PK
        text name UK
        text type
    }
    image_tag_relation {
        bigint id PK
        bigint image_id FK
        bigint tag_id FK
        double score
        varchar source_type
    }
    image_embeddings {
        bigint image_id PK,FK
        text model_id PK
        vector embedding
        varchar status
    }
    analysis_jobs {
        bigint id PK
        bigint image_id FK
        varchar capability
        text model_id
        varchar status
    }
    system_settings {
        text setting_key PK
        text setting_value
    }
```

## 关键索引设计

1. **多模型部分表达式 HNSW 向量索引**：
   `image_embeddings.embedding` 为无固定维度的 `vector` 列，用于容纳不同维度的多模态模型（如 SigLIP 2 为 768 维、CLIP ViT-B/32 为 512 维）。通过按 `model_id` 拆分的部分表达式 HNSW 索引实现真正的近似最近邻（ANN）加速：
   - `idx_emb_siglip2_b16_224_hnsw`：`((embedding::vector(768)) vector_cosine_ops) WHERE model_id = 'siglip2-base-patch16-224' AND status = 'READY' AND embedding IS NOT NULL`
   - `idx_emb_clip_b32_hnsw`：`((embedding::vector(512)) vector_cosine_ops) WHERE model_id = 'clip-vit-base-patch32' AND status = 'READY' AND embedding IS NOT NULL`
2. **三元组模糊检索索引**：在 `LOWER(images.title)`、`LOWER(images.file_name)`、`LOWER(tags.name)` 上建立 `gin_trgm_ops` 索引，支撑混合检索中的文本/标签召回分支。
3. **防重活跃任务唯一索引**：`ux_analysis_jobs_active` 约束 `(image_id, capability, model_id)` 在 `status IN ('PENDING', 'RUNNING')` 下唯一，防止同一任务被重复入队。
