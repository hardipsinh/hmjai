package com.hmjai.admin;

import java.io.IOException;
import java.time.Instant;

public interface RuntimeDriver {
    enum Kind { CHAT, EMBEDDING }
    interface Running extends AutoCloseable {
        boolean awaitReady(Instant deadline) throws IOException,InterruptedException;
        boolean alive();
        default String diagnostic() { return "Native runtime did not become ready; inspect .local/logs"; }
        @Override void close();
    }
    boolean portFree(int port);
    Running start(AdminSettings settings,Kind kind) throws IOException;
}
