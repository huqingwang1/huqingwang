"""rag_engine：Hybrid RAG 增强引擎（可插拔，默认不影响原有 RAG 链路）。

模块划分：
    hybrid_retriever  BM25 + 向量 + RRF 融合
    reranker          通义 qwen3-rerank 重排（可插拔，默认关闭）
    query_rewriter    查询改写 / HyDE（可插拔，默认关闭）
    citation          引用编号拼接与校验
    evaluator         RAGAS 离线评测（可选依赖）

所有模块都遵循同一条原则：任何依赖缺失、配置缺失、网络失败都自动降级，
不能让问答主链路抛异常。对外入口仍是 app.rag 的 retrieve / answer。
"""
from app.rag_engine.citation import (
    CITATION_RULE,
    extract_citations,
    number_context,
    strip_numbers,
    validate_citations,
)
from app.rag_engine.hybrid_retriever import HybridRetriever
from app.rag_engine.query_rewriter import rewrite_query
from app.rag_engine.reranker import rerank

__all__ = [
    "HybridRetriever",
    "rewrite_query",
    "rerank",
    "number_context",
    "strip_numbers",
    "extract_citations",
    "validate_citations",
    "CITATION_RULE",
]
