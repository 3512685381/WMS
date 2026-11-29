# WMS 开发文档

更新日期：2026-11-29。本文记录当前实现与验收入口；[原始设计参考](design-reference.md) 保留最初需求，其中部分路径和完成状态已经变化。

## 架构与环境

| 服务 | 当前配置 | 职责 |
| --- | --- | --- |
| Spring Boot | Java 21、Spring Boot 3.5.16、MyBatis-Plus；8080 | 登录权限、基础资料、单据审核、库存记账 |
| FastAPI | Python 3.15、FastAPI、SQLAlchemy、LangChain/LangGraph；8000 | 四位专家与主管、模型调用、会话、AI 草稿 |
| Vue | Vue 3.5、Vite 7、Element Plus；5173 | 管理后台、普通用户前台、AI 对话与草稿核验 |
| MySQL | MySQL 8、InnoDB、utf8mb4 | 共享业务库；独立测试库 `wms_test` |

工程目录为 `springboot/`、`fastapi/`、`vue/`。Java 包名为 `com.yinhui.springboot`。

`wms.sql` 默认初始化 `wms_db`。两端的 `WMS_DB_NAME` 必须指向同一个业务库；既有环境若使用其他库名，保留该环境配置。两个服务必须使用相同的 Base64URL 编码 `JWT_SECRET`，解码后至少 32 字节。

## 当前功能

| 模块 | 状态与范围 |
| --- | --- |
| 登录权限底座 | 登录、本人信息、退出黑名单、过期黑名单清理、本人动态菜单、接口按钮权限已实现 |
| 基础资料 | 仓库、库区、库位、商品分类、商品、供应商、客户的接口与页面已实现 |
| 六类作业单据 | 入库、出库、移库、冻结/解冻、盘点、调整的核心流程、页面与草稿动作已实现；调整分手工单和盘点差异单 |
| 库存记账 | 库存维度为仓库＋库位＋商品＋批次；审核事务内更新余额、版本与流水，失败整单回滚 |
| 实时库存 | 分页、批次/仓库/商品筛选、库存流水、全量统计栏和筛选结果 CSV 导出已实现 |
| 全量统计 | 全部商品数、有库存商品数、按计量单位汇总的在库/冻结/可用量；金额按商品参考价估算 |
| 单据商品展示 | 六类列表显示对应商品名称；界面将“明细”统一为“商品” |
| 预警和看板 | 低库存、超储、临期/已过期查询，7/30 天库存趋势、仓库价值占比和预警汇总已实现 |
| AI 对话 | 四位专家、SSE 执行时间线、持久化、多轮记忆、请求幂等、运行恢复已实现 |
| AI 草稿核验 | 根据当前账号菜单权限跳转到指定单据详情，刷新草稿审核状态；回放恢复已保存的步骤和回执 |
| 系统管理 | 用户、角色、菜单维护、角色分配、角色菜单授权、密码重置及配套页面已实现 |

## 实际接口约定

响应为 `{code, msg, data}`。分页查询使用 `page`、`size`，返回 `records`、`total`、`page`、`size`；列表直接对资源路径发起 GET，不带原始设计中的 `/page` 后缀。

| 模块 | 已实现的主要路径 |
| --- | --- |
| 登录与本人菜单 | `/api/auth/login`、`/api/auth/me`、`/api/auth/logout`、`/api/sys/menus/my` |
| 系统管理 | `/api/sys/users`、`/api/sys/roles`、`/api/sys/menus/tree`；支持用户角色、密码和角色菜单授权子路径 |
| 基础资料 | `/api/wms/warehouses`、`areas`、`locations`、`categories`、`products`、`suppliers`、`customers` |
| 作业单据 | `/api/wms/inbound-orders`、`outbound-orders`、`transfer-orders`、`freeze-orders`、`stocktake-orders`、`adjust-orders` |
| 库存 | `GET /api/wms/inventory`、`/inventory/{id}`、`/inventory/logs`、`/inventory/export`；导出为 UTF-8 BOM CSV，最多 50000 行 |
| 全量库存统计 | `GET /api/wms/inventory/summary`，使用 `wms:inventory:list` 权限 |
| 预警 | `/api/wms/alerts/low-stock`、`/overstock`、`/expiring` |
| 看板 | `GET /api/wms/dashboard/summary`、`GET /api/wms/dashboard/details`；详情包含 7/30 天趋势、仓库占比和预警汇总 |
| AI | `/ai/sessions`、`/ai/chat/models`、`/ai/chat/stream`、`/ai/runs/{id}`；完整契约见下方链接 |

入/出库和手工调整草稿支持修改、删除、提交、审核、驳回。移库和冻结单按提交、审核或驳回流程执行。盘点单创建库存快照、录入实盘数量，完结后自动生成差异调整单；盘点差异调整单保持只读，驳回后需重新盘点。普通审核单据状态为 `0 草稿 → 1 待审核 → 2 已生效 / 3 已驳回`。

看板趋势按库存流水重建日末库存，早于最早流水的日期不填充历史值；仓库占比按商品参考价估算，避免直接相加不同计量单位。旧库重新导入 `wms.sql` 会幂等补齐手工调整单的修改、删除、提交和驳回按钮权限。

AI 单据跳转使用对应菜单路径加 `?orderId=单据ID`，可直接加载不在当前列表页上的单据。页面和后端均校验权限。

## AI 写操作约束

完整事件、工具权限和接口说明见 [Agent 契约](../fastapi/docs/agent-contract.md)。

- 查询、分析、流程解释、假设、举例和演示只开放只读工具；“帮我演示”也不能授权建单。
- 参数不足进入 `collecting` 并追问；只有条件齐全时进入 `ready`。
- 工具执行前核对仓库、商品集合、完整批次集合及每个商品每个批次的数量。一个批次可以按库位拆分，但不得混入其他批次或交换批次数量。
- 多轮会话中的本轮明确数量、批次优先于历史值。多商品笼统改量、负数、零、缺少单位或单位不匹配时追问，不能用旧数量替代。
- 一次发送使用稳定 `client_request_id`；网络重试沿用会话、模型和请求 ID，回放已保存运行，避免重复建单。
- AI 仅写入入/出库草稿、来源 `AI_AGENT`。库存变动由 Java 审核事务完成。单号序列由人工与 AI 共用。
- 步骤、回复、调用统计、耗时和心跳定期落库，提交成功后才推进已写入状态；刷新失败可重试，进程崩溃后仍能恢复已有统计。

## 首次配置与启动

在项目根目录初始化业务库：

```sh
mysql --default-character-set=utf8mb4 -u root -p < wms.sql
cp springboot/.env.example springboot/.env
cp fastapi/.env.example fastapi/.env
```

填写数据库凭据；使用以下命令生成 JWT 密钥，将同一结果填入两端 `.env`：

```sh
python3 -c 'import secrets; print(secrets.token_urlsafe(32))'
```

FastAPI 另需填写模型网关地址、API Key 和模型标识；网关必须支持 Chat Completions 工具调用。工作台可从网关读取模型列表。真实 `.env` 文件不提交到 Git。

分别在三个终端启动：

```sh
cd springboot
mvn spring-boot:run
```

```sh
cd fastapi
python3.15 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
./start.sh --host 127.0.0.1 --port 8000
```

```sh
cd vue
npm ci
npm run dev
```

访问 `http://127.0.0.1:5173`。Vite 将 `/api` 代理到 8080，`/ai` 代理到 8000。前端端口和代理目标可通过 `vue/.env.local` 配置，参见该目录 `.env.example`。

后端新增接口后需要重启 Spring Boot；FastAPI 使用开发热重载。部署时使用生产启动方式，配置前端路由回退及 `/api`、`/ai` 的反向代理，SSE 需关闭代理响应缓冲。

## 自动化验证

先在独立环境初始化测试库；以下命令将脚本中的库名替换为 `wms_test`，原始 `wms.sql` 文件保持不变：

```sh
sed 's/wms_db/wms_test/g' wms.sql | mysql --default-character-set=utf8mb4 -u root -p
```

```sh
cd springboot
mvn test
```

```sh
cd fastapi
.venv/bin/python -m pip install -r requirements-dev.txt
.venv/bin/python -m pytest -q
```

```sh
cd vue
npm test
npm run build
```

Java 的 `test` profile 固定使用 `wms_test`；Python 默认同样使用 `wms_test`，可用 `WMS_TEST_DB_NAME` 指定其他以 `_test` 结尾的库，服务器与凭据沿用本地配置。工具测试在事务中回滚；接口测试清理临时会话。运行测试不需要真实模型网关。

2026-11-29 本轮验证：Java 48 个测试、Python 110 个测试、前端 8 个测试通过，前端生产构建通过。覆盖系统管理保护与授权、看板趋势/占比/预警、CSV 导出、手工调整单和盘点差异单边界、库存事务与权限、AI 建单约束、回放恢复、崩溃后的统计恢复、并发首轮消息与请求幂等及单据跳转规则。

## 真实模型跨服务验收

2026-11-29 已在独立数据库与端口的三服务环境完成以下验收和并发压力测试，使用真实模型 `codex/gpt-6.1-sol`。条件、SQL 核对、浏览器操作、压力数据和失败情况见 [P0 验收报告](acceptance/p0-2026-11-29.md)，复现入口为 `scripts/p0_acceptance.py`。本轮修复了崩溃后调用统计显示为零，以及并发新会话首轮写入的间隙锁死锁。FastAPI 数据库连接显式使用 `READ COMMITTED`，同会话串行化仍由会话行锁和请求唯一键保证；Java 库存事务保持原配置。

1. 使用 Java 签发的 Token 登录 AI 工作台，查询一个有可用量的商品与批次，核对数据库余额。
2. 明确要求创建数量小于可用量的出库草稿。核对 `source=AI_AGENT`、`status=0`、回执单号及库存未变。
3. 使用同一请求 ID 重试，确认没有第二个运行或单据。
4. 点击草稿卡片打开单据详情，由有权限的账号提交、审核；核对库存、冻结量和流水，重复审核不得重复记账。
5. 返回会话或刷新回执状态，确认卡片同步为已生效；普通用户不能打开未授权的审核页面。
6. 验证网络断开、停止生成、进程重启后的文本、步骤及草稿回执恢复。
7. 验证跨仓库、临期、补货建议和长会话摘要质量，并记录真实网关耗时与失败情况。

## 后续工作

| 优先级 | 事项 |
| --- | --- |
| P0（已完成） | 真实模型跨服务验收、故障恢复和压力测试；结果与复现步骤见 [验收报告](acceptance/p0-2026-11-29.md) |
| P1（已完成） | 用户/角色/菜单管理、角色菜单授权、密码重置及配套页面 |
| P1（已完成） | 看板 7/30 天趋势、各仓库存占比和预警汇总 |
| P1（已完成） | 库存导出接口与按钮；手工调整单录入页面 |
| P2 | 消息历史继续加载、扩大长会话摘要评估样本、模型与 Token/错误类型等运行指标、宽泛长任务的调度与耗时优化（本轮观测到 150 秒超时） |
| P2 | 持续集成、部署配置与运行监控 |
