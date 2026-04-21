# 商品秒杀数据库表设计说明书

## 1. 文档信息

| 项目 | 内容 |
|------|------|
| 文档名称 | 商品秒杀数据库表设计说明书 |
| 项目名称 | seckill-lab |
| 模块名称 | 秒杀模块 |
| 数据库 | MySQL 8.0 |
| 存储引擎 | InnoDB |
| 字符集 | utf8mb4 |
| 版本 | v1.1 |
| 编写日期 | 2026-04-16 |
| 适用范围 | Spring Boot + MySQL + Redis + MQ 的商品秒杀后端系统 |

> 说明：
> 这份设计文档默认面向“教学版但具备工程合理性”的商品秒杀系统。
> 它不是电商全域数据库设计，而是聚焦秒杀链路本身：活动配置、商品关联、库存控制、订单生成、重复下单防护、库存流水追踪。
> 本文档已同步当前 v2/v3「时间窗主导」实现：表结构保持兼容，但 `activity_status` / `goods_status` 在 v2/v3 交易链路中的使用语义已经调整。

---

## 2. 业务背景

商品秒杀场景和普通下单场景最大的区别，不是“多了一张活动表”，而是**瞬时高并发**对数据库提出了更高要求：

1. 短时间内会有大量用户同时抢同一个商品。
2. 系统必须尽量避免超卖，也要尽量避免同一用户重复下单。
3. 秒杀库存通常需要独立管理，不能直接和普通销售库存混在一起。
4. 库存扣减、订单创建、用户抢购资格记录之间需要有清晰的数据职责划分。
5. 数据库既要支撑业务正确性，也要为 Redis 预扣库存、MQ 异步下单等高并发优化手段提供最终兜底。

因此，秒杀数据库设计不能只考虑“能不能存”，还要考虑：

- 如何建模活动和商品的关系
- 如何表达秒杀专属库存
- 如何在数据库层面兜底防重和防超卖
- 如何保留库存变化轨迹，便于排障和审计

---

## 3. 设计目标

本设计的目标是：

1. 支持秒杀活动配置与活动上下线管理。
2. 支持一个秒杀活动配置多个商品。
3. 支持秒杀商品独立库存与独立价格。
4. 支持同一用户对同一秒杀商品最多成功下单一次。
5. 支持库存扣减与库存回补。
6. 支持订单状态流转。
7. 支持高并发场景下数据库层的最终一致性兜底。
8. 支持后续接入 Redis 预扣库存、RabbitMQ / RocketMQ 异步建单等架构演进。

---

## 4. 核心业务规则

### 4.1 活动与商品规则

1. 一个秒杀活动可以关联多个商品。
2. 一个秒杀商品记录，逻辑上对应“某个活动中的某个商品”。
3. 同一个基础商品可以参加不同活动，但每次活动对应不同的秒杀商品记录。
4. 秒杀价格、秒杀库存、限购数量属于秒杀活动维度，不属于基础商品维度。

### 4.2 用户下单规则

1. 同一用户对同一秒杀商品只能成功下单一次。
2. 用户在活动开始前、活动结束后、活动下线时都不能下单。
3. 用户下单前必须先校验活动人工开关、商品上架状态、活动时间窗、库存状态。
4. 在当前 v2/v3 实现中，是否“开始/结束”由 `start_time`、`end_time` 判定，不再依赖 `goods_status` 在 `T0` 被准时切换。

### 4.3 库存规则

1. 秒杀库存独立于普通商品库存。
2. 秒杀库存扣减成功后，才允许进入后续建单流程。
3. 订单超时未支付或业务取消时，可以按策略回补秒杀库存。
4. 所有库存变化建议保留流水记录，便于对账和问题排查。

### 4.4 一致性规则

1. 数据库层必须有防重下单约束，不能只依赖 Redis。
2. 数据库层必须有防超卖兜底，不能只依赖应用内判断。
3. 库存扣减、用户秒杀记录写入、订单创建，建议放在同一事务中处理。
4. 在高并发架构中，Redis 和 MQ 提供性能优化；MySQL 提供最终正确性兜底。

---

## 5. 数据模型概览

### 5.1 核心表清单

| 表名 | 说明 |
|------|------|
| `product` | 商品基础信息表 |
| `seckill_activity` | 秒杀活动表 |
| `seckill_goods` | 秒杀商品表，负责活动与商品关联，以及秒杀价格和库存 |
| `seckill_order` | 秒杀订单表 |
| `user_seckill_record` | 用户秒杀记录表，用于防重下单 |
| `stock_log` | 库存流水表，用于追踪库存变化 |

### 5.2 表关系说明

1. `product` 是基础商品表，保存商品通用信息。
2. `seckill_activity` 是活动主表，保存活动时间和活动状态。
3. `seckill_goods` 关联 `seckill_activity` 和 `product`，表示“某活动下某商品的秒杀配置”。
4. `seckill_order` 记录用户抢购成功后的订单。
5. `user_seckill_record` 记录用户是否已经对某秒杀商品成功占位或成功下单。
6. `stock_log` 记录每次库存扣减、回补、补偿等动作。

### 5.3 ER 关系的文字化描述

- 一个 `seckill_activity` 可以有多条 `seckill_goods`
- 一个 `product` 可以出现在多条 `seckill_goods` 中
- 一条 `seckill_goods` 可以对应多条 `seckill_order`
- 一条 `seckill_goods` 可以对应多条 `user_seckill_record`
- 一条 `seckill_goods` 可以对应多条 `stock_log`

---

## 6. 表设计

## 6.1 商品表（product）

### 6.1.1 表用途

用于存储商品基础信息。这个表属于通用商品域，不只服务秒杀，但秒杀商品会引用它作为商品主数据来源。

### 6.1.2 设计原则

1. 商品基础信息和秒杀活动信息分离，避免秒杀逻辑污染基础商品域。
2. 普通库存和秒杀库存分开管理，降低业务耦合。
3. 商品表重点关注静态信息，如名称、原价、状态。

### 6.1.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 商品主键ID |
| `product_name` | varchar(128) | 否 | - | IDX | 商品名称 |
| `product_title` | varchar(255) | 是 | NULL | - | 商品副标题/卖点 |
| `original_price` | decimal(10,2) | 否 | 0.00 | - | 商品原价 |
| `product_status` | tinyint | 否 | 1 | IDX | 商品状态：1-上架，2-下架 |
| `cover_image` | varchar(512) | 是 | NULL | - | 商品封面图地址 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |
| `update_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 更新时间 |

### 6.1.4 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识商品 |
| `idx_product_name` | `product_name` | 普通索引 | 便于后台按名称搜索 |
| `idx_product_status` | `product_status` | 普通索引 | 便于筛选上架商品 |

### 6.1.5 设计说明

1. `original_price` 放在商品表，因为它是商品维度的通用价格。
2. 秒杀价不能直接覆盖 `original_price`，否则普通销售场景会被污染。
3. 商品是否可卖和秒杀是否可抢是两套状态，不应混为一个字段。

---

## 6.2 秒杀活动表（seckill_activity）

### 6.2.1 表用途

用于描述一个秒杀活动本身，例如活动标题、活动开始时间、活动结束时间、活动状态。

### 6.2.2 设计原则

1. 活动维度和商品维度拆分，便于一个活动挂多个商品。
2. 活动状态需要可管理，支持人工启停、强制下线等操作；在当前 v2/v3 实现里，它不再承担“未开始/进行中/已结束”的生命周期表达。
3. 活动表主要负责“活动本身是否有效”，不直接存库存。

### 6.2.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 活动主键ID |
| `activity_name` | varchar(128) | 否 | - | IDX | 活动名称 |
| `activity_desc` | varchar(512) | 是 | NULL | - | 活动描述 |
| `start_time` | datetime | 否 | - | IDX | 活动开始时间 |
| `end_time` | datetime | 否 | - | IDX | 活动结束时间 |
| `activity_status` | tinyint | 否 | 1 | IDX | 活动人工开关字段；当前 v2/v3 约定 `2` 表示可用，其余值视为不可用/下线/保留 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |
| `update_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 更新时间 |

### 6.2.4 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识活动 |
| `idx_activity_name` | `activity_name` | 普通索引 | 后台查询活动 |
| `idx_activity_status` | `activity_status` | 普通索引 | 筛选活动状态 |
| `idx_activity_time` | `start_time`, `end_time` | 联合索引 | 查询时间区间内活动 |

### 6.2.5 设计说明

1. `activity_status` 在当前 v2/v3 交易链路中更适合作为人工开关使用，时间生命周期由 `start_time`、`end_time` 判定。
2. 保留 `activity_status` 的原因，是为了支持“强制下线”“提前关闭”“运营禁用”等非时间维度控制。
3. `start_time` 和 `end_time` 是查询当前有效活动、做 Redis 提前预热和下单时间窗判断的重要条件。

---

## 6.3 秒杀商品表（seckill_goods）

### 6.3.1 表用途

这是秒杀系统的核心表，用于表示“某个活动中的某个商品”的秒杀配置。它负责保存：

- 关联哪个活动
- 关联哪个基础商品
- 秒杀价格是多少
- 秒杀总库存是多少
- 当前可用库存是多少
- 每个用户最多可以买多少件
- 当前秒杀商品是否有效

### 6.3.2 设计原则

1. 秒杀库存必须独立建模，不能直接复用商品普通库存。
2. 秒杀价格属于活动商品维度，不属于商品基础维度。
3. 要为并发扣库存预留必要字段，比如 `available_stock` 和 `version`。
4. 为了便于查询，可以在秒杀商品表冗余活动时间，但活动主时间仍以活动表为准。
5. 在当前 v2/v3 实现中，秒杀商品是否“开始/结束”由时间窗判定，`goods_status` 保留用于后台配置兼容和后续扩展，不再作为交易入口的生命周期开关。

### 6.3.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 秒杀商品主键ID |
| `activity_id` | bigint unsigned | 否 | - | IDX | 秒杀活动ID |
| `product_id` | bigint unsigned | 否 | - | IDX | 商品ID |
| `seckill_price` | decimal(10,2) | 否 | 0.00 | - | 秒杀价格 |
| `seckill_stock` | int unsigned | 否 | 0 | - | 秒杀总库存 |
| `available_stock` | int unsigned | 否 | 0 | - | 当前可用库存 |
| `limit_per_user` | int unsigned | 否 | 1 | - | 单用户限购数量 |
| `goods_status` | tinyint | 否 | 1 | IDX | 保留字段；可用于后台配置、兼容历史状态机或后续扩展，但当前 v2/v3 交易链路不再依赖它表达开始/结束 |
| `version` | int unsigned | 否 | 0 | - | 乐观锁版本号 |
| `start_time` | datetime | 否 | - | IDX | 秒杀商品开始时间，通常与活动时间一致或更细粒度 |
| `end_time` | datetime | 否 | - | IDX | 秒杀商品结束时间 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |
| `update_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 更新时间 |

### 6.3.4 约束设计

1. `activity_id` 应关联有效活动。
2. `product_id` 应关联有效商品。
3. `seckill_stock >= available_stock` 应作为业务约束保证。
4. `limit_per_user` 通常至少为 1。
5. 建议对 `(activity_id, product_id)` 建唯一索引，防止同一活动重复配置同一商品。

### 6.3.5 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识秒杀商品 |
| `uk_activity_product` | `activity_id`, `product_id` | 唯一索引 | 防止同一活动重复绑定同一商品 |
| `idx_product_id` | `product_id` | 普通索引 | 通过商品查秒杀配置 |
| `idx_goods_start_time` | `start_time` | 普通索引 | 支撑 T-10 分钟预热任务按开始时间窗口扫描 |
| `idx_goods_end_time` | `end_time` | 普通索引 | 支撑结束后的缓存清理/对账任务按结束时间窗口扫描 |
| `idx_goods_status_time` | `goods_status`, `start_time`, `end_time` | 联合索引 | 保留给后台管理或兼容旧状态机查询使用 |
| `idx_activity_id` | `activity_id` | 普通索引 | 查询某活动下全部商品 |

### 6.3.6 设计说明

1. `seckill_stock` 表示初始总库存，通常不直接修改，用于对账和展示。
2. `available_stock` 表示当前剩余库存，是实时扣减字段。
3. `version` 主要用于乐观锁方案；如果使用条件更新 `available_stock > 0`，也可以不用它做唯一并发控制，但保留这个字段更利于后续演进。
4. `start_time`、`end_time` 冗余在该表中，是为了提高秒杀商品直接查询的便利性；但活动总时间应以 `seckill_activity` 为主。
5. 在当前 v2/v3 时间窗方案里，请求进入后会优先检查 `product_status`、`activity_status` 和 `start_time/end_time`，而不是依赖 `goods_status` 在秒杀开始瞬间被改成某个值。

> 说明：
> 在真正高并发的秒杀系统中，数据库不会直接承接全部请求流量，通常会先经过 Redis 预扣库存。
> 但最终落库时，`seckill_goods` 仍然是数据库层防超卖的核心表。

---

## 6.4 秒杀订单表（seckill_order）

### 6.4.1 表用途

用于记录用户在秒杀场景中创建的订单。它既是业务结果表，也是后续支付、取消、回补库存、订单查询的基础。

### 6.4.2 设计原则

1. 订单号必须全局唯一。
2. 订单表必须能定位到用户、活动商品、基础商品。
3. 订单状态必须独立建模，支撑待支付、已支付、已取消等流转。
4. 对高并发系统来说，订单表要尽量避免过多复杂字段，把核心交易字段保留下来即可。

### 6.4.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 订单主键ID |
| `order_no` | varchar(64) | 否 | - | UK | 业务订单号 |
| `user_id` | bigint unsigned | 否 | - | IDX | 用户ID |
| `activity_id` | bigint unsigned | 否 | - | IDX | 秒杀活动ID |
| `seckill_goods_id` | bigint unsigned | 否 | - | IDX | 秒杀商品ID |
| `product_id` | bigint unsigned | 否 | - | IDX | 商品ID |
| `purchase_quantity` | int unsigned | 否 | 1 | - | 购买数量 |
| `unit_price` | decimal(10,2) | 否 | 0.00 | - | 下单时单价 |
| `total_amount` | decimal(10,2) | 否 | 0.00 | - | 订单总金额 |
| `order_status` | tinyint | 否 | 1 | IDX | 订单状态：1-待支付，2-已支付，3-已取消，4-已超时关闭 |
| `remark` | varchar(255) | 是 | NULL | - | 备注 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |
| `update_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 更新时间 |

### 6.4.4 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识订单 |
| `uk_order_no` | `order_no` | 唯一索引 | 保证订单号唯一 |
| `idx_user_id` | `user_id` | 普通索引 | 查询用户订单 |
| `idx_seckill_goods_id` | `seckill_goods_id` | 普通索引 | 查询某秒杀商品的订单 |
| `idx_activity_id` | `activity_id` | 普通索引 | 查询某活动订单 |
| `idx_order_status` | `order_status` | 普通索引 | 筛选订单状态 |
| `idx_user_goods` | `user_id`, `seckill_goods_id` | 联合索引 | 查询用户是否下过单 |

### 6.4.5 设计说明

1. `unit_price` 和 `total_amount` 必须在订单中落库，不能只依赖商品表实时查询，否则商品配置变化后历史订单金额会失真。
2. `activity_id` 和 `product_id` 在这里属于冗余设计，但它能减少后续查询联表成本，这在高频后台查询中很有价值。
3. `idx_user_goods` 不能替代唯一防重约束，因为订单取消、失败、补偿等过程会导致“查询逻辑”和“唯一规则”并不完全一致。

---

## 6.5 用户秒杀记录表（user_seckill_record）

### 6.5.1 表用途

该表用于防止同一用户对同一秒杀商品重复成功下单。它本质上是“用户抢购资格占位记录”或者“防重幂等记录”。

### 6.5.2 为什么不能只靠订单表防重

因为在高并发场景下，订单创建可能是异步的：

1. Redis 预扣库存成功后，请求可能先写 MQ，再异步创建订单。
2. 如果只依赖订单表判断是否下过单，那么在“订单尚未真正写库”的窗口期，可能发生并发重复提交。
3. 因此，用户秒杀记录表往往是更前置的防重兜底表。

### 6.5.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 主键ID |
| `user_id` | bigint unsigned | 否 | - | UK | 用户ID |
| `activity_id` | bigint unsigned | 否 | - | IDX | 活动ID |
| `seckill_goods_id` | bigint unsigned | 否 | - | UK | 秒杀商品ID |
| `order_id` | bigint unsigned | 是 | NULL | IDX | 关联订单ID |
| `record_status` | tinyint | 否 | 1 | IDX | 状态：1-占位中，2-已下单，3-已取消，4-已释放 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |
| `update_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 更新时间 |

### 6.5.4 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识记录 |
| `uk_user_goods` | `user_id`, `seckill_goods_id` | 唯一索引 | 数据库层防止同一用户重复抢同一商品 |
| `idx_activity_id` | `activity_id` | 普通索引 | 查询某活动的用户记录 |
| `idx_order_id` | `order_id` | 普通索引 | 关联订单 |
| `idx_record_status` | `record_status` | 普通索引 | 查询处理中或失效记录 |

### 6.5.5 设计说明

1. 这张表最关键的是唯一索引 `uk_user_goods`。
2. 即使应用层已经做了防重判断，数据库层仍要保留唯一约束，因为并发情况下应用判断并不可靠。
3. `record_status` 的存在，是为了兼容异步建单、订单失败补偿、超时关闭回滚资格等流程。
4. 如果你的系统非常简单，且同步下单链路严格受事务保护，这张表可以和订单表合并思考；但在教学型秒杀系统里，单独设计它更利于表达“防重”和“业务订单”的职责分离。

---

## 6.6 库存流水表（stock_log）

### 6.6.1 表用途

用于记录库存变化过程，包括扣减、回补、补偿、初始化等动作。它主要服务于：

- 排查库存问题
- 对账
- 审计
- 补偿逻辑追踪

### 6.6.2 设计原则

1. 库存流水表不负责当前库存计算，它只记录变化历史。
2. 每一次库存变化都应该有业务来源。
3. 对高并发系统来说，流水表是排障的重要依据。

### 6.6.3 字段设计

| 字段名 | 类型 | 是否为空 | 默认值 | 键 | 说明 |
|--------|------|----------|--------|----|------|
| `id` | bigint unsigned | 否 | AUTO_INCREMENT | PK | 主键ID |
| `seckill_goods_id` | bigint unsigned | 否 | - | IDX | 秒杀商品ID |
| `order_no` | varchar(64) | 是 | NULL | IDX | 关联订单号 |
| `change_type` | tinyint | 否 | - | IDX | 变更类型：1-初始化，2-扣减，3-回补，4-补偿 |
| `change_count` | int | 否 | - | - | 变更数量，扣减可记负数，回补可记正数 |
| `before_stock` | int unsigned | 否 | - | - | 变更前库存 |
| `after_stock` | int unsigned | 否 | - | - | 变更后库存 |
| `biz_no` | varchar(64) | 是 | NULL | IDX | 业务流水号，如消息ID、补偿单号 |
| `remark` | varchar(255) | 是 | NULL | - | 备注 |
| `create_time` | datetime | 否 | CURRENT_TIMESTAMP | - | 创建时间 |

### 6.6.4 索引设计

| 索引名 | 字段 | 类型 | 设计目的 |
|--------|------|------|----------|
| `PRIMARY` | `id` | 主键 | 唯一标识流水 |
| `idx_seckill_goods_id` | `seckill_goods_id` | 普通索引 | 查询某商品库存流水 |
| `idx_order_no` | `order_no` | 普通索引 | 查询某订单关联流水 |
| `idx_change_type` | `change_type` | 普通索引 | 筛选流水类型 |
| `idx_biz_no` | `biz_no` | 普通索引 | 按业务流水追踪补偿链路 |

### 6.6.5 设计说明

1. `before_stock` 和 `after_stock` 让排查问题时非常直观，不需要再去反推库存变化。
2. `biz_no` 便于和 MQ 消息、补偿任务、外部流水号做关联。
3. 这张表在极高并发场景下可能写入很多，如果后续规模变大，可以按时间归档或冷热分离。

---

## 7. 索引与约束设计总览

### 7.1 主键策略

本设计所有主键统一采用 `bigint unsigned` 自增主键，原因如下：

1. 对学习项目来说实现简单、可读性高。
2. InnoDB 主键聚簇索引适合这种模式。
3. 后续如果项目演进到分布式环境，可以再替换为雪花算法 ID、号段模式等方案。

### 7.2 关键唯一约束

| 表名 | 唯一索引 | 作用 |
|------|----------|------|
| `seckill_goods` | `(activity_id, product_id)` | 防止同一活动重复配置同一商品 |
| `seckill_order` | `order_no` | 保证订单号全局唯一 |
| `user_seckill_record` | `(user_id, seckill_goods_id)` | 防止同一用户对同一秒杀商品重复成功占位/下单 |

### 7.3 为什么秒杀系统特别强调唯一约束

因为高并发系统里，应用层判断常常不是绝对可靠的：

- 两个请求可能几乎同时通过业务校验
- Redis 可能只负责预扣，不负责完整业务幂等
- MQ 消费可能重复投递

所以，**唯一索引是数据库层的最后兜底**。

### 7.4 联合索引设计原则

1. 以常见查询路径为导向，而不是“想到什么就建什么”。
2. 活动页查询常用 `status + time`，因此适合建状态时间联合索引。
3. 用户订单查询常用 `user_id`，因此订单表要建用户索引。
4. 幂等校验常用 `(user_id, seckill_goods_id)`，因此必须联合唯一索引。

---

## 8. 并发控制与一致性设计

这一部分是秒杀数据库设计的重点。

### 8.1 为什么普通 CRUD 思路不够

在普通业务里，你可以先查库存，再更新库存；但在秒杀场景下，这样做会有并发问题：

1. 两个请求同时查到库存都大于 0。
2. 两个请求都去更新库存。
3. 如果更新条件不严谨，就可能出现超卖。

所以秒杀场景必须在数据库层使用**原子更新条件**或**乐观锁机制**。

### 8.2 防超卖方案

#### 方案一：条件更新

```sql
UPDATE seckill_goods
SET available_stock = available_stock - 1,
    update_time = NOW()
WHERE id = ?
  AND start_time <= NOW()
  AND end_time >= NOW()
  AND available_stock > 0;
```

这种方式的核心是：

- 不先查再改
- 直接用一条 SQL 做“判断 + 扣减”
- 受影响行数为 1 说明扣减成功
- 受影响行数为 0 说明库存不足或商品不可抢

这是最常见、最直接的数据库防超卖方式。

#### 方案二：乐观锁版本号更新

```sql
UPDATE seckill_goods
SET available_stock = available_stock - 1,
    version = version + 1,
    update_time = NOW()
WHERE id = ?
  AND version = ?
  AND available_stock > 0;
```

这种方式适用于：

- 你希望显式表达“并发版本控制”
- 或者库存之外还有其他需要一起并发保护的字段

但要注意：

- 纯高并发热点库存扣减时，乐观锁失败重试成本可能比较高
- 所以教学项目中可以保留 `version` 字段，但实际热点库存更多是 Redis 先抗流量，数据库做最终扣减兜底

### 8.3 防重复下单方案

数据库层核心手段：

```sql
UNIQUE KEY uk_user_goods (user_id, seckill_goods_id)
```

这意味着：

- 同一个用户对同一个秒杀商品，最多只能有一条有效占位记录
- 即使应用层重复请求、MQ 重复消费，也会被数据库唯一约束兜底

### 8.4 订单与库存的一致性

同步下单模型里，建议将以下动作放在同一事务：

1. 写入 `user_seckill_record`
2. 扣减 `seckill_goods.available_stock`
3. 写入 `seckill_order`
4. 写入 `stock_log`

如果其中一步失败，整个事务回滚。

异步下单模型里，一般会是：

1. Redis 预扣库存成功
2. 请求写入 MQ
3. 消费者落库时：写防重记录、扣数据库库存、建订单、记流水
4. 若消费失败或建单失败，触发补偿流程

### 8.5 为什么数据库不是唯一高并发手段

因为 MySQL 不适合直接承受秒杀入口全部流量。真实工程里通常会采用：

1. **Redis**：做库存预热、原子预扣、热点拦截
2. **MQ**：削峰填谷，异步建单
3. **MySQL**：做最终一致性落库和约束兜底

所以数据库设计要做的是：

- 结构上支撑这些链路
- 约束上兜住最终正确性

而不是幻想单靠数据库顶住所有流量。

---

## 9. 风险与优化建议

### 9.1 当前设计适合什么阶段

这套设计非常适合：

1. Spring Boot 秒杀项目教学
2. 校招 / 实习面试项目
3. 中小流量系统的基础落地版
4. 后续逐步演进 Redis + MQ 架构的数据库底座

### 9.2 当前设计的局限

1. 如果秒杀商品数、订单量极大，单表会逐渐变大。
2. `stock_log`、`seckill_order` 未来可能需要分库分表或冷热分离。
3. 如果订单状态流转非常复杂，可能需要更细粒度的订单履约表。
4. 如果要支撑完整电商体系，还需要用户表、支付表、物流表、订单明细表等，这些不在本文重点范围内。

### 9.3 推荐的后续演进方向

1. Redis 预热秒杀商品和库存。
2. 使用 Lua 脚本做原子预扣库存。
3. 接入 RabbitMQ 或 RocketMQ 异步建单。
4. 引入本地幂等 + 数据库唯一约束双重防重。
5. 为订单超时未支付设计库存回补机制。
6. 对热点活动增加监控、限流、熔断和降级策略。

---

## 10. 完整 DDL 示例

> 说明：
> 以下 DDL 以 MySQL 8.0 为例，字段命名尽量贴近工程实践。

### 10.1 商品表

```sql
CREATE TABLE `product` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '商品主键ID',
  `product_name` varchar(128) NOT NULL COMMENT '商品名称',
  `product_title` varchar(255) DEFAULT NULL COMMENT '商品副标题/卖点',
  `original_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '商品原价',
  `product_status` tinyint NOT NULL DEFAULT 1 COMMENT '商品状态：1-上架，2-下架',
  `cover_image` varchar(512) DEFAULT NULL COMMENT '商品封面图地址',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_product_name` (`product_name`),
  KEY `idx_product_status` (`product_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品基础信息表';
```

### 10.2 秒杀活动表

```sql
CREATE TABLE `seckill_activity` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '活动主键ID',
  `activity_name` varchar(128) NOT NULL COMMENT '活动名称',
  `activity_desc` varchar(512) DEFAULT NULL COMMENT '活动描述',
  `start_time` datetime NOT NULL COMMENT '活动开始时间',
  `end_time` datetime NOT NULL COMMENT '活动结束时间',
  `activity_status` tinyint NOT NULL DEFAULT 1 COMMENT '活动人工开关：当前 v2/v3 约定 2-可用，其余值-不可用/保留',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_activity_name` (`activity_name`),
  KEY `idx_activity_status` (`activity_status`),
  KEY `idx_activity_time` (`start_time`, `end_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀活动表';
```

### 10.3 秒杀商品表

```sql
CREATE TABLE `seckill_goods` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '秒杀商品主键ID',
  `activity_id` bigint unsigned NOT NULL COMMENT '秒杀活动ID',
  `product_id` bigint unsigned NOT NULL COMMENT '商品ID',
  `seckill_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '秒杀价格',
  `seckill_stock` int unsigned NOT NULL DEFAULT 0 COMMENT '秒杀总库存',
  `available_stock` int unsigned NOT NULL DEFAULT 0 COMMENT '当前可用库存',
  `limit_per_user` int unsigned NOT NULL DEFAULT 1 COMMENT '单用户限购数量',
  `goods_status` tinyint NOT NULL DEFAULT 1 COMMENT '保留字段：兼容历史状态机/后台配置，当前 v2/v3 交易链路不依赖其生命周期取值',
  `version` int unsigned NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `start_time` datetime NOT NULL COMMENT '秒杀开始时间',
  `end_time` datetime NOT NULL COMMENT '秒杀结束时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_activity_product` (`activity_id`, `product_id`),
  KEY `idx_product_id` (`product_id`),
  KEY `idx_goods_start_time` (`start_time`),
  KEY `idx_goods_end_time` (`end_time`),
  KEY `idx_goods_status_time` (`goods_status`, `start_time`, `end_time`),
  KEY `idx_activity_id` (`activity_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀商品表';
```

### 10.4 秒杀订单表

```sql
CREATE TABLE `seckill_order` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '订单主键ID',
  `order_no` varchar(64) NOT NULL COMMENT '业务订单号',
  `user_id` bigint unsigned NOT NULL COMMENT '用户ID',
  `activity_id` bigint unsigned NOT NULL COMMENT '秒杀活动ID',
  `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
  `product_id` bigint unsigned NOT NULL COMMENT '商品ID',
  `purchase_quantity` int unsigned NOT NULL DEFAULT 1 COMMENT '购买数量',
  `unit_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '下单单价',
  `total_amount` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '订单总金额',
  `order_status` tinyint NOT NULL DEFAULT 1 COMMENT '订单状态：1-待支付，2-已支付，3-已取消，4-已超时关闭',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_seckill_goods_id` (`seckill_goods_id`),
  KEY `idx_activity_id` (`activity_id`),
  KEY `idx_order_status` (`order_status`),
  KEY `idx_user_goods` (`user_id`, `seckill_goods_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀订单表';
```

### 10.5 用户秒杀记录表

```sql
CREATE TABLE `user_seckill_record` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id` bigint unsigned NOT NULL COMMENT '用户ID',
  `activity_id` bigint unsigned NOT NULL COMMENT '活动ID',
  `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
  `order_id` bigint unsigned DEFAULT NULL COMMENT '关联订单ID',
  `record_status` tinyint NOT NULL DEFAULT 1 COMMENT '状态：1-占位中，2-已下单，3-已取消，4-已释放',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_goods` (`user_id`, `seckill_goods_id`),
  KEY `idx_activity_id` (`activity_id`),
  KEY `idx_order_id` (`order_id`),
  KEY `idx_record_status` (`record_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户秒杀记录表';
```

### 10.6 库存流水表

```sql
CREATE TABLE `stock_log` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `seckill_goods_id` bigint unsigned NOT NULL COMMENT '秒杀商品ID',
  `order_no` varchar(64) DEFAULT NULL COMMENT '关联订单号',
  `change_type` tinyint NOT NULL COMMENT '变更类型：1-初始化，2-扣减，3-回补，4-补偿',
  `change_count` int NOT NULL COMMENT '变更数量',
  `before_stock` int unsigned NOT NULL COMMENT '变更前库存',
  `after_stock` int unsigned NOT NULL COMMENT '变更后库存',
  `biz_no` varchar(64) DEFAULT NULL COMMENT '业务流水号',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_seckill_goods_id` (`seckill_goods_id`),
  KEY `idx_order_no` (`order_no`),
  KEY `idx_change_type` (`change_type`),
  KEY `idx_biz_no` (`biz_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存流水表';
```

---

## 11. 初始化测试数据示例

```sql
INSERT INTO product (id, product_name, product_title, original_price, product_status, cover_image)
VALUES
(1001, 'Apple iPhone 16', 'A18 芯片，适合秒杀演示', 6999.00, 1, 'https://example.com/iphone16.jpg'),
(1002, 'Xiaomi Pad 7', '高性价比平板', 2499.00, 1, 'https://example.com/pad7.jpg');

INSERT INTO seckill_activity (id, activity_name, activity_desc, start_time, end_time, activity_status)
VALUES
(2001, '618 秒杀专场', '演示环境秒杀活动', '2026-06-18 20:00:00', '2026-06-18 22:00:00', 1);

INSERT INTO seckill_goods (
  id, activity_id, product_id, seckill_price, seckill_stock, available_stock,
  limit_per_user, goods_status, version, start_time, end_time
) VALUES
(3001, 2001, 1001, 4999.00, 100, 100, 1, 1, 0, '2026-06-18 20:00:00', '2026-06-18 22:00:00'),
(3002, 2001, 1002, 1799.00, 50, 50, 1, 1, 0, '2026-06-18 20:00:00', '2026-06-18 22:00:00');
```

---

## 12. 典型 SQL 示例

### 12.1 查询当前可参与的秒杀商品

```sql
SELECT
  sg.id,
  sg.activity_id,
  sg.product_id,
  sg.seckill_price,
  sg.available_stock,
  sg.limit_per_user,
  sg.start_time,
  sg.end_time
FROM seckill_goods sg
JOIN seckill_activity sa ON sa.id = sg.activity_id
JOIN product p ON p.id = sg.product_id
WHERE sa.activity_status = 2
  AND p.product_status = 1
  AND NOW() BETWEEN sg.start_time AND sg.end_time;
```

### 12.2 条件更新扣库存

```sql
UPDATE seckill_goods
SET available_stock = available_stock - 1,
    update_time = NOW()
WHERE id = 3001
  AND start_time <= NOW()
  AND end_time >= NOW()
  AND available_stock > 0;
```

### 12.3 乐观锁扣库存

```sql
UPDATE seckill_goods
SET available_stock = available_stock - 1,
    version = version + 1,
    update_time = NOW()
WHERE id = 3001
  AND available_stock > 0
  AND version = 0;
```

### 12.4 查询用户是否已抢购过某商品

```sql
SELECT id, user_id, seckill_goods_id, record_status
FROM user_seckill_record
WHERE user_id = 90001
  AND seckill_goods_id = 3001;
```

### 12.5 查询某活动的成功订单数

```sql
SELECT activity_id, COUNT(*) AS order_count
FROM seckill_order
WHERE activity_id = 2001
  AND order_status IN (1, 2)
GROUP BY activity_id;
```

---

## 13. 面试答辩时可以怎么概括这套设计

可以用下面这段话来总结：

> 这套秒杀数据库设计把“基础商品”“秒杀活动”“活动商品”“订单”“用户防重记录”“库存流水”六类职责拆开了。核心思想是：
> - 用 `seckill_goods` 表管理秒杀专属价格和库存
> - 用 `user_seckill_record` 的唯一索引防止重复下单
> - 用条件更新或乐观锁在数据库层防止超卖
> - 用 `stock_log` 记录库存变化轨迹
> - 数据库负责最终正确性，Redis 和 MQ 负责抗高并发

---

## 14. 结论

这份数据库设计的重点，不是表数量多，而是职责边界清晰：

1. `product` 负责商品主数据。
2. `seckill_activity` 负责活动本身。
3. `seckill_goods` 负责秒杀配置和库存。
4. `seckill_order` 负责交易结果。
5. `user_seckill_record` 负责防重与占位。
6. `stock_log` 负责库存审计与排障。

对于秒杀系统来说，真正重要的不是“字段够不够全”，而是：

- 是否把秒杀库存独立出来
- 是否有数据库层唯一约束兜底
- 是否有数据库层防超卖机制
- 是否为 Redis + MQ 架构演进留好了空间

如果你把这份设计真正吃透，后面继续往 Spring Boot 项目里落代码时，很多 Service、Mapper、事务、Redis 预扣、MQ 建单的设计都会顺很多。
