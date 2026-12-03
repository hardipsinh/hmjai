package com.hmjai;

public class ApiException extends RuntimeException {
  public final String code;
  public final int status;
  public final java.util.Map<String,Object> metadata;

  public ApiException(String code, String message, int status) {
    this(code,message,status,java.util.Map.of());
  }

  public ApiException(String code, String message, int status, java.util.Map<String,Object> metadata) {
    super(message);
    this.code = code;
    this.status = status;
    this.metadata = java.util.Map.copyOf(metadata);
  }
}
