package com.hmjai.admin;

import com.hmjai.embedded.EmbeddedRuntime;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import java.io.IOException;

@Primary @Component
public class SelectableRuntimeDriver implements RuntimeDriver {
  private final NativeLlamaRuntime server;
  private final EmbeddedRuntime embedded;
  public SelectableRuntimeDriver(NativeLlamaRuntime server,EmbeddedRuntime embedded) { this.server=server;this.embedded=embedded; }
  @Override public boolean portFree(int port) { return server.portFree(port); }
  @Override public Running start(AdminSettings settings,Kind kind) throws IOException {
    try {
      return settings.runtimeMode().equals("EMBEDDED")?embedded.start(settings,kind):server.start(settings,kind);
    } catch(LinkageError error) {
      throw new IOException("Embedded native library could not load: "+error.getMessage(),error);
    }
  }
}
