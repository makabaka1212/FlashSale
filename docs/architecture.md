# 系统架构

FlashSale 是单个 Spring Boot 应用。HTTP 请求和消息消费者共享领域服务，在单机上可以复现跨进程故障并验证数据库约束。账户和订单是 MySQL 持久化数据。Redis 同时承载会话、预占与商户缓存，示例部署使用 AOF 和 noeviction。

```mermaid
flowchart LR
    U[已登录用户] --> API[Spring MVC]
    API --> Auth[JWT 验签 + Redis 会话]
    Auth --> C{活动模式}
    C -->|SYNC| SQL[MySQL 事务]
    C -->|ASYNC| R[Lua 预占 + ZSet 待投递]
    R --> W[定时投递器]
    W --> Q[RabbitMQ 持久队列]
    Q --> L[Redisson 用户锁]
    L --> SQL
    SQL -->|异步事务已提交| F[Lua 更新结果并移除待投递记录]
    Q -->|拒绝| D[flash.dead]
    API --> S[商户查询]
    S --> L1[Caffeine]
    L1 --> B[Bloom Filter]
    B --> L2[Redis]
    L2 --> DB[MyBatis-Plus / MySQL]
    P[Prometheus] -->|抓取| API
    G[Grafana] --> P
```

## 代码导航

| 位置 | 职责 |
| --- | --- |
| [Sessions](../src/main/java/dev/flashsale/Sessions.java) 和 [WebConfig](../src/main/java/dev/flashsale/WebConfig.java) | 验签、检查服务端会话、续签、强制鉴权 |
| [Operations](../src/main/java/dev/flashsale/Operations.java) | 创建活动、人工取消未决预占、获取库存快照 |
| [ClaimController](../src/main/java/dev/flashsale/ClaimController.java) | 同步与异步入口、本人订单查询 |
| [Reservations](../src/main/java/dev/flashsale/Reservations.java) 和 [Lua](../src/main/resources/lua) | 预占、租用待投递记录、提交终态 |
| [DeliveryWorker](../src/main/java/dev/flashsale/DeliveryWorker.java) | 发布确认、消息消费、手动 ACK、异常拒绝 |
| [OrderBook](../src/main/java/dev/flashsale/OrderBook.java) 和 [表结构](../src/main/resources/schema.sql) | 事务、条件扣减、一人一单、统计 |
| [ShopCatalog](../src/main/java/dev/flashsale/ShopCatalog.java) | 商户两级缓存与防穿透 |
| [CommunityController](../src/main/java/dev/flashsale/CommunityController.java) | 点赞去重、排行、关注和签到 |

## 权限与边界

普通用户只持有自己的 JWT，身份由服务端从签名和会话中恢复。登录状态依赖 Redis，注销会删除指定会话。示例使用 30 分钟有效期，可在有效期内滚动续签。多个副本应共享随机签名密钥并使用相同的中间件。管理操作需单独提供高熵的 `X-Admin-Token`，空配置关闭管理入口。

这是面向本地演示的后端。Compose 端口绑定回环地址，数据库和消息队列有演示口令。不要直接暴露此配置到公网。生产部署还需独立管理网络、密钥轮换、TLS、登录限速、活动级容量控制与独立的持久化保障。数据模型不包含真实支付、发券核销和退款。

[秒杀时序](seckill.md) · [一致性和演练](consistency.md) · [商户缓存](cache.md) · [实测报告](performance.md)
