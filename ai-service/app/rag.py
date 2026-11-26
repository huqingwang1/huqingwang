"""RAG 知识库问答（方案 A 流程设计第 5 条）—— 本次改造接入 LangChain + ChromaDB 向量库。

向量化流程（改造点）：
  - 嵌入模型：通义千问 text-embedding-v2（通过 OpenAI 兼容接口，复用同一 DashScope Key）
  - 向量库：ChromaDB（embedded 本地持久化，persist_directory 默认
            ai-service/data/chroma），由 LangChain 的 langchain_chroma.Chroma 封装；
            启动时把 kb.json 的文本片段灌入集合，重启后命中已有集合则跳过重算 embedding。
  - 检索：similarity_search 取 top-k，作为上下文交给通义千问生成答案。

向后兼容 / 不破坏既有功能（核心约束）：
  - 对外接口仍是 retrieve(query, top_k) 与 answer(query) 两个方法
    （agent.chat_stream 的 qa 分支调 retrieve，agent.llm_reply 的 qa 分支调 answer），
    签名、返回结构（answer 返回 {answer, context}）与旧版完全一致。
  - 四层降级，保证「无论环境如何，服务都能起来、测试无报错」：
      ① RAG_BACKEND != "chroma" → 走原内存/关键词兜底（含 pg 后端原样保留）；
      ② langchain_chroma / langchain_openai / chromadb 未安装 → 自动回退内存关键词；
      ③ 无 LLM Key 或 llm_mock=True → 跳过向量化，检索走关键词兜底；
      ④ embeddings API 调用失败（网络/配额）→ 捕获异常，降级关键词兜底。
"""
import hashlib
import logging
import os
from pathlib import Path

from openai import OpenAI

logger = logging.getLogger(__name__)

from app.config import settings
from app import kb as kb_store

EMBED_MODEL = os.getenv("RAG_EMBED_MODEL", "text-embedding-v2")
# 嵌入接口地址：默认复用对话 LLM 的兼容地址；可单独用 RAG_EMBED_BASE_URL 覆盖
# （部署时建议把对话与嵌入都指向 DashScope compatible-mode：
#  https://dashscope.aliyuncs.com/compatible-mode/v1）
EMBED_BASE_URL = os.getenv("RAG_EMBED_BASE_URL") or settings.llm_base_url

# 检索后端：memory（默认零依赖演示）/ pg（pgvector 持久化）/ chroma（ChromaDB 向量库）
RAG_BACKEND = os.getenv("RAG_BACKEND", "chroma").lower()

# Chroma 持久化目录（embedded 本地落盘，无需起服务）
CHROMA_DIR = os.getenv("CHROMA_PERSIST_DIR") or str(
    Path(__file__).resolve().parent.parent / "data" / "chroma"
)


class DashScopeEmbeddings:
    """通义千问 text-embedding-v2 嵌入（OpenAI 兼容接口）。

    为什么不用 langchain_openai.OpenAIEmbeddings：
        该封装发给 DashScope compatible-mode 的 embeddings 请求体，
        DashScope 会报 `input.contents is neither str nor list of str`
        （把请求错当成其原生 API 格式）。已验证直接用 openai SDK 的
        client.embeddings.create(model, input=[...]) 可正常返回 1536 维向量。
    本类只暴露 langchain 约定的 embed_documents / embed_query 两个方法，
    供 langchain_chroma.Chroma 调用，其余不变。
    """

    def __init__(self, model: str = EMBED_MODEL, api_key: str = None, base_url: str = None):
        self.model = model
        self._client = OpenAI(base_url=base_url, api_key=api_key)

    @staticmethod
    def _batch(items, size=16):
        for i in range(0, len(items), size):
            yield items[i:i + size]

    def embed_documents(self, texts):
        out = []
        for chunk in self._batch(list(texts)):
            resp = self._client.embeddings.create(model=self.model, input=chunk)
            out.extend(d.embedding for d in resp.data)
        return out

    def embed_query(self, text: str):
        return self.embed_documents([text])[0]


def _cosine(a, b):
    dot = sum(x * y for x, y in zip(a, b))
    na = sum(x * x for x in a) ** 0.5
    nb = sum(y * y for y in b) ** 0.5
    return dot / (na * nb) if na and nb else 0.0


class RAGStore:
    def __init__(self):
        self.chunks = []
        self.embeddings = []
        self._client = None
        self._ready = False
        self.pg_mode = (RAG_BACKEND == "pg")
        self._vs = None          # LangChain Chroma 实例
        self._use_chroma = False
        self._hybrid = None      # HybridRetriever 懒实例（rag_engine）

    def _get_client(self):
        if self._client is None:
            self._client = OpenAI(base_url=settings.llm_base_url, api_key=settings.llm_api_key)
        return self._client

    # ------------------------------------------------------------------
    # Chroma 建库（LangChain 封装）。任意失败 → 返回 False，由 build() 降级。
    # ------------------------------------------------------------------
    def _build_chroma(self) -> bool:
        if not settings.llm_api_key or settings.llm_mock:
            return False
        try:
            from langchain_chroma import Chroma
        except Exception:
            return False
        try:
            emb = DashScopeEmbeddings(
                model=EMBED_MODEL,
                api_key=settings.llm_api_key,
                base_url=EMBED_BASE_URL,
            )
            self._vs = Chroma(
                collection_name="logistics_kb",
                embedding_function=emb,
                persist_directory=CHROMA_DIR,
            )
            texts = [c["text"] for c in self.kb]
            # 确定性 id：相同文本在多次重启间不会重复灌入（避免重复 embedding + 重复检索）
            ids = [hashlib.md5(t.encode("utf-8")).hexdigest() for t in texts]
            try:
                existing = set(self._vs.get(ids=ids).get("ids", []))
            except Exception:
                existing = set()
            missing = [(t, i) for t, i in zip(texts, ids) if i not in existing]
            if missing:
                self._vs.add_texts(
                    [t for t, _ in missing], ids=[i for _, i in missing]
                )
            self._use_chroma = True
            return True
        except Exception:
            self._vs = None
            self._use_chroma = False
            return False

    def build(self):
        """启动时为知识库每个 chunk 生成 embedding 并建索引。
        知识条目来自 kb.json（可由 /kb 接口增删改）。"""
        self.kb = kb_store.load()
        self.chunks = [c["text"] for c in self.kb]
        # pgvector 持久化后端：向量存 PostgreSQL（原样保留）
        if self.pg_mode:
            try:
                import app.rag_pg as rag_pg
                rag_pg.build()
                self._ready = True
                return
            except Exception:
                self.pg_mode = False
        # 优先走 Chroma 向量库；失败自动降级
        if RAG_BACKEND == "chroma" and self._build_chroma():
            self._ready = True
            return
        # ===== 降级路径：内存关键词兜底（原有行为，保证永远可用）=====
        if not settings.llm_api_key or settings.llm_mock:
            self._ready = True
            return
        try:
            client = self._get_client()
            texts = [c["text"] for c in self.kb]
            resp = client.embeddings.create(model=EMBED_MODEL, input=texts)
            self.embeddings = [d.embedding for d in resp.data]
        except Exception:
            # embeddings 调用失败（网络/配额）：降级为关键词检索，保证服务可用
            self.embeddings = []
        self._ready = True

    def reload(self):
        """知识库变更后重建（重新读取 kb.json 并重新向量化）。"""
        self._ready = False
        self.embeddings = []
        self._vs = None
        self._use_chroma = False
        self._hybrid = None
        self.build()

    def _retrieve_legacy(self, query: str, top_k: int = 3):
        """原有检索逻辑：Chroma 单路 → 内存关键词兜底。作为 rag_engine 的降级路径。"""
        if not self._ready:
            self.build()
        # pgvector 后端：直接向量检索
        if self.pg_mode:
            try:
                import app.rag_pg as rag_pg
                return rag_pg.retrieve(query, top_k)
            except Exception:
                self.pg_mode = False  # 回退内存
        # Chroma 向量检索（优先）
        if self._use_chroma and self._vs is not None:
            try:
                docs = self._vs.similarity_search(query, k=top_k)
                return [d.page_content for d in docs]
            except Exception:
                self._use_chroma = False  # 检索失败回退关键词
        # ===== 无 embedding（MOCK/无Key/Chroma 不可用）：简单关键词重叠兜底 =====
        if not self.embeddings:
            q = set(query)
            scored = []
            for i, c in enumerate(self.chunks):
                overlap = len(q & set(c))
                scored.append((overlap, i))
            scored.sort(reverse=True)
            return [self.chunks[i] for _, i in scored[:top_k] if _ > 0]
        client = self._get_client()
        q_emb = client.embeddings.create(model=EMBED_MODEL, input=query).data[0].embedding
        scored = [(_cosine(q_emb, e), i) for i, e in enumerate(self.embeddings)]
        scored.sort(reverse=True)
        return [self.chunks[i] for _, i in scored[:top_k]]

    def retrieve(self, query: str, top_k: int = 3):
        """对外入口：优先 rag_engine 全链路，任何失败回退原检索。

        开关 RAG_ENGINE_ENABLED=false 可完全关闭新引擎，行为与原版一致。
        """
        if os.getenv("RAG_ENGINE_ENABLED", "true").strip().lower() in (
            "0", "false", "no", "off"
        ):
            return self._retrieve_legacy(query, top_k)
        try:
            from app.rag_engine import HybridRetriever, number_context, rerank, rewrite_query

            if self._hybrid is None:
                self._hybrid = HybridRetriever(self)
            search_query = rewrite_query(query)
            docs = self._hybrid.retrieve(search_query, top_k=top_k)
            if not docs:
                return self._retrieve_legacy(query, top_k)
            docs = rerank(search_query, docs, top_n=top_k)
            return number_context(docs)
        except Exception as exc:
            logger.warning("rag_engine 检索失败，回退原逻辑: %s", exc)
            return self._retrieve_legacy(query, top_k)

    def answer(self, query: str) -> dict:
        """RAG 问答：检索 top-k → 通义千问基于上下文生成答案。"""
        ctx = self.retrieve(query, top_k=3)
        if not ctx:
            return {"answer": "抱歉，我没找到相关知识，已为您转接人工客服了解。", "context": []}
        if settings.llm_mock or not settings.llm_api_key:
            # MOCK：直接拼接检索片段
            ans = "📚 根据知识库：\n" + "\n".join(f"· {c}" for c in ctx)
            return {"answer": ans, "context": ctx}
        from app.agent import _call_llm
        from app.prompts import QA_SYSTEM, QA_USER_TEMPLATE
        ctx_text = "\n---\n".join(ctx)
        from app.rag_engine.citation import CITATION_RULE

        user_prompt = (
            QA_USER_TEMPLATE.format(ctx_text=ctx_text, message=query)
            + "\n\n" + CITATION_RULE
        )
        ans = _call_llm([
            {"role": "system", "content": QA_SYSTEM},
            {"role": "user", "content": user_prompt},
        ])
        return {"answer": ans, "context": ctx}


# 单例：应用启动时调用 rag.build()
rag = RAGStore()
