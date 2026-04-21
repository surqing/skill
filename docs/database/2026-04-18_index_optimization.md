# 2026-04-18 索引优化说明

本次优化以当前项目真实 SQL 为准，目标是：

1. 保留主键索引和唯一约束索引，确保数据正确性。
2. 只保留服务当前核心查询路径的索引。
3. 删除写热点表上的低收益索引，降低 `insert/update` 的维护成本。
4. 让时间窗口扫描索引更贴近当前 `where + order by` 语句。

## 调整结果

### `product`

- 保留：`PRIMARY KEY (id)`
- 删除：`idx_product_name`、`idx_product_status`
- 原因：当前应用层只通过 `product.id` 与 `seckill_goods` 关联，没有按名称或状态单独查询 `product` 的 SQL。

### `seckill_activity`

- 保留：`PRIMARY KEY (id)`
- 删除：`idx_activity_name`、`idx_activity_status`、`idx_activity_time`
- 原因：当前应用层只通过 `activity.id` 与 `seckill_goods` 关联，没有单独按活动名称、状态、时间窗口查询活动表。

### `seckill_goods`

- 保留：`PRIMARY KEY (id)`、`uk_activity_product(activity_id, product_id)`
- 删除：`idx_product_id`、`idx_goods_status_time`、`idx_activity_id`
- 替换：
  - `idx_goods_start_time(start_time)` -> `idx_goods_start_time_id(start_time, id)`
  - `idx_goods_end_time(end_time)` -> `idx_goods_end_time_id(end_time, id)`
- 原因：
  - 当前扣库存、查详情都按 `id` 走主键。
  - 活动商品唯一性由 `uk_activity_product` 负责。
  - 预热和过期扫描分别按 `start_time`、`end_time` 做范围查询，并按 `time, id` 排序，组合索引更贴近当前 SQL。
  - 当前 v2/v3 交易链路不再依赖 `goods_status` 驱动查询，因此 `(goods_status, start_time, end_time)` 收益很低。

### `seckill_order`

- 保留：`PRIMARY KEY (id)`、`uk_order_no(order_no)`
- 删除：`idx_user_id`、`idx_seckill_goods_id`、`idx_activity_id`、`idx_order_status`、`idx_user_goods`
- 原因：
  - 当前订单表真实查询只有按 `id` 和按 `order_no` 查询。
  - 一人一单的业务兜底在 `user_seckill_record`，不是靠 `seckill_order(user_id, seckill_goods_id)`。
  - 暂时没有用户订单列表、超时关单扫描等 SQL，因此不提前保留低收益索引。

### `user_seckill_record`

- 保留：`PRIMARY KEY (id)`、`uk_user_goods(user_id, seckill_goods_id)`
- 删除：`idx_activity_id`、`idx_user_client_request_id`、`idx_order_id`、`idx_record_status`
- 原因：
  - 当前核心查询是 `where user_id = ? and seckill_goods_id = ?`，唯一索引已经完全覆盖。
  - 其他几个索引当前没有被真实 SQL 使用。

### `stock_log`

- 保留：`PRIMARY KEY (id)`、`idx_order_no(order_no)`、`idx_biz_no(biz_no)`
- 删除：`idx_change_type`
- 替换：`idx_seckill_goods_id(seckill_goods_id)` -> `idx_goods_time(seckill_goods_id, create_time)`
- 原因：
  - `change_type` 区分度低，单列索引收益有限。
  - 库存流水更常见的排障方式是按商品维度看时间序列，因此 `(seckill_goods_id, create_time)` 比单列 `seckill_goods_id` 更合适。
  - `order_no`、`biz_no` 仍然保留，便于按订单号或业务流水号直接追踪链路。

## 当前索引设计原则

1. 唯一索引优先服务数据正确性，比如一人一单、订单号唯一。
2. 热点写表优先少索引，避免为了“可能以后会查”提前付出写放大成本。
3. 联合索引优先贴近真实 SQL，而不是把多个单列索引堆在一起。
4. 时间窗口扫描优先让索引顺序匹配 `where + order by`。
5. 低区分度字段如状态位，不在没有明确 SQL 需求时单独建索引。
