"""查询改写 / HyDE（可插拔，默认关闭）。

为什么默认关闭：
    retrieve() 被 chat_stream 的 qa 分支调用，多一次 LLM 往返会直接增加流式首字延迟。
    历史上这里踩过坑：误用 answer() 导致首字卡 18 秒。因此改写必须显式开启
    （RAG_QUERY_REWRITE_ENABLED=true），开启后任何失败仍会把原问题原样返回。

配置：
    RAG_QUERY_REWRITE_ENABLED=false
    RAG_HYDE_ENABLED=false
"""
import logging
import os

logger = logging.getLogger(__name__)

REWRITE_SYSTEM = (
    "你是检索查询改写助手。根据用户的原始问题和对话历史，生成一条最适合检索的查询语句。"
    "要求：1. 只输出改写后的查询语句，不要任何解释或前缀；"
    "2. 补全指代，把「它」「那个」「这个」还原成具体对象；"
    "3. 去除口语噪音，保留核心意图；物流业务术语保留原词；"
    "4. 输出不超过 40 个字。"
)

HYDE_SYSTEM = (
    "请根据用户问题，写一段假设性的回答（哪怕你不确定是否正确）。"
    "这段回答将用于检索相关文档，请写得具体，并尽量包含可能的关键术语。"
)


def _enabled() -> bool:
    return os.getenv("RAG_QUERY_REWRITE_ENABLED", "false").strip().lower() in (
        "1", "true", "yes", "on"
    )


def _call(system: str, user: str, max_tokens: int) -> str:
    from app.config import settings  # 延迟导入
    from openai import OpenAI  # 延迟导入，与项目现有 LLM 调用方式一致

    client = OpenAI(base_url=settings.llm_base_url, api_key=settings.llm_api_key, timeout=12)
    resp = client.chat.completions.create(
        model=settings.llm_model,
        messages=[{"role": "system", "content": system}, {"role": "user", "content": user}],
        temperature=0.1,
        max_tokens=max_tokens,
    )
    # DashScope 末尾可能返回 usage 包，choices 为空；直接取 [0] 会崩
    choices = getattr(resp, "choices", None) or []
    if not choices:
        return ""
    return (choices[0].message.content or "").strip()


def rewrite_query(question: str, history: str = "") -> str:
    """返回用于检索的查询；默认返回原问题，失败也返回原问题。"""
    original = str(question or "").strip()
    if not original:
        return original
    from app.config import settings  # 延迟导入

    if not _enabled() or settings.llm_mock or not settings.llm_api_key:
        return original

    try:
        prompt = "对话历史：{0}\n用户问题：{1}\n\n改写后的查询：".format(history or "（无）", original)
        rewritten = _call(REWRITE_SYSTEM, prompt, 80)
        rewritten = rewritten.splitlines()[0].strip() if rewritten else ""
        rewritten = rewritten[:40] or original

        if os.getenv("RAG_HYDE_ENABLED", "false").strip().lower() in ("1", "true", "yes", "on"):
            hypothesis = _call(HYDE_SYSTEM, "用户问题：{0}\n\n假设回答：".format(original), 160)
            if hypothesis:
                rewritten = (rewritten + " " + hypothesis[:160]).strip()
        return rewritten
    except Exception as exc:
        logger.warning("查询改写失败，使用原问题: %s", exc)
        return original
