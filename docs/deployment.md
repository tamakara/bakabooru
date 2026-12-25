# 部署与配置

## 环境要求

- Docker Engine 或 Docker Desktop（支持 Docker Compose v2）。
- 若使用 GPU 推理：宿主机需安装 NVIDIA Driver 与 NVIDIA Container Toolkit；若无 GPU，可移除 `docker-compose.yml` 中的 `gpus: all` 并设置 `INFERENCE_DEVICE=cpu`。

## 一键启动（零配置）

```bash
docker compose up -d --build
docker compose ps
```

访问 `http://localhost:8080`：
1. 首次进入在初始化引导页配置访问密码（可留空免密）和只读 Hugging Face Token（用于下载受限模型 **CL Tagger v2**）；
2. 提交后自动进入启动加载界面，系统会依次完成 **SigLIP 2 Base** 与 **CL Tagger v2** 的下载及显存加载，全部就绪后自动进入图库；
3. 后续容器重启时，启动加载界面会自动将本地缓存的模型重新载入显存，完成后直接进入图库。

## 对象存储切换（`STORAGE_TYPE`）

系统通过 `ObjectStorage` SPI 解耦底层存储，无需修改业务代码或推理服务：

- **默认（`STORAGE_TYPE=s3`）**：连接 Compose 内网私有 `minio:9000`（不暴露宿主机端口、不开公开桶）；如需接入云端阿里云 OSS / Cloudflare R2 / AWS S3，只需在 `.env` 修改 `S3_ENDPOINT`、`S3_ACCESS_KEY`、`S3_SECRET_KEY`、`S3_BUCKET`、`S3_REGION`。
- **纯本地磁盘（`STORAGE_TYPE=local`）**：直接写入 `./data/media` 分片目录，可停用 `minio` 容器进一步精简资源占用。

## 持久化数据目录

```text
data/
├── postgres/      # PostgreSQL 数据与 HNSW 向量索引
├── minio/         # 私有 S3 对象存储数据（STORAGE_TYPE=s3）
├── media/         # 本地对象存储数据（STORAGE_TYPE=local 时使用）
└── model_cache/   # 已下载的 ONNX 模型权重（可随时重新下载）
```

## 备份与恢复

只需在同一维护窗口备份对象存储目录（`data/minio` 或 `data/media`）与 PostgreSQL 逻辑转储：

```bash
docker compose exec -T postgres pg_dump -U bakabooru bakabooru > backup.sql
```
