# 秒杀下单接口文档

## 1. 文档信息

| 项目 | 内容 |
|------|------|
| 文档名称 | 秒杀下单接口文档 |
| 接口名称 | 秒杀商品抢购下单 |
| 请求路径 | `POST /api/v1/seckill/goods/{id}/purchase` |
| 所属模块 | 秒杀商品 |
| 当前状态 | 已实现同步事务版 v1，已接入统一响应格式与请求幂等 |
| 维护方式 | 随接口开发持续增删和完善 |
| 首次创建日期 | 2026-04-15 |

## 2. 接口概览

| 项目 | 说明 |
|------|------|
| 接口目标 | 对指定秒杀商品发起一次抢购请求并创建订单 |
| 请求方法 | `POST` |
| 请求路径 | `/api/v1/seckill/goods/{id}/purchase` |
| 当前实现入口 | `SeckillGoodsController#purchase` |
| 成功响应 | 返回 `ApiResponse<SeckillPurchaseResponseVO>` |
| 失败响应 | 返回统一错误结构 `ApiResponse<Void>` |
| 幂等机制 | 依赖 `clientRequestId` + 用户维度记录判断重试 |

## 3. 当前实现说明

### 3.1 已实现能力

当前接口已经具备以下能力：

1. 校验秒杀商品是否存在。
2. 校验当前仅支持单件抢购，即 `purchaseQuantity` 必须为 `1`。
3. 校验商品状态、活动状态、时间窗口、库存状态。
4. 通过 `user_seckill_record` 防止同一用户对同一秒杀商品重复抢购。
5. 支持基于 `clientRequestId` 的请求幂等重试。
6. 成功后在一个事务内完成占位、防重、扣库存、建订单、写库存流水、更新抢购记录。

### 3.2 当前版本边界

当前接口仍是同步事务版，边界如下：

1. 当前只支持单件抢购，不支持一次买多件。
2. 当前限购逻辑依赖“一人一商品只允许成功一次”的业务模型，不是通用累计限购模型。
3. 当前未接入登录态和鉴权，`userId` 仍由请求体直接传入。
4. 当前未接入 Redis 预扣库存、消息队列异步下单等高并发增强链路。

## 4. 请求说明

### 4.1 请求方式

- Method: `POST`
- Path: `/api/v1/seckill/goods/{id}/purchase`
- Content-Type: `application/json`
- Accept: `application/json`

### 4.2 路径参数

| 参数名 | 类型 | 必填 | 示例 | 说明 |
|------|------|------|------|------|
| `id` | `Long` | 是 | `3001` | 秒杀商品 ID，对应 `seckill_goods.id` |

### 4.3 请求体字段

| 字段名 | 类型 | 必填 | 示例 | 说明 |
|------|------|------|------|------|
| `userId` | `Long` | 是 | `9001` | 用户 ID |
| `purchaseQuantity` | `Integer` | 是 | `1` | 购买数量，当前版本仅允许为 `1` |
| `clientRequestId` | `String` | 是 | `purchase-9001-3001-001` | 客户端请求幂等号，同一次请求重试时必须保持不变 |

### 4.4 请求体校验规则

| 字段名 | 校验规则 | 失败说明 |
|------|------|------|
| `userId` | `@NotNull` | 用户 ID 不能为空 |
| `purchaseQuantity` | `@NotNull` + `@Min(1)` | 购买数量不能为空，且至少为 `1` |
| `purchaseQuantity` | 业务校验必须等于 `1` | 当前仅支持单件抢购 |
| `clientRequestId` | `@NotBlank` + service 层非空校验 | 请求幂等号不能为空 |

## 5. 响应说明

### 5.1 成功响应结构

```json
{
  "code": 0,
  "message": "success",
  "data": {}
}
```

### 5.2 顶层字段

| 字段名 | 类型 | 说明 |
|------|------|------|
| `code` | `Integer` | 业务响应码，成功时固定为 `0` |
| `message` | `String` | 响应描述，成功时固定为 `success` |
| `data` | `Object` / `null` | 成功时为下单结果，失败时通常为 `null` |

### 5.3 成功响应 `data` 字段

| 字段名 | 类型 | 示例 | 说明 |
|------|------|------|------|
| `orderNo` | `String` | `SK20260415123000ABCDEF1234` | 业务订单号 |
| `orderId` | `Long` | `1` | 订单主键 ID |
| `orderStatus` | `Integer` | `1` | 当前订单状态，现阶段成功下单后固定为 `1` |

### 5.4 `orderStatus` 说明

当前订单状态含义来源于表设计：

| 值 | 含义 |
|------|------|
| `1` | 待支付 |
| `2` | 已支付 |
| `3` | 已取消 |
| `4` | 已超时关闭 |

### 5.5 失败响应结构

```json
{
  "code": 20002,
  "message": "库存不足",
  "data": null
}
```

## 6. 幂等语义说明

### 6.1 同一请求重试

如果以下条件同时满足：

1. `userId` 相同
2. 秒杀商品 `id` 相同
3. `clientRequestId` 相同
4. 首次请求已经成功创建订单

那么再次请求会直接返回已有订单信息，而不是再次扣库存和创建新订单。

### 6.2 不同请求重复抢购

如果以下条件满足：

1. `userId` 相同
2. 秒杀商品 `id` 相同
3. `clientRequestId` 不同

则会判定为重复抢购，返回：

```json
{
  "code": 30001,
  "message": "请勿重复抢购",
  "data": null
}
```

### 6.3 重试过快的场景

如果首次请求已经写入占位记录，但订单尚未完成创建，此时携带相同 `clientRequestId` 的重试请求可能返回：

```json
{
  "code": 30003,
  "message": "重复请求，请勿重复提交",
  "data": null
}
```

## 7. 本地测试前置条件

### 7.1 服务端口

当前应用默认监听：

```text
http://localhost:8080
```

### 7.2 本地基础依赖

项目中已提供 Docker Compose，默认包括：

1. MySQL，映射端口 `8001`
2. Redis，映射端口 `8002`
3. RabbitMQ，映射端口 `8003` 和管理端口 `8004`

### 7.3 测试数据要求

要测试 `purchase` 接口，至少要保证数据库里存在一条可抢购的秒杀商品数据。

项目自带的示例数据里可直接使用：

| 字段 | 示例值 |
|------|------|
| 秒杀商品 ID | `3001` |
| 活动 ID | `2001` |
| 商品 ID | `1001` |
| 秒杀价 | `4999.00` |
| 可用库存 | `100` |
| 单人限购 | `1` |
| 商品状态 | `2` |
| 活动状态 | `2` |

说明：

1. `data-mysql.sql` 中已经准备了 `3001` 和 `3002` 两条秒杀商品示例数据。
2. 但当前 `application-local.yaml` 配置里 `spring.sql.init.mode=never`，所以这些 SQL 默认不会自动导入。
3. 如果你本地数据库还是空的，需要先手动执行 `schema-mysql.sql` 和 `data-mysql.sql`。
4. 如果你的库是在 `client_request_id` 字段加入之前创建的，还需要额外执行 [2026-04-15_purchase_idempotency_upgrade.sql](H:/Offer/Project/seckill/docs/database/2026-04-15_purchase_idempotency_upgrade.sql:1)。

## 8. 如何构造请求测试

### 8.1 最小可用请求体

```json
{
  "userId": 9001,
  "purchaseQuantity": 1,
  "clientRequestId": "purchase-9001-3001-001"
}
```

### 8.2 Linux/macOS/Git Bash `curl` 示例

```bash
curl -X POST "http://localhost:8080/api/v1/seckill/goods/3001/purchase" \
  -H "Content-Type: application/json" \
  -d '{
    "userId": 9001,
    "purchaseQuantity": 1,
    "clientRequestId": "purchase-9001-3001-001"
  }'
```

### 8.3 Windows PowerShell `curl.exe` 示例

PowerShell 里不要使用 `\"` 来转义 JSON 双引号，否则服务端会收到非法 JSON，甚至 `curl.exe` 会把 JSON 拆成多个 URL 参数。

推荐使用单引号包住整段 JSON：

```powershell
curl.exe -X POST "http://localhost:8080/api/v1/seckill/goods/3001/purchase" `
  -H "Content-Type: application/json" `
  --data-raw '{ "userId": 9002, "purchaseQuantity": 1, "clientRequestId": "purchase-9002-3001-001" }'
```

如果你已经用 `9001` 成功测试过一次，再测首次成功流程时建议换一个新的 `userId`，例如 `9002`、`9003`。

### 8.4 Windows PowerShell `Invoke-RestMethod` 示例

```powershell
$body = @{
  userId = 9002
  purchaseQuantity = 1
  clientRequestId = "purchase-9002-3001-001"
} | ConvertTo-Json

Invoke-RestMethod `
  -Uri "http://localhost:8080/api/v1/seckill/goods/3001/purchase" `
  -Method Post `
  -ContentType "application/json" `
  -Body $body
```

说明：

1. 库存不足、重复抢购、活动不可用等可预期业务结果会返回 HTTP `200`，需要通过响应体里的 `code` 判断业务成功失败。
2. `Invoke-RestMethod` 遇到 `400`、`404`、`500` 这类非 2xx HTTP 状态码时会直接抛异常。
3. 如果你想查看非 2xx 响应体，可以使用下面的 `try/catch` 写法：

```powershell
try {
  Invoke-RestMethod `
    -Uri "http://localhost:8080/api/v1/seckill/goods/3001/purchase" `
    -Method Post `
    -ContentType "application/json" `
    -Body $body
} catch {
  $reader = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream())
  $reader.ReadToEnd()
}
```

### 8.5 Postman 构造方式

1. Method 选择 `POST`
2. URL 填 `http://localhost:8080/api/v1/seckill/goods/3001/purchase`
3. Header 增加 `Content-Type: application/json`
4. Body 选择 `raw` + `JSON`
5. 请求体填入：

```json
{
  "userId": 9002,
  "purchaseQuantity": 1,
  "clientRequestId": "purchase-9002-3001-001"
}
```

### 8.6 幂等重试测试方式

你可以按下面两步测试幂等：

1. 先发送一次请求，记录返回的 `orderId` / `orderNo`
2. 保持 `userId`、商品 ID、`clientRequestId` 全部不变，再发一次相同请求

预期：

1. 第二次请求不会再次创建新订单
2. 第二次请求会返回与第一次相同的订单信息

### 8.7 重复抢购测试方式

你可以按下面两步测试重复抢购判定：

1. 第一次请求：

```json
{
  "userId": 9001,
  "purchaseQuantity": 1,
  "clientRequestId": "purchase-9001-3001-001"
}
```

2. 第二次请求改成新的 `clientRequestId`：

```json
{
  "userId": 9001,
  "purchaseQuantity": 1,
  "clientRequestId": "purchase-9001-3001-002"
}
```

预期会返回 `30001`，表示这不是同一请求重试，而是业务层面的重复抢购。

## 9. 响应示例

### 9.1 成功响应示例

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "orderNo": "SK20260415123000ABCDEF1234",
    "orderId": 1,
    "orderStatus": 1
  }
}
```

### 9.2 相同 `clientRequestId` 重试成功示例

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "orderNo": "SK20260415123000ABCDEF1234",
    "orderId": 1,
    "orderStatus": 1
  }
}
```

### 9.3 商品不存在示例

请求：

```bash
curl -X POST "http://localhost:8080/api/v1/seckill/goods/999999/purchase" \
  -H "Content-Type: application/json" \
  -d '{
    "userId": 9001,
    "purchaseQuantity": 1,
    "clientRequestId": "purchase-9001-999999-001"
  }'
```

响应：

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

```json
{
  "code": 20001,
  "message": "秒杀商品不存在",
  "data": null
}
```

### 9.4 请求参数校验失败示例

请求：

```json
{
  "userId": 9001,
  "purchaseQuantity": 1,
  "clientRequestId": ""
}
```

响应：

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```json
{
  "code": 10001,
  "message": "clientRequestId 请求幂等号不能为空",
  "data": null
}
```

### 9.5 不支持多件抢购示例

请求：

```json
{
  "userId": 9001,
  "purchaseQuantity": 2,
  "clientRequestId": "purchase-9001-3001-003"
}
```

响应：

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```json
{
  "code": 10004,
  "message": "当前仅支持单件抢购",
  "data": null
}
```

### 9.6 JSON 格式错误示例

如果在 PowerShell 中错误地使用了类似下面的写法：

```powershell
curl.exe -X POST "http://localhost:8080/api/v1/seckill/goods/3001/purchase" `
  -H "Content-Type: application/json" `
  -d "{ \"userId\": 9001, \"purchaseQuantity\": 1, \"clientRequestId\": \"purchase-9001-3001-001\" }"
```

服务端实际收到的 JSON 可能不是合法 JSON。当前接口会返回：

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

```json
{
  "code": 10001,
  "message": "请求体 JSON 格式错误",
  "data": null
}
```

### 9.7 库存不足示例

```json
{
  "code": 20002,
  "message": "库存不足",
  "data": null
}
```

对应 HTTP 状态：

```http
HTTP/1.1 200 OK
```

### 9.8 重复抢购示例

```json
{
  "code": 30001,
  "message": "请勿重复抢购",
  "data": null
}
```

对应 HTTP 状态：

```http
HTTP/1.1 200 OK
```

### 9.9 重复请求示例

```json
{
  "code": 30003,
  "message": "重复请求，请勿重复提交",
  "data": null
}
```

对应 HTTP 状态：

```http
HTTP/1.1 200 OK
```

## 10. 状态码说明

### 10.1 HTTP 状态码

| HTTP 状态码 | 含义 | 当前是否已实现 |
|------|------|------|
| `200` | 请求被服务端正常处理，业务成功或业务失败都通过响应体 `code` 表达 | 是 |
| `400` | 请求格式错误、参数校验失败、参数类型错误 | 是 |
| `404` | 秒杀商品不存在 | 是 |
| `500` | 系统内部异常 | 是 |

### 10.2 业务响应码

| 业务码 | 文案 | HTTP 状态码 | 说明 |
|------|------|------|------|
| `0` | `success` | `200` | 下单成功，或相同请求幂等返回已有订单 |
| `10001` | `请求参数非法` | `400` | Bean Validation 失败时的统一错误码 |
| `10003` | `请求参数类型错误` | `400` | 路径参数类型不匹配 |
| `10004` | `当前仅支持单件抢购` | `400` | `purchaseQuantity != 1` |
| `10005` | `请求幂等号不能为空` | `400` | `clientRequestId` 为空 |
| `20001` | `秒杀商品不存在` | `404` | 商品 ID 不存在 |
| `20002` | `库存不足` | `200` | 库存不足或扣减失败 |
| `20003` | `商品当前已下架` | `200` | 商品状态不可售 |
| `20004` | `活动未开始` | `200` | 当前时间早于活动开始时间 |
| `20005` | `活动已结束` | `200` | 当前时间晚于活动结束时间 |
| `20006` | `秒杀商品当前不可用` | `200` | 秒杀商品状态不为进行中 |
| `20007` | `秒杀活动当前不可用` | `200` | 活动状态不为进行中 |
| `20010` | `活动时间配置异常` | `200` | 活动时间字段异常 |
| `30001` | `请勿重复抢购` | `200` | 同一用户同一商品，使用了不同请求幂等号再次下单 |
| `30002` | `已超过单人限购数量` | `200` | 超过单人限购 |
| `30003` | `重复请求，请勿重复提交` | `200` | 相同请求幂等号重试过快，订单尚未完成 |
| `30004` | `用户抢购记录状态异常` | `500` | 幂等恢复时发现记录状态异常 |
| `40001` | `订单创建失败` | `500` | 写订单失败 |
| `50001` | `库存扣减失败` | `500` | 扣减后无法读取真实库存等链路异常 |
| `50002` | `抢购记录创建失败` | `500` | 写抢购记录失败 |
| `50003` | `抢购记录更新失败` | `500` | 更新抢购记录失败 |
| `50004` | `库存流水写入失败` | `500` | 写库存流水失败 |
| `90099` | `系统异常` | `500` | 未知系统异常 |

## 11. 实现链路

当前版本的处理链路如下：

1. 控制器接收 `POST /api/v1/seckill/goods/{id}/purchase`
2. 校验请求体字段
3. 查询秒杀商品详情
4. 校验商品状态、活动状态、活动时间和库存
5. 创建用户抢购占位记录
6. 若占位记录重复，则进入幂等恢复逻辑
7. 扣减库存
8. 查询真实剩余库存
9. 创建订单
10. 写库存流水
11. 将抢购记录更新为成功
12. 返回订单结果

## 12. 后续演进建议

1. 接入登录态，避免 `userId` 由前端直接传入。
2. 为 `purchase` 增加接口级测试和集成测试，验证真实数据库事务行为。
3. 接入 Redis 预扣库存和 MQ 异步下单，提升高并发能力。
4. 增加订单查询接口，便于前端在幂等场景下兜底确认最终订单状态。
5. 视业务需要将当前“一人一商品只能成功一次”演进为累计限购模型。

## 13. 高并发压测脚本

仓库中提供了两个面向本接口的压测脚本：

```text
scripts/seckill_purchase_burst.sh
scripts/seckill_purchase_burst.py
```

如果应用跑在另一台机器上，例如你可以通过下面的地址访问：

```text
http://192.168.1.94:8080
```

那么压测脚本也必须显式传入这个 `baseUrl`。不要使用默认的 `http://localhost:8080`，因为在 Mac 或 Windows 客户端上，`localhost` 指的是客户端本机，不是运行 Spring Boot 的服务器。

### 13.1 Python 跨平台版本

Python 版本不依赖第三方库，Windows、macOS、Linux 都可以使用。

基本用法：

```bash
python scripts/seckill_purchase_burst.py --goods-id 3002 --requests 300 --concurrency 60 --base-url http://192.168.1.94:8080 --start-user-id 900000
```

Windows PowerShell 用法：

```powershell
python .\scripts\seckill_purchase_burst.py `
  --goods-id 3002 `
  --requests 300 `
  --concurrency 60 `
  --base-url http://192.168.1.94:8080 `
  --start-user-id 900000
```

参数说明：

1. `--goods-id`：秒杀商品 ID，例如 `3002`
2. `--requests`：总请求数
3. `--concurrency`：并发线程数
4. `--base-url`：服务地址，例如 `http://192.168.1.94:8080`
5. `--start-user-id`：起始用户 ID

默认场景是 `unique`，即每个请求使用不同用户和不同 `clientRequestId`。

### 13.2 Python 版三种场景

唯一用户并发抢购：

```bash
python scripts/seckill_purchase_burst.py --goods-id 3002 --requests 300 --concurrency 60 --base-url http://192.168.1.94:8080 --scenario unique
```

同一请求幂等重试：

```bash
python scripts/seckill_purchase_burst.py --goods-id 3002 --requests 100 --concurrency 50 --base-url http://192.168.1.94:8080 --scenario same-request --start-user-id 910000
```

同一用户重复抢购：

```bash
python scripts/seckill_purchase_burst.py --goods-id 3002 --requests 100 --concurrency 50 --base-url http://192.168.1.94:8080 --scenario repeat-purchase --start-user-id 920000
```

### 13.3 Bash 版本基本用法

```bash
bash scripts/seckill_purchase_burst.sh [goodsId] [requests] [concurrency] [baseUrl] [startUserId]
```

示例：

```bash
bash scripts/seckill_purchase_burst.sh 3002 300 60 http://192.168.1.94:8080 900000
```

含义：

1. 压测秒杀商品 `3002`
2. 总请求数 `300`
3. 并发度 `60`
4. 服务地址 `http://192.168.1.94:8080`
5. 起始用户 ID `900000`

脚本默认会在压测前后调用：

```text
GET /api/v1/seckill/goods/{id}/detail
```

用于输出压测前后的库存快照。

### 13.4 默认场景：唯一用户并发抢购

默认场景是 `unique`：

```bash
bash scripts/seckill_purchase_burst.sh 3002 300 60 http://192.168.1.94:8080
```

这个场景下：

1. 每个请求使用不同的 `userId`
2. 每个请求使用不同的 `clientRequestId`
3. 主要用于观察库存扣减、成功订单数量、库存不足数量、吞吐和延迟

如果商品当前剩余库存是 `100`，发送 `300` 个不同用户请求，理想结果通常是：

1. 成功订单数接近 `100`
2. 剩余请求返回库存不足或其他失败码
3. 最终库存不应小于 `0`
4. 成功订单数不应超过可用库存

### 13.5 幂等重试场景

使用相同用户和相同 `clientRequestId` 并发请求：

```bash
BURST_SCENARIO=same-request bash scripts/seckill_purchase_burst.sh 3002 100 50 http://192.168.1.94:8080 910000
```

这个场景下：

1. 所有请求使用同一个 `userId`
2. 所有请求使用同一个 `clientRequestId`
3. 主要用于观察同一请求被并发重试时的幂等表现

预期：

1. 最多只创建一个真实订单
2. 已完成后相同请求应返回同一个订单
3. 并发过快时，部分请求可能返回 `30003 重复请求，请勿重复提交`

### 13.6 重复抢购场景

使用相同用户，但每次请求使用不同 `clientRequestId`：

```bash
BURST_SCENARIO=repeat-purchase bash scripts/seckill_purchase_burst.sh 3002 100 50 http://192.168.1.94:8080 920000
```

这个场景下：

1. 所有请求使用同一个 `userId`
2. 每个请求使用不同的 `clientRequestId`
3. 主要用于观察业务防重能力

预期：

1. 最多只创建一个真实订单
2. 其余请求应返回 `30001 请勿重复抢购`

### 13.7 Bash 版可配置环境变量

| 变量名 | 默认值 | 说明 |
|------|------|------|
| `BURST_SCENARIO` | `unique` | 压测场景，可选 `unique`、`same-request`、`repeat-purchase` |
| `PURCHASE_QUANTITY` | `1` | 购买数量，当前接口只支持 `1` |
| `CLIENT_REQUEST_PREFIX` | `burst-当前时间` | 请求幂等号前缀 |
| `CONNECT_TIMEOUT` | `2` | curl 连接超时时间，单位秒 |
| `REQUEST_TIMEOUT` | `8` | curl 单请求最大耗时，单位秒 |
| `DETAIL_SNAPSHOT` | `1` | 是否在压测前后输出商品详情快照 |

### 13.8 输出说明

脚本会输出以下关键指标：

1. 采集响应数
2. 业务成功数，即 `code=0`
3. 业务失败数，即 `code!=0`
4. 唯一订单数
5. 压测窗口耗时
6. 吞吐量
7. 延迟 P50、P95、P99、最大值
8. HTTP 状态码分布
9. 业务响应码分布
10. 业务 message 分布

重点观察：

1. `unique` 场景下，成功订单数不能超过压测前可用库存。
2. `same-request` 场景下，唯一订单数不能超过 `1`。
3. `repeat-purchase` 场景下，唯一订单数不能超过 `1`。
4. 压测后 `availableStock` 不能小于 `0`。

### 13.9 注意事项

1. 当前接口没有 reset 接口，脚本不会自动重置库存和清理订单。
2. 如果需要重复压测同一个商品，建议先手动恢复测试数据，或换一个新的秒杀商品 ID。
3. 默认 `application-local.yaml` 中 `spring.sql.init.mode=never`，本地空库需要先执行 `schema-mysql.sql` 和 `data-mysql.sql`。
4. 如果旧库没有 `client_request_id` 字段，需要先执行 [2026-04-15_purchase_idempotency_upgrade.sql](H:/Offer/Project/seckill/docs/database/2026-04-15_purchase_idempotency_upgrade.sql:1)。
5. Windows 建议使用 Git Bash 执行该脚本；如果直接用 PowerShell，建议使用前文的 `Invoke-RestMethod` 示例做单次接口验证。

## 14. 变更记录

| 日期 | 版本 | 变更内容 |
|------|------|------|
| 2026-04-15 | v0.1 | 创建 `purchase` 接口文档，补齐测试方式、请求结构、响应示例、幂等语义、错误码和本地测试前置条件 |
| 2026-04-15 | v0.2 | 修正 Windows PowerShell 下 `curl.exe` 的 JSON 请求示例，补充非 2xx 响应体查看方式和 JSON 格式错误示例 |
| 2026-04-15 | v0.3 | 补充 `scripts/seckill_purchase_burst.sh` 高并发压测脚本说明、三种压测场景和输出指标 |
| 2026-04-15 | v0.4 | 补充 `scripts/seckill_purchase_burst.py` 跨平台压测脚本说明，并强调远程服务必须显式传入 `baseUrl` |
