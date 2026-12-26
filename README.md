# 智能数字资产管理系统（BaKaBooru v2）

一个结构对称、优雅解耦、支持中英文多模态混合检索的自托管数字资产管理系统。基于 **Nginx + Vue 3 + Spring Boot 3.5 + Python ONNX Runtime + PostgreSQL (pgvector) + MinIO (S3)** 构建，一条 `docker compose up -d --build` 即可开箱即用。

![Java](https://img.shields.io/badge/Java-21-b07219?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6db33f?style=flat-square&logo=springboot)
![Python](https://img.shields.io/badge/Python-3.12-3776ab?style=flat-square&logo=python)
![Vue.js](https://img.shields.io/badge/Vue.js-3.4-4FC08D?style=flat-square&logo=vuedotjs)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?style=flat-square&logo=postgresql)

## 核心架构特性

- **清晰对称的服务分层**：独立 `frontend/`（Nginx 静态网关与 `/api/` 反向代理）、`backend/core/`（Java 核心业务）与 `backend/inference/`（Python 无状态推理引擎），前端改动可独立秒级重建，不重启后端与显存模型。
- **统一 S3 `ObjectStorage` 存储抽象**：默认对接内网私有 MinIO（不暴露端口、不开公开桶），同时无缝兼容阿里云 OSS / Cloudflare R2 / AWS S3；浏览器通过后端带 HMAC 签名与 `ETag` 的流式接口安全读取原图与缩略图。
- **100% 无状态推理引擎**：`backend/inference` 不连业务库、不挂媒体卷、不持有对象存储密钥，纯通过内网 HTTP 接收图像字节并利用 `asyncio.to_thread` 并发推理，支持硬件显存与队列监控。
- **多模态混合检索与多维筛选**：内置多语言 **SigLIP 2 Base（768 维）** 与 **CL Tagger v2（10.6 万标签）**，默认采用关键词/标签 + 语义向量 **RRF 双路融合**、`pgvector` 部分表达式 **HNSW 索引**、Caffeine 查询向量缓存，支持以图搜图、找相似、文件大小/分辨率/横竖方图筛选与 Danbooru 风格标签筛选。
- **完整启动引导与大批量任务管理**：访问即见 `/boot` 全链路启动页（前端就绪 → 等待核心服务 → 模型下载与显存加载）；独立「上传」页支持大批量拖拽/文件夹导入与总进度追踪；「模型与计算」页按能力卡片下拉切换模型并实时展示图片计算队列。

## 快速启动

```bash
cp .env.example .env
docker compose up -d --build
```

访问 `http://localhost:8080`，首次进入在引导页填写访问密码（可留空免密）与只读 Hugging Face Token，系统将自动下载并加载 **SigLIP 2 Base** 与 **CL Tagger v2**，全部就绪后自动进入图库。

## 从旧版本 `_data` 迁移

完成 v2 首次初始化启动后，可运行零依赖迁移脚本将旧版 `_data` 中的图片文件与基础元数据迁移至新系统（旧向量与旧 AI 标签自动放弃）：

```bash
python scripts/migrate_from_v1.py --limit 100   # 先抽样试跑 100 张
python scripts/migrate_from_v1.py               # 执行全量迁移（支持断点续传）
```

迁移完成后在浏览器「模型与计算」页点击 **补全缺失** 即可后台重建全新向量与标签。

## 项目结构

```text
.
├── frontend/               # Vue 3 + TypeScript + Naive UI + Nginx 独立网关容器
├── backend/
│   ├── core/               # Spring Boot 3.5 核心业务服务（S3 存储、混合检索、调度、鉴权）
│   └── inference/          # FastAPI + ONNX Runtime 无状态推理与模型管理服务
├── scripts/                # 独立工具脚本（如 v1 _data -> v2 迁移脚本）
├── docs/                   # 架构、数据模型、API、目录结构与部署文档
├── docker-compose.yml      # 编排：frontend、app、inference、postgres、minio
└── data/                   # 运行时持久化目录（postgres / minio / model_cache）
```

## 文档

| 文档 | 内容 |
| --- | --- |
| [架构设计](docs/architecture.md) | 服务边界、ObjectStorage SPI、无状态推理与混合检索流程 |
| [数据模型](docs/data-model.md) | PostgreSQL 16 + pgvector + pg_trgm 表结构与部分表达式 HNSW 索引 |
| [功能与 API](docs/features-api.md) | Core REST API 与 Inference 内部 API |
| [项目结构](docs/project-structure.md) | 目录边界与本地验证命令 |
| [部署与配置](docs/deployment.md) | Docker Compose、环境变量、S3 对接、备份与 v1 迁移指南 |
