# 功能与 API

所有业务接口均挂载于 `/api` 前缀下，除 `/api/auth/status|login|setup` 及自带 HMAC 签名的 `/api/media/*` 外，均需携带 `Authorization: Bearer <token>`（若系统初始化时未设密码则放行）。

## Backend API

### 认证与媒体
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/api/auth/status` | 获取初始化状态、是否设密与当前站点名称 |
| `POST` | `/api/auth/setup` | 首次初始化密码（可留空）并返回 JWT |
| `POST` | `/api/auth/login` | 校验 BCrypt 密码并返回 JWT |
| `POST` | `/api/auth/password` | 修改或清空访问密码 |
| `GET` | `/api/media/thumbnail/{hash}` | HMAC 签名私有缩略图流（含 `ETag` 与私有缓存头） |
| `GET` | `/api/media/original/{hash}` | HMAC 签名私有原图流 |

### 图片与标签
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/api/images/upload` | 上传单张图片（SHA-256 同步秒去重、落盘缩略图并自动入队 AI 任务） |
| `GET` | `/api/images/{id}` | 获取图片详情并递增查看次数 |
| `PUT` | `/api/images/{id}` | 修改图片标题 |
| `DELETE` | `/api/images/{id}` | 删除图片记录及本地原图/缩略图文件 |
| `POST` / `DELETE` | `/api/images/{id}/tags` / `/{tagId}` | 添加（支持新建人工标签）或移除标签 |
| `POST` | `/api/images/batch/delete` | 批量删除图片与文件 |
| `POST` | `/api/images/batch/download` | 流式打包下载 ZIP |
| `GET` | `/api/tags?query=&limit=` | 标签前缀自动补全 |

### 检索
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/api/search` | 统一检索入口：支持 `HYBRID`（RRF 融合）、`SEMANTIC`、`KEYWORD` 及无查询词浏览模式；推理不可用自动降级 |
| `POST` | `/api/search/image` | multipart 以图搜图（支持阈值与分页） |
| `GET` | `/api/search/similar/{imageId}` | 站内相似图查找（直接复用库内已有向量走 HNSW） |

### 模型管理、分析队列与系统偏好
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/api/models` | 获取所有内置模型卡片信息（含实时下载进度与各模型已索引图片数） |
| `POST` | `/api/models/{id}/download` | 异步下载模型权重（使用当前配置的 HF 镜像源） |
| `POST` | `/api/models/{id}/enable` | 免重启热加载并启用模型（自动卸载同类型旧模型释放显存） |
| `POST` | `/api/models/{id}/disable` | 停用并卸载模型释放显存 |
| `PUT` | `/api/models/{id}/threshold` | 按标签模型单独调整置信度阈值（0~1） |
| `DELETE` | `/api/models/{id}` | 删除模型本地缓存文件 |
| `GET` | `/api/analysis/summary` | 获取后台分析队列统计及最近失败任务（供前端进度浮窗轮询） |
| `POST` | `/api/analysis/backfill-vectors` | 一键为所有缺少当前模型向量的历史图片入队 |
| `POST` | `/api/analysis/backfill-tags` | 一键为所有缺少自动标签的历史图片入队 |
| `POST` / `DELETE` | `/api/analysis/retry-failed` / `/failed` | 批量重试或清空失败任务 |
| `POST` | `/api/analysis/images/{id}/tags\|vectors` | 单张触发重算标签或向量 |
| `POST` | `/api/analysis/batch/tags\|vectors` | 批量触发重算标签或向量 |
| `GET` / `PUT` | `/api/settings` | 读取或更新基础偏好（`app.site-title`、`model.hf-endpoint`、`model.hf-token`） |

## Inference Engine 内部 API（`backend/inference`，仅内部网络访问，100% 无状态）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/health` | 运行设备（`cuda`/`cpu`）与已加载/已下载模型状态 |
| `GET` | `/v1/models` | 模型清单与实时下载字节进度 |
| `POST` | `/v1/models/{id}/download` | 后台下载并支持动态指定 `hfEndpoint`、`hfToken` 与 `autoLoad` |
| `POST` | `/v1/models/{id}/load\|unload` | 热加载或卸载模型 |
| `DELETE` | `/v1/models/{id}` | 删除模型目录 |
| `POST` | `/v1/images/tags` | 接收 multipart 图像字节并生成带分类的结构化标签（`model_id`、`threshold`） |
| `POST` | `/v1/images/vectors` | 接收 multipart 图像字节并提取归一化图像向量（`model_id`） |
| `POST` | `/v1/embeddings/text` | 生成归一化文本查询向量 |
| `POST` | `/v1/embeddings/image-file` | 从上传图片字节生成归一化图像向量 |
