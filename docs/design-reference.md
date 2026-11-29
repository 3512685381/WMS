> 原始设计参考：本文件保留最初需求，部分接口路径、测试数量与完成状态已经过期。当前实现与剩余工作以 [开发文档](development.md) 为准。

# 智能仓储 WMS + 多 AI Agent 系统开发文档

## 一、系统架构与工程目录

系统由三个独立服务组成，共享同一个 **MySQL 8** 数据库与同一套 **JWT 鉴权体系**（统一密钥 + Token 黑名单表）：Spring Boot 负责核心业务读写与事务一致性，FastAPI 负责多智能体编排与只读/草稿级 AI 交互，Vue 3 作为统一前端根据角色动态路由。

### 1. 技术栈与端口规划

| 模块 | 目录路径 | 核心技术栈 | 默认端口 | 职责边界 |
| --- | --- | --- | --- | --- |
| **WMS 业务后端** | `~/Dev/WMS/springboot` | Java 21、Spring Boot 3.5.9、MyBatis-Plus、MySQL 8、JWT | `8080` | 权限管理、基础资料、6 类作业单据、库存事务与看板 |
| **AI 多 Agent 后端** | `~/Dev/WMS/fastapi` | Python 3.15、FastAPI、SQLAlchemy 2.x、LangChain 1.x、LangGraph、DeepSeek | `8000` | 多智能体调度、实时步骤时间线 SSE、会话记忆持久化、草稿单安全代建 |
| **统一前端** | `~/Dev/WMS/vue` | Vue 3.5、Vite 7、Element Plus、Tailwind CSS 4、Pinia、Axios、markdown-it | `90` | 动态路由管理台、普通用户前台、AI 对话与执行时间线 |

> **环境说明**
>
> - 工程目录建议统一命名为 `fastapi`（与参考工程根目录结构保持一致），避免后续脚本路径拼写偏差。
> - **Python 3.15 依赖提示**：创建独立虚拟环境后，若 `pydantic-core`、`cryptography` 或部分 LangChain 底层 C 扩展包尚未发布 Python 3.15 预编译 wheel，建议先升级 `pip/setuptools/wheel` 或安装本地编译链；如遇强阻断，可临时保留 Python 3.13 虚拟环境过渡。
> - **90 端口提示**：在 Unix/macOS 环境下绑定 `1024` 以下端口（如 `90`）默认需要管理员权限；开发期可直接使用 `sudo npm run dev`，或改为 `5173`/`9090` 端口。

### 2. 工作区目录结构

```text
~/Dev/WMS/
├── springboot/                 # Java 21 + Spring Boot 业务后端
├── fastapi/                    # Python 3.15 + FastAPI 多 Agent 服务
├── vue/                        # Vue 3 + Vite 统一前端
└── wms.sql                     # 完整建库与初始化脚本（可基于参考结构的 fast.sql 扩展整合）
```

（参考根目录包含 `fastapi`、`springboot`、`vue` 及初始建库文件 `fast.sql`。）

---

## 二、数据库设计（MySQL 8）

统一数据库名：`wms_db`（字符集 `utf8mb4`，排序规则 `utf8mb4_0900_ai_ci`）。所有业务表均包含 `created_at`、`updated_at`、`created_by`、`is_deleted`（逻辑删除）字段。

### 1. 系统权限域（`sys_*`）

| 表名 | 说明 | 核心字段 |
| --- | --- | --- |
| `sys_user` | 用户表 | `id`, `username`(唯一), `password`(BCrypt), `nickname`, `phone`, `status`(0禁用/1启用) |
| `sys_role` | 角色表 | `id`, `role_code`(`ADMIN`/`USER`/`OPERATOR`), `role_name`, `status` |
| `sys_menu` | 菜单/路由表 | `id`, `parent_id`, `menu_name`, `path`, `component`, `icon`, `menu_type`(M目录/C菜单/F按钮), `perms`, `sort_order` |
| `sys_user_role` | 用户角色关联 | `user_id`, `role_id` |
| `sys_role_menu` | 角色菜单关联 | `role_id`, `menu_id` |
| `sys_token_blacklist` | JWT 黑名单表 | `jti`(主键), `expire_at`, `created_at`（供 Spring Boot 与 FastAPI 共同校验登出态） |

### 2. WMS 业务域（`wms_*`）

**基础资料（主数据）**

- `wms_warehouse`（仓库）：`id`, `code`, `name`, `address`, `manager`, `status`
- `wms_area`（库区）：`id`, `warehouse_id`, `code`, `name`, `area_type`（收货区/存储区/拣货区/不良品区）
- `wms_location`（库位）：`id`, `warehouse_id`, `area_id`, `code`, `max_capacity`, `status`
- `wms_category`（商品分类）：`id`, `parent_id`, `name`, `sort_order`
- `wms_product`（商品档案）：`id`, `sku_code`(唯一), `name`, `category_id`, `spec`, `unit`, `min_stock`(安全下限), `max_stock`(安全上限), `shelf_life_days`(保质期天数), `default_supplier_id`, `reference_price`
- `wms_supplier`（供应商）：`id`, `code`, `name`, `contact`, `phone`, `address`
- `wms_customer`（客户）：`id`, `code`, `name`, `contact`, `phone`, `address`

**库存与流水（强一致核心）**

- `wms_inventory`（实时库存表）：
  - 唯一业务维度：`(warehouse_id, location_id, product_id, batch_no)`
  - 核心数量字段：`quantity`（在库量）、`frozen_quantity`（冻结量），**可用量 = `quantity - frozen_quantity`**
  - 批次效期：`production_date`、`expire_date`
  - 并发控制：`version`（乐观锁版本号）
- `wms_inventory_log`（库存流水表）：
  - `id`, `inventory_id`, `product_id`, `warehouse_id`, `location_id`, `batch_no`, `biz_type`（INBOUND/OUTBOUND/TRANSFER_IN/TRANSFER_OUT/ADJUST/FREEZE/UNFREEZE）, `order_no`, `before_qty`, `change_qty`, `after_qty`, `operator_id`, `created_at`

**六类作业单据（主从表结构）**

统一单据状态枚举：`0`-草稿、`1`-待审核、`2`-已生效（已入库/已出库/已完成）、`3`-已驳回。

| 业务单据 | 主表 / 明细表 | 单号前缀 | 核心明细字段 |
| --- | --- | --- | --- |
| **入库单** | `wms_inbound_order` / `wms_inbound_item` | `RK` + yyyyMMdd + 4位流水 | `product_id`, `location_id`, `batch_no`, `production_date`, `quantity`, `unit_price` |
| **出库单** | `wms_outbound_order` / `wms_outbound_item` | `CK` + yyyyMMdd + 4位流水 | `product_id`, `location_id`, `batch_no`, `quantity`, `unit_price` |
| **移库单** | `wms_transfer_order` / `wms_transfer_item` | `YK` + yyyyMMdd + 4位流水 | `product_id`, `from_location_id`, `to_location_id`, `batch_no`, `quantity` |
| **库存调整单** | `wms_adjust_order` / `wms_adjust_item` | `TZ` + yyyyMMdd + 4位流水 | `product_id`, `location_id`, `batch_no`, `adjust_type`(盘盈/盘亏), `adjust_qty`, `reason` |
| **库存盘点单** | `wms_stocktake_order` / `wms_stocktake_item` | `PD` + yyyyMMdd + 4位流水 | `product_id`, `location_id`, `batch_no`, `book_qty`(账面), `actual_qty`(实盘), `diff_qty` |
| **冻结/解冻单** | `wms_freeze_order` / `wms_freeze_item` | `DJ` + yyyyMMdd + 4位流水 | `op_type`(FREEZE/UNFREEZE), `product_id`, `location_id`, `batch_no`, `quantity`, `reason` |

> **AI 代建标识**：在 `wms_inbound_order` 与 `wms_outbound_order` 增加 `source` 字段（`MANUAL` 人工创建 / `AI_AGENT` AI代建），便于后台列表高亮标识待人工核验的 AI 草稿单。

### 3. AI 多 Agent 记忆域（`ai_*`）

| 表名 | 说明 | 核心字段 |
| --- | --- | --- |
| `ai_session` | 对话会话表 | `id`(UUID), `user_id`, `title`, `context_summary`(较早对话摘要), `context_summary_through_message_id`(摘要覆盖游标), `context_state`(JSON，已确认的仓库/商品/批次/草稿与待补充字段) |
| `ai_message` | 消息记录表 | `id`, `session_id`, `role`(`user`/`assistant`), `content`(LONGTEXT), `expert_count`, `tool_call_count`, `total_duration_ms`, `created_at` |
| `ai_run` | 单轮运行记录 | `id`, `session_id`, `user_message_id`, `assistant_message_id`, `client_request_id`(请求级幂等键), `operation_id`(稳定操作标识), `status`(`running`/`success`/`error`/`interrupted`), `started_at`, `heartbeat_at`(执行者租约), `finished_at`, `error_message` |
| `ai_execution_step` | 执行步骤时间线表 | `id`, `message_id`, `step_order`, `event_type`(`dispatch`/`agent_start`/`tool_start`/`tool_end`/`agent_end`/`summarize`), `agent_name`, `call_id`/`parent_call_id`(并发调用区分), `tool_name`, `tool_args`(JSON), `result_summary`(TEXT), `duration_ms`, `status`(`running`/`success`/`error`), `created_at` |
| `ai_draft_operation` | AI 草稿操作回执 | `id`, `operation_id`, `operation_key`(唯一，与单据 `request_key` 一致), `session_id`, `run_id`, `user_id`, `order_type`(`inbound`/`outbound`), `order_id`, `order_no`, `item_count`, `status` |

> 草稿单据表在 `wms_inbound_order` / `wms_outbound_order` 上使用 `source`（`MANUAL`/`AI_AGENT`）与 `request_key`（`ai:{operation_id}:{kind}:{参数摘要}`，`(created_by, request_key)` 唯一）；单号序列由 `wms_order_sequence` 按前缀和业务日期分配，人工与 AI 共用。已有数据库执行 `fastapi/migrations/m2026_11_27_ai_agent_contract.py` 补齐新增列与表，脚本可重复执行。

---

## 三、Java 后端设计（`~/Dev/WMS/springboot`）

### 1. 包结构设计

```text
springboot/src/main/java/com/wms/
├── WmsApplication.java
├── common/
│   ├── result/Result.java                  # 统一响应 { code, msg, data }
│   ├── exception/GlobalExceptionHandler.java
│   ├── security/JwtUtil.java               # 生成/解析 JWT（携带 jti, userId, roles）
│   ├── security/JwtAuthFilter.java         # 校验签名 + 查 sys_token_blacklist
│   └── config/MyBatisPlusConfig.java       # 分页插件 + 乐观锁插件
├── system/                                 # 系统权限模块 (4 个 Controller)
│   ├── controller/ (AuthController, SysUserController, SysRoleController, SysMenuController)
│   ├── entity/  service/  mapper/  dto/
└── wms/                                    # 仓储业务模块 (16 个业务 Controller)
    ├── controller/
    └── entity/  service/  mapper/  dto/  vo/
```

### 2. 鉴权与统一响应规范

- **响应格式**：`{ "code": 200, "msg": "success", "data": ... }`，业务异常返回 `400/403/500`。
- **JWT Payload**：`{ "sub": "userId", "username": "admin", "roleCode": "ADMIN", "jti": "uuid", "exp": 1795600000 }`。
- **退出登录**：调用 `/api/auth/logout` 将当前 Token 的 `jti` 与 `exp` 写入 `sys_token_blacklist`，并配置定时任务清理已过期记录。

### 3. 系统模块接口清单（4 个 Controller）

| Controller | 方法与路径 | 说明 |
| --- | --- | --- |
| **AuthController** | `POST /api/auth/login` | 登录，签发 JWT |
|  | `POST /api/auth/logout` | 退出登录，写入 Token 黑名单 |
|  | `GET /api/auth/me` | 获取当前用户信息、角色及按钮权限 |
| **SysUserController** | `GET/POST/PUT/DELETE /api/sys/users` | 用户分页查询、新增、修改、删除 |
|  | `PUT /api/sys/users/{id}/roles` | 分配用户角色 |
|  | `PUT /api/sys/users/{id}/password` | 重置/修改密码 |
| **SysRoleController** | `GET/POST/PUT/DELETE /api/sys/roles` | 角色 CRUD |
|  | `PUT /api/sys/roles/{id}/menus` | 分配角色菜单权限 |
| **SysMenuController** | `GET /api/sys/menus/tree` | 获取完整菜单树（权限配置用） |
|  | `GET /api/sys/menus/my` | 获取当前登录用户的动态路由菜单树 |
|  | `POST/PUT/DELETE /api/sys/menus` | 菜单维护 |

### 4. WMS 业务接口清单（16 个业务 Controller）

#### A. 基础资料（7 个 Controller）

| # | Controller | 基础路径 | 核心接口 |
| --- | --- | --- | --- |
| 1 | `WarehouseController` | `/api/wms/warehouses` | `GET /page` 分页、`GET /all` 下拉列表、`POST`、`PUT /{id}`、`DELETE /{id}` |
| 2 | `AreaController` | `/api/wms/areas` | `GET /page`（支持按 `warehouseId` 筛选）、`GET /by-warehouse/{wid}`、`POST/PUT/DELETE` |
| 3 | `LocationController` | `/api/wms/locations` | `GET /page`（支持按仓库/库区筛选）、`GET /available` 可用库位、`POST/PUT/DELETE` |
| 4 | `CategoryController` | `/api/wms/categories` | `GET /tree` 分类树、`POST/PUT/DELETE` |
| 5 | `ProductController` | `/api/wms/products` | `GET /page`（按 SKU/名称/分类检索）、`GET /{id}`、`POST/PUT/DELETE` |
| 6 | `SupplierController` | `/api/wms/suppliers` | `GET /page`、`GET /all`、`POST/PUT/DELETE` |
| 7 | `CustomerController` | `/api/wms/customers` | `GET /page`、`GET /all`、`POST/PUT/DELETE` |

#### B. 六类作业单据（6 个 Controller）

| # | Controller | 基础路径 | 核心接口与动作 |
| --- | --- | --- | --- |
| 8 | `InboundOrderController` | `/api/wms/inbound-orders` | `GET /page` 列表、`GET /{id}` 含明细详情、`POST` 新建草稿、`PUT /{id}` 修改草稿、`DELETE /{id}` 删草稿、`POST /{id}/submit` 提交审核、`POST /{id}/approve` 审核入库、`POST /{id}/reject` 驳回 |
| 9 | `OutboundOrderController` | `/api/wms/outbound-orders` | 同上：`GET /page`、`GET /{id}`、`POST`、`PUT /{id}`、`DELETE /{id}`、`POST /{id}/submit`、`POST /{id}/approve`（强校验可用库存并扣减）、`POST /{id}/reject` |
| 10 | `TransferOrderController` | `/api/wms/transfer-orders` | `GET /page`、`GET /{id}`、`POST` 新建移库单、`POST /{id}/approve` 审核执行移库（源库位扣减 + 目标库位增加 + 双边流水） |
| 11 | `AdjustOrderController` | `/api/wms/adjust-orders` | `GET /page`、`GET /{id}`、`POST` 新建盘盈/盘亏调整单、`POST /{id}/approve` 审核生效 |
| 12 | `StocktakeOrderController` | `/api/wms/stocktake-orders` | `GET /page`、`GET /{id}`、`POST` 生成盘点单（自动快照账面库存）、`PUT /{id}/count` 录入实盘数、`POST /{id}/complete` 完结并自动生成差异调整单 |
| 13 | `FreezeOrderController` | `/api/wms/freeze-orders` | `GET /page`、`GET /{id}`、`POST` 新建冻结/解冻单、`POST /{id}/approve` 执行（校验冻结量不超可用量 / 解冻量不超已冻结量） |

#### C. 库存、预警与数据看板（3 个 Controller）

| # | Controller | 基础路径 | 核心接口 |
| --- | --- | --- | --- |
| 14 | `InventoryController` | `/api/wms/inventories` | `GET /page` 实时库存多条件分页（返回在库/冻结/可用量）、`GET /logs` 库存流水查询、`GET /export` 导出 |
| 15 | `AlertController` | `/api/wms/alerts` | `GET /low-stock` 低库存预警、`GET /over-stock` 超储预警、`GET /expiring` 临期预警（默认 30 天内）、`GET /summary` 预警计数 |
| 16 | `DashboardController` | `/api/wms/dashboard` | `GET /overview` 库存总值/SKU数/总件数/待办单据数、`GET /inout-trend?days=7\|30` 近 7/30 天出入库趋势、`GET /warehouse-ratio` 各仓库存占比 |

### 5. 核心事务控制逻辑（以出库审核为例）

在 `OutboundOrderServiceImpl.approve(Long orderId)` 上添加 `@Transactional(rollbackFor = Exception.class)`：

1. 查询主单，校验 `status == 1`（仅待审核单允许通过），利用条件更新 `UPDATE wms_outbound_order SET status = 2 WHERE id = ? AND status = 1` 防止并发重复审核。
2. 遍历明细行，对 `wms_inventory` 按 `(warehouse_id, location_id, product_id, batch_no)` 执行行锁查询（`SELECT ... FOR UPDATE`）。
3. 校验 `quantity - frozen_quantity >= item.quantity`，不足则直接抛出业务异常回滚整单事务。
4. 扣减 `quantity` 并递增 `version`，同步插入 `wms_inventory_log` 记录变动前/变动量/变动后数量。

---

## 四、Python AI 后端设计（`~/Dev/WMS/fastapi`）

### 1. 目录结构设计

```text
fastapi/
├── .env                        # DEEPSEEK_API_KEY, DATABASE_URL, JWT_SECRET 等
├── requirements.txt
└── app/
    ├── main.py                 # FastAPI 入口、CORS、生命周期管理
    ├── core/
    │   ├── config.py           # Pydantic Settings 配置加载
    │   ├── database.py         # SQLAlchemy 异步/同步连接池（连接同一 wms_db）
    │   └── security.py         # JWT 解码 + 查 sys_token_blacklist（与 Java 一致）
    ├── models/                 # SQLAlchemy ORM 映射（映射 wms_* 与 ai_* 表）
    ├── routers/
    │   ├── session.py          # 会话列表、创建、重命名、删除、历史消息回放
    │   └── chat.py             # SSE 流式对话接口
    └── agent/
        ├── llm.py              # ChatOpenAI 封装（base_url 指向 DeepSeek，换模型只改 .env）
        ├── events.py           # ContextVar + asyncio.Queue 事件冒泡管理器
        ├── registry.py         # 专家子 Agent 注册表与工具装配
        ├── agents/
        │   ├── main_agent.py       # 调度主管 Agent（将 4 个专家封装为 Tool）
        │   ├── inventory_agent.py  # 库存查询专家
        │   ├── order_agent.py      # 单据管理专家
        │   ├── alert_agent.py      # 预警分析专家
        │   └── stats_agent.py      # 统计分析专家
        └── tools/
            ├── inventory_tools.py  # 实时库存、流水、仓库库位结构工具
            ├── order_tools.py      # 6类单据查询 + 入/出库草稿代建工具
            ├── alert_tools.py      # 低库存/超储/临期预警 + 供应商补货建议工具
            └── stats_tools.py      # 趋势、结构、单据分布统计工具
```

### 2. FastAPI 接口清单

所有接口统一校验 `Authorization: Bearer <token>`（复用 Java 签发的 JWT）。

| 方法与路径 | 说明 | 请求/响应要点 |
| --- | --- | --- |
| `GET /ai/sessions` | 获取当前用户历史会话列表 | 按 `updated_at DESC` 排序，支持 `limit`/`offset` |
| `POST /ai/sessions` | 新建会话 | 可选 `title`，返回 `session_id` |
| `PUT /ai/sessions/{session_id}` | 修改会话标题 | Body: `{ "title": "..." }` |
| `DELETE /ai/sessions/{session_id}` | 删除会话（级联删消息、运行、步骤、草稿回执） | 仅允许操作本人会话 |
| `GET /ai/sessions/{session_id}/messages` | 获取会话历史及步骤回放 | 支持 `limit`/`before_id` 分页；每条 assistant 消息内嵌 `steps`、`drafts` 与统计摘要 |
| `GET /ai/chat/models` | 读取网关可用模型 | 返回 `default_model` 与 `models` |
| `POST /ai/chat/stream` | **SSE 流式对话** | Body: `{ "session_id", "query", "model"?, "client_request_id"? }`，响应 `text/event-stream` |
| `GET /ai/runs/{run_id}` | 读取已有运行 | 状态、回复文本、步骤、草稿；页面重连与崩溃恢复使用，不重新执行建单 |
| `POST /ai/runs/{run_id}/cancel` | 收敛失去执行者的运行 | 心跳未超时返回 409，避免伪造取消 |

`client_request_id` 为请求级幂等键：同一次发送的网络重试保持同值，服务端以 `(session_id, client_request_id)` 唯一约束复用已有运行并回放结果，不再重复调用模型，也不会重复建单。

### 3. 多 Agent 编排架构（Subagents 模式）

采用 LangChain 1.x / LangGraph **子智能体工具化模式**，避免多 Agent 之间上下文互相污染：

1. **4 位领域专家（独立 Sub-Agent）**：每位专家拥有独立的 System Prompt 和专属 SQL 工具，只接收主管派发的子任务指令，返回结构化事实摘要。
   - **库存查询专家 (`inventory_agent`)**：工具含 `query_realtime_inventory`（JOIN 商品/仓库/库位，计算 `available = quantity - frozen_quantity`）、`query_inventory_logs`、`query_warehouse_structure`。
   - **单据管理专家 (`order_agent`)**：工具含 `query_orders`（按类型/单号/状态/日期查 6 类单据）、`create_inbound_draft`、`create_outbound_draft`。
   - **预警分析专家 (`alert_agent`)**：工具含 `query_low_stock_alerts`、`query_overstock_alerts`、`query_expiring_alerts`、`suggest_replenishment`（联动 `wms_supplier` 与 `max_stock - available` 计算建议补货量）。
   - **统计分析专家 (`stats_agent`)**：工具含 `get_inout_trend`、`get_inventory_structure`、`get_order_status_stats`。
2. **调度主管 (`main_agent`)**：将上述 4 位专家分别封装为带清晰中文 docstring 的 Tool（如 `call_inventory_expert(task: str)`），由主管决定串行或并行分派，最后统一汇总为 Markdown 表格/结论流式输出。
3. **结构化任务与结果契约**：专家工具接受 `task`、`focus`、`missing_fields` 组成的任务对象；返回统一结构 `status`（`ok`/`partial`/`failed`/`need_more`）、`facts`、`missing_fields`、`warnings`、`evidence_ids`、`policy` 与 `tool_results`，便于主管判断是否需要追问，也便于测试断言。
4. **证据压缩**：汇总前按优先级（草稿回执 > 失败记录 > 其他查询）压缩工具记录，保留单号、缺口、错误、`row_count` 与截断标记，超出预算时说明省略了哪些工具，而不是整条丢弃。

### 4. AI 写操作安全护栏

AI 仅开放两个写工具，且严格限制在人工审核流上游：

- **`create_inbound_draft`**：强制写入 `status = 0`（草稿）、`source = 'AI_AGENT'`；单号按数据库当日最大流水递增生成 `RKyyyyMMddXXXX`；校验仓库、库位、商品、供应商 ID 真实存在。
- **`create_outbound_draft`**：强制写入 `status = 0`、`source = 'AI_AGENT'`；单号生成 `CKyyyyMMddXXXX`；**逐行校验目标库位可用库存（`quantity - frozen_quantity >= req_qty`）**，任意一行不足则整单拒绝写入，返回精确缺口明细给主管向用户说明。
- **硬红线**：Python 侧数据库工具层完全不提供 `wms_inventory` 的 `INSERT/UPDATE/DELETE` 能力，草稿单必须由仓库管理员在后台审核后，经由 Java 事务生效。

**服务端写操作策略（`agent/policy.py`）**：把“只有用户明确要求才建草稿”从提示词下沉为程序约束，不读取模型输出。

- 意图判定：只认 `创建/新建/生成/起草/开…单/草稿` 等显式表述，`分析/建议/查询/提交审核` 不授权写；出现 `不要建单` 等否定表述时一票否决；单据类型不唯一时不授权。
- 实体核实：仓库按名称/编码匹配，商品按名称/SKU 匹配，批次按该商品已有批次或“批次/批号”关键字匹配，数量需带单位；缺失或多义时进入 `collecting`，只装配只读工具并要求追问。
- 状态机：`readonly`（只读）→ `collecting`（待补充）→ `ready`（可执行）。只有 `ready` 才装配对应建单工具。
- 执行前放行：校验操作类型、`wms:{kind}:add` 权限、运行是否仍为 `running`；首次调用绑定参数摘要，同轮后续调用摘要不一致即拒绝，防止确认后改参数。
- 幂等：`request_key = ai:{operation_id}:{kind}:{参数摘要}`，`(created_by, request_key)` 唯一；`operation_id` 由 `client_request_id` 稳定派生，网络重试沿用同一张单，用户明确再建一单才产生新标识。
- 回执：草稿主从表、序列表与 `ai_draft_operation` 在同一事务提交，断流后仍能按运行找回单号。

### 5. `asyncio.Queue` 事件冒泡与 SSE 协议设计

为实现全透明步骤时间线，利用 Python `contextvars.ContextVar` 在单次请求生命周期内注入一个 `asyncio.Queue`：

- 主管调用专家工具、专家调用数据工具时，通过封装的装饰器或 LangChain Callback 自动计算单步耗时（ms）并向 Queue 推送结构化事件。
- 路由层并发运行 `agent_task` 与 Queue 消费生成器，实时以 SSE 格式推送给前端，同时在内存中收集所有步骤列表；对话正常结束或前端断开中断时，将 `ai_message` 与 `ai_execution_step` 批量落库。
- **增量持久化**：另起一个每秒执行的刷新任务，把新增步骤、累计文本（≥200 字或有终态时）和 `ai_run.heartbeat_at` 写入数据库；工具调用在 worker 线程产生的事件通过 `call_soon_threadsafe` 回到事件循环入队。
- **租约与恢复**：心跳超过 60 秒仍为 `running` 的运行会被收敛为 `interrupted`（启动时与请求前都会扫描）；页面通过 `GET /ai/runs/{run_id}` 读取已有文本、步骤和草稿，不重新执行。
- **取消语义**：停止生成只终止后续调度，已提交的草稿仍然存在；前端展示真实单号与状态。

**SSE 事件格式规范**

```text
event: dispatch
data: {"step_order": 1, "agent_name": "inventory_agent", "task": "查询中央仓充电器实时库存", "call_id": "9f3c…"}

event: tool_start
data: {"step_order": 2, "agent_name": "inventory_agent", "tool_name": "query_realtime_inventory", "args": {"warehouse": "中央仓", "keyword": "充电器"}, "call_id": "a71b…", "parent_call_id": "9f3c…"}

event: tool_end
data: {"step_order": 2, "agent_name": "inventory_agent", "tool_name": "query_realtime_inventory", "summary": "命中 3 条库存记录，2 项低于安全线", "duration_ms": 142, "status": "success"}

event: token
data: {"content": "根据实时库存核查，中央仓当前充电器情况如下：\n\n| 商品 | 可用量 | 安全下限 | 建议补货 |"}

event: done
data: {"message_id": 1024, "run_id": 88, "expert_count": 2, "tool_call_count": 5, "total_duration_ms": 12300,
       "replayed": false, "drafts": [{"order_id": 18, "order_no": "CK202611270001", "order_type": "outbound",
       "status": 0, "status_label": "草稿", "source": "AI_AGENT", "item_count": 1}]}
```

---

## 五、Vue 3 前端设计（`~/Dev/WMS/vue`）

### 1. 目录结构设计

```text
vue/src/
├── api/
│   ├── request.js              # Axios 实例（对接 /api -> Spring Boot，统一注 Token & 拦截 401）
│   ├── auth.js / sys.js        # 登录与权限接口
│   ├── wms/                    # 基础资料、单据、库存、预警、看板 API 模块
│   └── ai.js                   # 会话管理 API + fetch SSE 流式封装（对接 /ai -> FastAPI）
├── stores/
│   ├── user.js                 # Pinia：token、用户信息、角色、登出清理
│   └── permission.js           # Pinia：动态菜单树与路由挂载状态
├── router/
│   └── index.js                # 静态路由(/login, /404) + 全局前置守卫动态加载菜单路由
├── layout/
│   ├── AdminLayout.vue         # 管理后台布局（侧边动态菜单 + 顶部面包屑 + AI 快捷入口）
│   └── PortalLayout.vue        # 普通用户前台布局（精简导航 + AI 助手主工作台）
└── views/
    ├── login/Login.vue
    ├── admin/                  # dashboard, master(7个主数据页), order(6类单据页), inventory, alert, system
    ├── portal/Home.vue         # 普通用户前台首页
    └── agent/
        ├── AgentChat.vue       # 多会话侧边栏 + 聊天主区 + 中断按钮
        └── components/
            ├── StepTimeline.vue    # 实时步骤时间线 & 完成后折叠统计条
            └── MarkdownViewer.vue  # markdown-it 渲染（支持表格样式与代码高亮）
```

### 2. Vite 双后端代理配置（`vite.config.js`）

```javascript
export default defineConfig({
  server: {
    port: 90,
    proxy: {
      '/api': { target: 'http://127.0.0.1:8080', changeOrigin: true },
      '/ai':  { target: 'http://127.0.0.1:8000', changeOrigin: true }
    }
  }
})
```

### 3. 动态路由与双身份实现

1. 登录成功后将 JWT 存入 `localStorage` 与 `userStore`。
2. 路由守卫检测 `permissionStore.routesLoaded === false` 时，请求 `GET /api/sys/menus/my`：
   - 若为管理员/仓库作业员，递归解析后端菜单 JSON，通过 `import.meta.glob('../views/**/*.vue')` 映射组件并调用 `router.addRoute('AdminLayout', route)`。
   - 若为普通用户，重定向至 `/portal` 前台工作台（仅展示库存查询视图与 AI 对话页）。

### 4. SSE 流式解析与时间线交互

- **请求方式**：使用原生 `fetch` + `AbortController` + `response.body.getReader()`（不使用 `EventSource`，因为需要 `POST` 传 Body 及携带 `Authorization` 请求头）。
- **中断能力**：点击“停止生成”触发 `abortController.abort()`，立即终止读取并保留已输出的步骤和文本。
- **时间线状态流转**：
  - **执行中**：默认展开时间线，动态渲染 `dispatch -> tool_start(loading) -> tool_end(耗时+摘要)`。
  - **收到 `done` 事件后**：自动折叠为一行摘要栏（如：`已协同 2 位专家 · 5 次工具调用 · 12.3s`），点击可随时展开明细。
  - **历史回放**：切换左侧历史会话时，调用 `GET /ai/sessions/{id}/messages`，将每条消息附带的 `steps` 数组直接传入同一个 `<StepTimeline>` 组件，实现实时态与历史回放 UI 100% 复用。

---

## 六、开发落地顺序与启动流程

### 1. 建议分阶段开发路线

1. **阶段一（底座与权限）**：导入 `wms.sql` 建库 -> 完成 Spring Boot 的 JWT、黑名单、动态菜单接口 -> Vue 登录与动态路由跑通。
2. **阶段二（WMS 核心闭环）**：完成 7 个基础资料模块 -> 实现入库单、出库单完整生命周期（草稿/审核/库存联动事务） -> 补齐移库/调整/盘点/冻结单据及看板预警。
3. **阶段三（FastAPI 骨架与鉴权互通）**：搭建 FastAPI 连接同一 `wms_db`，复用 `JWT_SECRET` 验证登录态 -> 完成 `ai_session`/`ai_message`/`ai_execution_step` CRUD。
4. **阶段四（多 Agent 与 SSE 透明化）**：依次编写 4 组只读/草稿工具 -> 组装 4 个专家子 Agent 与 `main_agent` -> 接入 `asyncio.Queue` 事件冒泡实现 SSE 推送与落库。
5. **阶段五（前端 AI 对话台与联调）**：实现 `AgentChat.vue` 与 `StepTimeline.vue` -> 完整压测“查询库存 + 预警补货 + 代建出库草稿 -> 后台审核生效”全链路闭环。

### 2. 本地三服务启动参考

**1. 初始化数据库**

```bash
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS wms_db DEFAULT CHARACTER SET utf8mb4;"
mysql -u root -p wms_db < ~/Dev/WMS/wms.sql
```

**2. 启动 Java 业务后端（8080）**

```bash
cd ~/Dev/WMS/springboot
mvn spring-boot:run
```

**3. 启动 Python AI 后端（8000）**

```bash
cd ~/Dev/WMS/fastapi
python3.15 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
# 确保已配置 .env 中的 DEEPSEEK_API_KEY / DATABASE_URL / JWT_SECRET
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

**4. 启动 Vue 前端（90）**

```bash
cd ~/Dev/WMS/vue
npm install
npm run dev
```

---
## 七、FastAPI 侧实现基线（2026-11-27）

### 1. 已完成

| 能力 | 实现位置 | 说明 |
| --- | --- | --- |
| 写操作策略 | `app/agent/policy.py` | 显式意图判定、否定否决、实体核实、`readonly/collecting/ready` 状态机、执行前放行与参数摘要绑定 |
| 结构化契约 | `app/agent/registry.py` | 专家任务对象与 `status/facts/missing_fields/warnings/evidence_ids/policy` 返回结构 |
| 请求级幂等 | `app/routers/chat.py` | `client_request_id` 唯一约束、重复请求回放、`operation_id` 稳定派生 |
| 草稿回执 | `app/agent/tools/drafts.py`、`ai_draft_operation` | 主从表、序列表、回执同事务；断流后按运行找回单号 |
| 多轮记忆 | `app/agent/memory.py` | 摘要游标、最近 6 轮原文、字符预算、业务上下文与待补充字段续接 |
| 运行恢复 | `app/agent/journal.py`、`app/agent/run_state.py` | 每秒增量落库、心跳租约、启动与请求前收敛、`/ai/runs/{id}` 与取消接口 |
| 工具边界 | `app/agent/tools/*` | `limit/offset/next_offset` 分页、未建库存记录口径、临期与已过期分离、补货计入待入库 |
| 汇总可靠性 | `app/agent/agents/main_agent.py` | 草稿与失败优先、结构化压缩、省略说明 |
| 回归测试 | `fastapi/tests/` | 65 个用例：策略、草稿、工具、记忆、汇总、SSE 幂等与恢复、越权 |

### 2. 数据库迁移

已有库执行一次（可重复执行）：

```bash
cd ~/Dev/WMS/fastapi
.venv/bin/python migrations/m2026_11_27_ai_agent_contract.py
```

新增 `ai_run.client_request_id/operation_id/heartbeat_at`、`ai_session.context_summary_through_message_id/context_state`、`ai_execution_step.call_id/parent_call_id`、`ai_draft_operation`，`wms.sql` 已同步，供新环境初始化。

### 3. 已联调验证

- 真实模型只读查询：主管 → 库存专家 → 3 次工具调用 → 33 秒完成，回答给出 B001 批次在库 40、冻结 20、可用 20，与数据库一致；恢复接口可读取 8 个步骤。
- 真实模型建单：中央仓 20W 充电器 5 件（B001）生成 `CK202611270001`，`source=AI_AGENT`、`status=0`，草稿卡片出现在 `done.drafts` 与消息历史中，库存数量保持 40/20 未变化。
- 同一 `client_request_id` 再次提交：直接回放同一 `message_id`，未产生新运行。
- 验证数据已清理，演示库恢复原状。

### 4. 剩余工作

| 优先级 | 事项 | 依赖 |
| --- | --- | --- |
| P0 | 入库/出库单列表、详情、改草稿、提交、审核、驳回；审核时锁定库存、复检可用量、写流水 | Spring Boot 业务层 |
| P0 | 草稿核验页面、AI 来源标识、卡片跳转与状态刷新 | Vue 页面 |
| P0 | 跨服务闭环测试：Java Token → AI 建单 → Vue 核验 → Java 审核 → 库存与流水核对 | 上述两项 |
| P1 | 长会话摘要的真实模型验证与摘要质量评估 | 真实网关 |
| P1 | 前端发送 `client_request_id`、断线后读取 `/ai/runs/{id}` | Vue 对话页 |
| P2 | 分页游标化、统计类聚合工具、运行指标（模型/工具耗时、Token、错误类型）落库 | — |
