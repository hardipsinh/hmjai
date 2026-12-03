package com.hmjai;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

/** JVM-only setup shared by plain java -jar and the optional operating-system launchers. */
final class LaunchDefaults {
  private LaunchDefaults() { }

  static void configureSockets(Properties properties,String environmentOverride) throws IOException {
    if (!properties.getProperty("os.name", "").startsWith("Windows")
        || properties.containsKey("jdk.net.unixdomain.tmpdir")) return;
    Path directory=environmentOverride==null || environmentOverride.isBlank()
        ? Path.of(properties.getProperty("user.dir"), ".local", "sockets") : Path.of(environmentOverride);
    directory=directory.toAbsolutePath().normalize();
    Files.createDirectories(directory);
    properties.setProperty("jdk.net.unixdomain.tmpdir",directory.toString());
  }
}
