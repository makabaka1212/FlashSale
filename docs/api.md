# HTTP 接口

基础地址为 `http://127.0.0.1:18080`，带请求体的接口使用 `Content-Type: application/json`。可运行 [演示脚本](../tests/demo.py) 查看完整交互。

## 会话

| 方法 | 路径 | 调用说明 |
| --- | --- | --- |
| POST | `/api/auth/register` | 用户名由 3–32 位英文字母、数字或下划线组成，密码 8–64 个字符且不超过 72 字节，成功返回 201 |
| POST | `/api/auth/login` | 同样的用户名和密码，成功返回 token、userId |
| GET | `/api/me` | 获取当前用户 ID |
| POST | `/api/auth/logout` | 删除本次登录会话，返回 204 |

注册和登录的示例请求体为 `{"username":"visitor","password":"local-example-123"}`。其他 `/api/**` 接口均需请求头 `Authorization: Bearer <token>`。登录令牌 30 分钟有效，剩余时间不足 5 分钟时客户端应保存响应头 `X-Refresh-Token`。多实例需共享随机的 JWT_SECRET，至少 32 字节。默认使用临时签名密钥，重启后需要重新登录。

## 抢券

| 方法 | 路径 | 结果 |
| --- | --- | --- |
| POST | `/api/offers/{id}/claim` | 202 表示预占已受理。200 返回已有终态或同步成交。409 表示 CLOSED 或 SOLD_OUT |
| GET | `/api/offers/{id}/mine` | 只查询本人的 orderId、status。404 表示无记录 |

请求体不需要用户 ID。活动 ID 来自创建响应。HTTP 200 仍需检查 status。只有 CONFIRMED 表示拿到券，PENDING 需要稍后轮询，CANCELLED 与 REJECTED 均为未成交终态。同一个用户重试返回原订单号。

## 管理接口

所有 `/ops/**` 路径都需要 `X-Admin-Token`。在启动服务的环境中配置 ADMIN_TOKEN。未配置时返回 403。

| 方法 | 路径 | 调用说明 |
| --- | --- | --- |
| POST | `/ops/offers` | 创建活动，成功返回 201 和活动信息 |
| GET | `/ops/offers/{id}` | 查询 MySQL 库存、成交与买家数，异步模式额外读取 Redis 可用量与待处理数 |
| POST | `/ops/offers/{id}/reservations/{userId}/{orderId}/cancel` | 仅供管理员处理异步活动中未决的预占。已成交不会撤销 |

创建活动的示例请求体如下。模式接受 SYNC 或 ASYNC，库存为 1–100000。可选 startsAt、endsAt 均为 Unix 毫秒，默认立即开始，持续一小时。

```json
{"mode":"ASYNC","title":"Coffee voucher","stock":256}
```

## 商户与社区

| 请求 | 作用 |
| --- | --- |
| `GET /api/shops/{id}` | 查询商户，示例 ID 为 1、2、3 |
| `POST /api/shops/{id}/like` | 点赞，返回累计赞数 |
| `GET /api/shops/top` | 按点赞量返回前十名 |
| `POST /api/check-in` | 当天签到，返回本月签到天数 |
| `POST /api/follow/{id}` | 关注其他用户 |
| `DELETE /api/follow/{id}` | 取消关注 |
| `GET /api/follow` | 返回关注的用户 ID 列表 |
