package com.hmjai.learning;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LearningPolicyTest {
  @Test void defaultsRequireExplicitCaptureAndExampleConsent() {
    var settings = LearningService.Settings.defaults();
    assertThat(settings.reviewEnabled()).isTrue();
    assertThat(settings.captureEnabled()).isFalse();
    assertThat(settings.examplesEnabled()).isFalse();
    assertThat(settings.exportEnabled()).isTrue();
    assertThat(settings.trainingEnabled()).isFalse();
  }
  @Test void scenarioGroupsHaveStableDisjointSplits() {
    assertThat(LearningDatasets.split("same scenario")).isEqualTo(LearningDatasets.split("same scenario"));
    for (int i=0;i<100;i++) assertThat(LearningDatasets.split("scenario-"+i)).isIn("train","validation","test");
  }
}
