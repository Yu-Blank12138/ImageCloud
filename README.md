# ImageCloud

ImageCloud 是一个面向个人与团队的私有云图库。它把图片的存储、整理、检索与协作收拢在同一个工作台里：用户可以上传图片并生成展示图，按空间组织素材，和团队成员共享与管理图片；管理员可以审核公共图库、管理用户，并查看平台整体的运营数据。

后端为 Spring Boot 模块化单体，前端为 Vue 3 单页应用，图片文件存放在腾讯云 COS，并通过数据万象完成压缩与图片处理。

## 功能特性

- **账号与认证**：账号注册登录、JWT 访问令牌与刷新令牌、RSA 签名、Redis 会话白名单与令牌撤销、VIP 身份与额度。
- **图片管理**：上传原图与压缩展示图、编辑图片信息、收藏、下载授权、图片版本与编辑租约。
- **空间协作**：个人空间与团队空间、OWNER / EDITOR / VIEWER 成员角色、容量配额与用量对账。
- **公共图库**：图片审核流转，审核通过的图片进入公共图库，支持分类、标签筛选与搜索。
- **编辑协作**：同一张图片同一时刻只允许一个编辑会话保存，通过 WebSocket 实时展示当前编辑者。
- **图片检索**：Elasticsearch 多字段相关推荐，索引缺失时自动回落到 MySQL 标签查询。
- **AI 图片处理**：接入阿里云百炼，提供抠图、扩图和指令改图等能力，任务经 RabbitMQ 异步调度。
- **数据分析**：个人数据看板（规模、趋势、构成、审核）与管理端平台数据（概览、用户、公共图库、空间、上传行为）。
- **管理后台**：用户管理、图片审核、Unsplash 批量导入（Playwright 无头浏览器抓取，SSE 推送进度）。

## 技术栈

| 层次 | 技术选型 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Vite、Vue Router、ECharts（按需注册） |
| 后端 | Java 17、Spring Boot 3.5.16、Spring MVC、WebSocket、Maven Wrapper |
| 接口文档 | springdoc-openapi 3.0 规范、Knife4j UI |
| 业务数据 | MySQL 8.x、MyBatis-Plus 3.5.18 |
| 缓存与会话 | Redis、Spring Data Redis |
| 检索索引 | Elasticsearch 8.x、IK 分词 |
| 异步消息 | RabbitMQ、Spring AMQP |
| 图片存储 | 腾讯云 COS、数据万象（CI） |
| AI 能力 | 阿里云百炼图片编辑模型 |

各模块的职责边界、数据流与设计决策见 [design.md](design.md)。

## 项目结构

```text
ImageCloud
├── src/main/java/com/blank/imagecloud   # 后端代码
│   ├── controller                        # REST 控制器
│   ├── service / service.impl            # 业务接口与实现
│   ├── mapper                            # MyBatis 接口
│   ├── models                            # entity / dto / vo
│   ├── interceptor, utils, config        # 认证拦截、工具与配置
│   └── ...
├── src/main/resources
│   ├── application.yaml                  # 主配置，激活 dev profile
│   ├── application-dev.yaml              # 本地开发变量（已被 git 忽略）
│   ├── mapper                            # MyBatis XML
│   └── schema.sql                        # 数据表结构
├── frontend                              # Vue 3 前端
│   ├── src/views                         # 页面
│   ├── src/components                    # 通用组件
│   ├── src/analytics                     # 分析接口封装
│   └── vite.config.ts                    # /api 代理配置
├── design.md                             # 架构与模块设计
└── AGENTS.md                             # 仓库开发约定
```

## 快速开始

### 环境要求

- JDK 17
- Node.js `^22.18.0 || >=24.12.0`，npm
- MySQL 8.x（必需）
- Redis（必需）
- Elasticsearch 8.x（可选，缺失时相关推荐回落到 MySQL）
- RabbitMQ（可选，缺失时索引与 AI 任务同步能力受限）
- 腾讯云 COS 存储桶（图片上传必需）

### 1. 初始化数据库

在 MySQL 中创建 `imagecloud` 库和项目专用账号，然后执行仓库根目录的 [schema.sql](src/main/resources/schema.sql) 建表。

### 2. 配置开发环境变量

`application.yaml` 通过占位符读取 `imagecloud.*` 配置，开发值统一填写在 `src/main/resources/application-dev.yaml`（该文件已被 git 忽略，不会提交到仓库）。需要配置的条目包括：

```yaml
imagecloud:
  mysql:        # url、username、password
  redis:        # host、port、database、password
  elasticsearch: # uris、username、password
  rabbitmq:     # host、port、username、password、virtual-host
  cos:          # secret-id、secret-key、region、bucket
  ai:           # dashscope-api-key（可选）
  auth:
    jwt:
      issuer: "http://localhost:8080"
      private-key-location: "file:./dev-secrets/jwt-private.pem"
```

生产环境可以通过 `IMAGECLOUD_*` 环境变量覆盖默认值，例如 `IMAGECLOUD_JWT_PRIVATE_KEY_LOCATION`、`IMAGECLOUD_ELASTICSEARCH_URIS`、`IMAGECLOUD_RABBITMQ_HOST`。

### 3. 生成 JWT 签名私钥

开发环境使用本地 RSA 私钥签发登录令牌，在项目根目录生成一次 PKCS#8 PEM 私钥：

```sh
umask 077
mkdir -p dev-secrets
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out dev-secrets/jwt-private.pem
```

`dev-secrets` 已被 git 忽略。部署时将同一环境的私钥以文件形式挂载，并用 `IMAGECLOUD_JWT_PRIVATE_KEY_LOCATION` 指向该文件。

### 4. 启动后端

在项目根目录执行：

```sh
./mvnw spring-boot:run
```

服务默认监听 `http://localhost:8080`。使用 IntelliJ IDEA 时，将 Spring Boot 运行配置的 Working directory 设为项目根目录。

### 5. 启动前端

```sh
cd frontend
npm install
npm run dev
```

Vite 默认运行在 `http://localhost:5173`，并将 `/api` 代理到 `http://127.0.0.1:8080`。后端地址不同时，可通过环境变量指定：

```sh
IMAGECLOUD_API_TARGET=http://127.0.0.1:8081 npm run dev
```

前端校验与构建：

```sh
npm run type-check
npm run build
```

### 访问地址

| 用途 | 地址 |
| --- | --- |
| 前端页面 | `http://localhost:5173` |
| Knife4j 接口文档 | `http://localhost:8080/doc.html` |
| OpenAPI 描述 | `http://localhost:8080/v3/api-docs` |

### 可选组件

- 关闭图片检索与索引同步：设置 `IMAGECLOUD_SEARCH_ENABLED=false`，相关推荐直接查询 MySQL。
- Elasticsearch 需要安装与服务器版本一致的 IK 分词插件，否则索引创建失败并回落到 MySQL 标签查询。
- 管理员批量导入依赖 Playwright，首次运行需安装 Chromium，安装命令记录在 `pom.xml` 对应依赖的注释中。
- 浏览量增量刷库间隔由 `IMAGECLOUD_VIEW_COUNT_FLUSH_INTERVAL_MS` 控制，默认 60 秒。

## 相关文档

- [design.md](design.md)：技术栈、模块职责、数据流与数据库约定
- [AGENTS.md](AGENTS.md)：代码组织、接口文档与提交约定
