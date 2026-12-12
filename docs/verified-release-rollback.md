# 发布兼容矩阵与历史产物回滚（#58）

两侧 CD 保留 `production` 审批，不绕过正常发布的同 SHA 完整 CI。历史回滚也必须认证；
缺失证据、日志/产物过期、未知组合或 schema 不匹配时，在更新服务/线上桶前停止。

## 已有可追溯组合

| 前端 SHA | 后端 SHA | schema | 证据 |
| --- | --- | --- | --- |
| `42185de65f161a484188818cca2e1079e0d72a73` | `edaac9bf49d547f8bd38e9b781df5ff2b81921f3` | V17，checksum 1723020122 | 前端 CD 39361834457 的浏览器 E2E，后端测试提交 `ba612d7` 与合并提交具有相同 tree `4fad13d43ef0d57e70e0c0741a824426c7c39e2a` |
| `0c7d424abcfb2c67ddcb9850fdad9d7046ff5e16` | 同上 | 同上 | 前端 CD 39386965775、当前实际网关身份验证 |
| `42185de65f161a484188818cca2e1079e0d72a73` | `028652b908c6dc29a9dc51b06759ff1905267c2a` | 同上 | [干净 checkout 的真实依赖 Chromium 6/6](compatibility-2026-10-20.md) |

第一行的**旧生产冒烟对应后端 f58cacd3/V16**，不能拿那份冒烟认证 V17。
其 V17 证据来自隔离浏览器 E2E 的 `versions.json`、17 次真实迁移日志和用例结果。
这覆盖性能优化发布前后、旧前端运行新后端的组合，不自动推广到任意历史版本。

后端当前已启用 TOTP。V16 和没有第二因子的后端不在允许回滚列表，避免认证能力退化。
回滚永不执行 Flyway 降级或覆盖数据库。增加新的 SHA 组合须先有对应测试/部署证据，
经 PR 审核更新两仓矩阵；未知 SHA 拒绝放行，不靠“版本看起来接近”推断兼容。

仓库内 JSON 是已审核基线。为避免“把当前发布 SHA 写回代码又产生新 SHA”的循环，
新的已验证组合可由所有者将同格式 JSON 写入前端仓库变量 `FRONTEND_ROLLBACK_COMPATIBILITY`
或后端仓库变量 `BACKEND_ROLLBACK_CERTIFICATES`。变量覆盖基线，变更前须保存完整 JSON 与
测试/发布链接到验收记录；它只是批准组合，不替代原始 CI、原始 artifact 或 digest 认证。
没有更新变量时未知新组合仍拒绝回滚，不自动扩大白名单。

## V20 精确组合认证

V20 认证时的前端为 `ab8714fed0a235843de1dedd68a889d7bc9ec157`。新增候选仅允许
V20、checksum `-1668881442`、零失败迁移；不扩大到旧 V17 组合或任意前端 SHA。

| 后端 SHA | 原始成功 CD | 不可变镜像摘要 |
| --- | --- | --- |
| `04c5b51323fcf63f75f0b9b4b6d9eaf27a960b90` | [39960310490](https://github.com/Zer0Drv/blog/actions/runs/39960310490) | `sha256:f187509e43c7db0ae7fa084a479c2197e3fc537137a053f8d9a10e4c5be506e1` |
| `c5bbc7302c858c5a903b557678c3358136b3823c` | [39962683845](https://github.com/Zer0Drv/blog/actions/runs/39962683845) | `sha256:0e65ee04028c43f8c0c9d9308d5674fa010e17a291e0cd1c3ba1e38cb040ca98` |

`Rollback compatibility` 工作流在迁移、证书、认证脚本或工作流变更的 PR 和手动运行时执行：
先查询原始 main CD、全部必需 CI/image job 及原始推送日志，复用认证器校验摘要；
再分别 checkout JSON 中完整前后端 SHA，构建生产前端与后端，使用隔离
MySQL/Redis/MinIO 运行完整 Chromium 业务流程。当前两组各覆盖登录、TOTP、
会话撤销、所有者冻结/解冻和普通管理员拒绝等 8 条用例。
最后校验 `versions.json` 的前后端 SHA、production-preview 模式及源码未修改状态。
报告、截图、版本身份保留 90 天；每次只验证仓库中最新 Flyway 版本的组合。历史记录保持原证据边界。

新增证书必须在对应精确组合回归成功且所有者审核后合并；生产回滚仍须通过既有
认证、production 审批、现场互斥锁和网关冒烟。当前仅准备认证与兼容证据，
**尚未执行生产历史版本回滚**，不能勾选 #58 的实际回滚验收。
定时备份沿用所有者暂缓决定，异地副本/告警及持续 RPO 目标也未因此完成。

## V25 精确组合认证

[原始发布 48723137833](https://github.com/Zer0Drv/blog/actions/runs/48723137833)
的后端 `6807acfc34e78d5cf6abebc34dbc0c3a680b26e1` 与前端
`03b812c5a123ec088b1d1d16743b5ed57d001f75` 已通过
[历史推送摘要、迁移和隔离 Chromium 验证](https://github.com/Zer0Drv/blog/actions/runs/48969808892)。
只适用于 V25、checksum `-749189250` 且零失败迁移。镜像摘要见
[后端证书](../deploy/certified-releases.json)。这是本轮修复之前的程序，不能替代
对回滚后行为和生产配置的复核。没有执行线上回滚。

## 最新迁移与候选组合

工作流按数字顺序读取最新 Flyway 迁移并按 UTF-8 逐行计算校验值。新增迁移但尚无对应
证书时，CI 给出警告。原有证书不会自动扩大适用范围。已有证书的校验值不符、历史
作业缺失或推送摘要不符时，验证失败。

在 `deploy/certified-releases.json` 的可选 `candidates` 数组中登记待验证组合，字段与
`releases` 一致，省略 `digest` 和 `evidence`。候选不参与部署。工作流从原始成功
CD 的 image 作业核验并报告唯一的标签推送摘要，再核对历史后端迁移和精确前后端的
浏览器测试。通过后把记录移入 `releases`，补上摘要和验证链接并再次运行工作流。
仅在所有者批准后合并。发布前核对仓库变量是否另有覆盖。

## 认证流程

- 前端先下载 MinIO 历史归档到独立 staging，再核对完整文件清单/摘要；
  查询原始成功 main CD，检查完整 build/browser E2E，并下载该 Actions run 的原始 dist。
  两份完整清单必须相等，不能通过修改归档后自行重算摘要绕过认证。
  之后确认当前后端/schema 在矩阵中，才从已认证的本地副本 mirror 到线上桶。
- 后端查询原始成功 main CD 的 build、迁移、真实依赖、浏览器和 image job；
  从原始推送日志验证 tag 与 digest 的绑定。部署使用 `tag@sha256:...`，
  拉取后再次核对镜像完整 revision，不以可变 tag 作为最终身份依据。
- 两侧发布与回滚均经过实际网关 smoke，记录前端 SHA、后端不可变镜像/revision、
  schema/checksum、文章/资源/公开接口；后端还断言实际运行 revision 等于认证目标。
- 两侧 CD 与本机备份共享 `E:\dev\zer0drv\.deployment.lock`，阻止快照期间部署或两仓并发发布。
- 后端 CD 获取锁时对正常占用最多等待 10 分钟（`DEPLOYMENT_LOCK_TIMEOUT_MS`，默认 600000；`DEPLOYMENT_LOCK_POLL_MS` 默认 2000）。仅重试 EEXIST；超时或其他文件错误会停止部署，保留原锁。只有匹配 owner 的操作能释放锁，禁止按锁年龄自动删除。
  锁被占用时失败而非抢占；失败步骤仍释放自己的锁。进程/机器崩溃留下锁时，先核对
  Actions 与 Docker 状态，确认无现场操作后人工清理，不能按时间盲目抢锁。

Actions artifact 保留 90 天；历史日志或原始产物消失后拒绝回滚该版本。
需要更长期回滚能力时，应先将认证证据与产物迁往受控长期存储，不能删除验证步骤。

## 本轮边界

原始成功 CD 的 `sha-edaac9bf` 推送日志明确记录镜像
`sha256:0bd1384db9ac0beddf1031f4f03b7945470d303727a8b9810968c794a9d088a9`。
本机只读认证检查已验证旧前端原始 CI 产物与当前 V17 组合；没有执行生产回滚。
新 metadata 版本需在合并、CI、部署身份确定后增补矩阵，不能将工作分支预先冒充已发布版本。
文章 HTML 的发布顺序和旧后端退化行为见 [article-sharing.md](article-sharing.md)。
