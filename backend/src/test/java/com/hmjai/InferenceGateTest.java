package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class InferenceGateTest {
  @Test
  void fullQueueRejectsAndCancellationReleasesWaitingCapacity() throws Exception {
    var gate = new InferenceGate(1, 1);
    var cancellation = new Cancellation();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor();
        var active = gate.enter(new Cancellation())) {
      var waiting = executor.submit(() -> gate.enter(cancellation));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
      while (gate.waiting() != 1 && System.nanoTime() < deadline) Thread.onSpinWait();
      assertThat(gate.waiting()).isOne();
      assertThatThrownBy(() -> gate.enter(new Cancellation()))
          .isInstanceOfSatisfying(
              ApiException.class, e -> assertThat(e.code).isEqualTo("QUEUE_FULL"));
      cancellation.cancel();
      assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS))
          .hasCauseInstanceOf(ApiException.class);
      assertThat(gate.waiting()).isZero();
    }
    try (var lease = gate.enter(new Cancellation())) {
      assertThat(gate.active()).isOne();
    }
  }

  @Test
  void cancellationPreventsFinalCommit() {
    var cancellation = new Cancellation();
    cancellation.cancel();
    var committed = new java.util.concurrent.atomic.AtomicBoolean();
    assertThatThrownBy(() -> cancellation.finish(() -> committed.set(true)))
        .isInstanceOf(ApiException.class);
    assertThat(committed).isFalse();
  }
}
