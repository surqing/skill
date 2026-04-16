# 秒杀下单接口压测报告（v2）

## 1. 报告信息

| 项目 | 内容 |
|------|------|
| 报告名称 | 秒杀下单接口压测报告（v2） |
| 接口 | `POST /api/v2/seckill/goods/{id}/purchase` |
| 测试日期 | 2026-04-15 |
| 测试版本 | v2 |
| 测试目标 | 验证高并发下库存扣减、防超卖、业务失败返回和延迟表现 |
| 测试工具 | `pyburst.py` |

## 2. 测试命令

```bash
python pyburst.py \
  --goods-id 3001 \
  --requests 12000 \
  --concurrency 2400 \
  --base-url http://192.168.1.94:8080 \
  --start-user-id 9000 \
  --api-version v2
```

说明：

1. `apiVersion=v2`
2. `goodsId=3001`
3. 总请求数 `12000`
4. 并发数 `2400`
5. 服务地址 `http://192.168.1.94:8080`
6. 场景 `unique`，即每个请求使用不同用户和不同 `clientRequestId`
7. 起始用户 ID `9000`
8. `clientRequestPrefix=burst-20260415194153`
9. 超时参数 `timeout=8.0s`
10. 预热开关 `warmup=True`

## 3. 预热与压测前商品快照

```text
warmup: ok goodsId=3001 availableStock=100
before: goodsId=3001 availableStock=100 seckillStock=100 canPurchase=True reason=None
```

| 指标 | 值 |
|------|------|
| 秒杀商品 ID | `3001` |
| 秒杀总库存 | `100` |
| 压测前可用库存 | `100` |
| 是否可购买 | `true` |
| 不可购买原因 | `null` |

## 4. 压测结果原始摘要

```text
=== purchase burst summary (unique) ===
expected requests: 12000
collected responses: 12000
api success count(code=0): 100
api failure count(code!=0): 11900
network error count: 0
malformed response count: 0
unique orderId count: 100
unique orderNo count: 100
duration(ms): 12895
throughput(req/s): 930.58
latency avg(ms): 2333.59
latency p50(ms): 2086.31
latency p95(ms): 4058.12
latency p99(ms): 4497.09
latency max(ms): 4796.65
http status count:
  200: 12000
api code count:
  0: 100
  20002: 11900
api message count:
  success: 100
  库存不足: 11900
=== summary end ===
```

## 5. 核心指标

| 指标 | 值 |
|------|------|
| 期望请求数 | `12000` |
| 实际采集响应数 | `12000` |
| 业务成功数 | `100` |
| 业务失败数 | `11900` |
| 网络错误数 | `0` |
| 响应解析异常数 | `0` |
| 唯一订单 ID 数 | `100` |
| 唯一订单号数 | `100` |
| 压测总耗时 | `12895 ms` |
| 吞吐量 | `930.58 req/s` |
| 平均延迟 | `2333.59 ms` |
| P50 延迟 | `2086.31 ms` |
| P95 延迟 | `4058.12 ms` |
| P99 延迟 | `4497.09 ms` |
| 最大延迟 | `4796.65 ms` |

## 6. HTTP 状态码分布

| HTTP 状态码 | 数量 | 说明 |
|------|------|------|
| `200` | `12000` | 所有请求均被服务端正常处理，业务结果通过响应体 `code` 表达 |

## 7. 业务响应码分布

| 业务码 | 文案 | 数量 | 说明 |
|------|------|------|------|
| `0` | `success` | `100` | 成功创建订单 |
| `20002` | `库存不足` | `11900` | 库存售罄后返回业务失败 |

## 8. 压测后商品快照

```text
after: goodsId=3001 availableStock=0 seckillStock=100 canPurchase=False reason=库存不足
```

| 指标 | 值 |
|------|------|
| 秒杀商品 ID | `3001` |
| 秒杀总库存 | `100` |
| 压测后可用库存 | `0` |
| 是否可购买 | `false` |
| 不可购买原因 | `库存不足` |

## 9. 结果分析

### 9.1 正确性结论

本轮压测中：

1. 压测前可用库存为 `100`。
2. 最终成功订单数为 `100`。
3. 唯一订单 ID 数为 `100`。
4. 唯一订单号数为 `100`。
5. 压测后可用库存为 `0`。
6. 所有剩余请求返回 `20002 库存不足`。

因此，从本轮结果看，v2 接口在该压测条件下没有出现超卖。

### 9.2 HTTP 语义结论

本轮所有请求 HTTP 状态码均为 `200`，业务失败通过响应体 `code` 表示。

### 9.3 性能观察

本轮压测吞吐量为 `930.58 req/s`，P95 延迟为 `4058.12 ms`，P99 延迟为 `4497.09 ms`。

## 10. 对比说明（相对同日 v1 复测）

参考同日报告 `purchase_burst_2026-04-15_v1_sync_transaction.md` 的 `v0.2` 结果：

1. v2 吞吐量 `930.58 req/s`，低于 v1 的 `1243.07 req/s`。
2. v2 P95 `4058.12 ms`，高于 v1 的 `3153.14 ms`。
3. v2 与 v1 的正确性结果一致，成功订单均为 `100`，压测后可用库存均为 `0`。

## 11. 变更记录

| 日期 | 版本 | 变更内容 |
|------|------|------|
| 2026-04-15 | v0.1 | 记录 `goodsId=3001` 在 `12000` 请求、`2400` 并发下的 v2 接口压测结果（含 warmup） |
