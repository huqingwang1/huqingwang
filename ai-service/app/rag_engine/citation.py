"""引用溯源：给检索条目编号，并校验回答中的引用是否合法。

注意与现有提示词的关系：
    prompts.py 的 QA_USER_TEMPLATE 原本只要求结尾标注「（来源：物流帮助中心）」，
    那是统一来源标注，不是逐条引用。本模块提供编号规则片段，由 rag.answer()
    和 QA_USER_TEMPLATE 共同使用，让 LLM 在关键结论后标 [1][2]。
"""
import re

CITATION_RULE = (
    "若使用了某条资料，请在对应结论后标注其编号，如 [1]、[2]；"
    "不要编造资料中没有的编号。若资料无法回答，只回答："
    "「抱歉，知识库中暂时没有相关信息，我帮您转人工。」"
)

_MARKER = re.compile(r"^\s*\[\d{1,2}\]\s*")


def number_context(docs):
    """把检索结果拼成带编号的条目，编号从 1 开始。"""
    out = []
    for i, doc in enumerate(docs or [], start=1):
        text = str(doc).strip()
        if not text:
            continue
        out.append("[{0}] {1}".format(i, _MARKER.sub("", text)))
    return out


def strip_numbers(docs):
    """去掉已有编号，用于评测时还原原文。"""
    return [_MARKER.sub("", str(d)).strip() for d in (docs or [])]


def extract_citations(text):
    """提取回答中出现的所有引用编号。"""
    return [int(n) for n in re.findall(r"\[(\d{1,2})\]", text or "")]


def validate_citations(text, total_docs):
    """检查引用编号是否都在 1..total_docs 范围内。"""
    return all(1 <= n <= int(total_docs) for n in extract_citations(text))
