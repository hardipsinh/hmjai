package com.hmjai.embedded;

/** Completes the generation prefix before native tokenization, without altering output. */
final class Qwen3Prompt {
  private Qwen3Prompt() {}

  static String withoutThinking(String template,String formatted) {
    if(formatted.endsWith("<think>\n")) return formatted+"\n</think>\n\n";
    // b11960's native formatter recognizes this Qwen3 Jinja template as ChatML,
    // but cannot pass enable_thinking=false. Reproduce its explicit empty block.
    // Instruct-2507 has no switch and must retain its bare assistant prefix.
    if(template.contains("enable_thinking is defined and enable_thinking is false")
        && template.contains("<think>\\n\\n</think>\\n\\n")
        && formatted.endsWith("<|im_start|>assistant\n"))
      return formatted+"<think>\n\n</think>\n\n";
    return formatted;
  }
}
