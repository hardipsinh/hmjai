package com.hmjai;

import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.*;
import static org.assertj.core.api.Assertions.*;

class InstallationConfigTest {
  @Test void standaloneConfigurationResolvesRelocatedPathsAndExternalSecrets() throws Exception {
    var properties=new Properties();
    try(var reader=Files.newBufferedReader(Path.of("../deployment/application.properties"))) { properties.load(reader); }
    var sources=new MutablePropertySources();
    sources.addLast(new MapPropertySource("external",java.util.Map.of("user.dir","C:/Install with spaces/HMJ", "HMJAI_DB_PASSWORD","test-only-secret")));
    sources.addLast(new PropertiesPropertySource("installation",properties));
    var resolver=new PropertySourcesPropertyResolver(sources);
    assertThat(resolver.getProperty("hmjai.runtime-mode")).isEqualTo("EMBEDDED");
    assertThat(resolver.getProperty("hmjai.native-library-directory")).startsWith("C:/Install with spaces/HMJ/");
    assertThat(resolver.getProperty("HMJAI_CHAT_MODEL_PATH")).startsWith("C:/Install with spaces/HMJ/models/");
    assertThat(resolver.getProperty("spring.datasource.password")).isEqualTo("test-only-secret");
    sources.addFirst(new MapPropertySource("commandLine",java.util.Map.of("server.port","8095","HMJAI_CHAT_MODEL_PATH","C:/Other/model.gguf")));
    assertThat(resolver.getProperty("server.port")).isEqualTo("8095");
    assertThat(resolver.getProperty("HMJAI_CHAT_MODEL_PATH")).isEqualTo("C:/Other/model.gguf");
    assertThat(properties.getProperty("HMJAI_PROJECT_ROOT")).isNull();
  }
}
