"""
物流智能客服平台 —— 真实下单链路压测脚本（Locust）

打的是【真实下单接口】 /api/orders：
  - 每单会真实落库（order + waybill 两张表）
  - 并触发 logistics-service 发送 RocketMQ 事件 LOGISTICS_EVENT(CREATED)
  - report-service 消费该事件后写入 Redis 实时指标
  => 管理端「模拟与监控」页 → 「真实业务流量」面板的
     累计创建运单 / 实时 TPS / 近 15 分钟曲线 会实时上涨

也就是说：本脚本跑出的不是假数据，而是真实业务压测，可用于答辩/面试演示。

⚠️ 服务器资源提示（重要）
  当前演示服务器为 2 核 2G，内存靠 swap 续命。请务必低并发：
    - 建议  -u 20~50   -r 10   --run-time 60s
    - 切勿一上来 -u 500，会把 2G 机器打 OOM（订单落库 + 同步调物流很吃资源）
  若要压出"高 TPS"曲线，请把服务器升到 ≥4 核 4G，再逐步加大并发。

用法
  1) 安装：  pip install locust
  2) 有头模式（浏览器控制）：
        locust -f locustfile.py --host http://211.159.173.43
        打开 http://localhost:8089 ，填并发用户数/孵化率，Start
  3) 无头模式（直接跑）：
        locust -f locustfile.py --host http://211.159.173.43 -u 30 -r 10 -t 60s --headless
  4) 自定义账号/目标（环境变量）：
        TARGET_URL=http://你的服务器  PRESS_USER=admin  PRESS_PASS=adminpass  locust ...
"""

import os
import random
import uuid

from locust import HttpUser, task, between

HOST = os.getenv("TARGET_URL", "http://211.159.173.43")
API = "/api"  # 走网关（nginx :80 -> gateway :8080）

PRESS_USER = os.getenv("PRESS_USER", "admin")
PRESS_PASS = os.getenv("PRESS_PASS", "adminpass")

CITIES = [
    "北京市朝阳区建国路88号",
    "上海市浦东新区世纪大道100号",
    "广州市天河区天河路200号",
    "深圳市南山区科技园南路18号",
    "杭州市西湖区文三路90号",
    "成都市武侯区人民南路四段1号",
    "武汉市江汉区解放大道688号",
    "西安市雁塔区高新路25号",
]
NAMES = ["张三", "李四", "王五", "赵六", "钱七", "孙八", "周九", "吴十"]


def _login(client):
    """用户端统一登录，返回 JWT；失败返回 None。

    注意：登录接口返回结构为 {code, message, data}，其中 data 直接就是 JWT 字符串
    （非 {token: ...} 对象），因此优先把 data 当字符串返回。
    """
    try:
        r = client.post(
            f"{API}/auth/login",
            json={"username": PRESS_USER, "password": PRESS_PASS},
            name="auth/login",
        )
        if r.status_code == 200:
            body = r.json()
            if body.get("code") == 200:
                data = body.get("data")
                if isinstance(data, str):
                    return data
                if isinstance(data, dict):
                    return data.get("token")
    except Exception:
        pass
    return None


class OrderStressUser(HttpUser):
    """模拟一个真实用户持续下单。"""

    wait_time = between(0.2, 1.0)
    host = HOST

    def on_start(self):
        self.token = _login(self.client)
        if not self.token:
            print(f"[WARN] 登录失败 user={PRESS_USER}，请检查 PRESS_USER/PASS 或服务器可达性")

    @task(5)
    def create_order(self):
        """核心压测点：真实下单。X-User-Id 由网关从 JWT 注入，无需手动带。"""
        if not self.token:
            return
        headers = {"Authorization": f"Bearer {self.token}"}
        payload = {
            "senderName": random.choice(NAMES),
            "senderPhone": "138" + str(random.randint(10000000, 99999999)),
            "senderAddr": random.choice(CITIES),
            "receiverName": random.choice(NAMES),
            "receiverPhone": "139" + str(random.randint(10000000, 99999999)),
            "receiverAddr": random.choice(CITIES),
            "goodsDesc": "压测包裹-" + uuid.uuid4().hex[:6],
            "weight": round(random.uniform(1.0, 10.0), 2),
            # 天然幂等键：每次请求生成唯一订单号，避免重试/并发冲突
            "orderNo": "P" + uuid.uuid4().hex[:16],
        }
        self.client.post(f"{API}/orders", json=payload, headers=headers, name="orders/create")

    @task(1)
    def estimate_fee(self):
        """附带跑一下运费预估，模拟用户下单前的浏览行为。"""
        if not self.token:
            return
        headers = {"Authorization": f"Bearer {self.token}"}
        self.client.get(f"{API}/orders/estimate?weight=3", headers=headers, name="orders/estimate")
