# 真实下单链路压测（Locust）

本目录提供一套**真实业务压测**脚本，用于把物流平台的「高并发能力」从"演示话术"变成"可验证指标"。

## 它压的是什么

脚本 `locustfile.py` 打的是真实下单接口 `POST /api/orders`（经网关 → order-service）。
每一笔请求都会：

1. 真实写入 `order` 表 + 触发 `logistics-service` 生成运单（`waybill` 表）；
2. `logistics-service` 发送 RocketMQ 事件 `LOGISTICS_EVENT(CREATED)`；
3. `report-service` 消费该事件并写入 **Redis** 实时指标。

因此管理端「模拟与监控」页 → **真实业务流量** 面板的 累计创建运单 / 实时 TPS / 近 15 分钟曲线
会随压测**实时上涨**，这是真实流量，不是随机模拟器。

## 怎么跑

```bash
pip install locust

# 无头模式（推荐先验证连通性）
locust -f locustfile.py --host http://211.159.173.43 -u 30 -r 10 -t 60s --headless

# 有头模式（浏览器看曲线）
locust -f locustfile.py --host http://211.159.173.43
# 打开 http://localhost:8089 设置并发用户数 / 孵化率，点 Start
```

自定义账号与目标：

```bash
TARGET_URL=http://你的服务器  PRESS_USER=admin  PRESS_PASS=adminpass \
  locust -f locustfile.py --host http://你的服务器 -u 30 -r 10 -t 60s --headless
```

## ⚠️ 资源红线（务必遵守）

当前演示服务器为 **2 核 2G**，内存靠 swap 续命，**下单链路会真实落库 + 同步调物流，非常吃资源**：

- ✅ 安全区间：`-u 20~50`、`-r 10`、`--run-time 60s`
- ❌ 危险操作：`-u 200+` 直接上，会把 2G 机器打 OOM，订单/物流进程被杀
- 💡 想要"高 TPS"漂亮的曲线？把服务器升到 **≥4 核 4G**，再逐步加压到数百并发

## 看什么指标

| 指标 | 含义 | 在哪看 |
|------|------|--------|
| 累计创建运单 | 压测期间真实生成的运单总数 | 管理端 → 真实业务流量面板 |
| 实时 TPS | 近 60 秒平均每秒订单事件数（近似 QPS） | 同上 |
| 近 15 分钟曲线 | 每分钟速率，可观察压测波峰 | 同上 |
| Locust 自带 | RPS / 响应时间 P50 P95 / 错误率 | Locust Web 或终端 |

## 与"模拟器"的区别（答辩口径）

- **模拟器（旧）**：内存随机生成异常事件，`simulated=true`，不落库、不反映真实系统负载。
- **本压测（新）**：真实订单流量，贯穿 网关 → 下单 → 物流 → RocketMQ → 落库 → Redis 实时计数，
  是端到端的真实压力，可用于评估系统吞吐与瓶颈。
