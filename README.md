# FlashSale · 本地生活优惠券秒杀

一张券被多人同时抢、同一个请求被重复发送、消息队列中途断开时，最终谁能拿到券？FlashSale 用可运行的 Java 后端、并发测试和故障演练回答这些问题。每场活动都可以选择 MySQL 同步扣减或 Redis 预占后异步下单。

**Java 17 · Spring Boot 3 · MyBatis-Plus · MySQL 8 · Redis 7 · Lua · RabbitMQ 4 · Redisson · Caffeine**

[快速演示](#快速演示) · [接口说明](docs/api.md) · [系统架构](docs/architecture.md) · [秒杀时序](docs/seckill.md) · [故障恢复](docs/consistency.md) · [商户缓存](docs/cache.md) · [压测报告](docs/performance.md)

## 核心流程

```mermaid
flowchart LR
    A[已登录买家] --> B{Lua 校验}
    B -->|本人重复请求| C[返回原订单号]
    B -->|未开放或售罄| D[409]
    B -->|有效请求| E[预扣库存与登记待投递任务]
    E --> F[202 PENDING]
    E --> G[RabbitMQ]
    G --> H[消费去重与 MySQL 事务]
    H --> I[Redis 更新终态]
    I --> J[手动 ACK]
    F --> K[买家查询本人结果]
    I --> K
```

- **一人一单**。Lua 原子检查用户和库存，MySQL 再以条件更新、活动行锁和活动用户联合唯一键裁决成交。
- **消息恢复**。预扣时同时写入 Redis 待投递集合。RabbitMQ 发布确认、持久消息、手动 ACK 和死信队列配合使用，未完成任务租期到后重投。
- **取消补偿**。订单提交和取消共用同一事务入口。取消只给对应的未决预占释放一次库存，迟到的消息不能重建已取消订单。
- **本地生活功能**。JWT 与 Redis 会话、商户两级缓存、布隆过滤器、点赞排名、关注与月签到。

## 快速演示

安装 Docker Compose v2 和 Python 3.10+。在仓库根目录执行以下 PowerShell 命令。管理令牌仅在当前终端生效，需在同一终端运行演示和测试。

```powershell
$env:ADMIN_TOKEN = [guid]::NewGuid().ToString("N")
docker compose up -d --build
python tests/demo.py
```

Linux 或 macOS 可以使用以下命令。

```sh
export ADMIN_TOKEN="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
docker compose up -d --build
python3 tests/demo.py
```

演示会等待服务就绪，创建两个账号和一张券。第一个账号重复提交时订单号不变，第二个账号得到 SOLD_OUT。脚本继续等待 CONFIRMED，并校验 `confirmed=1, buyers=1, remaining=0, pending=0`。

**本地调试**。若希望在 IDE 里运行 Java，保留 ADMIN_TOKEN，先执行 `docker compose up -d --wait mysql redis rabbit`，然后执行 `mvn spring-boot:run`。已经启动 Compose 版应用时先执行 `docker compose stop app`，避免端口冲突。

## 验证结果

每场用 32 个 JMeter 线程模拟 2,048 个不同账号各抢一次，库存 256 张。报告区分 HTTP 响应速度与最终落库时间。202 只表示已受理，只有 CONFIRMED 才表示成交。

完整 Compose 环境的四轮中位数如下。每轮都核对了 256 个成交订单、256 个不同买家、剩余库存为零、待处理为零。吞吐量包括 1,792 次售罄响应。

| 方案 | 抢券接口 QPS | 接口 P99 | 观察到 256 单全部完成 |
| --- | ---: | ---: | ---: |
| MySQL 同步下单 | 537.85 | 225.5 ms | 1.600 s |
| Redis + RabbitMQ 异步下单 | 2,360.35 | 51.5 ms | 2.373 s |

异步方案能更快回应集中到来的请求，队列和消费处理也延长了整批订单的完成时间。这里测量的是单机短时突发负载。

[查看逐轮数据与复现实验](docs/performance.md) · [检查逐请求耗时样本](benchmark/results)

| 检查内容 | 命令 | 依赖 |
| --- | --- | --- |
| 并发、权限、时间窗和社区功能 | `python -m unittest discover -s tests -v` | 应用及中间件 |
| 断开并恢复 RabbitMQ | `python tests/outage.py` | 仅在项目专用 Compose 环境运行 |
| 重放 SQL 已提交的任务、取消后迟到的消息 | `FLASH_IT=1 mvn test` | 先停应用，保留中间件。PowerShell 使用 `$env:FLASH_IT='1'` |
| 复算已发布的压测结果 | `python benchmark/evidence.py` | 只需 Python |

## 监控与运行范围

```sh
docker compose --profile monitoring up -d --build
```

[服务健康](http://127.0.0.1:18080/actuator/health) · [指标](http://127.0.0.1:18080/actuator/prometheus) · [Prometheus](http://127.0.0.1:19090) · [Grafana 看板](http://127.0.0.1:13000/d/flashsale)

Grafana 本地演示账号为 `admin`，默认密码为 `demo-monitor`，可在启动前设置 GRAFANA_PASSWORD。看板包含请求量、待处理数、订单终态、接口 P99、投递情况和商户缓存来源。产生业务请求后等待至少两次采集。

默认端口只绑定本机。管理令牌未设置时创建和对账接口关闭。示例 MySQL 与 RabbitMQ 口令仅供本机演示。不要将此配置直接用于公网服务。[故障边界](docs/consistency.md) 说明了 Redis 持久化、对账和重试的限制。完成实验后用 `docker compose --profile monitoring stop` 停止本项目的容器。
