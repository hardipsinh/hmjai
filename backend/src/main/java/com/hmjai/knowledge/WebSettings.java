package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Desired, persistent public search policy. No key or external inference service is used. */
@Repository
public class WebSettings {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public record Config(boolean enabled, boolean guestEnabled, List<String> providerOrder,
                         List<String> blockedDomains, int maxConcurrent, int guestLimit,
                         int guestWindowSeconds, int userLimit, int userWindowSeconds) {
        public Config {
            providerOrder=providerOrder==null?List.of():List.copyOf(providerOrder);
            blockedDomains=blockedDomains==null?List.of():List.copyOf(blockedDomains);
        }
    }
    public WebSettings(JdbcTemplate jdbc,ObjectMapper mapper) { this.jdbc=jdbc;this.mapper=mapper; }
    public static Config defaults() { return new Config(false,true,List.of("DUCKDUCKGO","BING"),List.of(),2,10,600,20,60); }
    public Config get() {
        return jdbc.query("SELECT value::text FROM app_settings WHERE key='public-web'",(rs,row)-> {
            try { return mapper.readValue(rs.getString(1),Config.class); }
            catch(java.io.IOException invalid) { throw new IllegalStateException("Invalid public web settings",invalid); }
        }).stream().findFirst().orElseGet(WebSettings::defaults);
    }
    public Config save(Config input) {
        if(input==null || input.providerOrder().isEmpty() || input.providerOrder().size()>2
                || new HashSet<>(input.providerOrder()).size()!=input.providerOrder().size()
                || !Set.of("DUCKDUCKGO","BING").containsAll(input.providerOrder()))
            throw new IllegalArgumentException("Select DuckDuckGo and/or Bing in provider order");
        if(input.maxConcurrent()<1 || input.maxConcurrent()>4 || input.guestLimit()<1 || input.guestLimit()>1000
                || input.userLimit()<1 || input.userLimit()>1000 || input.guestWindowSeconds()<1
                || input.guestWindowSeconds()>86400 || input.userWindowSeconds()<1 || input.userWindowSeconds()>86400)
            throw new IllegalArgumentException("Invalid public web concurrency or rate limit");
        if(input.blockedDomains().size()>200) throw new IllegalArgumentException("At most 200 blocked domains are supported");
        List<String> domains=input.blockedDomains().stream().map(s->s.strip().toLowerCase(Locale.ROOT)).distinct().toList();
        for(String domain:domains) if(domain.length()>253 || !domain.matches("(?=.{1,253}$)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?") || domain.contains(".."))
            throw new IllegalArgumentException("Blocked domains must be plain hostnames");
        Config result=new Config(input.enabled(),input.guestEnabled(),input.providerOrder(),domains,input.maxConcurrent(),
                input.guestLimit(),input.guestWindowSeconds(),input.userLimit(),input.userWindowSeconds());
        try {
            jdbc.update("INSERT INTO app_settings(key,value) VALUES('public-web',?::jsonb) ON CONFLICT(key) DO UPDATE SET value=EXCLUDED.value,updated_at=now()",mapper.writeValueAsString(result));
        } catch(java.io.IOException invalid) { throw new IllegalStateException(invalid); }
        return result;
    }
    public boolean enabled() { return get().enabled(); }
    public List<String> blockedDomains() { return get().blockedDomains(); }
    public int maxConcurrentAcquisitions() { return get().maxConcurrent(); }
}
