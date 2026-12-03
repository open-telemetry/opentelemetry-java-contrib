/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.lang.management.ManagementFactory;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Collections;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.management.remote.JMXConnectorServer;
import javax.management.remote.JMXConnectorServerFactory;
import javax.management.remote.JMXServiceURL;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigWatcherTest {

  @TempDir Path directory;

  private static String config(String url, String extra) {
    return "otel.jmx.service.url="
        + url
        + "\notel.jmx.target.system=jvm\n"
        + "otel.metrics.exporter=none\n"
        + extra;
  }

  private static void waitForTargets(TargetRegistry registry, String expected) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      if (registry.targetIds().equals(Collections.singletonList(expected))) {
        return;
      }
      Thread.sleep(25);
    }
    assertEquals(Collections.singletonList(expected), registry.targetIds());
  }

  @Test
  void rereadsAfterRegistrationAndContinuesAfterMalformedProperties() throws Exception {
    JMXConnectorServer server =
        JMXConnectorServerFactory.newJMXConnectorServer(
            new JMXServiceURL("service:jmx:rmi://localhost:0"),
            null,
            ManagementFactory.getPlatformMBeanServer());
    server.start();
    TargetRegistry registry = new TargetRegistry();
    Path file = directory.resolve("targets.properties");
    Properties initial = new Properties();
    initial.load(
        new StringReader(config(server.getAddress().toString(), "otel.service.name=old\n")));
    assertTrue(registry.add(MultiTargetConfigParser.parse(initial).get(0)));

    Files.write(
        file,
        config(server.getAddress().toString(), "otel.service.name=new\n")
            .getBytes(StandardCharsets.UTF_8));
    ConfigWatcher watcher = new ConfigWatcher(file, registry, 25);
    Thread thread = new Thread(watcher);
    CountDownLatch invalidRead = new CountDownLatch(1);
    Logger logger = Logger.getLogger(ConfigWatcher.class.getName());
    Handler handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            if (record.getMessage().startsWith("failed to read ")) {
              invalidRead.countDown();
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    logger.addHandler(handler);
    try {
      thread.start();
      waitForTargets(registry, "new");

      Files.write(file, ("bad=" + "\\" + "uZZZZ\n").getBytes(StandardCharsets.ISO_8859_1));
      assertTrue(invalidRead.await(10, TimeUnit.SECONDS));
      assertEquals(Collections.singletonList("new"), registry.targetIds());

      Files.write(
          file,
          config(server.getAddress().toString(), "otel.service.name=after\n")
              .getBytes(StandardCharsets.UTF_8));
      waitForTargets(registry, "after");
    } finally {
      watcher.close();
      thread.join(5000);
      logger.removeHandler(handler);
      registry.close();
      server.stop();
    }
    assertFalse(thread.isAlive());
  }

  @Test
  void reloadIncludesSystemPropertyDefaultsAndFileOverrides() throws Exception {
    JMXConnectorServer server =
        JMXConnectorServerFactory.newJMXConnectorServer(
            new JMXServiceURL("service:jmx:rmi://localhost:0"),
            null,
            ManagementFactory.getPlatformMBeanServer());
    server.start();
    String previous = System.getProperty("otel.service.name");
    System.setProperty("otel.service.name", "system-name");
    TargetRegistry registry = new TargetRegistry();
    Path file = directory.resolve("targets.properties");
    Files.write(file, config(server.getAddress().toString(), "").getBytes(StandardCharsets.UTF_8));
    ConfigWatcher watcher = new ConfigWatcher(file, registry, 25);
    Thread thread = new Thread(watcher);
    try {
      thread.start();
      waitForTargets(registry, "system-name");
      Files.write(
          file,
          config(server.getAddress().toString(), "otel.service.name=file-name\n")
              .getBytes(StandardCharsets.UTF_8));
      waitForTargets(registry, "file-name");
    } finally {
      watcher.close();
      thread.join(5000);
      registry.close();
      server.stop();
      if (previous == null) {
        System.clearProperty("otel.service.name");
      } else {
        System.setProperty("otel.service.name", previous);
      }
    }
    assertFalse(thread.isAlive());
  }

  @Test
  void retriesFailedTargetsWithoutAnotherFileChange() throws Exception {
    int port;
    try (ServerSocket socket = new ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    String url = "service:jmx:rmi:///jndi/rmi://localhost:" + port + "/jmxrmi";
    Path file = directory.resolve("targets.properties");
    Files.write(file, config(url, "otel.service.name=retry\n").getBytes(StandardCharsets.UTF_8));
    TargetRegistry targets = new TargetRegistry();
    ConfigWatcher watcher = new ConfigWatcher(file, targets, 25);
    Thread thread = new Thread(watcher);
    CountDownLatch failed = new CountDownLatch(1);
    Logger logger = Logger.getLogger(TargetRegistry.class.getName());
    Handler handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            if (record.getMessage().contains("failed to start; retrying")) {
              failed.countDown();
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    logger.addHandler(handler);
    Registry rmiRegistry = null;
    JMXConnectorServer server = null;
    try {
      thread.start();
      assertTrue(failed.await(10, TimeUnit.SECONDS));
      rmiRegistry = LocateRegistry.createRegistry(port);
      server =
          JMXConnectorServerFactory.newJMXConnectorServer(
              new JMXServiceURL(url), null, ManagementFactory.getPlatformMBeanServer());
      server.start();
      waitForTargets(targets, "retry");
    } finally {
      watcher.close();
      thread.join(5000);
      targets.close();
      if (server != null) {
        server.stop();
      }
      if (rmiRegistry != null) {
        UnicastRemoteObject.unexportObject(rmiRegistry, true);
      }
      logger.removeHandler(handler);
    }
    assertFalse(thread.isAlive());
  }
}
