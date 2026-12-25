# 项目结构

```text
.
├── Dockerfile                              # 多阶段构建：frontend + backend/core -> app 镜像
├── docker-compose.yml                      # 4 服务编排：postgres、minio（内网私有）、app、inference
├── frontend/                               # Web 前端（Vue 3 + TypeScript + Naive UI + Tailwind CSS）
│   └── src/
│       ├── api/                            # 统一 Axios 客户端与分模块接口
│       ├── stores/                         # 主题、站点配置、全局上传队列
│       ├── components/
│       │   ├── layout/                     # 极简顶栏（品牌 + 搜索槽 + 上传 + 设置）
│       │   ├── gallery/                    # 万能搜索栏、标签补全、全屏网格、详情弹窗
│       │   ├── upload/                     # 右下角上传与 AI 进度浮窗
│       │   └── settings/                   # 卡片化模型管理、基础偏好与密码设置
│       └── views/                          # GalleryView、SettingsView、LoginView
└── backend/
    ├── core/                               # Java 21 + Spring Boot 3.5 核心业务服务
    │   ├── pom.xml
    │   └── src/main/java/com/tamakara/bakabooru/
    │       ├── config/                     # 属性绑定、Caffeine 缓存、全局异常、JWT 拦截器、SPA 转发
    │       └── module/
    │           ├── storage/                # ObjectStorage SPI、S3/Local 实现、MediaService 与签名流
    │           ├── auth/                   # BCrypt、JWT 与媒体 HMAC 签名
    │           ├── setting/                # 精简运行时偏好 + Caffeine 缓存
    │           ├── model/                  # 无状态 InferenceClient 与模型管理编排
    │           ├── image/                  # 图片/标签 CRUD、同步去重上传与流式 ZIP 下载
    │           ├── analysis/               # 持久化租约队列与多线程并发 Worker
    │           └── search/                 # HNSW + pg_trgm + RRF 混合检索、缓存与降级
    └── inference/                          # Python 3.12 + FastAPI + ONNX Runtime 无状态推理引擎
        ├── Dockerfile
        ├── pyproject.toml
        ├── app/
        │   ├── core/                       # 配置、设备自动回退（CUDA->CPU）、并发信号量
        │   ├── adapters/                   # 通用双塔 ONNX Adapter（SigLIP 2 / CLIP）与 CamieTagger
        │   ├── registry/                   # 模型目录、带字节进度下载器、免重启热加载注册表
        │   ├── schemas/                    # Pydantic 请求/响应模型
        │   └── api/                        # 路由层（全部通过 multipart 接图 + asyncio.to_thread 推理）
        └── tests/
```

## 本地验证入口

```bash
# 前端类型检查与构建
cd frontend && pnpm install --frozen-lockfile && pnpm run build

# 后端核心服务测试（需 JDK 21+）
cd backend/core && mvn test

# 推理服务单元测试
cd backend/inference && uv run --with pytest --with httpx pytest
```
