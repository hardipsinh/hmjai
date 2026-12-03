package com.hmjai.embedded;

import java.io.IOException;
import java.lang.foreign.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.assertj.core.api.Assertions.*;
import static java.lang.foreign.ValueLayout.*;

class Qwen3PromptTest {
  // Exact llama_chat_apply_template output from b11960 using both fixture templates.
  private static final String NATIVE_PROMPT="<|im_start|>system\nReturn JSON.<|im_end|>\n"
      +"<|im_start|>user\nHello<|im_end|>\n<|im_start|>assistant\n";
  private static final String EMPTY_THINK="<think>\n\n</think>\n\n";

  @Test void qwen3OllamaTemplateClosesThinkingAfterNativeBareAssistantPrefix() throws IOException {
    assertThat(Qwen3Prompt.withoutThinking(template("qwen3-8b"),NATIVE_PROMPT))
        .isEqualTo(NATIVE_PROMPT+EMPTY_THINK);
  }

  @Test void instruct2507KeepsExactNativePrompt() throws IOException {
    assertThat(Qwen3Prompt.withoutThinking(template("qwen3-instruct2507"),NATIVE_PROMPT))
        .isEqualTo(NATIVE_PROMPT);
  }

  @Test void alreadyOpenThinkingPrefixIsClosed() throws IOException {
    assertThat(Qwen3Prompt.withoutThinking(template("qwen3-8b"),NATIVE_PROMPT+"<think>\n"))
        .isEqualTo(NATIVE_PROMPT+EMPTY_THINK);
  }

  @Test void completedNoThinkingPrefixIsNotDuplicated() throws IOException {
    assertThat(Qwen3Prompt.withoutThinking(template("qwen3-8b"),NATIVE_PROMPT+EMPTY_THINK))
        .isEqualTo(NATIVE_PROMPT+EMPTY_THINK);
  }

  @Test void unrelatedChatmlTemplateIsUnchangedEvenWhenMessageMentionsThinking() {
    String prompt="<|im_start|>user\nExplain enable_thinking and <think>.<|im_end|>\n<|im_start|>assistant\n";
    assertThat(Qwen3Prompt.withoutThinking("{{ messages }}<|im_start|>assistant\\n",prompt))
        .isEqualTo(prompt);
  }

  @Test void qwen3TemplateDoesNotModifyNonAssistantGenerationBoundary() throws IOException {
    String prompt="<|im_start|>user\nHello<|im_end|>\n";
    assertThat(Qwen3Prompt.withoutThinking(template("qwen3-8b"),prompt)).isEqualTo(prompt);
  }

  @Test @EnabledIfEnvironmentVariable(named="HMJAI_TEMPLATE_NATIVE_DIRECTORY",matches=".+")
  void pinnedNativeFormatterUsesBareAssistantPrefixForBothRealTemplates() throws Throwable {
    // No backend initialization, model/tensor loading, or inference is needed.
    Path directory=Path.of(System.getenv("HMJAI_TEMPLATE_NATIVE_DIRECTORY"));
    try(var arena=Arena.ofConfined()) {
      for(String dependency:new String[]{"libomp.dll","ggml-base.dll","ggml.dll"})
        SymbolLookup.libraryLookup(directory.resolve(dependency),arena);
      var library=SymbolLookup.libraryLookup(directory.resolve("llama.dll"),arena);
      var apply=Linker.nativeLinker().downcallHandle(library.find("llama_chat_apply_template").orElseThrow(),
          FunctionDescriptor.of(JAVA_INT,ADDRESS,ADDRESS,JAVA_LONG,JAVA_BOOLEAN,ADDRESS,JAVA_INT));
      var chat=arena.allocate(32,8);
      chat.set(ADDRESS,0,arena.allocateFrom("system"));
      chat.set(ADDRESS,8,arena.allocateFrom("Return JSON."));
      chat.set(ADDRESS,16,arena.allocateFrom("user"));
      chat.set(ADDRESS,24,arena.allocateFrom("Hello"));
      var output=arena.allocate(4096);
      for(String fixture:new String[]{"qwen3-8b","qwen3-instruct2507"}) {
        int length=(int)apply.invokeExact(arena.allocateFrom(template(fixture)),chat,2L,true,output,4096);
        assertThat(length).isEqualTo(97);
        assertThat(new String(output.asSlice(0,length).toArray(JAVA_BYTE),StandardCharsets.UTF_8))
            .isEqualTo(NATIVE_PROMPT);
      }
      int unsupported=(int)apply.invokeExact(arena.allocateFrom("unknown-template"),chat,2L,true,output,4096);
      assertThat(unsupported).isNegative();
    }
  }

  private static String template(String name) throws IOException {
    try(var input=Qwen3PromptTest.class.getResourceAsStream(name+".jinja")) {
      if(input==null) throw new IOException("Missing template fixture: "+name);
      return new String(input.readAllBytes(),StandardCharsets.UTF_8);
    }
  }
}
