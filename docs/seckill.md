# 从收到请求到确认成交

每场活动用独立 ID 表示，前缀 `s` 代表同步对照组，`a` 代表异步方案。调用方只能选择已发布的活动，不能对同一活动切换扣减通道。创建活动时先保存 MySQL，异步活动随后初始化 Redis。若初始化失败，创建请求报错，遗留的数据库记录需要检查，不会在首次抢券时自动按初始库存重建。

```mermaid
sequenceDiagram
    participant C as 买家
    participant A as HTTP 服务
    participant R as Redis
    participant W as 投递器
    participant Q as RabbitMQ
    participant B as 消费者
    participant D as MySQL
    C->>A: POST /api/offers/{id}/claim
    A->>R: reserve.lua
    alt 已有本人记录
        R-->>A: 原订单号与当前状态
    else 未开放或库存为零
        R-->>A: CLOSED 或 SOLD_OUT
    else 有效新请求
        R->>R: 库存减 1、记录 PENDING、ZADD 待投递
        R-->>A: PENDING 和订单号
        A-->>C: HTTP 202
        W->>R: lease.lua 取出到期任务并将下次时间推后
        W->>Q: 持久消息 + publisher confirm
        Q->>B: 投递订单任务
        B->>R: 用户锁与预占匹配检查
        B->>D: 锁定活动、查已有订单、条件扣减、写终态
        D-->>B: 提交成功
        B->>R: finish.lua 写终态并移除任务
        B->>Q: 手动 ACK
        C->>A: GET /api/offers/{id}/mine
        A-->>C: CONFIRMED 和原订单号
    end
```

## 为什么分三层控制并发

- **Redis Lua 控制准入。** 使用 Redis TIME 判断开始和结束，窗口为左闭右开。先查用户历史，再判断时间和余量，避免最后一张售出时买家重试反而收到售罄。活动 Hash 按用户 ID 保存回执，成功预占时同步写入待投递 ZSet。
- **Redisson 减少重复工作。** 锁粒度为活动与用户。同一任务并发投递时，未获锁的副本可以结束，持锁者中途退出仍有重投计划。锁无法作为跨 Redis 和 MySQL 的事务边界。
- **MySQL 裁决终态。** 在同一事务内先锁活动行，再查询该用户已有结果。只有新结果才能按 `remaining > 0` 扣减，并由 `UNIQUE(offer_id,user_id)` 兜底。数据库行锁将同一活动的最终写入串行化，简化了取消与重投竞争，也限制了单热点活动的落库吞吐。

## 消息传递

投递器每次完成后等待 50 ms，单次最多租用 128 条记录，租期 10 秒。消息发到默认交换机，按 `flash.orders` 队列名路由。生产者开启 mandatory 和关联确认，检查 broker ACK 和退回消息，结果进入指标。无论 ACK 是否成功，都只在业务终态写回后删除任务。未完成任务到期会再次发送，属于至少一次投递，依赖 Redis 保留任务。

消费者 4 路并行，每个通道预取 16 条。异常时拒绝消息并进入 `flash.dead`，有效预占独立等待重投。无效消息不会凭空创建订单。长期错误会持续产生重试和死信，需排查积压并按订单号处理。
