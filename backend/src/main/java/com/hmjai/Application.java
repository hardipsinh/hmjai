package com.hmjai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class Application {
  public static void main(String[] args) throws java.io.IOException {
    LaunchDefaults.configureSockets(System.getProperties(),System.getenv("HMJAI_SOCKET_DIR"));
    SpringApplication.run(Application.class, args);
  }
}
