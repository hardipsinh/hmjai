package com.hmjai.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public class AdminRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public AdminRepository(JdbcTemplate jdbc,ObjectMapper mapper) { this.jdbc=jdbc;this.mapper=mapper; }
    public Optional<AdminSettings> load() {
        return jdbc.query("SELECT value::text FROM app_settings WHERE key='native-runtime'",(rs,row)->{
            try { return mapper.readValue(rs.getString(1),AdminSettings.class); }
            catch(JsonProcessingException invalid) { throw new IllegalStateException("Saved native runtime settings are invalid",invalid); }
        }).stream().findFirst();
    }
    public void save(AdminSettings settings) {
        try {
            jdbc.update("INSERT INTO app_settings(key,value) VALUES ('native-runtime',?::jsonb) ON CONFLICT(key) DO UPDATE SET value=EXCLUDED.value,updated_at=now()",
                    mapper.writeValueAsString(settings));
        } catch(JsonProcessingException invalid) { throw new IllegalStateException("Cannot serialize runtime settings",invalid); }
    }
}
