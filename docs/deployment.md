# 部署与配置

## 环境要求

- Docker Engine 或 Docker Desktop（支持 Docker Compose v2）。
- 若使用 GPU 推理：宿主机需安装 NVIDIA Driver 与 NVIDIA Container Toolkit；若无 GPU，可移除 `docker-compose.yml` 中的 `gpus: all` 并设置 `INFERENCE_DEVICE=cpu`。

## 一键启动

```bash
cp .env.example .env
docker compose up -d --build
docker compose ps
```

访问 `http://localhost:8080`：
1. Nginx 网关秒级响应并展示 `/boot` 启动页，实时显示核心服务启动状态；
2. 首次进入跳转初始化引导页，配置访问密码（可留空免密）和只读 Hugging Face Token（用于下载受限模型 **CL Tagger v2**）；
3. 提交后自动回到 `/boot`，并行完成 **SigLIP 2 Base** 与 **CL Tagger v2** 的下载及显存加载，全部就绪后自动进入图库；
4. 后续改前端只需 `docker compose up -d --build frontend`，无需重启后端和已加载模型。

## 环境变量说明

所有环境变量在 `.env.example` 与 `docker-compose.yml` 中保持统一命名与一致默认值：

| 分组 | 变量名 | 默认值 | 说明 |
| --- | --- | --- | --- |
| 基础 | `APP_PORT` | `8080` | 前端 Nginx 对外暴露端口 |
| 基础 | `DATA_DIR` | `./data` | 持久化数据根目录 |
| 数据库 | `POSTGRES_USER` | `bakabooru` | PostgreSQL 用户名 |
| 数据库 | `POSTGRES_PASSWORD` | `bakabooru` | PostgreSQL 密码 |
| 数据库 | `POSTGRES_DB` | `bakabooru` | PostgreSQL 数据库名 |
| 对象存储 | `S3_ENDPOINT` | `http://minio:9000` | S3 兼容服务地址（默认内网私有 MinIO） |
| 对象存储 | `S3_ACCESS_KEY` | `bakabooru` | S3 Access Key（同步作为 MinIO Root User） |
| 对象存储 | `S3_SECRET_KEY` | `bakabooru_secret` | S3 Secret Key（同步作为 MinIO Root Password） |
| 对象存储 | `S3_BUCKET` | `assets` | 私有存储桶名称 |
| 对象存储 | `S3_REGION` | 空 | 区域（对接阿里云 OSS / AWS S3 / R2 时填写） |
| 推理 | `INFERENCE_DEVICE` | `auto` | `auto`（优先 CUDA）\| `cuda` \| `cpu` |
| 推理 | `INFERENCE_MAX_CONCURRENCY` | `0` | 推理并发上限（`0` 表示按设备自动决定） |
| 分析 | `ANALYSIS_WORKER_THREADS` | `2` | 后端异步分析工作线程数 |

## 持久化数据目录

```text
data/
├── postgres/      # PostgreSQL 数据与 HNSW 向量索引
├── minio/         # 私有 S3 对象存储数据（原图与缩略图）
└── model_cache/   # 已下载的 ONNX 模型权重（可随时重新下载）
```

## 从旧版本 `_data` 迁移

确保 v2 已全新初始化启动（`docker compose ps` 中 `postgres`、`minio` 处于运行状态），运行：

```bash
# 1. 可先小批量试跑 100 张验证
python scripts/migrate_from_v1.py --limit 100

# 2. 全量迁移（幂等可断点续传，只迁原图/缩略图与图片元数据，放弃旧向量与旧 AI 标签）
python scripts/migrate_from_v1.py
```

迁移完成后打开浏览器进入 **「模型与计算」** 页面，分别点击语义检索模型和自动标签模型的 **「补全缺失」** 即可在后台重建全部向量与标签。

## 备份与恢复

只需在同一维护窗口备份 `data/minio` 与 PostgreSQL 逻辑转储：

```bash
docker compose exec -T postgres pg_dump -U bakabooru bakabooru > backup.sql
```
