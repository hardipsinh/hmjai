package com.hmjai.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import com.hmjai.RuntimeAccess;
import static org.assertj.core.api.Assertions.*;

class NativeLlamaRuntimeTest {
    @TempDir Path directory;
    @Test void promptThreadsAreConfigurableAndLegacySettingsKeepTheirThreadCount() throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var legacy=SettingsValidatorTest.valid(directory,"chat.gguf");
        var json=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(legacy);
        json.remove("promptThreads");
        var restored=mapper.treeToValue(json,AdminSettings.class);
        assertThat(mapper.valueToTree(restored).path("promptThreads").asInt()).isEqualTo(8);
        json.put("promptThreads",24);
        var configured=mapper.treeToValue(json,AdminSettings.class);
        assertThat(new SettingsValidator().validate(configured)).isEqualTo(configured);
        assertThat(NativeLlamaRuntime.command(configured,RuntimeDriver.Kind.CHAT))
            .containsSubsequence("--threads-batch","24");
        json.put("promptThreads",33);
        assertThatThrownBy(()->new SettingsValidator().validate(mapper.treeToValue(json,AdminSettings.class)))
            .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void chatTemplateJsonUsesEnvironmentToPreserveQuotesOnWindows() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"chat model with spaces.gguf");
        var nativeRuntime=new NativeLlamaRuntime(directory.toString());
        ProcessBuilder process=nativeRuntime.processBuilder(settings,RuntimeDriver.Kind.CHAT,directory.resolve("chat.log"));
        assertThat(process.environment().get("LLAMA_ARG_CHAT_TEMPLATE_KWARGS")).isEqualTo("{\"enable_thinking\":false}");
        assertThat(process.command()).doesNotContain("--chat-template-kwargs");
        assertThat(process.command()).contains(settings.chatModelPath());
        assertThat(process.command()).containsSubsequence("--reasoning-format","none");
    }
    @Test void embeddingDoesNotInheritChatTemplateOverride() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"chat.gguf");
        var nativeRuntime=new NativeLlamaRuntime(directory.toString());
        ProcessBuilder process=nativeRuntime.processBuilder(settings,RuntimeDriver.Kind.EMBEDDING,directory.resolve("embedding.log"));
        assertThat(process.environment().get("LLAMA_ARG_CHAT_TEMPLATE_KWARGS")).isNull();
        assertThat(process.command()).doesNotContain("--chat-template-kwargs","--pooling");
        assertThat(process.command()).containsSubsequence("--alias","bge-small-en-v1.5");
    }
    @Test void bothNativeProcessesReceivePrivateAccessKeyAndRestrictedCorsOnlyThroughEnvironment() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"chat.gguf");
        var runtime=new NativeLlamaRuntime(directory.toString());
        for(var kind:RuntimeDriver.Kind.values()) {
            ProcessBuilder process=runtime.processBuilder(settings,kind,directory.resolve(kind.name()+".log"));
            assertThat(RuntimeAccess.apiKey().equals(process.environment().get("LLAMA_API_KEY"))).isTrue();
            assertThat(process.environment().get("LLAMA_ARG_CORS_ORIGINS")).isEqualTo("http://127.0.0.1:8080");
            assertThat(process.command().stream().noneMatch(argument->argument.contains(RuntimeAccess.apiKey()))).isTrue();
        }
    }
}
