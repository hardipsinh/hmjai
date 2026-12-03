package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@DependsOnDatabaseInitialization
public class KnowledgePolicyRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public KnowledgePolicyRepository(JdbcTemplate jdbc,ObjectMapper mapper) {
        this.jdbc=jdbc;this.mapper=mapper;
    }
    public Optional<List<String>> load() {
        return jdbc.query("SELECT value::text FROM app_settings WHERE key='knowledge-network'",(rs,row)-> {
            try {
                return mapper.<List<String>>readValue(rs.getString(1),
                    mapper.getTypeFactory().constructCollectionType(List.class,String.class));
            } catch (java.io.IOException invalid) {
                throw new IllegalStateException("Saved knowledge website hosts are invalid",invalid);
            }
        }).stream().findFirst();
    }
    public void save(List<String> hosts) {
        try {
            jdbc.update("INSERT INTO app_settings(key,value) VALUES ('knowledge-network',?::jsonb) "
                + "ON CONFLICT(key) DO UPDATE SET value=EXCLUDED.value,updated_at=now()",
                mapper.writeValueAsString(hosts));
        } catch (java.io.IOException invalid) {
            throw new IllegalStateException("Cannot serialize knowledge website hosts",invalid);
        }
    }
}
