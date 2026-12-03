package com.hmjai;

import com.hmjai.learning.LearningService;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

/** Known held-out evaluation requests must never become supervised training examples. */
final class LearningCaptureGuard {
  private static final Set<String> EVALUATIONS=load();
  private LearningCaptureGuard() {}
  static boolean isEvaluation(String text,String instructions) {
    return EVALUATIONS.contains(LearningService.hash(normalize(text)+"\nINSTRUCTIONS\n"+normalize(instructions)));
  }
  private static String normalize(String value) {return value==null?"":value.replace("\r\n","\n");}
  private static Set<String> load() {
    try(var stream=LearningCaptureGuard.class.getResourceAsStream("/learning/evaluation-request-sha256.txt")) {
      if(stream==null) throw new IllegalStateException("Missing held-out evaluation registry");
      return new String(stream.readAllBytes(),StandardCharsets.UTF_8).lines().map(String::strip)
          .filter(line->!line.isEmpty()&&!line.startsWith("#")).collect(Collectors.toUnmodifiableSet());
    }catch(java.io.IOException e){throw new IllegalStateException("Cannot read evaluation registry",e);}
  }
}
