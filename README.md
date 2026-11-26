# 物流管理 + AI 智能客服（方案 A · 微服务旗舰）

Java 业务后端（Spring Cloud Alibaba） + 独立 Python AI 服务（FastAPI + 通义千问）混合架构。
AI 客服具备：意图识别、快递跟踪闭环、异常件主动通知、RAG 知识库问答、转人工工单。

> 流程设计见上级目录 `方案A_流程设计.md`（已冻结 16 条核心流程）。

---

## 一、架构总览

```
                ┌────────────┐
   用户 ───────▶ │   Gateway  │  :8080  统一鉴权 + 路由 + 灰度头
                └─────┬──────┘
        ┌─────────────┼──────────────────────────────┐
        ▼             ▼            ▼                   ▼
  user-service   order-service  logistics-service  notification-service
     :8082          :8083           :8084              :8085
        │              │                │                  ▲
        │              │                │ (MQ 事件)         │ 消费
        │              └──调运单────────▶│                  │
        │                               │                  │
        │                               ▼                  │
        │                      RocketMQ(LOGISTICS_EVENT)───┘
        │                                                     │
        ▼                                                     ▼
  payment-service                                        AI 智能客服(Python)
     :8086                                          ai-service :8000  /chat /notify /rag
        │
        └──对账/退款
  report-service :8087 消费 MQ 聚合看板指标
  express-service :8081 (独立工程) Redis 缓存查快递轨迹

  前端 web-frontend(Vue3) ──▶ Gateway /api/**
  运维 ops/ : Nacos / MySQL / Redis / RocketMQ / ELK / Prometheus / Grafana / SkyWalking
```

## 二、目录结构

```
logistics-ai/
├── ai-service/            # Python AI 客服（FastAPI + 通义千问）
│   ├── app/
│   │   ├── config.py      # 读取 .env（LLM / 快递服务 / 图像生成）
│   │   ├── tools.py       # track_express / image_generate
│   │   ├── agent.py       # 意图识别 + 真实 LLM 调用（track 先取轨迹再播报）
│   │   ├── rag.py         # RAG 知识库问答（内存版，支持 RAG_BACKEND=pg 切 pgvector）
│   │   ├── rag_pg.py      # pgvector 持久化版（可选）
│   │   └── main.py        # /chat /health /notify /rag
│   ├── mq_consumer.py     # 可选 Kafka 消费端（直连 AI，非默认链路）
│   ├── test_chat.py / test_notify.py / test_rag.py
│   ├── requirements.txt / .env / .env.example
├── express-service/       # Java 快递微服务（Spring Boot 3.2 + Redis 缓存）
├── platform/              # Java 微服务父工程（Maven 多模块）
│   ├── common/            # 统一响应 / JWT / MQ 事件 / 全局异常
│   ├── gateway/           # 网关（鉴权过滤器 + 灰度 release-ratio）
│   ├── user-service/      # 注册/登录/JWT
│   ├── order-service/     # 下单（预估运费 → 调 logistics 生成运单）
│   ├── logistics-service/ # 运单（对接快递 + 发 MQ 事件）
│   ├── notification-service/ # 消费 MQ → 调 AI /notify → 推送
│   ├── payment-service/   # 预下单 / 回调验签 / 对账 / 退款
│   └── report-service/    # 消费 MQ 聚合时效/异常率/客诉率
├── web-frontend/          # Vue3 + Element Plus 前端
└── ops/                   # docker-compose 中间件 + 灰度/监控配置
    ├── docker-compose.yml
    ├── prometheus.yml
    └── gray/              # 金丝雀 / Nacos 热更新 / Sentinel 规则
```

## 三、快速开始

### 1) AI 智能客服（Python，已用真实通义千问验证）
```bash
cd ai-service
venv/Scripts/python.exe -m pip install -r requirements.txt   # 首次
venv/Scripts/python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8000
# 联调：
venv/Scripts/python.exe test_chat.py        # 查快递 / 咨询 / 转人工
venv/Scripts/python.exe test_notify.py      # 异常件主动通知文案
venv/Scripts/python.exe test_rag.py         # RAG 知识库问答
```
`.env` 已配置通义千问（LLM_MOCK=False）。换模型只需改 LLM_BASE_URL/LLM_MODEL/LLM_API_KEY。

### 2) Java 微服务（本地，需 JDK17 + Maven）
```bash
# 可选：先起中间件
cd ops && docker compose up -d        # Nacos / MySQL / Redis / RocketMQ ...

cd platform
mvn clean install -pl common -am       # 先装公共模块
# 逐个启动（建议顺序）：gateway -> user -> order -> logistics -> notification -> payment -> report
mvn spring-boot:run -pl user-service
# ... 或直接 java -jar 各 target/*.jar
```
业务服务默认用 H2 内存库（免装 MySQL 即可跑）；Gateway 路由 `user/order/...` 走 Nacos 服务发现，`express/ai` 走静态地址。

### 3) 前端
```bash
cd web-frontend
npm install
npm run dev        # http://localhost:5173 ，/api 代理到 Gateway :8080
```

## 四、端口与接口

| 服务 | 端口 | 关键接口 |
|------|------|----------|
| gateway | 8080 | 统一入口 /api/** |
| user-service | 8082 | POST /api/auth/login, /api/auth/register, GET /api/user/me |
| order-service | 8083 | POST /api/orders, GET /api/orders |
| logistics-service | 8084 | POST /api/waybills, GET /api/waybills/{no}, POST /api/waybills/{no}/status |
| notification-service | 8085 | GET /api/notifications, 消费 MQ |
| payment-service | 8086 | POST /api/pay/prepay, /callback, /refund, GET /reconcile |
| report-service | 8087 | GET /api/report/dashboard |
| express-service | 8081 | GET /api/express/track/{no}（Redis 缓存） |
| ai-service(Py) | 8000 | POST /api/ai/chat, /api/ai/notify, /api/ai/rag |

## 五、阶段二完成清单

| 模块 | 状态 | 说明 |
|------|------|------|
| 异常件主动通知（AI 文案段） | ✅ 已验证 | /notify + 通义千问生成 + 6 类异常兜底 |
| RAG 知识库问答 | ✅ 已验证 | 通义千问 embeddings + 检索 + 生成；可切 pgvector |
| user-service 鉴权 | ✅ 代码 | 注册/登录/JWT |
| order-service 下单 | ✅ 代码 | 预估运费 → 调 logistics 生成运单 |
| logistics-service 运单 | ✅ 代码 | 对接快递 + 发 RocketMQ 事件 |
| notification-service | ✅ 代码 | 消费 MQ → 调 AI /notify → 推送 |
| payment-service | ✅ 代码 | 预下单/回调验签/对账/退款 |
| report-service | ✅ 代码 | MQ 聚合 时效/异常率/客诉率 |
| Gateway + Nacos | ✅ 代码 | 鉴权过滤器 + 灰度 release-ratio 热更新 |
| 前端 Vue3 | ✅ 代码 | AI 对话/查快递/下单/后台看板 |
| 运维监控 | ✅ 代码 | docker-compose + Prometheus + ELK + SkyWalking |
| 灰度发布 | ✅ 代码 | 金丝雀示例 + Nacos 热更新 + Sentinel 规则 |

> Java 侧在本沙箱未编译运行（环境限制）；代码已按 Spring Boot 3.2 + Spring Cloud Alibaba 2023 规范编写，
> 本地 JDK17 + Maven + docker-compose 起中间件后可直接启动验证。
