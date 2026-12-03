package com.hmjai.knowledge;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record WebContext(String text,List<Map<String,Object>> sources,String version,boolean internetUsed,
                         String outcome,String evidenceStatus,List<UUID> revisionIds) {
    public WebContext {
        sources=sources.stream().map(Map::copyOf).toList();
        revisionIds=List.copyOf(revisionIds);
    }
    public static WebContext empty() { return empty("OFFLINE"); }
    public static WebContext empty(String outcome) { return new WebContext("",List.of(),"",false,outcome,"NONE",List.of()); }
}
