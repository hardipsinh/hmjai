package com.hmjai.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class RuntimeModeSettingsTest {
  @TempDir Path directory;
  final ObjectMapper mapper = new ObjectMapper();

  @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="HMJAI_NATIVE_TESTS",matches="true")
  void embeddedSettingsDoNotRequireAServerExecutable() throws Exception {
    var old = SettingsValidatorTest.valid(directory, "model.gguf");
    var values = mapper.convertValue(old, Map.class);
    values.put("runtimeMode", "EMBEDDED");
    values.put("nativeLibraryDirectory", directory.toString());
    values.put("llamaExecutable", "");
    // Copy the already verified native DLL for validation only; no native code is executed.
    Files.copy(Path.of("../.local/tools/llama-b11960/llama.dll"),directory.resolve("llama.dll"));
    for(String dependency : new String[]{"ggml.dll","ggml-base.dll","libomp.dll","ggml-cpu-alderlake.dll"})
      Files.copy(Path.of("../.local/tools/llama-b11960/"+dependency),directory.resolve(dependency));
    var selected = mapper.convertValue(values, AdminSettings.class);
    assertThatCode(() -> new SettingsValidator().validate(selected)).doesNotThrowAnyException();
  }

  @Test void oldSavedSettingsRemainServerMode() throws Exception {
    var old = SettingsValidatorTest.valid(directory, "model.gguf");
    var decoded = mapper.readValue(mapper.writeValueAsString(old), AdminSettings.class);
    assertThat(mapper.valueToTree(decoded).path("runtimeMode").asText()).isEqualTo("SERVER");
  }

  @Test void unknownRuntimeModeIsRejected() throws Exception {
    var values = mapper.convertValue(SettingsValidatorTest.valid(directory,"model.gguf"),Map.class);
    values.put("runtimeMode","REMOTE");
    assertThatThrownBy(() -> new SettingsValidator().validate(mapper.convertValue(values,AdminSettings.class)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="HMJAI_NATIVE_TESTS",matches="true")
  void uppercaseDllNamesCannotBypassAbiVerification() throws Exception {
    for(String name:new String[]{"llama.dll","ggml.dll","ggml-base.dll","libomp.dll","ggml-cpu-alderlake.dll"})
      Files.copy(Path.of("../.local/tools/llama-b11960/"+name),directory.resolve(name.equals("llama.dll")?"LLAMA.DLL":name));
    Files.write(directory.resolve("LLAMA.DLL"),new byte[]{1},StandardOpenOption.APPEND);
    assertThatThrownBy(()->com.hmjai.embedded.LlamaNative.validateDirectory(directory.toString()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LLAMA.DLL");
  }
}
