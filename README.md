# blog — 动态博客后端

[![CI](https://github.com/Zer0Drv/blog/actions/workflows/ci.yml/badge.svg)](https://github.com/Zer0Drv/blog/actions/workflows/ci.yml)
[![CD](https://github.com/Zer0Drv/blog/actions/workflows/cd.yml/badge.svg)](https://github.com/Zer0Drv/blog/actions/workflows/cd.yml)
[![SonarQube Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=Zer0Drv_blog&metric=alert_status)](https://sonarcloud.io/dashboard?id=Zer0Drv_blog&branch=main)

[后端 Wiki](https://github.com/Zer0Drv/blog/wiki)

基于 Spring Boot 4 + MyBatis-Plus 的个人博客后端：内容管理、评论互动、关注/私信/通知社交体系、SEO 三件套与管理后台，单体应用、按业务模块分包（Spring Modulith 边界），模块间只经 `*/api/` 契约包通信、边界由 ArchUnit 红线测试固化（见「项目结构」）。前端仓库：[Zer0Drv/blog-ui](https://github.com/Zer0Drv/blog-ui)。需求基线见 [`docs/requirements-v1.md`](docs/requirements-v1.md)。

## 功能特性

本轮权限、会话迁移、通知隐私及本机重启的部署/恢复步骤见 [所有者与本机运维](docs/owner-and-local-operations.md)。

### 内容
- **自定义页面**：独立 `custom_page` 表（V13），ADMIN 管理草稿/发布/下架/逻辑删除；支持 Markdown/富文本编辑与清洗，公开 `/pages/{slug}` 只读取已发布页面；站点设置 `site.page_navigation` 按 slug 数组控制导航顺序，未发布/删除页面自动隐藏，sitemap 仅收录已发布页面。页面不进入文章列表、搜索、RSS 或互动流程；删除后 slug 保留占位
- 文章 CRUD：Markdown / 富文本双编辑器模式，草稿 / 发布 / 下架状态流转，置顶与推荐位
- **版本历史**：生效内容变更前自动快照；已发布文章恢复历史内容先生成修改草稿，明确更新发布后才影响读者
- **修改草稿与自动保存**：已发布文章独立保存工作稿，自动保存持久化到数据库；修订号防止并发覆盖，支持预览、放弃与冲突对比。旧 Redis 草稿仅显式恢复，见 [编辑契约与升级说明](docs/article-working-drafts.md)
- **定时发布**：`publishTime` 可选，公众可见性谓词单一出处在 `article/domain/ArticleVisibility`——内存判定 / MyBatis-Plus Wrapper 拼接 / 原生 SQL 常量三种消费形态同源，`Clock` 注入支持固定时钟单测
- **密码保护 / 私密文章**：独立 `visibility` 字段（PUBLIC / PASSWORD / PRIVATE，V12），与 status 生命周期正交；公众可见性 = `status=PUBLISHED AND publish_time<=now AND visibility=PUBLIC`（同一谓词收口列表/Feed/归档/搜索/RSS/sitemap，口令与私密文章标题零泄露）；PASSWORD 文章详情先出「需口令」极简视图，口令 BCrypt 哈希落库，校验端点 `POST /articles/{id}/password` 限流防爆破（CaptchaGuard 登录同款 IP + 文章双维度），通过签发 2h 访问令牌（Redis，详情经 `X-Article-Access-Token` 头放行）；PRIVATE 对公众与「不存在」同语义
- **回收站**：文章/评论删除仅逻辑删，可恢复（回草稿）或物理删除（级联）
- **全文搜索**：`content_text` 纯文本冗余 + ngram FULLTEXT；`blog.search.fulltext-enabled=false` 时降级三路 LIKE
- **归档**：按月分组的文章归档；标签 / 树形分类完整管理
- **存储型 XSS 防线**：富文本（RICHTEXT）内容入库前经 jsoup `Safelist.relaxed()` 白名单清洗；Markdown 源码不清洗（渲染侧由前端 DOMPurify 兜底），配合 CSP 响应头构成纵深防御
- **文章导入导出**：单篇导出 `.md` / `.html`（YAML front matter 含标题/发布时间/标签/分类等元数据）；批量勾选导出 zip 打包；从 `.md/.markdown/.txt/.html` 单文件或 `.zip` 批量导入为草稿，front matter 白名单自动填充元数据（见「文章导入导出」一节）

### 互动
- 评论两层楼中楼：时间正/倒序 + 热度排序、@ 提及、主评论内嵌前 3 条回复
- **审核队列**：站点开关 `comment.review_required` 开启后新评论先落 PENDING，管理端 approve / reject
- 文章点赞 / 收藏、评论点赞、浏览量统计、我的收藏列表
- 敏感词过滤：评论命中则折叠进审核（接口正常返回、message 覆盖提示），私信命中直接拒绝；命中判定接口 `common/sensitive/SensitiveWordChecker` 下沉公共包（词库管理面由 admin 模块实现并 extends 该接口），评论等下游模块不再依赖 admin

### 社交
- **新文章订阅**：登录用户可在个人设置订阅站内通知，邮箱确认后可同时收邮件；公开文章保存与推送队列同事务落库，定时文章到点推送，草稿/口令/私密内容不发送，正文修改或重新发布不重复推送。邮件有独立退订入口，数据库原子额度限制，每个 24h 额度窗口最多 10 次发送尝试；管理端 `/admin/subscriptions/stats` 展示投递统计（V14）
- 关注 / 取关、粉丝与关注列表、用户主页、关注作者的文章 Feed
- 一对一私信：会话列表、消息分页、已读回执
- 通知中心：评论回复 / @提及 / 文章点赞 / 评论点赞 / 关注 / 私信 / 违规强删告知七类触发（`NotificationType` 另预留 SYSTEM），未读数、单条与全部已读；投递以 `social/service/NotificationIntent` 不可变值对象收口（静态工厂内建去重策略），落库 / WebSocket / 邮件三通道各自独立 try/catch 互不连坐
- **WebSocket 实时推送**：`/ws` 推送私信与通知，握手从 Cookie 读 `AUTH_TOKEN` 鉴权（不再接受 query 参数 token）；已建立会话逐帧校验到期/黑名单，登出或用户级吊销同步关闭对应连接，空闲连接定期复检；前端断线自动回退轮询，详见 [会话有效性与多实例边界](docs/websocket-sessions.md)
- 评论邮件通知：异步发送，用户在通知偏好中可关闭；未配 SMTP 走 dev 日志兜底

### 站点与 SEO
- RSS / Atom 订阅（Rome，最近 20 篇可见文章）、sitemap.xml（≤1000 条）、robots.txt
- 站点设置中心：7 个内置配置键，公开接口只出白名单 5 键，管理端读写全量
- 附件库：上传即落库，支持分组、搜索、换组；删除先移出库，管理端扫描本地/MinIO 孤儿对象，完整引用保护、7 天观察期、恢复保留与物理清理/回收统计，见 [附件清理](docs/attachment-cleanup.md)（#22）
- 系统参数配置中心：独立 `sys_config`、强类型校验、分组管理、部署配置继承/重置、热生效与重启生效标记、变更审计；详见 [系统参数说明](docs/system-config.md)

### 基础设施
- 邮箱验证码注册 / 登录 / 找回密码，HS256 JWT 鉴权，登出黑名单
- **认证 Cookie 化**：登录 / 注册 / OAuth 换码成功统一 `Set-Cookie: AUTH_TOKEN=<jwt>; HttpOnly; Secure; Path=/; Max-Age=<token有效期秒>`（SameSite 默认 Strict）；资源服务器优先读 Cookie，兼容 `Authorization: Bearer`（过渡期）；mutating 请求强制 `X-Requested-With: XMLHttpRequest` 自定义头作 CSRF 纵深
- **token 吊销**：颁发时按 user→jti 集合（Redis Set）记录，封禁 / 解封 / 角色变更 / 改密 / 重置密码即整批拉黑，历史 token 立即 401
- **密钥零硬编码**：`jwt.secret`、数据库 / MinIO 口令全部环境变量注入；未配置或密钥强度不足（<32 字节）启动 fail-fast；初始管理员由启动引导重建/轮换（随机密码打印一次日志或 `ADMIN_INITIAL_PASSWORD` 注入）
- GitHub OAuth 登录（授权码流程由 Spring Security 托管，自动注册 `gh_` 账号；成功后回跳一次性换码 `?code=`，前端调 `/auth/oauth/exchange` 换 Cookie，token 不再经 URL 传递）
- 自适应图形验证码：按场景 + 来源频率计数，超阈值才要求验证码；登录按 IP + 用户名双维度计数（伪造 XFF 不可绕过，XFF 仅在显式开启 `blog.security.trust-proxy-headers` 时才被信任）；邮箱验证码连续失败 5 次作废。「校验 → 计数 / 清零」编排统一收口 `common/captcha/CaptchaGuard`（`verifyAndRecord` 简单场景 / `guarded` 登录双维度场景两方法），端点不再自行组合 CaptchaService
- MinIO 对象存储（默认）/ 本地磁盘上传（fallback），bucket 创建由后端启动自检保证
- Flyway 迁移、全局逻辑删除约定、统一响应体与分页结构

## 文章导入导出

实现收口在 article 模块 `transfer` 包（`FrontMatterParser` + `ArticleTransferService`），front matter 解析复用 spring-boot-starter 传递的 snakeyaml（SafeConstructor 只构造标准 YAML 类型），zip 用 JDK 自带 `java.util.zip`，未引入新依赖。

### 导出：`GET /articles/{id}/export?format=md|html`

- **导出权限**：已发布且到点的 PUBLIC 文章匿名可导出；PASSWORD / PRIVATE / 草稿 / 下架仅作者本人或 ADMIN，其余调用方与「文章不存在」同错误码（`40030`）。详情访问令牌只用于阅读，不授予导出权限
- `format` 省略时按文章 `editorType` 默认（MARKDOWN→`md`，RICHTEXT→`html`）；显式跨格式请求不渲染转换，直接给正文源文本
- 响应为文件下载：`Content-Type: text/markdown; charset=UTF-8` 或 `text/html; charset=UTF-8`，`Content-Disposition: attachment; filename*=UTF-8''<URL编码标题>.<ext>`（标题为空时用 `article-<id>`）
- 文件开头带 YAML front matter（空值字段不输出）：

  ```yaml
  ---
  title: 标题
  slug: my-post                    # 固定链接 slug（issue #14 协同）
  date: '2026-10-01T12:00:00'      # publishTime ?? createTime
  updated: '2026-10-02T09:00:00'   # updateTime
  status: PUBLISHED                # DRAFT / PUBLISHED / OFFLINE
  tags: [标签A, 标签B]              # 标签名列表
  category: 分类名
  summary: 摘要
  cover: https://example.com/cover.png
  ---
  ```

### 批量导出：`GET /articles/export?ids=1,2,3`

- **权限沿用文章操作鉴权**：须登录（该路径已在安全链单独要求认证，匿名 401）；AUTHOR 只能导自己的，ADMIN 全部；对 AUTHOR 而言他人文章与不存在同语义（`40030`）；普通 USER `40300`
- 单次最多 200 篇；条目为各文章默认格式文件（front matter + 正文原文），文件名非法字符替换为 `_`，同名冲突追加 `-<id>`；响应 `Content-Type: application/zip`，文件名 `articles-export.zip`

### 导入：`POST /articles/import`（`multipart/form-data`，字段名 `file`）

- **权限**：仅 ADMIN / AUTHOR（其余角色 `40300`，匿名 `401`）；作为 mutating 请求需携带 `X-Requested-With: XMLHttpRequest`
- **白名单**：`.md` / `.markdown` / `.txt` → 建 MARKDOWN 草稿；`.html` / `.htm` → 建 RICHTEXT 草稿（入库前走与正文保存相同的 jsoup `Safelist.relaxed()` 清洗）；`.zip` → 批量导入（见下）；其他扩展名 → `40023`「仅支持 .md/.markdown/.txt/.html 文件」
- **限制**：单文件非空、≤2MB（超过 → `40023`「文件过大，最大 2MB」），UTF-8 解码（自动剥离 BOM）
- **front matter 解析**：白名单字段自动填充——`title`（优先于首个 H1 / 文件名）、`slug`（固定链接，格式与全局唯一校验同编辑器保存，冲突或非法即该条失败）、`date`（回填 `publish_time`，发布时沿用原日期）、`tags`（按名匹配，缺失自动创建）、`category`（按名匹配，不存在则跳过并记警告，不自动创建）、`summary`、`cover`；`status` 明确忽略（**导入一律创建 DRAFT 草稿**）并记警告，其余未知字段忽略并汇总一条警告；分隔线完整但 YAML 非法 / 非键值对 → `40023`「front matter 解析失败」
- **标题**：front matter `title` > Markdown 首个一级标题（`# 标题`，该行从正文移除）> 文件名去扩展名；超长截断至 200 字符。front matter 已提供标题时正文 H1 保留，保证导出→导入 round-trip 保真
- **zip 批量导入**：zip ≤5MB（与 multipart 上限对齐）、文件数 ≤50、解压总量 ≤20MB（防 zip bomb）；条目路径穿越校验（Zip Slip，含 `..` 段或绝对路径整包拒绝）；逐条容错——单条失败进 `failed` 明细不影响其他条目
- **响应**：统一 `Result<ArticleImportResultVO>`——`imported: [{id, title, warnings[], externalImages[]}]` + `failed: [{name, message}]`；单文件硬性失败仍抛业务异常不进 `failed`
- **图片引用**：外链图片（Markdown `![](http…)` 与 HTML `<img src="http…">`）保留原样，URL 去重后随 `externalImages` 返回作「待转存附件库」清单；导入链路不做远程拉取转存
- 作者 = 当前用户；响应不含正文（可凭 id 进草稿编辑页查看）；属文章操作，**不计入附件上传日配额**

## 搜索接口（#95）

`GET /articles/search` 支持 `keyword`、`categoryId`、`tagId`、`publishedFrom`、`publishedTo`、
`sort`、`page`、`size` 的组合查询。分类为精确分类 ID（不自动包含子分类），标签为单个标签 ID；
空关键词用于筛选/浏览全部公开文章。日期格式 `YYYY-MM-DD`，按文章 `publish_time` 使用的应用/数据库
墙上时间解释，起止日均包含（SQL 为起日零点至结束日下一天零点的半开区间）；部署时应用与数据库须同一时区。
日期范围限 `1000-01-01` 至 `9999-12-30`，反向区间返回 `40023`。

- `sort=relevance`（默认）、`newest`、`oldest`。时间相同以 ID 同向排序；相关度相同再按发布时间、ID 倒序。
- 保留 MySQL ngram FULLTEXT（索引默认 `ngram_token_size=2`）。含标点/特殊字符、单字、含单字词的查询，
  空关键词或关闭 `blog.search.fulltext-enabled` 时使用 LIKE。LIKE 将 `%`、`_`、`!` 转义为字面量，
  反斜杠也按字面量处理；FULLTEXT 是数据库自然语言相关度，LIKE 是完整关键词子串匹配，两种模式的结果可能不同。
- FULLTEXT 匹配标题与正文文本，LIKE 兼容标题/摘要/正文三路；LIKE 不伪造相关度，
  请求 `relevance` 时实际按 `newest` 返回。响应 `data.searchMode` 为 `FULLTEXT`/`LIKE`，
  `data.effectiveSort` 告知实际排序，供页面说明。
- 保留 `records/total/page/size`。每条结果增加 `snippet`：正文命中附近最多 200 个 Unicode 码点，
  需要截断时附加省略号（总长最多 202）；正文为空或仅自定义摘要命中时取摘要。返回纯文本，不插入高亮 HTML，客户端必须按文本节点渲染，
  即使字符串含 `<script>` 等代码示例也不能使用 `v-html`/`innerHTML`。
- `records[].highlightTerms` 是实际出现在返回标题/片段中的字面匹配词数组（空数组表示无可高亮词）。
  FULLTEXT 自然语言查询可能只命中关键词的一部分：例如“搜索功能”仅命中正文深处的“搜索”，
  此时片段定位到该二字 ngram，并返回对应高亮词；优先定位完整关键词，其次空白分词，最后二码点 ngram。
  LIKE 不做 ngram 扩展。完整摘要命中优先于正文的部分命中；接口不插入高亮 HTML、不返回正文位置，词数组也必须按文本渲染。
- 关键词最多 200 个 UTF-16 码元；`page=1..100000`、`size=1..100`（默认 1/10），分类/标签 ID 必须为正数。
  无效参数返回 `40023`。所有过滤与计数均复用 `ArticleVisibility.SQL`，不返回草稿、未来发布、
  密码/私密、下架或删除文章，响应不包含原始正文或访问口令哈希。

示例：`/articles/search?keyword=搜索&categoryId=2&tagId=3&publishedFrom=2026-01-01&publishedTo=2026-10-28&sort=newest&page=1&size=10`。

## 技术栈

| 组件 | 版本 | 说明 |
|---|---|---|
| JDK | 25 | |
| Spring Boot | 4.1.1 | 需求文档写的 4.1.4 未发布，按当时最新可用 4.1.x 定型（见 `pom.xml` 注释） |
| Spring Security | 7.x（随 Boot） | STATELESS + `oauth2-resource-server`（JWT，Cookie/Bearer 双通道）+ `oauth2-client`（GitHub 登录） |
| MyBatis-Plus | 3.5.17 | `mybatis-plus-spring-boot4-starter` + `mybatis-plus-jsqlparser` |
| MySQL | 8.4 LTS | 主存储，ngram FULLTEXT 支撑全文搜索 |
| Flyway | 随 Boot | MySQL 支持模块为 `flyway-mysql`（`flyway-database-mysql` 不存在，双仓 404 实测） |
| Redis | 7 | 验证码、防刷限流、token 黑名单与用户活跃 jti 集合、OAuth 一次性换码、旧自动保存草稿兼容读取 |
| MinIO | 9.0.3（SDK） | 对象存储，镜像用 `alpine/minio`（官方镜像已 EOL 下架）；需显式搭配 `okhttp-jvm` 5.5.0（原因见实战笔记①） |
| 其他 | — | MapStruct-Plus 1.5.3、Hutool 5.8.48（含 captcha）、jsoup 1.23.2（富文本清洗）、Rome 2.1.0、Spring Modulith 2.1.1、ArchUnit 1.5.1（test，架构红线）、Lombok |

## 快速开始

前置：JDK 25、Maven、Docker。

```bash
cp .env.example .env       # 填写 DB_PASSWORD / MINIO_ACCESS_KEY / MINIO_SECRET_KEY / JWT_SECRET 等
# JWT_SECRET 生成：openssl rand -base64 48
docker compose up -d        # 起 MySQL 8.4（宿主 3307）+ Redis（6379）+ MinIO（9000/9001）
export $(grep -v '^#' .env | xargs)   # 或直接 export 各变量后启动应用
mvn spring-boot:run         # 或 java -jar target/blog-0.0.1-SNAPSHOT.jar
```

- 服务端口 **8082**；默认数据源 `localhost:3307/blog_dev`（账号口令由 `.env` 注入，**仓库不再内置任何默认口令/密钥**）
- **`JWT_SECRET` 必须注入**（≥32 字节强随机值），未配置或强度不足时应用启动直接失败（fail-fast）并打印明确提示
- **初始管理员**：启用启动引导时，若 V23 禁用了历史种子口令，则原地轮换；若无管理员，则创建初始账号：密码取 `ADMIN_INITIAL_PASSWORD`，未注入则随机生成并**仅打印一次到启动日志**，请首登后立即通过「修改密码」更换
- **邮件 fallback**：未配置 SMTP 时验证码与通知邮件不发送；验证码仅写入 Redis（日志不再打印明文），本地联调用 `redis-cli GET blog:email-code:<scene>:<email>` 读取；接真实邮件取消 `application-dev.yaml` 中 `spring.mail.*` 注释并配置 `MAIL_USERNAME` / `MAIL_PASSWORD` 即可
- **本地上传目录** `./uploads`（`BLOG_UPLOAD_DIR` 可覆盖，`MINIO_ENABLED=false` 时的磁盘 fallback）为运行时目录，已 gitignore 不入库
- **MinIO 首次起容器必做一步**：`alpine/minio` 以 `100:101` 运行，而 Docker 新建命名卷属主是 `root:root` → 容器反复重启并报 `unable to create (/data/.minio.sys/tmp) file access denied`。修法（一次性，2026-10-02 实测新卷同样复现）：
  ```bash
  docker run --rm -v blog_blog-minio-data:/data alpine:3.20 sh -c 'chown -R 100:101 /data'
  docker restart blog-minio
  ```

### GitHub OAuth 接入

1. GitHub → Settings → Developer settings → OAuth Apps → New OAuth App：
   - Homepage URL：`http://localhost:5173`
   - Authorization callback URL：`http://localhost:8082/login/oauth2/code/github`
2. 配置环境变量 `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET`（`application-dev.yaml` 默认占位值 `replace-me`，仅保证无凭据时可启动）
3. 回跳地址可用 `OAUTH_SUCCESS_REDIRECT` / `OAUTH_FAILURE_REDIRECT` 覆盖（默认 `http://localhost:5173/oauth/callback` 与 `/login?error=oauth_failed`）

登录流程：前端直连 `/oauth2/authorization/github` → GitHub 授权 → 回调 `/login/oauth2/code/github` → 按 `github_id` 查库（未绑定且邮箱没有被占用时自动注册，用户名 `gh_+login`，隐藏邮箱时用 `gh_{id}@oauth.local` 占位，密码留空仅能 OAuth 登录）→ 签发本站 JWT 并暂存一次性 code（Redis，TTL 60s）→ 302 回前端 `/oauth/callback?code=...` → 前端调 `POST /auth/oauth/exchange`（body `{"code":"..."}`）换取 HttpOnly Cookie（响应体仅含 `expiresIn`，不含 token）。

GitHub 登录遇到已被其他账号使用的邮箱时会回跳登录失败页。用户需沿用原登录方式，现有账号不会被自动合并。纯 GitHub 账号在 OAuth 换码成功后 5 分钟内，可用同一会话请求 `PUT /auth/password/initial`，按注册密码规则提交 `{"newPassword":"..."}`。此凭证仅可使用一次，刷新登录态不会延长窗口。已设置密码的账号须使用原改密流程。初设成功后所有设备均需重新登录，随后可用新密码配置 TOTP 或管理其他设备。当前前端暂无初设入口。

账号密码登录、邮箱注册、OAuth 换码及 TOTP 登录成功均通过 HttpOnly Cookie 下发访问和刷新凭证，响应体仅提供有效秒数 `data.expiresIn`。需要二次验证时仍返回 `mfa_required` 和 `challenge`，不建立已登录会话。修改密码会清除两种 Cookie。客户端若曾依赖响应体中的 JWT，升级前需改用 Cookie。

配置 SMTP 后，验证码和评论通知默认使用 `spring.mail.username` 作为发件地址。若 SMTP 用户名不是邮箱，请设置 `BLOG_MAIL_FROM` 为服务商允许的发件地址。找回密码按邮箱统一执行 60 秒冷却，冷却中仍返回同一提示。验证码邮件异步投递，未注册邮箱和 OAuth 占位地址不会收到重置邮件。图形验证码按来源 IP 跨场景合计每 60 秒最多生成 30 次。

## 配置

### 环境变量

| 分组 | 变量 | 默认值 | 说明 |
|---|---|---|---|
| 数据库 | `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `3307` / `blog_dev` | MySQL 连接 |
| | `DB_USERNAME` | `root` | |
| | `DB_PASSWORD` | **无默认（必填）** | compose 与应用共用；未设置时 compose 报错拒绝启动 |
| Redis | `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | |
| JWT | `JWT_SECRET` | **无默认（必填）** | ≥32 字节强随机值；未配置/强度不足启动 fail-fast |
| MinIO | `MINIO_ENABLED` | `true` | `false` 时上传回退本地磁盘（`/uploads/**`） |
| | `MINIO_ENDPOINT` / `MINIO_PUBLIC_URL` | `http://localhost:9000` | 后者为拼返回 URL 的浏览器可达地址，生产需指向对外地址 |
| | `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` | **无默认（必填）** | compose 与应用共用；未设置时 compose 报错拒绝启动 |
| | `MINIO_BUCKET` | `blog-images` | 创建与匿名下载策略由后端启动自检（幂等）保证 |
| 上传 | `BLOG_UPLOAD_DIR` | `./uploads` | 本地上传根目录（运行时目录，已 gitignore） |
| | `UPLOAD_DAILY_LIMIT` | `100` | 每用户每日上传次数上限（Redis 计数） |
| 初始管理员 | `ADMIN_USERNAME` / `ADMIN_INITIAL_PASSWORD` | `admin` / 空 | 后者留空时随机生成并仅打印一次到启动日志 |
| | `ADMIN_BOOTSTRAP_ENABLED` | `true` | 初始管理员引导总开关 |
| OAuth | `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET` | `replace-me` | GitHub OAuth App 凭据 |
| | `OAUTH_SUCCESS_REDIRECT` / `OAUTH_FAILURE_REDIRECT` | 见上文 | 登录回跳地址 |
| 刷新 Cookie 路径 | `AUTH_REFRESH_COOKIE_PATH` | `/api/auth/refresh` | 直连后端时设为 `/auth/refresh`，下发与清除使用同一路径 |
| 认证 Cookie | `AUTH_COOKIE_NAME` / `AUTH_COOKIE_SECURE` / `AUTH_COOKIE_SAME_SITE` | `AUTH_TOKEN` / `true` / `Strict` | 前后端跨站点部署时 SameSite 置 `None`（必须 HTTPS）；生产 `SECURE` 必须为 `true` |
| 安全开关 | `TRUST_PROXY_HEADERS` | `false` | 仅部署在可信反向代理后时置 `true`（见下） |
| | `CSRF_HEADER_CHECK_ENABLED` | `true` | mutating 请求强制 `X-Requested-With: XMLHttpRequest` |
| 邮件 | `MAIL_USERNAME` / `MAIL_PASSWORD` | — | 需同时取消 `application-dev.yaml` 中 `spring.mail.*` 注释 |

### 反向代理部署（获取真实客户端 IP）

默认配置下客户端 IP 一律取 `remoteAddr`，伪造 `X-Forwarded-For` **无法**绕过验证码与频率限制。应用部署在可信反向代理（Nginx 等）之后时才需要：

```yaml
server:
  forward-headers-strategy: framework   # 由 Spring 统一改写 remoteAddr/X-Forwarded-*
blog:
  security:
    trust-proxy-headers: true           # 或环境变量 TRUST_PROXY_HEADERS=true
```

同时确保反代覆写（而非透传）客户端发来的 `X-Forwarded-For`。即使不开该开关，登录也有按用户名维度的独立失败计数兜底。

### 业务开关（`application.yaml`）

| 配置 | 默认 | 说明 |
|---|---|---|
| `blog.captcha.code-ttl-seconds` | 300 | 图形验证码 Redis TTL，一次性，校验即删 |
| `blog.captcha.scenes.*` | login 5、register 3、email-code 5、password-reset 3、comment 10 次 / 600s | 各场景触发阈值与计数窗口（login 按 IP + 用户名双维度计数） |
| `blog.search.fulltext-enabled` | `true` | `false` 时全文搜索降级 title/summary/content_text 三路 LIKE（H2 测试走兜底） |
| `blog.upload-daily-limit` | `100` | 每用户每日上传次数上限 |
| `blog.security.trust-proxy-headers` | `false` | 是否信任 X-Forwarded-For（见上节） |
| `blog.security.csrf-header-check-enabled` | `true` | CSRF 头检查开关（测试环境关闭，由专门测试类开启验证） |
| `blog.auth.cookie.*` | 见环境变量表 | 认证 Cookie 名称 / Secure / SameSite |
| `blog.admin.bootstrap-enabled` 等 | 见环境变量表 | 初始管理员引导 |
| `jwt.secret` / `jwt.expiration-ms` | 无默认（必填）/ 3600000 | **必须经环境变量注入强随机值，仓库不落任何明文密钥** |

### 安全响应头

统一由 SecurityConfig 下发：CSP `default-src 'self'; img-src 'self' data: http: https:; style-src 'self' 'unsafe-inline'`（img-src 放行图床/MinIO 独立域名，可按部署收紧）、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: no-referrer`、HSTS（仅 HTTPS 请求生效）。

### 密码策略

注册 / 改密 / 重置统一：8~64 位且须同时包含字母和数字（`RegisterDTO.PASSWORD_PATTERN`）。历史弱口令账号不受影响（登录 DTO 不校验强度），建议改密后自然升级。

## 项目结构

按业务模块分包（15 个模块、22 个 Controller）：

```
src/main/java/com/zer0drv/blog/
├── BlogApplication.java
├── auth/          认证：注册/登录/登出/找回密码、邮箱验证码、Token 黑名单与用户 jti 集合、认证 Cookie、OAuth 换码
├── user/          用户领域：User 实体、SecurityUser、个人资料与通知偏好
├── article/       文章：CRUD、版本历史、自动保存、定时发布、回收站、搜索、归档、富文本 XSS 清洗
│   ├── api/       对外契约包：ArticleCatalog/ArticleCascade/ArticleNotificationPort/ArticleInteractionPort/
│   │              ArticleCommentStatsPort/ArticleTagMaintenance/ArticleStatsPort 端口
│   │              + ArticleRef 等 record 投影 + ArticleStatus 契约枚举（零 MyBatis-Plus 类型）
│   └── domain/    ArticleVisibility：可见性谓词单一出处（Clock 注入）
├── tag/           标签 CRUD
├── category/      树形分类 CRUD
├── comment/       评论：两层楼中楼、排序、审核联动
│   └── api/       对外契约包：CommentLikePort/CommentStatsPort + CommentRef/CommentStatsEntry record
├── interaction/   点赞/收藏（文章+评论）、我的收藏（评论数据只经 comment.api 访问）
├── social/        关注/Feed、私信、通知中心（NotificationIntent 三通道投递）、WebSocket 推送、邮件通知
├── admin/         管理后台：用户/文章/评论/敏感词/统计/站点配置/附件
├── site/          站点设置中心（site_config，内存缓存读）
├── seo/           RSS/Atom/sitemap/robots
├── attachment/    附件库：上传落库、分组管理
├── upload/        图片上传（MinIO / 本地磁盘，每用户日配额）
├── common/        Result/PageResult、全局异常、验证码编排 CaptchaGuard、敏感词判定 SensitiveWordChecker、JwtSubjects/IpUtils
└── config/        Security / Jwt / MybatisPlus / WebMvc / WebSocket / MinIO / Async / Cookie解析 / CSRF头检查 / 代理信任 / 管理员引导
```

**模块边界规则**：跨模块读写数据一律经由 `*/api/` 契约包（端口接口 + record 投影 + 契约枚举，零 MyBatis-Plus 类型），实现一律落在数据拥有方——如 `article.api` 的 `ArticleNotificationPort` 由 social 实现、`ArticleCascade` 由 comment 与 interaction 各实现、`ArticleInteractionPort` 由 interaction 实现、`ArticleCommentStatsPort` 由 comment 实现，`ArticleCatalog`/`ArticleStatsPort`/`ArticleTagMaintenance` 由 article 自实现；`comment.api` 两个端口由 comment 自实现、interaction 消费。域外直触 `mapper/domain/service.impl/enums` 内部包由 ArchUnit 红线测试（`src/test/.../arch/ArticleBoundaryArchTest`）拦截：新增违例直接测试失败；历史残留违例收在显式豁免清单（当前仅 2 项：`AdminArticleServiceImpl`、`CategoryServiceImpl`），清单只允许缩小、不允许扩大。

## API 概览

统一响应体 `Result<T>{code, data, message}`（`code == "200"` 成功）；分页统一 `PageResult<T>{records, total, page, size}`；认证成功后使用 HttpOnly Cookie，JSON 不回传 JWT。`/admin/**` 由 SecurityConfig 统一 `hasRole("ADMIN")` 保护。**依赖 Cookie 鉴权的 mutating 请求（POST/PUT/DELETE/PATCH）必须携带 `X-Requested-With: XMLHttpRequest` 头，缺失一律 403。**

### 认证与用户

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| POST | `/auth/email-code` | 发送注册邮箱验证码（同邮箱 60s 限一次） | 公开 |
| POST | `/auth/register` | 邮箱验证码注册（成功即登录，Set-Cookie） | 公开 |
| POST | `/auth/login` | 账号密码登录（Set-Cookie；IP+用户名双维度失败计数） | 公开 |
| POST | `/auth/logout` | 登出（token 加黑名单 + 清除 Cookie） | 登录 |
| GET | `/auth/me` | 当前登录用户信息（前端用它判断登录态） | 登录 |
| PUT | `/auth/password` | 修改密码（成功吊销全部历史 token） | 登录 |
| PUT | `/auth/password/initial` | 纯 GitHub 账号初设密码，成功后清除 Cookie 并吊销全部会话 | 近期 OAuth 登录 |
| POST | `/auth/password-reset-code` | 找回密码：发验证码（无论是否注册都返回「若该邮箱已注册，验证码已发送」） | 公开 |
| POST | `/auth/password-reset` | 找回密码：验证码 + 新密码重置（成功吊销全部历史 token） | 公开 |
| POST | `/auth/oauth/exchange` | OAuth 一次性换码：`{"code":"..."}` → Set-Cookie，body 仅 `expiresIn` | 公开 |
| GET | `/auth/captcha?scene=` | 获取图形验证码 | 公开 |
| GET | `/auth/captcha/required?scene=` | 预检当前来源是否需验证码 | 公开 |
| PUT | `/users/me` | 编辑个人资料（nickname/avatar/bio） | 登录 |
| GET/PUT | `/users/me/preferences` | 通知偏好（`emailNotifyEnabled`） | 登录 |
| GET | `/actuator/health` | 健康检查 | 公开 |

### 内容

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| GET | `/articles` | 已发布文章分页（置顶优先；keyword/tagId/categoryId 过滤） | 公开 |
| GET | `/articles/search` | 全文搜索（ngram FULLTEXT / LIKE 兜底） | 公开 |
| GET | `/articles/archives` | 按月归档 | 公开 |
| GET | `/articles/{id}` | 详情（匿名仅可见已发布的公开文章；PASSWORD 文章需口令令牌，见下行） | 公开 |
| POST | `/articles/{id}/password` | 口令保护文章的口令校验（通过签发 2h 访问令牌；IP + 文章双维度限流） | 公开 |
| GET | `/articles/mine` | 本人文章（支持伪状态 TRASH） | ADMIN/AUTHOR |
| POST | `/articles` | 新建（支持直接或定时发布；富文本入库前 XSS 清洗） | ADMIN/AUTHOR |
| GET/PUT | `/articles/{id}/editing` `/articles/{id}` | 私有编辑详情 / 完整保存（已有文章需 editRevision；已发布文章只写工作稿） | 本人/ADMIN |
| POST | `/articles/{id}/publish` | 携 editRevision 原子发布当前完整表单 | 本人/ADMIN |
| DELETE | `/articles/{id}/working-copy` | 携 editRevision 放弃工作稿 | 本人/ADMIN |
| DELETE | `/articles/{id}` | 删除（逻辑删，进回收站） | 本人/ADMIN |
| PUT | `/articles/{id}/status` | 上架 / 下架 / 回草稿 | ADMIN/AUTHOR |
| GET | `/articles/{id}/versions` `/versions/{version}` | 版本列表 / 版本详情 | 本人/ADMIN |
| POST | `/articles/{id}/restore/{version}` | 携 editRevision 恢复历史内容（已发布文章只生成工作稿） | 本人/ADMIN |
| PUT/GET | `/articles/{id}/autosave` | 持久自动保存 / 兼容读取旧 Redis 草稿；新编辑稿由 editing 获取 | 本人/ADMIN |
| POST | `/articles/{id}/restore` | 回收站恢复（回草稿） | 本人/ADMIN |
| DELETE | `/articles/{id}/force` | 物理删除（级联） | 本人/ADMIN |
| GET | `/articles/{id}/export?format=md\|html` | 导出为文件（front matter 元数据 + 正文原文；可见性同详情） | 同详情 |
| GET | `/articles/export?ids=` | 批量导出 zip（≤200 篇；AUTHOR 仅本人，ADMIN 全部） | ADMIN/AUTHOR |
| POST | `/articles/import` | 导入 .md/.markdown/.txt/.html 单文件或 .zip 批量为 DRAFT 草稿（front matter 白名单填充元数据，详见「文章导入导出」） | ADMIN/AUTHOR |
| GET/POST/PUT/DELETE | `/tags` `/tags/{id}` | 标签管理（name 唯一） | 读公开 / 写 ADMIN·AUTHOR |
| GET/POST/PUT/DELETE | `/categories` `/categories/{id}` | 分类树管理 | 读公开 / 写仅 ADMIN |
| POST | `/upload/image` | 上传图片（jpg/png/gif/webp ≤5MB，返回 `{url, id}` 并落附件库；每用户每日限 100 次） | 登录 |
| GET | `/uploads/**` | 本地存储文件的静态访问（MinIO 模式下不经过此路径） | 公开 |

文章完整保存接口 `PUT /articles/{id}` 中，`categoryId` 为 `null` 或省略均表示清空分类；
传入分类 ID 表示设置分类。版本恢复忠实恢复快照中的空分类，恢复前仍会生成当前文章快照；
局部状态更新不采用完整保存的分类替换语义。

### 互动

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| GET | `/comments?articleId=&sort=&page=&size=` | 主评论分页（sort：time_desc/time_asc/hot，内嵌前 3 条回复） | 公开 |
| GET | `/comments/{rootId}/replies` | 某主评论的全部回复（时间正序） | 公开 |
| POST | `/comments` | 发表评论（敏感词命中折叠 / 审核开关开启落 PENDING） | 登录 |
| DELETE | `/comments/{id}` | 删除评论（连带回复逻辑删） | 本人/ADMIN |
| POST/DELETE | `/articles/{id}/like` | 文章点赞 / 取消 | 登录 |
| POST/DELETE | `/articles/{id}/favorite` | 文章收藏 / 取消 | 登录 |
| POST/DELETE | `/comments/{id}/like` | 评论点赞 / 取消 | 登录 |
| GET | `/articles/mine/favorites` | 我的收藏分页 | 登录 |

### 社交

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| POST/DELETE | `/users/{id}/follow` | 关注（幂等）/ 取关 | 登录 |
| GET | `/users/{id}/followers` `/following` | 粉丝 / 关注分页 | 公开 |
| GET | `/users/{id}/profile` | 用户主页（含关注数、文章数、followed） | 公开 |
| GET | `/users/{id}/articles` | 该用户已发布文章分页 | 公开 |
| GET | `/feed` | 关注作者的文章 Feed | 登录 |
| GET | `/notifications` `/notifications/unread-count` | 通知分页 / 未读数 | 登录 |
| PUT | `/notifications/{id}/read` `/read-all` | 标记已读 / 全部已读 | 登录 |
| GET | `/messages/conversations` | 会话列表（含未读数） | 登录 |
| GET/POST | `/messages` | 与某人的消息分页 / 发送私信 | 登录 |
| PUT | `/messages/read?peerId=` | 会话消息全部置已读 | 登录 |
| GET | `/ws` | WebSocket 实时推送（私信 + 通知；握手从 Cookie 读 AUTH_TOKEN） | 登录 |

通知触发点：评论回复（`COMMENT_REPLY`）、@提及（`MENTION`）、文章点赞（`ARTICLE_LIKE`）、评论点赞（`COMMENT_LIKE`）、关注（`FOLLOW`）、私信（`PRIVATE_MESSAGE`）、管理员违规强删告知（`ARTICLE_FORCE_DELETED`，articleId 恒空不拼跳转）。调用方只构造 `NotificationIntent`（静态工厂内建 dedupe：点赞/关注取消再操作不重复打扰，回复/@/私信/强删每次必发）；落库（含查重）、WebSocket 推送、邮件三通道各自 try/catch，单通道失败仅记日志、不回滚主业务、不连坐其他通道；自己给自己不发。

### 站点与 SEO

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| GET | `/rss.xml` `/atom.xml` | 订阅输出（Rome，最近 20 篇可见文章） | 公开 |
| GET | `/sitemap.xml` | 站点地图（首页 + 可见文章，≤1000 条） | 公开 |
| GET | `/robots.txt` | 爬虫规则 | 公开 |
| GET | `/site/config` | 站点公开配置（白名单 5 键） | 公开 |
| GET/PUT | `/admin/site/config` | 站点配置全量读 / 写 | ADMIN |
| GET | `/attachments` `/attachments/groups` | 附件分页（分组/搜索）/ 分组列表 | 登录 |
| POST/PUT/DELETE | `/attachments/groups[/{id}]` | 分组 CRUD | 登录 |
| PUT/DELETE | `/attachments/{id}` | 换组 / 逻辑删除（不删存储对象） | 登录 |

### 管理后台（均仅 ADMIN）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/admin/users` | 用户分页（keyword/role/status 过滤） |
| PUT | `/admin/users/{id}/ban` `/unban` `/role` | 封禁 / 解封 / 改角色（不能操作 ADMIN 与自己；操作即吊销目标全部 token） |
| GET | `/admin/articles` | 全状态文章分页（支持伪状态 TRASH） |
| PUT | `/admin/articles/{id}/top` `/recommend` `/offline` | 置顶 / 推荐位 / 强制下架 |
| GET | `/admin/comments` | 评论分页（含 FOLDED/PENDING/TRASH） |
| PUT | `/admin/comments/{id}/approve` `/reject` | 审核通过（补发通知+邮件）/ 拒绝（折叠） |
| PUT | `/admin/comments/{id}/fold` `/unfold` | 折叠 / 恢复 |
| DELETE/POST | `/admin/comments/{id}` `/restore` `/force` | 逻辑删 / 恢复 / 物理删 |
| GET/POST/DELETE | `/admin/sensitive-words[/{id}]` | 敏感词库管理 |
| GET | `/admin/stats/overview` `/recent` | 数据总览 / 最新动态 |
| GET | `/admin/stats/content?from=YYYY-MM-DD&to=YYYY-MM-DD` | [内容效果统计的指标、保留与验证](docs/content-analytics.md) |
| GET/DELETE | `/admin/attachments[/{id}]` | 全量附件管理 |

## 数据库

Flyway 迁移位于 `src/main/resources/db/migration/`：

| 迁移 | 内容 |
|---|---|
| V1 `init_user` | `user` 表（逻辑删除 `deleted`、`uk_username`、`uk_email`、`idx_github_id`） |
| V2 `seed_admin` | 种子管理员（**历史公开口令已废弃**：已应用的迁移不改内容，V23 禁用仍在使用的历史种子口令并使对应会话失效） |
| V3 `content` | `category` / `tag`（`uk_name`）/ `article` / `article_tag`（`uk_article_tag`） |
| V4 `interaction` | `article` 加 `view_count`；`comment` / `article_like` / `article_favorite` / `comment_like` |
| V5 `social` | `follow`（`uk_follow`）/ `notification` / `private_message` |
| V6 `admin` | `article` 加 `is_top` / `is_recommended`；`sensitive_word`（`uk_word`） |
| V7 `p0_article` | `article_version` 版本快照表；`article` 加 `content_text` + ngram FULLTEXT 索引 |
| V8 `p0_comment` | `user` 加 `email_notify_enabled`（通知偏好，存量默认开） |
| V9 `p0_infra` | `site_config`（7 个内置键）+ `attachment` / `attachment_group` 附件库两表 |
| V10 `friend_link` | `friend_link` 友情链接表 |
| V11 `article_slug` | `article` 加 `slug`（唯一索引含回收站占位，存量回填 `post-{id}`） |
| V12 `article_visibility` | `article` 加 `visibility`（PUBLIC/PASSWORD/PRIVATE，默认 PUBLIC）+ `access_password_hash`（BCrypt 口令哈希） |
| V13 `custom_page` | 独立 `custom_page` 表与 `site.page_navigation` 导航配置 |
| V14 `subscription` | 文章订阅、邮箱确认、推送队列与投递记录 |
| V15 `sys_config` | 系统参数覆盖与变更审计 |
| V16 `attachment_cleanup` | 附件对象观察期、引用保护与清理记录 |
| V17 `totp` | TOTP 加密绑定、一次性恢复码与短期登录挑战 |
| V21 `article_series` | 作者文章系列、有序成员关系与 revision 并发保护 |
| V22 `article_working_copy` | 持久文章工作稿与 edit_revision 编辑冲突保护 |
| V23 `disable_legacy_admin_seed` | 禁用仍使用 V2 种子口令的账号凭据并提升会话版本，保留账号和文章归属。启用启动引导时原地设置新口令。 |

文章系列的 API、权限、实时可见性、附件引用与发布回滚边界见 [文章系列](docs/article-series.md)。

逻辑删除约定：全局字段 `deleted`（`0` 未删 / `1` 已删）；`Article`/`ArticleVersion`/`Comment`/`Attachment`/`SiteConfig` 使用实体级 `@TableLogic`（原因见实战笔记）。点赞/收藏类关联实体不映射 `deleted`，取消走物理删除。

## 测试与 CI/CD

- 快速测试：服务层单测 + MockMvc 接口级集成测试（H2 / Redis 桩）+ ArchUnit 架构红线；用例数量与结果以对应提交的 [CI 日志](https://github.com/Zer0Drv/blog/actions/workflows/ci.yml) 为准
- 本地执行：`mvn verify`
- 真实依赖回归：`mvn -B -Preal-it verify`，使用专用 MySQL / Redis / MinIO 和真实 HTTP / WebSocket；配置、覆盖与隔离规程见 [真实依赖测试](docs/real-dependency-tests.md)
- 隔离恢复演练：同一 profile 包含真实 SQL 导出/重载、本地/MinIO 附件恢复及恢复应用 HTTP 验收；[复现与现场策略待确认项](docs/backup-restore-drill.md)。合成测试耗时不代表业务 RPO/RTO
- CI（`.github/workflows/ci.yml`）四个独立 job：
  - `build`：JDK 25 下 `mvn -B verify`（编译 + 全部测试）
  - `flyway-migration`：真实 MySQL 8.4 service 容器，用 `flyway/flyway:10` 镜像跑全部迁移，校验 `db/migration` 的 SQL 可执行
  - `real-dependencies`：隔离服务下的业务回归与 V13/V15 带数据升级检查，保存精确 SHA 的诊断 artifact
  - `browser-e2e`：当前后端提交配套固定完整 SHA 的前端，真实 Chromium 运行隔离登录/编辑/自动保存/导入/附件/权限与断网保护；完整可复用 CI 包含该 job，独立后端发布也必须等待其成功，见 [夹具与范围](docs/browser-e2e-fixture.md)
- CD（`.github/workflows/cd.yml`）：main push（按后端产物路径过滤）或手动触发 → 复用同一 SHA 的完整 CI → 成功后构建镜像推 GHCR（tag 为 `sha-<8位>`，同时更新 `latest`）→ 自托管 runner 拉取并核对镜像提交标记后更新容器、等待 `/actuator/health` 健康检查；main push 的 commit message 含 `[skip cd]` 可跳过一次部署（CI 照跑）。发布专用 CI 会重复执行完整检查，证据与回滚边界见 [发布门禁](docs/release-gate.md)
  - **回滚**：Actions → CD → Run workflow 填 `rollback_tag`（如 `sha-1a2b3c4d`，见 GHCR 镜像列表），跳过构建直接部署指定镜像
  - deploy job 挂 GitHub `production` 环境：配置了 required reviewers 时合并后需在 Actions 页面批准才执行——**合并 ≠ 自动发布**（见实战笔记）
- 流程规范：一切变更走 Issue → 分支 → PR → 所有者审批合并，禁止直推 main，提交信息遵循 Conventional Commits + 中文摘要（完整约定见 [`CONTRIBUTING.md`](CONTRIBUTING.md)）；Dependabot 每周一滚动更新 maven 与 github-actions 依赖（`.github/dependabot.yml`）

## 实战笔记（踩过的坑）

- **JWT 的 `roles` 声明不能作为授权依据**：声明在登录签发时固化，此后角色变更（尤其库内直改提拔 ADMIN）不会反映到已签发 token，持旧 token 访问 `/admin/**` 曾一律 403（test1 事件，2026-10）。现改为 `DatabaseRoleJwtAuthenticationConverter` 按 token `sub` 实时读库装配权限，角色变更即时生效；`roles` 声明仍照常签发但仅作展示参考。服务内（文章/评论的 `isAdmin`）同样以安全上下文权限为准，不再解析声明。token 吊销（封禁/改密/登出/角色变更）仍由 `BlacklistJwtValidator` + `blog:user-tokens:{userId}` 活跃集合负责，与读库装配正交。
- **`/error` 必须放行**：错误转发（ERROR dispatch）同样经过安全链，不放行会把真实异常改写成 401。
- **CSRF 两层防线**：Cookie 认证后浏览器自动携带凭据，第一层是 SameSite=Strict Cookie（跨站不带），第二层是 `CsrfHeaderCheckFilter` 强制 mutating 请求携带 `X-Requested-With: XMLHttpRequest` 自定义头（跨站表单无法伪造自定义头）；项目无 Cookie 会话，故仍关闭 Spring Security 的会话型 CSRF。
- **`jwt.secret` 无默认值**：必须环境变量注入（≥32 字节），未配置/强度不足启动 fail-fast；compose 与 `.env.example` 同样不落任何默认口令。
- **X-Forwarded-For 默认不信任**：仅在 `blog.security.trust-proxy-headers=true`（可信反代后）才解析，伪造 XFF 无法绕过验证码/限流；登录另有按用户名维度的失败计数兜底。
- **MinIO 官方镜像已 EOL**：`minio/minio` 与 `minio/mc` 从 Docker Hub 整体下架，compose 改用 pin 版本的 `alpine/minio`（非 root 运行；从旧官方镜像迁移数据卷需先 `down -v` 重建）；bucket 创建与匿名下载策略改由后端启动自检（`MinioConfig#minioBucketCheck`，幂等）保证。
- **MP 全局 `logic-delete-field` 配置实测不生效**，上述五个实体改用实体级 `@TableLogic`。
- **`publish_time` 写入统一截断到秒**：DATETIME 秒精度会四舍五入，带纳秒的 `now()` 可能进位到未来，导致定时发布可见性谓词竞态。
- **Spring Boot 4.1.4 不存在**：需求文档指定 4.1.4，但 Maven Central / 阿里云 4.1.x 仅到 4.1.1；Flyway 的 MySQL 模块名是 `flyway-mysql`（`flyway-database-mysql` 双仓 404）。
- **`.env` 里 `GITHUB_CLIENT_ID=` 留空会炸启动**：空值会覆盖 `application-dev.yaml` 的 `replace-me` 占位，`clientRegistrationRepository` 装配时抛 `Client id of registration 'github' must not be empty`（2026-10-02 实测）。不接 OAuth 就保持注释，别留空赋值（`.env.example` 已改）。
- **MinIO 起不来先查卷属主**：见「快速开始」的 `chown -R 100:101` 一步；`file access denied` 不是镜像坏了。
- **`spring.docker.compose.enabled=false`**：Boot 不会隐式拉起容器，基础设施一律靠显式 `docker compose up -d`；
  容器名/端口与手工 `docker run` 起的旧容器冲突时，先 `docker rm -f blog-mysql` 再 compose（否则容器名占用报错）。
- **minio ≥8.6 的 okhttp 5 是 KMP 空壳 jar**：minio 8.6+ 依赖的 `com.squareup.okhttp3:okhttp` 5.x 是 Kotlin Multiplatform 根模块（jar 内无 class，JVM 字节码在 `okhttp-jvm`）；纯 Maven 不读 Gradle Module Metadata，传递依赖落不到 `okhttp-jvm`，`MinioClient.builder()` 编译期报 `class file for okhttp3.HttpUrl not found`。修法：显式声明 `okhttp-jvm`，版本须与 minio 传递的 okhttp 对齐（见 `pom.xml` 注释）；Dependabot 单侧升级 okhttp-jvm 时记得核对 minio 侧版本。
- **minio 9.x 的 `PutObjectArgs.stream` 签名变更**：`partSize` 参数由 long 改 `Long` 包装类型，8.x 写法 `.stream(in, size, -1)` 编译失败，需 `-1L`（适配提交见 `fix(deps): 适配 minio 9.0.3 API 变更`）。
- **GitHub production 环境会拦部署**：`cd.yml` deploy job 挂了 `environment: production`，若该环境配置了 required reviewers，main 合并后 CD 会停在审批等待——合并 ≠ 自动发布，要到 Actions 页面手动批准；回滚（workflow_dispatch）同样受拦。排查「镜像推了但容器没更新」先看这里。

## 路线图

已完成：用户体系与鉴权、内容模块、互动模块、社交模块（含 WebSocket 实时推送）、管理后台、自适应验证码，以及对标 WordPress/Halo 的 P0 补缺（版本历史、自动保存、定时发布、回收站、全文搜索、归档、评论审核 + 邮件通知、SEO 三件套、站点设置中心、附件库）。

已完成（架构深化与流程建设）：跨模块访问全部收口 `article/api` + `comment/api` 契约包（端口声明在 api 包、数据拥有方实现，外模块单测 mock 接口即可）；可见性谓词单一出处 `ArticleVisibility`；验证码编排 `CaptchaGuard` 与敏感词判定 `SensitiveWordChecker` 下沉 common；通知投递 `NotificationIntent` 值对象化 + 三通道隔离；ArchUnit 边界红线测试固化（豁免清单仅 2 项、只缩不扩）；Issue → PR → 审批合并全流程规范（CONTRIBUTING.md）、Dependabot 周更、CD 镜像 sha tag + `rollback_tag` 手动回滚。

v1.1.0 已交付：slug 固定链接、密码/私密文章、front matter 与批量 zip 导入导出、友情链接、自定义页面、订阅推送、系统参数和附件观察期清理；实现与跨仓记录见 [CHANGELOG](CHANGELOG.md)。普通附件删除仅移出库，孤儿对象扫描、引用复检和观察期后的物理清理是独立管理流程。

TOTP 两步验证实现、密钥部署和回滚限制见 [操作规程](docs/totp.md)，验收由 [#19](https://github.com/Zer0Drv/blog/issues/19) 跟踪。[AI 摘要/评论审核增强（#21）](https://github.com/Zer0Drv/blog/issues/21) 尚未实施；后续版本与日期尚未指定。首登强制改密仍为候选，需先确认前后端字段契约。

质量与运维由 [#58](https://github.com/Zer0Drv/blog/issues/58) 继续跟踪：真实 MySQL/Redis/MinIO 回归、V13/V15 带数据迁移、两仓同 SHA 发布门禁、浏览器 E2E 和当前 SHA/schema 记录已合并；隔离恢复演练见上文。其他跨仓组合、历史回滚认证、现场备份策略/真实数据恢复与性能基线仍待完成。前端发布后的网关冒烟见配套 [blog-ui#70](https://github.com/Zer0Drv/blog-ui/pull/70)，现场证据以对应 CD 为准。应用镜像/dist 回滚不恢复数据库或附件数据。

鉴权体系演进（方向已定，跟踪见 GitHub issue）：① 已完成——权限按 token `sub` 实时读库装配（`DatabaseRoleJwtAuthenticationConverter`），角色变更即时生效，提拔 ADMIN 已放开走 API（`PUT /admin/users/{id}/role`，变更即吊销目标全部 token）；② 双 token——短 TTL access token + HttpOnly refresh Cookie + rotation，缩小 token 泄露滥用窗口；③ 事件驱动失效——角色变更投递事件供多实例/网关消费；④ ②③ 落地后，鉴权可切回 claims 模式（`SecurityConfig` 一行），实时读库降级为刷新时的角色来源。
