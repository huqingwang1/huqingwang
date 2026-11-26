"""混合检索：BM25（jieba 分词）+ 向量（复用现有 Chroma）+ RRF 融合。

为什么不自己建第二套向量库：
    现有 app.rag.RAGStore 已经维护了 Chroma 实例（_vs）和文本块（chunks）。
    本模块直接复用这两个属性，避免重复 embedding、重复占内存（服务器只有 2G）。

降级路径：
    - rank_bm25 / jieba 未安装 → 跳过 BM25 路，只用向量；
    - Chroma 不可用 → 只用 BM25；
    - 两路都不可用 → 返回空列表，由 app.rag 回退到原有检索逻辑。
"""
import hashlib
import logging
import os

logger = logging.getLogger(__name__)

# 中文停用词：只做最轻量的过滤，避免引入额外词表文件
STOPWORDS = set(
    "的 了 和 是 在 我 你 他 她 它 们 这 那 个 些 吗 呢 吧 啊 哦 嗯 请 问 一下 "
    "有 没 不 要 会 能 可以 怎么 什么 哪 谁 多 少 为 被 把 给 对 从 到 与 或 "
    "， 。 ！ ？ 、 ： ； “ ” ‘ ’ （ ） 【 】 - — _ / \\ . , ! ? : ;".split()
)


def tokenize(text: str):
    """中文分词：优先 jieba，缺失时退化为单字切分。

    单字切分不是精确分词，但作为依赖缺失时的兜底仍能算 BM25 分数，
    比直接跳过 BM25 路要好。
    """
    if not text:
        return []
    try:
        import jieba  # 延迟导入，缺依赖不影响服务启动
        words = jieba.lcut(str(text))
    except Exception:
        words = list(str(text))
    return [w.strip() for w in words if w.strip() and w not in STOPWORDS]


class HybridRetriever:
    """持有 rag_store 引用，不复制其数据；索引按 chunks 内容哈希自动失效。"""

    def __init__(self, rag_store, rrf_k: int = None):
        self.rag = rag_store
        # RRF 常数 k 越大，低位排名的影响越小；60 是论文常用值
        self.rrf_k = int(rrf_k if rrf_k is not None else os.getenv("RAG_RRF_K", "60"))
        self._cache_key = None
        self._bm25 = None
        self._bm25_texts = []

    def invalidate(self):
        """知识库 reload 后清 BM25 缓存；不调用也可以，缓存键会自然失配。"""
        self._cache_key = None
        self._bm25 = None
        self._bm25_texts = []

    def _ensure_bm25(self):
        texts = [str(c) for c in (getattr(self.rag, "chunks", None) or []) if c]
        if not texts:
            return None
        key = hashlib.md5("\x00".join(texts).encode("utf-8")).hexdigest()
        if self._bm25 is not None and key == self._cache_key:
            return self._bm25
        try:
            from rank_bm25 import BM25Okapi  # 延迟导入
        except Exception as exc:
            logger.debug("rank_bm25 不可用，跳过 BM25 路: %s", exc)
            return None
        try:
            corpus = [tokenize(t) for t in texts]
            self._bm25 = BM25Okapi(corpus)
            self._bm25_texts = texts
            self._cache_key = key
            return self._bm25
        except Exception as exc:
            logger.warning("BM25 建索引失败: %s", exc)
            return None

    def _bm25_rank(self, query: str, top_n: int):
        """返回 [(文本, 分数), ...]，只保留分数大于 0 的条目。"""
        bm25 = self._ensure_bm25()
        if bm25 is None:
            return []
        try:
            scores = bm25.get_scores(tokenize(query))
        except Exception as exc:
            logger.warning("BM25 检索失败: %s", exc)
            return []
        pairs = sorted(enumerate(scores), key=lambda x: -x[1])
        return [(self._bm25_texts[i], float(s)) for i, s in pairs if s > 0][:top_n]

    def _vector_rank(self, query: str, top_n: int):
        """复用现有 Chroma 实例；不经过 rag.retrieve，避免递归调用。"""
        vs = getattr(self.rag, "_vs", None)
        if vs is None:
            return []
        try:
            docs = vs.similarity_search(query, k=top_n)
            return [(d.page_content, 1.0) for d in docs]
        except Exception as exc:
            logger.warning("Chroma 向量检索失败: %s", exc)
            return []

    @staticmethod
    def rrf(rankings, k=60):
        """RRF 融合：score(d) = Σ 1/(k + rank_i)，rank 从 1 开始。

        同一文档在两路都命中时分数相加，天然实现「 reciprocal rank 越高越靠前」。
        """
        scores = {}
        for ranking in rankings:
            for rank, text in enumerate(ranking, start=1):
                scores[text] = scores.get(text, 0.0) + 1.0 / (k + rank)
        return sorted(scores.items(), key=lambda x: -x[1])

    def retrieve(self, query: str, top_k: int = 3):
        """返回按 RRF 分数降序的文本列表；两路都失败时返回空列表。"""
        pool = max(int(top_k) * 3, 9)
        bm = self._bm25_rank(query, pool)
        vec = self._vector_rank(query, pool)
        if not bm and not vec:
            return []
        fused = self.rrf([[t for t, _ in bm], [t for t, _ in vec]], self.rrf_k)
        return [text for text, _ in fused[:top_k]]
