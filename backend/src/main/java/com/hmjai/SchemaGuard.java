package com.hmjai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.springframework.stereotype.Component;

@Component
public class SchemaGuard {
  private final ObjectMapper mapper;

  public SchemaGuard(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  public void check(JsonNode schema) {
    if (schema == null) return;
    if (!schema.isObject() || schema.toString().length() > 16000)
      throw new ApiException(
          "INVALID_SCHEMA", "Schema must be an object of at most 16000 characters", 400);
    walk(schema, 0, new int[] {0});
    try {
      JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
          .getSchema(schema)
          .initializeValidators();
    } catch (Exception e) {
      throw new ApiException("INVALID_SCHEMA", "Invalid JSON Schema", 400);
    }
  }

  private void walk(JsonNode node, int depth, int[] count) {
    if (depth > 24 || ++count[0] > 1000)
      throw new ApiException("INVALID_SCHEMA", "Schema exceeds complexity limit", 400);
    if (node.isObject()) {
      var it = node.fields();
      while (it.hasNext()) {
        var f = it.next();
        if ((f.getKey().equals("$ref")
                || f.getKey().equals("$dynamicRef")
                || f.getKey().equals("$recursiveRef"))
            && (!f.getValue().isTextual() || !f.getValue().asText().startsWith("#/")))
          throw new ApiException(
              "INVALID_SCHEMA", "Only local JSON pointer references are permitted", 400);
        if (f.getKey().equals("$id") || f.getKey().equals("$schema")) {
          if (f.getKey().equals("$id"))
            throw new ApiException("INVALID_SCHEMA", "Schema identifiers are not permitted", 400);
          if (f.getKey().equals("$schema")
              && !java.util.Set.of(
                      "https://json-schema.org/draft/2020-12/schema",
                      "https://json-schema.org/draft/2019-09/schema",
                      "http://json-schema.org/draft-07/schema#")
                  .contains(f.getValue().asText()))
            throw new ApiException(
                "INVALID_SCHEMA",
                "Only bundled standard JSON Schema metaschemas are permitted",
                400);
        }
        walk(f.getValue(), depth + 1, count);
      }
    } else if (node.isArray()) node.forEach(n -> walk(n, depth + 1, count));
  }

  public boolean valid(JsonNode schema, JsonNode value) {
    return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
        .getSchema(schema)
        .validate(value)
        .isEmpty();
  }

  public JsonNode parse(String text) {
    try {
      return mapper
          .reader()
          .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .readTree(text);
    } catch (Exception e) {
      return null;
    }
  }
}
