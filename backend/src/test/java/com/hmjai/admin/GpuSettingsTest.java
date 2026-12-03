package com.hmjai.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;

class GpuSettingsTest {
  @TempDir Path directory;
  final ObjectMapper mapper=new ObjectMapper();
  @Test void legacySettingsRemainCpuAndExplicitVulkanSelectsOnlyRequestedDevice() throws Exception {
    var legacy=SettingsValidatorTest.valid(directory,"chat.gguf");
    var json=(ObjectNode)mapper.valueToTree(legacy);
    assertThat(json.path("computeBackend").asText()).isEqualTo("CPU");
    json.put("computeBackend","VULKAN");json.put("gpuLayers",99);json.put("gpuDevice","Vulkan0");
    Files.write(directory.resolve("ggml-vulkan.dll"),new byte[]{1});
    var selected=mapper.treeToValue(json,AdminSettings.class);
    assertThatCode(()->new SettingsValidator().validate(selected)).doesNotThrowAnyException();
    assertThat(NativeLlamaRuntime.command(selected,RuntimeDriver.Kind.CHAT))
        .containsSubsequence("--gpu-layers","99","--device","Vulkan0");
    assertThat(NativeLlamaRuntime.command(selected,RuntimeDriver.Kind.EMBEDDING))
        .containsSubsequence("--gpu-layers","0","--device","none");
  }
  @Test void invalidGpuSettingsAndCpuOnlyNativeDirectoryFailBeforeActivation() throws Exception {
    var json=(ObjectNode)mapper.valueToTree(SettingsValidatorTest.valid(directory,"chat.gguf"));
    json.put("computeBackend","VULKAN");json.put("gpuLayers",99);
    assertThatThrownBy(()->new SettingsValidator().validate(mapper.treeToValue(json,AdminSettings.class)))
        .isInstanceOf(IllegalArgumentException.class);
    Files.write(directory.resolve("ggml-vulkan.dll"),new byte[]{1});
    json.put("gpuLayers",0);
    assertThatThrownBy(()->new SettingsValidator().validate(mapper.treeToValue(json,AdminSettings.class))).isInstanceOf(IllegalArgumentException.class);
    json.put("gpuLayers",99);json.put("gpuDevice","CUDA0");
    assertThatThrownBy(()->new SettingsValidator().validate(mapper.treeToValue(json,AdminSettings.class))).isInstanceOf(IllegalArgumentException.class);
  }
}
