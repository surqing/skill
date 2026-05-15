# seckill

一个基于 Spring Boot 的秒杀服务示例项目，用于演示秒杀商品查询、同步下单、Redis 预扣库存、RabbitMQ 异步下单、请求幂等和高并发压测。

## 功能概览

- 秒杀商品基础查询与聚合详情查询。
- v1 同步事务版下单：MySQL 防重、扣库存、建订单、写库存流水在一个事务内完成。
- v2 Redis 增强版下单：Redis Lua 脚本预扣库存、用户防重和幂等恢复，随后同步落库。
- v3 Redis + RabbitMQ 异步版下单：Redis 预扣后发送 MQ，由消费者异步创建订单，并提供结果查询接口。
- 统一响应结构 `ApiResponse<T>` 与业务码枚举 `ResultCode`。
- 本地 Docker Compose 依赖：MySQL、Redis、RabbitMQ。
- 示例建表脚本、初始化数据、接口文档和压测脚本。

## 技术栈

| 类别 | 技术 |
|------|------|
| 语言 | Java 21 |
| 框架 | Spring Boot 3.5.13 |
| Web | Spring MVC |
| 数据库 | MySQL 8.0 |
| ORM | MyBatis Spring Boot Starter 3.0.5 |
| 缓存 | Redis 7 |
| 消息队列 | RabbitMQ 3 Management |
| 构建 | Maven Wrapper |
| 测试 | JUnit 5、Spring Boot Test、Testcontainers |

## 目录结构

```text
.
|-- compose.yaml                         # 本地 MySQL / Redis / RabbitMQ
|-- docs                                 # 接口、数据库、压测和面试问答文档
|-- scripts                              # 秒杀下单压测脚本
|-- src/main/java/top/surqing/seckill
|   |-- common                           # 统一响应、异常、业务码
|   |-- controller                       # v1 / v2 / v3 HTTP 接口
|   |-- domain                           # 数据表对象
|   |-- dto                              # 请求 DTO
|   |-- mapper                           # MyBatis Mapper
|   |-- mq                               # v3 RabbitMQ 配置、生产者、消费者
|   |-- schedule                         # v2 / v3 缓存预热调度
|   |-- service                          # 秒杀业务实现
|   |-- support                          # Redis 锁支持
|   `-- vo                               # 接口响应视图对象
`-- src/main/resources
    |-- application.yaml                 # 默认配置，当前默认启用 reset profile
    |-- application-local.yaml           # 本地保留数据配置
    |-- application-reset.yaml           # 本地重置数据配置
    |-- application-prod.yaml            # 生产环境示例配置
    |-- schema-mysql.sql                 # 建表脚本
    `-- data-mysql.sql                   # 示例数据
```

## 环境要求

- JDK 21
- Docker Desktop 或可用的 Docker Compose 环境
- Python 3，可选，仅运行 `scripts/seckill_purchase_burst.py` 压测脚本时需要

## 快速启动

项目默认启用 `reset` profile。应用启动时会通过 Spring Boot Docker Compose 拉起本地依赖，并执行 `schema-mysql.sql` 和 `data-mysql.sql` 重置本地数据。

Windows PowerShell：

```powershell
.\mvnw.cmd spring-boot:run
```

Linux / macOS：

```bash
./mvnw spring-boot:run
```

启动后访问健康检查：

```powershell
curl.exe "http://localhost:8080/actuator/health"
```

本地依赖端口：

| 服务 | 地址 |
|------|------|
| MySQL | `localhost:8001`，root 密码 `root`，库名 `seckill` |
| Redis | `localhost:8002` |
| RabbitMQ | `localhost:8003` |
| RabbitMQ 管理台 | `http://localhost:8004`，账号 `guest`，密码 `guest` |

也可以手动启动依赖：

```powershell
docker compose up -d
```

## Profile 说明

| Profile | 用途 | 说明 |
|------|------|------|
| `reset` | 本地演示和反复调试 | 默认启用，每次启动都会重建表并导入示例数据 |
| `local` | 本地保留数据开发 | 启用 Docker Compose，但 `spring.sql.init.mode=never`，不会自动重置数据库 |
| `prod` | 外部环境示例 | 关闭 Docker Compose，需要配置外部 MySQL、Redis、RabbitMQ |

切换到 `local` profile：

```powershell
$env:SPRING_PROFILES_ACTIVE = "local"
.\mvnw.cmd spring-boot:run
```

如果使用 `local` profile 且数据库为空，需要先执行 `src/main/resources/schema-mysql.sql` 和 `src/main/resources/data-mysql.sql`，或者先用默认 `reset` profile 启动一次完成初始化。

## 示例数据

默认初始化数据包含两个秒杀商品，可直接用于接口联调：

| 秒杀商品 ID | 商品 |
|------|------|
| `3001` | Apple iPhone 16 |
| `3002` | Xiaomi Pad 7 |

注意：`reset` profile 每次启动都会清空并重建本地数据，适合重复演示；如果需要保留订单和压测结果，请使用 `local` profile。

## API 概览

| 版本 | 接口 | 说明 |
|------|------|------|
| v1 | `GET /api/v1/seckill/goods/{id}` | 查询秒杀商品基础信息 |
| v1 | `GET /api/v1/seckill/goods/{id}/detail` | 查询秒杀商品聚合详情 |
| v1 | `POST /api/v1/seckill/goods/{id}/purchase` | 同步事务版下单 |
| v2 | `GET /api/v2/seckill/goods/{id}/detail` | Redis 版详情查询 |
| v2 | `POST /api/v2/seckill/goods/{id}/warmup` | 手动预热 Redis 秒杀缓存 |
| v2 | `POST /api/v2/seckill/goods/{id}/purchase` | Redis 预扣 + 同步落库下单 |
| v3 | `GET /api/v3/seckill/goods/{id}/detail` | Redis + MQ 版详情查询 |
| v3 | `POST /api/v3/seckill/goods/{id}/warmup` | 手动预热 Redis 秒杀缓存 |
| v3 | `POST /api/v3/seckill/goods/{id}/purchase` | Redis 预扣 + RabbitMQ 异步下单 |
| v3 | `GET /api/v3/seckill/goods/{id}/purchase/result` | 查询异步下单结果 |

统一响应结构：

```json
{
  "code": 0,
  "message": "success",
  "data": {}
}
```

## 调用示例

查询商品详情：

```powershell
curl.exe "http://localhost:8080/api/v1/seckill/goods/3001/detail"
```

v1 同步下单：

```powershell
curl.exe -X POST "http://localhost:8080/api/v1/seckill/goods/3001/purchase" `
  -H "Content-Type: application/json" `
  --data-raw '{ "userId": 9001, "purchaseQuantity": 1, "clientRequestId": "purchase-9001-3001-001" }'
```

v2 手动预热并下单：

```powershell
curl.exe -X POST "http://localhost:8080/api/v2/seckill/goods/3001/warmup"

curl.exe -X POST "http://localhost:8080/api/v2/seckill/goods/3001/purchase" `
  -H "Content-Type: application/json" `
  --data-raw '{ "userId": 9002, "purchaseQuantity": 1, "clientRequestId": "purchase-9002-3001-001" }'
```

v3 异步下单并查询结果：

```powershell
curl.exe -X POST "http://localhost:8080/api/v3/seckill/goods/3001/warmup"

curl.exe -X POST "http://localhost:8080/api/v3/seckill/goods/3001/purchase" `
  -H "Content-Type: application/json" `
  --data-raw '{ "userId": 9003, "purchaseQuantity": 1, "clientRequestId": "purchase-9003-3001-001" }'

curl.exe "http://localhost:8080/api/v3/seckill/goods/3001/purchase/result?userId=9003&clientRequestId=purchase-9003-3001-001"
```

请求字段说明：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `userId` | `Long` | 是 | 用户 ID，当前项目未接登录态，由请求体传入 |
| `purchaseQuantity` | `Integer` | 是 | 购买数量，当前仅支持 `1` |
| `clientRequestId` | `String` | 是 | 客户端请求幂等号，同一次请求重试必须保持不变 |

## 幂等与防重语义

- 相同 `userId`、相同商品 ID、相同 `clientRequestId`：视为同一次请求重试，成功后返回同一订单结果。
- 相同 `userId`、相同商品 ID、不同 `clientRequestId`：视为重复抢购，返回业务码 `30001`。
- v3 下单接口可能先返回 `PENDING`，最终结果通过 `purchase/result` 查询。

## 压测脚本

跨平台 Python 版本：

```powershell
python .\scripts\seckill_purchase_burst.py `
  --api-version v1 `
  --goods-id 3002 `
  --requests 300 `
  --concurrency 60 `
  --base-url http://localhost:8080 `
  --scenario unique
```

常用场景：

| 场景 | 参数 | 说明 |
|------|------|------|
| 唯一用户并发抢购 | `--scenario unique` | 每个请求使用不同用户和不同幂等号 |
| 同一请求并发重试 | `--scenario same-request` | 同一用户、同一幂等号，验证幂等 |
| 同一用户重复抢购 | `--scenario repeat-purchase` | 同一用户、不同幂等号，验证防重 |

v2 / v3 压测时切换 `--api-version v2` 或 `--api-version v3` 即可，脚本会在压测前调用对应版本的 `warmup` 接口。

Bash 版本：

```bash
bash scripts/seckill_purchase_burst.sh 3002 300 60 http://localhost:8080 900000
```

## 测试与打包

运行测试：

```powershell
.\mvnw.cmd test
```

测试中使用 Testcontainers，运行前需要保证 Docker 可用。

打包：

```powershell
.\mvnw.cmd clean package
```

运行产物：

```powershell
java -jar .\target\seckill-0.0.1-SNAPSHOT.jar --spring.profiles.active=prod
```

## 数据库说明

核心表：

| 表 | 说明 |
|------|------|
| `product` | 商品基础信息 |
| `seckill_activity` | 秒杀活动 |
| `seckill_goods` | 秒杀商品与库存 |
| `seckill_order` | 秒杀订单 |
| `user_seckill_record` | 用户抢购记录与幂等记录 |
| `stock_log` | 库存流水 |

数据库相关文档：

- [数据库设计](docs/database/seckill_database_design.md)
- [请求幂等升级脚本](docs/database/2026-04-15_purchase_idempotency_upgrade.sql)
- [索引优化说明](docs/database/2026-04-18_index_optimization.md)
- [索引优化 SQL](docs/database/2026-04-18_index_optimization.sql)

## 相关文档

- [秒杀商品详情接口文档](docs/api_v1_seckill_goods_id.md)
- [秒杀下单接口文档](docs/api_v1_seckill_goods_purchase.md)
- [v1 同步事务版压测记录](docs/performance/purchase_burst_2026-04-15_v1_sync_transaction.md)
- [v2 压测记录](docs/performance/purchase_burst_2026-04-15_v2.md)
- [秒杀面试问答](docs/seckill_interview_qa.md)

## 常见问题

`curl` 在 PowerShell 中请求 JSON 报错：使用 `curl.exe` 并用单引号包裹 JSON，避免 PowerShell 将 JSON 拆成多个参数。

启动后数据被清空：当前默认 profile 是 `reset`，会在每次启动时执行建表和初始化数据。需要保留数据时切换到 `local` profile。

端口冲突：检查 `8001`、`8002`、`8003`、`8004`、`8080` 是否被占用，必要时调整 `compose.yaml` 或 `server.port`。

RabbitMQ 队列不存在：确认应用已启动并加载 `SeckillV3RabbitConfig`，也可以进入 `http://localhost:8004` 查看交换机和队列。
