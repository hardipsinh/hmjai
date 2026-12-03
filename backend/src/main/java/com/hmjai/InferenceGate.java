package com.hmjai;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class InferenceGate {
  private final Semaphore slots;
  private final int capacity;
  private final AtomicInteger admitted = new AtomicInteger(), active = new AtomicInteger();

  public InferenceGate(int active, int waiting) {
    this.slots = new Semaphore(active, true);
    this.capacity = active + waiting;
  }

  public Lease enter(Cancellation cancellation) {
    cancellation.check();
    if (admitted.incrementAndGet() > capacity) {
      admitted.decrementAndGet();
      throw new ApiException("QUEUE_FULL", "Inference queue is full. Retry shortly.", 429);
    }
    boolean acquired = false, success = false;
    try {
      while (!(acquired =
          slots.tryAcquire(Math.min(100, cancellation.remainingMillis()), TimeUnit.MILLISECONDS))) {
        cancellation.check();
      }
      cancellation.check();
      active.incrementAndGet();
      success = true;
      return new Lease();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException("CANCELLED", "Request interrupted", 499);
    } finally {
      if (!success) {
        admitted.decrementAndGet();
        if (acquired) slots.release();
      }
    }
  }

  public int active() {
    return active.get();
  }

  public int waiting() {
    return admitted.get() - active.get();
  }

  public final class Lease implements AutoCloseable {
    private boolean closed;

    public void close() {
      if (!closed) {
        closed = true;
        active.decrementAndGet();
        admitted.decrementAndGet();
        slots.release();
      }
    }
  }
}
