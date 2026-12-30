# FlashSale

面向本地生活优惠券的秒杀后端。使用 Java 17、Spring Boot 3、MySQL 8、Redis 7 和 RabbitMQ 4。

## 本地启动

```sh
docker compose up -d --wait mysql redis rabbit
mvn package
java -jar target/flashsale-1.0.0.jar
```

也可以用 `docker compose up -d --build` 启动全套服务。默认仅映射本机端口，示例密码仅供本地开发。
访问 `http://127.0.0.1:18080/actuator/health` 检查依赖状态。

## 登录流程

使用 JSON 请求体 `{"username":"visitor","password":"local-example-123"}` 依次调用
`POST /api/auth/register` 和 `POST /api/auth/login`。后续请求带上 `Authorization: Bearer <token>`。
`GET /api/me` 返回当前用户 ID，`POST /api/auth/logout` 撤销当前会话。
JWT 有效期 30 分钟，剩余时间不足 5 分钟时从响应头 `X-Refresh-Token` 获取新令牌。
默认签名密钥随进程重启而更换，多实例部署需设置同一份随机 `JWT_SECRET`（至少 32 字节）。

## 同步下单基线

启动前设置环境变量 `ADMIN_TOKEN`，未设置时管理接口关闭。使用请求头 `X-Admin-Token`，
向 `POST /ops/offers` 发送 `{"mode":"SYNC","stock":100}` 创建默认一小时的活动。
登录后调用 `POST /api/offers/{id}/claim` 抢券，`GET /api/offers/{id}/mine` 查本人结果。
管理员可用 `GET /ops/offers/{id}` 核对初始库存、剩余库存、成交数与买家人数。

启动服务后在同一个环境执行 `python -m unittest discover -s tests -v` 运行 HTTP 集成测试。
