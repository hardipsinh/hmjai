package com.hmjai.system;

import java.util.UUID;

/** Replaceable boundary: tests never launch a helper or close the running JVM. */
public interface RestartLauncher {
    record Availability(boolean supported, String reason) { }
    Availability availability();
    void restart(UUID operationId) throws Exception;
}
