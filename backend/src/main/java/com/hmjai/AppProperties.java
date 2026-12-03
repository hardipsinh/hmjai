package com.hmjai;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("hmjai")
public class AppProperties {
  private volatile String llamaUrl = "http://127.0.0.1:8081",
      modelVersion = "Qwen3-4B-Q4_K_M",
      modelFingerprint = "unconfigured",
      promptVersion = "unified-v1";
  private volatile String runtimeMode = "SERVER";
  private String nativeLibraryDirectory = "";
  public String getNativeLibraryDirectory() { return nativeLibraryDirectory; }
  public void setNativeLibraryDirectory(String value) { nativeLibraryDirectory = value == null ? "" : value; }
  private volatile String inferenceProfile = "default";
  private volatile String computeBackend = "CPU", computeDevice = "CPU";
  private volatile int gpuLayers;
  public String getComputeBackend() { return computeBackend; }
  public void setComputeBackend(String value) { computeBackend=value; }
  public String getComputeDevice() { return computeDevice; }
  public void setComputeDevice(String value) { computeDevice=value; }
  public int getGpuLayers() { return gpuLayers; }
  public void setGpuLayers(int value) { gpuLayers=value; }
  public String getInferenceProfile() { return inferenceProfile; }
  public void setInferenceProfile(String value) { inferenceProfile = value; }
  public String getRuntimeMode() { return runtimeMode; }
  public void setRuntimeMode(String value) { runtimeMode = value; }
  private volatile int contextSize = 4096, maxTokens = 512, timeoutSeconds = 120;
  private int responsesTimeoutSeconds = 55;
  private String responsesApiKey = "";
  public String getResponsesApiKey() { return responsesApiKey; }
  public void setResponsesApiKey(String value) { responsesApiKey = value == null ? "" : value; }
  public int getResponsesTimeoutSeconds() { return responsesTimeoutSeconds; }
  public void setResponsesTimeoutSeconds(int value) {
    if (value < 1) throw new IllegalArgumentException("Responses deadline must be positive");
    responsesTimeoutSeconds = value;
  }

  public String getLlamaUrl() {
    return llamaUrl;
  }

  public void setLlamaUrl(String v) {
    llamaUrl = v;
  }

  public String getModelVersion() {
    return modelVersion;
  }

  public void setModelVersion(String v) {
    modelVersion = v;
  }

  public String getModelFingerprint() {
    return modelFingerprint;
  }

  public void setModelFingerprint(String v) {
    modelFingerprint = v;
  }

  public String getPromptVersion() {
    return promptVersion;
  }

  public void setPromptVersion(String v) {
    promptVersion = v;
  }

  public int getContextSize() {
    return contextSize;
  }

  public void setContextSize(int v) {
    contextSize = v;
  }

  public int getMaxTokens() {
    return maxTokens;
  }

  public void setMaxTokens(int v) {
    maxTokens = v;
  }

  public int getTimeoutSeconds() {
    return timeoutSeconds;
  }

  public void setTimeoutSeconds(int v) {
    timeoutSeconds = v;
  }

  public String identity() {
    return modelVersion + ":" + modelFingerprint;
  }
}
