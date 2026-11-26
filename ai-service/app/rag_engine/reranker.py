"""通义 rerank 重排（可插拔，默认关闭）。

重要事实：方案里的 gte-rerank 已于 2026-05-30 下线，官方推荐 qwen3-rerank。
新版有两个端点，都需要百炼业务空间 WorkspaceId：

  1. DashScope HTTP（嵌套结构）
     POST https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank
     body: {"model":..., "input":{"query":...,"documents":[...]},
            "parameters":{"return_documents":true,"top_n":n}}
  2. OpenAI 兼容（扁平结构）
     POST https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-api/v1/reranks
     body: {"model":..., "query":..., "documents":[...], "top_n":n, "return_documents":true}

配置（.env）：
    RERANK_ENABLED=false           # 默认关闭，填 true 才启用
    RERANK_BASE_URL=               # 完整端点 URL，可含 {WorkspaceId} 占位符
    RERANK_WORKSPACE_ID=           # 业务空间 ID（URL 含占位符时必填）
    RERANK_MODEL=qwen3-rerank
    RERANK_API_KEY=                # 留空则复用 LLM_API_KEY
    RERANK_TIMEOUT=8

任何异常都返回原顺序，绝不打断问答。
"""
import logging
import os

logger = logging.getLogger(__name__)

DEFAULT_MODEL = "qwen3-rerank"


def _enabled() -> bool:
    return os.getenv("RERANK_ENABLED", "false").strip().lower() in ("1", "true", "yes", "on")


def _base_url() -> str:
    template = os.getenv("RERANK_BASE_URL", "").strip()
    if not template:
        return ""
    if "{WorkspaceId}" in template:
        workspace = os.getenv("RERANK_WORKSPACE_ID", "").strip()
        if not workspace:
            logger.debug("RERANK_BASE_URL 含 WorkspaceId 占位符但未配置，跳过重排")
            return ""
        template = template.replace("{WorkspaceId}", workspace)
    return template.rstrip("/")


def _api_key() -> str:
    from app.config import settings  # 延迟导入：缺依赖时模块仍可加载

    return os.getenv("RERANK_API_KEY", "").strip() or (settings.llm_api_key or "")


def _payload(query: str, docs, style: str, top_n: int):
    model = os.getenv("RERANK_MODEL", "").strip() or DEFAULT_MODEL
    if style == "openai":
        return {
            "model": model,
            "query": query,
            "documents": docs,
            "top_n": top_n,
            "return_documents": False,
        }
    return {
        "model": model,
        "input": {"query": query, "documents": docs},
        "parameters": {"return_documents": False, "top_n": top_n},
    }


def _parse(data: dict, docs):
    """兼容两种响应：output.results（DashScope）与 results（OpenAI 兼容）。"""
    results = (data.get("output") or {}).get("results") or data.get("results") or []
    if not isinstance(results, list):
        return []
    ordered = sorted(results, key=lambda r: -(float(r.get("relevance_score") or 0)))
    out = []
    for item in ordered:
        try:
            idx = int(item.get("index", -1))
        except (TypeError, ValueError):
            continue
        if 0 <= idx < len(docs) and docs[idx] not in out:
            out.append(docs[idx])
    return out


def rerank(query: str, docs, top_n: int = None):
    """按相关性重排文档；未启用/配置缺失/调用失败时返回原顺序。"""
    docs = [str(d) for d in (docs or []) if d]
    if not docs:
        return []
    n = int(top_n) if top_n else len(docs)
    if not _enabled():
        return docs[:n]

    url = _base_url()
    key = _api_key()
    if not url or not key:
        logger.debug("rerank 配置不完整（URL 或 Key 缺失），跳过重排")
        return docs[:n]

    style = "openai" if "/compatible-api/" in url else "dashscope"
    timeout = float(os.getenv("RERANK_TIMEOUT", "8") or 8)
    try:
        import httpx  # 延迟导入

        resp = httpx.post(
            url,
            headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
            json=_payload(query, docs, style, n),
            timeout=timeout,
        )
        resp.raise_for_status()
        data = resp.json()
        if data.get("code"):
            raise RuntimeError(str(data.get("message") or data.get("code")))
        ranked = _parse(data, docs)
        if not ranked:
            raise RuntimeError("rerank 响应中没有可用结果")
        return ranked[:n]
    except Exception as exc:
        logger.warning("通义 rerank 调用失败，保持原排序: %s", exc)
        return docs[:n]
