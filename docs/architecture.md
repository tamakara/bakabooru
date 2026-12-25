# 架构设计

## 服务边界

```mermaid
flowchart LR
    User[浏览器] -->|HTTP :8080| App[App<br/>backend/core + 静态前端 + Caffeine]
    App -->|业务数据 / HNSW 向量 / 异步队列| PG[(PostgreSQL 16<br/>pgvector + pg_trgm)]
    App -->|ObjectStorage SPI<br/>s3 / local| OSS[(私有对象存储<br/>内网 MinIO / S3 / 本地)]
    App -->|内网 HTTP 传图字节| Inf[Inference Engine<br/>backend/inference<br/>100% 无状态]
    Inf -->|权重缓存| Cache[(data/model_cache)]
```

| 组件 | 职责 |
| --- | --- |
| `app`（`backend/core` + `frontend`） | 托管编译后的 Vue 前端、BCrypt/JWT 鉴权、HMAC 签名私有媒体流、`ObjectStorage` 存储抽象、同步去重上传、混合检索编排、Caffeine 缓存、多线程并发分析 Worker |
| `inference`（`backend/inference`） | **100% 无状态**的多模型生命周期管理（下载进度/热加载/显存释放）与 ONNX 异步线程池推理（不碰 DB、不挂媒体卷、不持 OSS 密钥） |
| `minio`（可选内网 S3） | 仅在 Docker 内网运行、私有存储桶、不暴露宿主机端口；可通过环境变量随时切换为任意 S3 兼容云存储或 `local` 本地存储 |
| `postgres` | 业务数据、精简系统偏好、持久化 `analysis_jobs` 队列、`pg_trgm` 文本索引、`pgvector` 多模型部分表达式 HNSW 向量索引 |

## `backend/core` 模块边界

每个业务域按 `controller / service / repository / entity / dto` 自包含组织：

- `module.storage`：
  - `spi.ObjectStorage`：统一对象存储端口接口（`put / open / exists / delete`）；
  - `impl.S3ObjectStorage`：私有 S3 兼容适配器（MinIO / 阿里云 OSS / Cloudflare R2），将 S3 SDK 严格隔离在单类内部；
  - `impl.LocalObjectStorage`：本地分片目录适配器，支持零依赖本地运行与测试；
  - `service.MediaService` & `controller.MediaController`：按哈希前两位分片键存储原图与缩略图，提供带 `ETag` 与私有缓存头的 HMAC 签名流式分发。
- `module.auth`：BCrypt 密码哈希、持久化随机 JWT 密钥、媒体 URL 的 HMAC-SHA256 签名。
- `module.setting`：精简运行时偏好 + Caffeine 缓存（事务提交后失效）。
- `module.model`：以 `backend/inference` 为模型目录唯一事实来源，负责代理下载/热加载/停用/删缓存，并聚合已索引图片统计。
- `module.image`：图片与标签管理、上传同步 SHA-256 秒去重（无 staging 来回拷贝）、流式 ZIP 打包下载。
- `module.analysis`：单套 `analysis_jobs` 租约队列 + 有界线程池真并发 Worker + 失败退避重试 + 一键后台补全历史向量索引。
- `module.search`：HNSW 部分表达式索引向量召回 + `pg_trgm` 标题/文件名/标签召回 + RRF 融合排序 + Caffeine 查询向量缓存 + 推理不可用自动降级 + 站内找相似图。
