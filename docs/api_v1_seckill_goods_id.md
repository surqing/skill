# 秒杀商品详情接口文档

## 1. 文档信息

| 项目 | 内容 |
|------|------|
| 文档名称 | 秒杀商品详情接口文档 |
| 接口名称 | 查询秒杀商品详情 |
| 请求路径 | `GET /api/v1/seckill/goods/{id}` |
| 所属模块 | 秒杀商品 |
| 当前状态 | 已实现基础查询版本，已接入统一响应格式 |
| 维护方式 | 随接口开发持续增删和完善 |
| 首次创建日期 | 2026-04-14 |

## 2. 文档维护约定

这份文档用于持续记录 `/api/v1/seckill/goods/{id}` 接口的演进过程。

当前先基于仓库中的真实实现进行落地，后续如果接口出现以下变化，统一在本文件上继续更新：

1. 返回字段从 `seckill_goods` 单表扩展为聚合商品、活动等更多展示信息。
2. 新增鉴权、缓存、限流、灰度、埋点等非功能性约束。
3. 新增参数校验、错误码、异常处理规范。
4. 接口语义、状态流转、可售规则发生变化。

## 3. 接口概览

| 项目 | 说明 |
|------|------|
| 接口目标 | 根据秒杀商品 ID 查询秒杀商品详情 |
| 请求方法 | `GET` |
| 请求路径 | `/api/v1/seckill/goods/{id}` |
| 当前实现入口 | `SeckillGoodsController#getById` |
| 当前查询方式 | 通过 `SeckillGoodsService#getById` 查询 `seckill_goods` 表 |
| 成功响应 | 返回 `ApiResponse<SeckillGoodsDO>` |
| 失败响应 | 返回统一错误结构 `ApiResponse<Void>` |

## 4. 当前实现说明

### 4.1 已实现能力

当前接口已经具备以下能力：

1. 根据路径参数中的秒杀商品 ID 查询单条秒杀商品记录。
2. 当记录存在时，返回统一成功响应 `ApiResponse.success(goods)`。
3. 当记录不存在时，抛出业务异常并返回统一错误响应。
4. 当路径参数类型不匹配时，由全局异常处理器返回统一 `400` 错误结构。

### 4.2 当前版本边界

当前接口仍处于基础版本，行为边界如下：

1. 当前返回的是 `seckill_goods` 单表字段，不包含商品名称、商品标题、封面图、活动名称等扩展展示信息。
2. 当前虽然已经统一包装为 `ApiResponse<T>`，但 `data` 仍然是 `SeckillGoodsDO`，尚未抽离专门的响应 DTO。
3. 当前未对 `id` 做显式的数值范围校验，控制器仅按 `Long` 类型接收路径参数。
4. 当前未增加登录态、签名、权限或防刷要求。
5. 当前接口不校验商品是否“进行中”才可查询，只要数据库中存在该记录即可返回。

## 5. 请求说明

### 5.1 请求方式

- Method: `GET`
- Path: `/api/v1/seckill/goods/{id}`
- Content-Type: 无请求体
- Accept: `application/json`

### 5.2 路径参数

| 参数名 | 类型 | 必填 | 示例 | 说明 |
|------|------|------|------|------|
| `id` | `Long` | 是 | `3001` | 秒杀商品主键 ID，对应表 `seckill_goods.id` |

### 5.3 请求头

当前版本无强制业务请求头要求。

### 5.4 查询参数

当前版本无查询参数。

### 5.5 请求体

当前版本无请求体。

## 6. 响应说明

### 6.1 成功响应

当秒杀商品存在时，接口返回 HTTP `200 OK`，响应体为统一结构：

```json
{
  "code": 0,
  "message": "success",
  "data": {}
}
```

### 6.2 顶层响应字段

| 字段名 | 类型 | 说明 |
|------|------|------|
| `code` | `Integer` | 业务响应码，成功时固定为 `0` |
| `message` | `String` | 响应描述，成功时固定为 `success` |
| `data` | `Object` / `null` | 成功时为秒杀商品详情对象，失败时通常为 `null` |

### 6.3 `data` 字段说明

当查询成功时，`data` 对应 `SeckillGoodsDO`，字段如下：

| 字段名 | 类型 | 来源字段 | 说明 |
|------|------|------|------|
| `id` | `Long` | `seckill_goods.id` | 秒杀商品主键 ID |
| `activityId` | `Long` | `seckill_goods.activity_id` | 所属秒杀活动 ID |
| `productId` | `Long` | `seckill_goods.product_id` | 关联商品 ID |
| `seckillPrice` | `BigDecimal` | `seckill_goods.seckill_price` | 秒杀价格 |
| `seckillStock` | `Integer` | `seckill_goods.seckill_stock` | 秒杀总库存 |
| `availableStock` | `Integer` | `seckill_goods.available_stock` | 当前可用库存 |
| `limitPerUser` | `Integer` | `seckill_goods.limit_per_user` | 单用户限购数量 |
| `goodsStatus` | `Integer` | `seckill_goods.goods_status` | 秒杀商品状态 |
| `version` | `Integer` | `seckill_goods.version` | 乐观锁版本号 |
| `startTime` | `LocalDateTime` | `seckill_goods.start_time` | 秒杀开始时间 |
| `endTime` | `LocalDateTime` | `seckill_goods.end_time` | 秒杀结束时间 |
| `createTime` | `LocalDateTime` | `seckill_goods.create_time` | 创建时间 |
| `updateTime` | `LocalDateTime` | `seckill_goods.update_time` | 更新时间 |

### 6.4 `goodsStatus` 枚举说明

当前状态含义来源于数据库表设计：

| 值 | 含义 |
|------|------|
| `1` | 待开始 |
| `2` | 进行中 |
| `3` | 已结束 |
| `4` | 下线 |

### 6.5 失败响应

当前接口已接入 `GlobalExceptionHandler`，失败时也返回统一结构：

```json
{
  "code": 20001,
  "message": "秒杀商品不存在",
  "data": null
}
```

当根据 `id` 未查询到秒杀商品时：

1. 控制器抛出 `BizException(ErrorCode.GOODS_NOT_FOUND, HttpStatus.NOT_FOUND)`。
2. 全局异常处理器统一封装为 `ApiResponse<Void>`。
3. HTTP 状态码为 `404 Not Found`，业务码为 `20001`，错误信息为 `秒杀商品不存在`。

## 7. 响应示例

### 7.1 请求示例

```bash
curl -X GET "http://localhost:8080/api/v1/seckill/goods/3001"
```

### 7.2 成功响应示例

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 3001,
    "activityId": 2001,
    "productId": 1001,
    "seckillPrice": 4999.00,
    "seckillStock": 100,
    "availableStock": 100,
    "limitPerUser": 1,
    "goodsStatus": 2,
    "version": 0,
    "startTime": "2026-04-14T10:00:00",
    "endTime": "2026-04-14T12:00:00",
    "createTime": "2026-04-14T09:50:00",
    "updateTime": "2026-04-14T09:50:00"
  }
}
```

说明：

1. 上述示例用于展示当前接口返回结构。
2. 实际时间值取决于具体环境中的数据库记录。
3. 当前 `data` 中的字段均来自 `seckill_goods` 表，不包含商品基础信息和活动扩展信息。

### 7.3 失败响应示例

请求：

```bash
curl -X GET "http://localhost:8080/api/v1/seckill/goods/999999"
```

语义结果：

```http
HTTP/1.1 404 Not Found
Content-Type: application/json
```

响应体：

```json
{
  "code": 20001,
  "message": "秒杀商品不存在",
  "data": null
}
```

### 7.4 参数类型错误示例

请求：

```bash
curl -X GET "http://localhost:8080/api/v1/seckill/goods/abc"
```

语义结果：

```http
HTTP/1.1 400 Bad Request
Content-Type: application/json
```

响应体：

```json
{
  "code": 400,
  "message": "请求参数类型错误",
  "data": null
}
```

## 8. 状态码说明

### 8.1 HTTP 状态码

| HTTP 状态码 | 含义 | 当前是否已实现 |
|------|------|------|
| `200` | 查询成功 | 是 |
| `400` | 路径参数类型错误等请求异常 | 是 |
| `404` | 秒杀商品不存在 | 是 |
| `500` | 系统内部异常 | 是 |

### 8.2 业务响应码

| 业务码 | 文案 | 触发场景 | 当前是否可能由本接口返回 |
|------|------|------|------|
| `0` | `success` | 查询成功 | 是 |
| `20001` | `秒杀商品不存在` | 根据 `id` 未查询到记录 | 是 |
| `400` | `请求参数类型错误` | 路径参数无法转换为 `Long` | 是 |
| `500` | `系统内部异常` | 未被单独处理的系统异常 | 是 |

说明：

1. 当前项目虽然定义了 `INVALID_PARAM(10001)` 和 `INTERNAL_ERROR(90001)`，但这个接口的全局异常处理器对部分通用异常仍直接返回 `400` 和 `500`。
2. 后续如果你们统一收口通用异常的业务码，这一节需要继续同步更新。

## 9. 数据来源与实现链路

当前版本的实现链路如下：

1. `SeckillGoodsController#getById(Long id)` 接收请求。
2. `SeckillGoodsService#getById(Long id)` 执行业务调用。
3. `SeckillGoodsMapper#selectById(Long id)` 查询数据库。
4. 查到数据后通过 `ApiResponse.success(goods)` 返回统一成功结构。
5. 查不到数据时抛出 `BizException`，由 `GlobalExceptionHandler` 返回统一错误结构。
6. MyBatis XML 从 `seckill_goods` 表按主键 `id` 查询字段并映射为 `SeckillGoodsDO`。

当前 SQL 等价逻辑如下：

```sql
SELECT
    id,
    activity_id,
    product_id,
    seckill_price,
    seckill_stock,
    available_stock,
    limit_per_user,
    goods_status,
    version,
    start_time,
    end_time,
    create_time,
    update_time
FROM seckill_goods
WHERE id = ?
```

## 10. 后续演进建议

以下内容建议在接口继续开发时逐步补齐，并同步回写到本文件：

1. 是否补充商品维度展示字段，例如：
   `productName`、`productTitle`、`originalPrice`、`coverImage`。
2. 是否补充活动维度展示字段，例如：
   `activityName`、`activityStatus`、`activityStartTime`、`activityEndTime`。
3. 是否补充可售状态判定字段，例如：
   `canSeckill`、`statusText`、`remainingSeconds`。
4. 是否增加参数校验规则，例如：
   `id > 0`、非法路径参数返回统一错误码。
5. 是否增加鉴权、限流、缓存命中说明。
6. 是否补充完整错误码文档和异常响应示例。
7. 是否将 `SeckillGoodsDO` 替换为专门的接口响应 DTO，避免直接暴露领域对象。

## 11. 变更记录

| 日期 | 版本 | 变更内容 |
|------|------|------|
| 2026-04-14 | v0.1 | 创建接口文档，基于当前代码实现补齐基础版本说明、请求定义、响应字段、状态码和后续演进框架 |
| 2026-04-14 | v0.2 | 根据最新代码更新为统一响应格式，补充全局异常处理后的错误响应结构、业务码和参数类型错误示例 |
