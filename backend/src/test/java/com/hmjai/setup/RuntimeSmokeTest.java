package com.hmjai.setup;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class RuntimeSmokeTest {
  @Test void runtimeLoadsFfmTlsJdbcAndManagementWithoutDatabaseOrModelProcesses() throws Exception {
    assertThat(RuntimeSmoke.verify(null)).contains("FFM", "TLS", "JDBC", "management", "http", "beans");
  }
}
