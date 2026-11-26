"""RAG 知识库持久化（对应方案 A 流程第 5 条「知识库可维护」）。

把原先写死在 rag.py 的 KNOWLEDGE 列表迁移到 kb.json 文件，
支持运行期增删改，管理后台可维护。向量库在变更后由调用方触发 rebuild。
"""
import hashlib
import json
import os
import time
import uuid

# 知识库文件位置：可用环境变量 KB_FILE 覆盖（部署时指向持久化目录）
KB_FILE = os.getenv(
    "KB_FILE",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", "kb.json"),
)

# 种子数据：首次启动且无 kb.json 时写入。production 应由管理员在后台维护。
SEED = [
    {"title": "支持哪些快递公司", "text": "我们平台目前已接入顺丰、圆通、中通、申通、京东、韵达、EMS 等主流快递公司，并持续扩充中。下单时可按时效与价格择优选择。"},
    {"title": "标准时效参考", "text": "同城件一般当日或次日达；省内 1-2 天；跨省 2-4 天；偏远地区（新疆、西藏等）3-6 天。具体以各快递公司官方时效为准，恶劣天气或大促可能顺延。"},
    {"title": "如何修改收件地址", "text": "在包裹「已揽收但未派送」前，可在「我的订单」中申请改址，或联系在线客服/人工协助改址；一旦进入派送环节则无法改址，需收件人本人与派件员协商。"},
    {"title": "保价与赔偿规则", "text": "建议对贵重物品购买保价，保价费率通常为声明价值的 1%-3%。未保价物品丢失按快递公司标准最高赔付（多为运费倍数，上限较低）；保价物品按保价金额与实际损失比例赔付。"},
    {"title": "哪些物品禁止寄递", "text": "禁寄品包括：易燃易爆物品、管制刀具、毒品及违禁药品、枪支弹药、活体动物（部分宠物渠道除外）、货币现钞、色情及侵权物品等。具体以《禁止寄递物品管理规定》为准。"},
    {"title": "签收与代收", "text": "支持本人签收、代收点自提、快递柜存放（通常免费保管 18-24 小时，超时可能收费）。签收前请务必验视外包装，破损可拒收并拍照留证。"},
    {"title": "物流长时间未更新怎么办", "text": "若轨迹超过 48 小时无更新，可能是中转堆积或异常。建议先在 App 内发起「催件」，或联系客服核查；如确认滞留/丢件，可申请异常理赔流程。"},
    {"title": "运费如何计算", "text": "运费由「首重 + 续重 × 重量 + 偏远附加费」构成，不同快递公司、不同流向价格不同。大客户可申请合约价。下单前页面会明确展示预估运费。"},
    {"title": "如何申请开发票", "text": "在「我的订单 → 申请开票」中提交抬头与税号，支持电子普票与专票，通常 1-3 个工作日开具并发送至预留邮箱。"},
    {"title": "退货逆向物流", "text": "支持上门揽退与驿站寄退两种方式。发起退货后系统生成逆向运单，寄出后可在原订单内跟踪逆向物流轨迹。"},
]


def _now():
    return time.strftime("%Y-%m-%d %H:%M:%S")


def _stable_id(entry):
    """为缺 id 的条目生成确定性 id（基于 title+text 的 md5 前 8 位）。
    确定性保证同一内容每次 load 得到相同 id，避免跨读取 id 漂移。"""
    if entry.get("id"):
        return entry["id"]
    h = hashlib.md5(
        (entry.get("title", "") + entry.get("text", "")).encode("utf-8")
    ).hexdigest()[:8]
    return h


def _ensure_file():
    d = os.path.dirname(KB_FILE)
    if d and not os.path.exists(d):
        os.makedirs(d, exist_ok=True)
    if not os.path.exists(KB_FILE):
        # 种子数据补 id，保证首启即结构完整
        seeded = []
        for s in SEED:
            item = dict(s)
            item["id"] = _stable_id(item)
            item.setdefault("updatedAt", _now())
            seeded.append(item)
        with open(KB_FILE, "w", encoding="utf-8") as f:
            json.dump(seeded, f, ensure_ascii=False, indent=2)


def load():
    """读取全部知识条目（list[dict]，含 id/title/text/updatedAt）。
    兼容性：旧文件里缺 id / updatedAt 的条目在此处自动补齐并落盘，
    避免后续 update/delete 遍历 e['id'] 时 KeyError。"""
    _ensure_file()
    with open(KB_FILE, encoding="utf-8") as f:
        entries = json.load(f)
    changed = False
    for e in entries:
        if not e.get("id"):
            e["id"] = _stable_id(e)
            changed = True
        if not e.get("updatedAt"):
            e["updatedAt"] = _now()
            changed = True
    if changed:
        save(entries)
    return entries


def save(entries):
    d = os.path.dirname(KB_FILE)
    if d and not os.path.exists(d):
        os.makedirs(d, exist_ok=True)
    with open(KB_FILE, "w", encoding="utf-8") as f:
        json.dump(entries, f, ensure_ascii=False, indent=2)


def add(title: str, text: str):
    entries = load()
    entry = {
        "id": uuid.uuid4().hex[:8],
        "title": title,
        "text": text,
        "updatedAt": _now(),
    }
    entries.append(entry)
    save(entries)
    return entry


def update(eid: str, title=None, text=None):
    entries = load()
    for e in entries:
        if e["id"] == eid:
            if title is not None:
                e["title"] = title
            if text is not None:
                e["text"] = text
            e["updatedAt"] = _now()
            save(entries)
            return e
    return None


def delete(eid: str):
    entries = load()
    new = [e for e in entries if e["id"] != eid]
    if len(new) == len(entries):
        return False
    save(new)
    return True
