# 项目结构

```text
.
├── docker-compose.yml                      # 5 服务编排：frontend、app、inference、postgres、minio
├── .env.example                            # 统一环境变量模板
├── scripts/
│   └── migrate_from_v1.py                  # 旧版 _data -> v2 零依赖独立迁移脚本
├── frontend/                               # Web 前端 + Nginx 独立网关容器
│   ├── Dockerfile
│   ├── nginx.conf                          # 静态缓存 + SPA 路由 + /api/ 动态反代
│   └── src/
│       ├── api/                            # 统一 Axios 客户端与分模块接口
│       ├── stores/                         # 主题、站点配置、持久检索状态、全局上传队列
│       ├── components/
│       │   ├── layout/                     # 顶部导航（图库 / 上传 / 模型 / 设置）
│       │   ├── gallery/                    # 可折叠自动检索侧栏、标签芯片输入、详情与缩放预览
│       │   ├── models/                     # 按能力卡片（下拉选模型 + 运行指标 + 任务队列）
│       │   └── settings/                   # 极简站点、Token 与密码安全设置
│       └── views/                          # GalleryView、UploadView、ModelsView、SettingsView、BootView、LoginView
└── backend/
    ├── core/                               # Java 21 + Spring Boot 3.5 核心业务服务
    │   ├── Dockerfile
    │   ├── pom.xml
    │   └── src/main/
    │       ├── resources/
    │       │   ├── application.yml
    │       │   └── db/migration/V1__init.sql
    │       └── java/com/tamakara/bakabooru/
    │           ├── config/                 # 属性绑定、Caffeine 缓存、全局异常、JWT 拦截器
    │           └── module/
    │               ├── storage/            # ObjectStorage SPI、S3 实现、MediaService 与签名流
    │               ├── auth/               # BCrypt、JWT 与媒体 HMAC 签名
    │               ├── setting/            # 运行时偏好 + Caffeine 缓存
    │               ├── model/              # Java 21 HttpClient InferenceClient 与启动编排
    │               ├── image/              # 图片/标签 CRUD、同步去重上传与流式 ZIP 下载
    │               ├── analysis/           # 持久化租约队列、多线程 Worker 与按模型任务查询
    │               └── search/             # HNSW + pg_trgm + RRF 混合检索、多维属性筛选与降级
    └── inference/                          # Python 3.12 + FastAPI + ONNX Runtime 无状态推理引擎
        ├── Dockerfile
        ├── pyproject.toml
        ├── app/
        │   ├── core/                       # 配置、设备自动回退（CUDA->CPU）、并发与显存采集
        │   ├── adapters/                   # DualEncoderOnnxAdapter（SigLIP 2）与 ClTaggerV2Adapter
        │   ├── registry/                   # 模型目录、带字节进度下载器、原子热加载注册表
        │   ├── schemas/                    # Pydantic 请求/响应模型
        │   └── api/                        # 路由层（multipart 接图 + asyncio.to_thread 并发推理）
        └── tests/
```

## 本地验证入口

```bash
# 前端类型检查与构建
cd frontend && pnpm install --frozen-lockfile && pnpm run build

# 后端核心服务测试（需 JDK 21+）
cd backend/core && mvn test

# 推理服务单元测试
cd backend/inference && uv run --no-project --with pytest --with httpx --with fastapi --with pydantic --with pydantic-settings --with pillow --with numpy pytest
```
