package com.hmjai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Set;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Synchronous compatibility subset for the testcase-automation local provider. */
@RestController
public class ResponsesController {
  private static final Set<String> FIELDS =
      Set.of("model", "input", "instructions", "temperature", "stream", "use_knowledge",
          "timeout_seconds", "response_schema", "max_output_tokens", "record_for_learning", "use_examples", "mode", "search_query");
  private static final org.slf4j.Logger LOG =
      org.slf4j.LoggerFactory.getLogger(ResponsesController.class);
  private final AskService service;

  public ResponsesController(AskService service) { this.service = service; }

  @PostMapping(value = {"/v1/responses", "/api/v1/responses"}, produces = MediaType.APPLICATION_JSON_VALUE)
  public Map<String, Object> responses(@RequestBody JsonNode body) {
    if (!body.isObject()) throw invalid("Request body must be an object");
    body.fieldNames().forEachRemaining(field -> {
      if (!FIELDS.contains(field)) throw invalid("Unsupported field: " + field);
    });
    if (!body.path("model").isTextual() || !body.path("model").asText().equals("hmjai-local"))
      throw invalid("Use model 'hmjai-local'; the active model is selected in Administration");
    if (!body.path("input").isTextual()) throw invalid("Input must be a text string");
    JsonNode instructions = body.get("instructions");
    if (instructions != null && !instructions.isNull() && !instructions.isTextual())
      throw invalid("Instructions must be a text string");
    JsonNode temperature = body.get("temperature");
    if (temperature != null && (!temperature.isNumber() || temperature.doubleValue() != 0))
      throw invalid("Only temperature 0 is supported; omit it to use that default");
    JsonNode stream = body.get("stream");
    if (stream != null && (!stream.isBoolean() || stream.booleanValue()))
      throw invalid("This compatibility endpoint supports stream:false only");
    JsonNode knowledge = body.get("use_knowledge"), timeout = body.get("timeout_seconds");
    JsonNode modeNode = body.get("mode"), searchQuery = body.get("search_query");
    if (modeNode != null && (!modeNode.isTextual() || !Set.of("OFFLINE", "ONLINE_ASSISTED", "ONLINE").contains(modeNode.textValue())))
      throw invalid("mode must be OFFLINE, ONLINE_ASSISTED, or ONLINE");
    if (searchQuery != null && !searchQuery.isTextual()) throw invalid("search_query must be a text string");
    String mode = modeNode == null ? "OFFLINE" : modeNode.textValue();
    if (knowledge != null && !knowledge.isBoolean()) throw invalid("use_knowledge must be a boolean");
    if (timeout != null && (!timeout.isIntegralNumber() || !timeout.canConvertToInt()))
      throw invalid("timeout_seconds must be an integer");
    JsonNode maxTokens = body.get("max_output_tokens");
    JsonNode capture=body.get("record_for_learning"),examples=body.get("use_examples");
    if(capture!=null && !capture.isBoolean()) throw invalid("record_for_learning must be a boolean");
    if(examples!=null && !examples.isBoolean()) throw invalid("use_examples must be a boolean");
    if (maxTokens != null && (!maxTokens.isIntegralNumber() || !maxTokens.canConvertToInt()))
      throw invalid("max_output_tokens must be an integer");
    var job = service.create(new AskService.Request(body.get("input").textValue(), null,
        mode, body.get("response_schema"),
        instructions == null || instructions.isNull() ? null : instructions.textValue(),
        knowledge == null || knowledge.booleanValue(), timeout == null ? service.integrationTimeoutSeconds() : timeout.intValue(),
        maxTokens == null ? null : maxTokens.intValue(),capture!=null && capture.booleanValue(),examples!=null && examples.booleanValue(),
        searchQuery == null ? null : searchQuery.textValue()));
    var result = service.execute(job, ignored -> {});
    var response = new java.util.LinkedHashMap<String, Object>();
    response.put("id", "resp_" + result.requestId());
    response.put("object", "response");
    response.put("model", result.metadata().get("modelName"));
    response.put("output_text", "JSON".equals(result.outputFormat())
        ? service.json(result.output()) : result.output());
    response.put("metadata", result.metadata());
    if (result.metadata().containsKey("usage")) response.put("usage", result.metadata().get("usage"));
    return response;
  }

  private static ApiException invalid(String message) {
    return new ApiException("INVALID_INPUT", message, 400);
  }

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, Object>> error(ApiException error) {
    var body=new java.util.LinkedHashMap<String,Object>();
    body.put("code",error.code);body.put("message",error.getMessage());
    if(!error.metadata.isEmpty()) body.put("metadata",error.metadata);
    return ResponseEntity.status(error.status == 499 ? 408 : error.status)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body);
  }

  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, Object>> malformed(Exception ignored) {
    return error(invalid("Request JSON is invalid"));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, Object>> unexpected(Exception error) {
    LOG.error("Responses request failed", error);
    return error(new ApiException("INTERNAL_ERROR", "Request could not be completed", 500));
  }
}
