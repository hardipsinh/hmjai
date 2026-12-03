package com.hmjai;

import java.io.Closeable;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class Cancellation {
  private final InferenceMetrics metrics = new InferenceMetrics();
  public InferenceMetrics metrics() { return metrics; }
  private volatile boolean cancelled, timedOut;
  private volatile Closeable resource;
  private boolean committed;
  private final long deadlineNanos;
  private final Instant deadline;
  private final ScheduledFuture<?> timer;

  public Cancellation() {
    this(Duration.ofSeconds(120));
  }

  public Cancellation(Duration duration) {
    deadlineNanos = System.nanoTime() + duration.toNanos();
    deadline = Instant.now().plus(duration);
    timer =
        RequestDeadline.TIMER.schedule(
            this::timeout, Math.max(1, duration.toNanos()), TimeUnit.NANOSECONDS);
  }

  public synchronized boolean cancel() {
    if (committed) return false;
    cancelled = true;
    closeResource();
    return true;
  }

  public synchronized void timeout() {
    if (committed) return;
    timedOut = true;
    cancelled = true;
    closeResource();
  }

  private void closeResource() {
    var current = resource;
    if (current != null)
      try {
        current.close();
      } catch (Exception ignored) {
      }
  }

  public synchronized void finish(Runnable commit) {
    check();
    commit.run();
    committed = true;
    release();
  }

  public void release() {
    timer.cancel(false);
  }

  public void resource(Closeable value) {
    resource = value;
    if (cancelled) closeResource();
  }

  public void check() {
    if (System.nanoTime() >= deadlineNanos) timeout();
    if (timedOut)
      throw new ApiException("TIMEOUT", "Request exceeded its total execution deadline", 504);
    if (cancelled || Thread.currentThread().isInterrupted())
      throw new ApiException("CANCELLED", "Request cancelled", 499);
  }

  public long remainingMillis() {
    check();
    return Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
  }

  public Duration remaining() {
    return Duration.ofMillis(remainingMillis());
  }

  public Instant deadline() {
    return deadline;
  }
}
