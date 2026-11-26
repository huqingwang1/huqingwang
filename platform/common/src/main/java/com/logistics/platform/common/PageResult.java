package com.logistics.platform.common;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用分页结果（前端 el-pagination 直接使用）。
 * <p>
 * total = 总条数；page = 当前页码（1 基）；size = 每页条数；items = 当前页数据。
 */
@Data
public class PageResult<T> {

    private long total;
    private int page;
    private int size;
    private List<T> items;

    public PageResult() {
    }

    public PageResult(long total, int page, int size, List<T> items) {
        this.total = total;
        this.page = page;
        this.size = size;
        this.items = items;
    }

    /** 基于 Spring Data 数据库层分页（Page）构造。解耦 common 对 spring-data 的依赖：
     *  由调用方传入 total 与当前页 content（均为 Page 的 getter）。reqPage/reqSize 为前端 1 基页码/页大小。 */
    public static <T> PageResult<T> fromPage(long total, List<T> content, int reqPage, int reqSize) {
        return new PageResult<>(total, reqPage, reqSize, content);
    }

    /** 基于已加载的内存 List（服务层已过滤/排序）切片分页。 */
    public static <T> PageResult<T> fromList(List<T> all, int page, int size) {
        int total = (all == null) ? 0 : all.size();
        int from = Math.max(0, (page - 1) * size);
        int to = Math.min(total, from + size);
        List<T> items = (from >= total) ? List.of() : new ArrayList<>(all.subList(from, to));
        return new PageResult<>(total, page, size, items);
    }
}
