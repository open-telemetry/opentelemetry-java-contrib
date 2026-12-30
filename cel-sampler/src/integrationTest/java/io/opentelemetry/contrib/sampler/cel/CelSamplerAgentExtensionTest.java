/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.sampler.cel;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CelSamplerAgentExtensionTest {

  private static final Pattern PORT = Pattern.compile(TestApp.PORT_PREFIX + "(\\d+)\\R");

  @TempDir private Path tempDir;

  @Test
  void samplesWithShadowJarAsExtension() throws Exception {
    Path output = tempDir.resolve("output.log");
    Process app =
        new ProcessBuilder(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-javaagent:" + System.getProperty("test.agent.path"),
                "-Dotel.javaagent.extensions=" + System.getProperty("test.extension.path"),
                "-Dotel.config.file="
                    + Paths.get(getClass().getResource("/otel-config.yaml").toURI()),
                "-cp",
                System.getProperty("java.class.path"),
                TestApp.class.getName())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile())
            .start();
    try {
      await()
          .atMost(Duration.ofSeconds(60))
          .untilAsserted(() -> assertThat(read(output)).containsPattern(PORT));
      Matcher matcher = PORT.matcher(read(output));
      assertThat(matcher.find()).isTrue();
      int port = Integer.parseInt(matcher.group(1));

      // The server handles requests on a single thread and spans are exported synchronously, so
      // once /hello is exported a span for /healthcheck would have been too.
      get(port, "/healthcheck");
      get(port, "/hello");

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(read(output)).contains("'GET /hello'"));
      assertThat(read(output)).doesNotContain("'GET /healthcheck'");

      app.getOutputStream().close();
      assertThat(app.waitFor(10, SECONDS)).isTrue();
      assertThat(app.exitValue()).isZero();
    } finally {
      app.destroyForcibly();
      app.waitFor(10, SECONDS);
    }
  }

  private static String read(Path file) throws IOException {
    return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
  }

  private static void get(int port, String path) throws IOException {
    URL url = new URL("http", InetAddress.getLoopbackAddress().getHostAddress(), port, path);
    HttpURLConnection connection = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
    assertThat(connection.getResponseCode()).isEqualTo(200);
    connection.disconnect();
  }
}
