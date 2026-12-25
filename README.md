# 智能数字资产管理系统（BaKaBooru v2）

一个结构对称、优雅解耦、支持中英文多模态混合检索的自托管数字资产管理系统。只需一条 `docker compose up -d --build`，无需手工配置 `.env`，开箱即用。

![Java](https://img.shields.io/badge/Java-21-b07219?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6db33f?style=flat-square&logo=springboot)
![Python](https://img.shields.io/badge/Python-3.12-3776ab?style=flat-square&logo=python)
![Vue.js](https://img.shields.io/badge/Vue.js-3.4-4FC08D?style=flat-square&logo=vuedotjs)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?style=flat-square&logo=postgresql)

## 核心架构特性

- **清晰对称的分层结构**：顶层分为 `frontend/` 与 `backend/`，`backend/` 下解耦为 `core/`（Java 核心业务）与 `inference/`（Python 无状态推理引擎）。
- **可插拔 `ObjectStorage` 存储抽象**：业务层与底层存储完全解耦，支持 `s3`（默认内网私有 MinIO，也可直连阿里云 OSS / Cloudflare R2，不暴露端口、不开公开桶、不经 staging 拷贝）与 `local`（本地分片目录）一键切换；浏览器统一通过后端带 HMAC 签名与 `ETag` 的私有流读取图片。
- **100% 无状态推理引擎**：`backend/inference` 不连业务库、不挂媒体卷、不持有任何 OSS 密钥，纯通过内网 HTTP 接收图像字节并利用 `asyncio.to_thread` 真并发推理，可独立部署到任意 GPU 节点。
- **混合检索与索引优化**：内置多语言 **SigLIP 2 Base（768 维）** 与 **CL Tagger v2（10.6 万标签）** 自动标签模型，支持关键词/标签 + 语义向量 **RRF 双路融合**、`pgvector` 部分表达式 **HNSW 索引**、Caffeine 查询向量缓存、推理离线自动降级、以图搜图与站内找相似。
- **人性化免重启模型管理**：卡片化展示下载字节进度、支持国内镜像源（`hf-mirror.com`）、免重启热加载并自动释放旧显存、一键后台补全历史图片向量索引。
- **极简全屏前端体验**：顶部万能搜索栏 + 筛选弹窗 + 全窗口拖拽/`Ctrl+V` 粘贴上传 + 右下角可折叠进度浮窗。

## 快速启动

```bash
docker compose up -d --build
```

访问 `http://localhost:8080`，首次进入按引导设置访问密码（可留空免密），随后在右上角「设置」中下载并启用 **SigLIP 2 Base (多语言)** 即可体验完整功能。

## 项目结构

```text
.
├── frontend/               # Vue 3 + TypeScript + Naive UI + Tailwind CSS
├── backend/
│   ├── core/               # Spring Boot 3.5 核心业务服务（存储抽象、检索、调度、鉴权）
│   └── inference/          # FastAPI + ONNX Runtime 无状态推理与模型管理服务
├── docs/                   # 架构、数据模型、API、目录结构与部署文档
├── Dockerfile              # 统一多阶段构建：frontend + backend/core -> app 镜像
├── docker-compose.yml      # 编排：postgres、minio（纯内网私有）、app、inference
└── data/                   # 运行时持久化目录（postgres / minio / model_cache）
```

## 文档

| 文档 | 内容 |
| --- | --- |
| [架构设计](docs/architecture.md) | 服务边界、ObjectStorage SPI、无状态推理与混合检索流程 |
| [数据模型](docs/data-model.md) | PostgreSQL 16 + pgvector + pg_trgm 表结构与部分表达式 HNSW 索引 |
| [功能与 API](docs/features-api.md) | Core REST API 与 Inference 内部 API |
| [项目结构](docs/project-structure.md) | 目录边界与本地验证命令 |
| [部署与配置](docs/deployment.md) | Docker Compose、S3/Local 存储切换与备份 |
