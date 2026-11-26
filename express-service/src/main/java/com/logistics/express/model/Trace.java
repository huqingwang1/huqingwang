package com.logistics.express.model;

import java.util.List;

public record Trace(
        String expressNo,
        String company,
        String status,
        String eta,
        List<TraceNode> traces
) {
}
