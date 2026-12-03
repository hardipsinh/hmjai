package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class SchemaGuardTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void structuredResponseMustBeOneCompleteJsonValue() {
    var guard = new SchemaGuard(mapper);
    assertThat(guard.parse("{\"name\":\"valid\"} trailing text")).isNull();
    assertThat(guard.parse("{} {} ")).isNull();
  }

  @Test
  void rejectsRemoteMetaschemaAndRecursiveReference() throws Exception {
    var guard = new SchemaGuard(mapper);
    assertThatThrownBy(
            () ->
                guard.check(
                    mapper.readTree(
                        "{\"$schema\":\"https://evil.test/meta\",\"type\":\"object\"}")))
        .isInstanceOf(ApiException.class);
    assertThatThrownBy(
            () -> guard.check(mapper.readTree("{\"$recursiveRef\":\"https://evil.test/schema\"}")))
        .isInstanceOf(ApiException.class);
  }

  @Test
  void rejectsRemoteReferencesBeforeSchemaCompilation() throws Exception {
    var schema =
        mapper.readTree(
            "{\"type\":\"object\",\"properties\":{\"x\":{\"$ref\":\"https://evil.test/schema\"}}}");
    assertThatThrownBy(() -> new SchemaGuard(mapper).check(schema))
        .isInstanceOf(ApiException.class);
  }

  @Test
  void validatesObjectsAgainstRequiredProperties() throws Exception {
    var guard = new SchemaGuard(mapper);
    var schema =
        mapper.readTree(
            "{\"type\":\"object\",\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}");
    guard.check(schema);
    assertThat(guard.valid(schema, mapper.readTree("{}"))).isFalse();
    assertThat(guard.valid(schema, mapper.readTree("{\"name\":\"local\"}"))).isTrue();
  }
}
