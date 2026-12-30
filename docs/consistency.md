# 一致性检查和故障演练

## 正确性条件

活动开始时 Redis 可用量与 MySQL 剩余量都等于初始库存。最终以 MySQL 成交订单为准。抢券在途时允许两者短时不一致。管理快照跨两个存储读取，持续有写入时不能当成原子快照，应等请求结束、pending 清零，再复查以下条件。

```text
remaining + confirmed = initial
confirmed = buyers
available = remaining
pending = 0
```

`confirmed` 是成交订单总数，`buyers` 是成交用户去重计数。取消与拒绝终态均不占用 MySQL 库存。同一用户取消后保留终态，不能在同一活动重新抢券。

| 故障窗口 | 正常恢复行为 | 核验方式 |
| --- | --- | --- |
| HTTP 返回前客户端断线 | 同一用户重试，复用原订单号 | 并发重复请求测试 |
| Redis 已预扣，RabbitMQ 不可用 | 任务保留在 ZSet，租期到后重发 | 停启项目专用 broker |
| SQL 提交后回写 Redis 失败 | 再次处理时读取原订单，补写 Redis | ReplayTest 并发重放 |
| Redis 回写后 ACK 丢失 | 预占不再是 PENDING，重投直接结束 | 检查终态匹配与条件脚本 |
| 用户长期卡在 PENDING | 管理员先写 MySQL 取消记录，然后条件释放一次预占 | 重复取消、迟到消息 |
| MySQL 已无库存但预占仍可用 | 记录 REJECTED 并将 Redis 可用量置零 | 应排查两端数据偏差 |

不要仅凭消息超时就把库存加回。旧消息可能已经提交。人工取消与正常消费都先锁定同一活动行，先提交的终态有效。如果 MySQL 已有成交记录，取消请求返回成交结果。若取消先提交，旧消息看到 CANCELLED 就不能再扣减。Lua 只在订单号和 PENDING 同时匹配时加回可用量。

## 可重复的验证

在项目根目录执行，使用专用的本地 Compose 环境。先启动 mysql、redis、rabbit 三个服务。运行 Java 集成测试前应停掉其他指向这套数据的应用实例，避免其消费者抢走演练任务。

```sh
docker compose up -d --wait mysql redis rabbit
FLASH_IT=1 mvn test
```

启动应用并让当前终端与应用共用同一个 ADMIN_TOKEN 后执行以下命令。这里使用 Python 3.10+ 标准库。第二条命令会停止并恢复本项目的 rabbit 容器，请仅在独立演示环境使用。

```sh
python -m unittest discover -s tests -v
python tests/outage.py
```

实测时 broker 断开后，两次请求都拿到 202。对其中一笔连续取消两次，Redis 可用量为 1、待处理 1、MySQL 剩余 2。第三人接手释放的名额。重启 broker 后，2 人成交、剩余 0、待处理 0，原取消记录保持 CANCELLED。

## 仍需人工处理的边界

Redis 在这里同时存储预占与待投递任务，AOF 不能消除进程崩溃或磁盘损坏带来的全部风险。若状态丢失，应暂停该活动，核对 MySQL 终态、剩余库存与在途消息。不要直接按初始库存重新预热。当前没有跨存储强一致承诺，也没有 Redis 整库灾备自动恢复。活动和订单状态未实现归档策略，长时间运行需另做保留与清理计划。
