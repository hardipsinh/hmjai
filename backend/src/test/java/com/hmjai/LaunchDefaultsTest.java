package com.hmjai;

import java.nio.file.*;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class LaunchDefaultsTest {
  @TempDir Path root;

  @Test void directWindowsLaunchUsesInstallationSocketFolderIncludingSpaces() throws Exception {
    var properties=new Properties();
    properties.setProperty("os.name","Windows 11");
    properties.setProperty("user.dir",root.resolve("installation with spaces").toString());
    LaunchDefaults.configureSockets(properties,null);
    var path=Path.of(properties.getProperty("jdk.net.unixdomain.tmpdir"));
    assertThat(path).isEqualTo(root.resolve("installation with spaces/.local/sockets"));
    assertThat(path).isDirectory();
  }

  @Test void honorsExplicitJvmPropertyAndEnvironmentOverride() throws Exception {
    var properties=new Properties();
    properties.setProperty("os.name","Windows 11");
    properties.setProperty("user.dir",root.toString());
    properties.setProperty("jdk.net.unixdomain.tmpdir",root.resolve("jvm").toString());
    LaunchDefaults.configureSockets(properties,root.resolve("env").toString());
    assertThat(properties.getProperty("jdk.net.unixdomain.tmpdir")).isEqualTo(root.resolve("jvm").toString());
    properties.remove("jdk.net.unixdomain.tmpdir");
    LaunchDefaults.configureSockets(properties,root.resolve("env").toString());
    assertThat(properties.getProperty("jdk.net.unixdomain.tmpdir")).isEqualTo(root.resolve("env").toString());
    assertThat(root.resolve("env")).isDirectory();
  }

  @Test void leavesOtherPlatformsDefaultsUnchanged() throws Exception {
    var properties=new Properties();
    properties.setProperty("os.name","Linux");
    LaunchDefaults.configureSockets(properties,null);
    assertThat(properties).doesNotContainKey("jdk.net.unixdomain.tmpdir");
  }
}
