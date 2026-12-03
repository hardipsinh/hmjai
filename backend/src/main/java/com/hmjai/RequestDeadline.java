package com.hmjai;

import java.util.concurrent.*;

/** One deadline for admission, retrieval, tokenization, generation and final persistence. */
final class RequestDeadline {
  static final ScheduledExecutorService TIMER =
      Executors.newSingleThreadScheduledExecutor(
          r -> {
            var t = new Thread(r, "request-deadlines");
            t.setDaemon(true);
            return t;
          });

  private RequestDeadline() {}
}
