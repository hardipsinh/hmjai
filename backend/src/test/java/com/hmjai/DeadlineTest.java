package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DeadlineTest {
  @Test
  void oneDeadlineIncludesPriorQueueAndRetrievalTime() throws Exception {
    var deadline = new Cancellation(Duration.ofMillis(100));
    Thread.sleep(130);
    assertThatThrownBy(deadline::check)
        .isInstanceOfSatisfying(
            ApiException.class,
            error -> {
              assertThat(error.code).isEqualTo("TIMEOUT");
              assertThat(error.status).isEqualTo(504);
            });
    assertThatThrownBy(() -> new InferenceGate(1, 8).enter(deadline))
        .isInstanceOfSatisfying(
            ApiException.class, error -> assertThat(error.code).isEqualTo("TIMEOUT"));
  }

  @Test
  void expiredRequestClosesTheActiveHttpResource() throws Exception {
    var deadline = new Cancellation(Duration.ofMillis(50));
    var closed = new java.util.concurrent.CountDownLatch(1);
    deadline.resource(closed::countDown);
    assertThat(closed.await(1, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
  }
}
