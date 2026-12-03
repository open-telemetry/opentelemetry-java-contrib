/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Multi-target entry point for the Wave JMX scraper.
 *
 * <p>Drop-in superset of the upstream single-target {@code io.opentelemetry.contrib.jmxscraper
 * .JmxScraper}: it accepts the same {@code -config <path|->} / {@code -test} arguments and the same
 * {@code otel.*} property schema, and additionally understands the multi-target model defined by
 * {@link MultiTargetConfigParser} ({@code otel.jmx.targets} + {@code otel.jmx.targets.<id>.<key>}).
 *
 * <p>A document with no {@code otel.jmx.targets} key is treated as a single legacy target, so
 * existing single-target configurations keep working unchanged.
 */
public final class MultiTargetJmxScraper {

  private static final Logger logger = Logger.getLogger(MultiTargetJmxScraper.class.getName());

  private static final String CONFIG_ARG = "-config";
  private static final String TEST_ARG = "-test";

  private MultiTargetJmxScraper() {}

  @SuppressWarnings("SystemExitOutsideMain")
  public static void main(String[] args) {
    System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tF %1$tT %4$s %5$s%n");

    List<String> effectiveArgs = new ArrayList<>(Arrays.asList(args));
    boolean testMode = effectiveArgs.remove(TEST_ARG);

    Properties props;
    try {
      props = argsToConfig(effectiveArgs);
    } catch (IllegalArgumentException e) {
      logger.log(Level.SEVERE, e.getMessage());
      logger.info("Usage: java -jar <scraper.jar> [-test] [-config <path_to_config.properties|->]");
      System.exit(1);
      return;
    }

    // Allow configuration purely through JVM system properties as well.
    mergeSystemProperties(props);

    List<TargetConfig> targets;
    try {
      targets = MultiTargetConfigParser.parse(props);
    } catch (RuntimeException e) {
      logger.log(Level.SEVERE, "invalid configuration: " + e.getMessage(), e);
      System.exit(1);
      return;
    }

    if (testMode) {
      int ok = runConnectionTests(targets);
      System.exit(ok == targets.size() ? 0 : 1);
      return;
    }

    TargetRegistry registry = new TargetRegistry();
    AtomicBoolean running = new AtomicBoolean(true);
    AtomicReference<ConfigWatcher> watcherRef = new AtomicReference<>();
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(() -> {
              logger.info("JMX scraping stopping");
              running.set(false);
              ConfigWatcher watcher = watcherRef.get();
              if (watcher != null) {
                watcher.close();
              }
              registry.close();
            }));

    int started = registry.startAll(targets);
    if (started == 0) {
      logger.severe("no JMX targets started successfully");
      // Keep running anyway: failed targets retry their connections each cycle.
    }

    // Live reload: when config came from a real file, watch it so the eworker can reconfigure
    // targets by rewriting the file -- no scraper restart. stdin/'-'/no-config have nothing to
    // watch.
    ConfigWatcher watcher = null;
    String configPath = configPathOrNull(args);
    if (configPath != null) {
      watcher = new ConfigWatcher(Paths.get(configPath), registry);
      watcherRef.set(watcher);
      Thread watcherThread = new Thread(watcher, "jmx-config-watcher");
      watcherThread.setDaemon(true);
      watcherThread.start();
    }
    logger.info("JMX multi-target scraping running (" + registry.size() + " target(s))");
    while (running.get()) {
      try {
        Thread.sleep(1000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
  }

  private static int runConnectionTests(List<TargetConfig> targets) {
    int ok = 0;
    TargetRegistry registry = new TargetRegistry();
    try {
      for (TargetConfig target : targets) {
        if (registry.add(target)) {
          ScraperTarget.Status status = registry.statuses().get(target.getId());
          boolean connected = status == ScraperTarget.Status.CONNECTED;
          logger.info("[" + target.getId() + "] connection test " + (connected ? "OK" : "FAILED"));
          if (connected) {
            ok++;
          }
        } else {
          logger.warning("[" + target.getId() + "] connection test FAILED");
        }
      }
    } finally {
      registry.close();
    }
    return ok;
  }

  /**
   * Returns the real filesystem path from {@code -config <path>}, or {@code null} when config comes
   * from stdin ({@code -config -}) or no {@code -config} was given (nothing to watch).
   */
  static String configPathOrNull(String[] args) {
    for (int i = 0; i + 1 < args.length; i++) {
      if (CONFIG_ARG.equalsIgnoreCase(args[i])) {
        String path = args[i + 1];
        if (path == null || path.trim().equals("-")) {
          return null;
        }
        return path;
      }
    }
    return null;
  }

  /** Parse {@code -config <path|->} into {@link Properties}; empty args yields empty properties. */
  static Properties argsToConfig(List<String> args) {
    if (args.isEmpty()) {
      return new Properties();
    }
    if (args.size() != 2) {
      throw new IllegalArgumentException("Unexpected number of arguments");
    }
    if (!args.get(0).equalsIgnoreCase(CONFIG_ARG)) {
      throw new IllegalArgumentException("Unexpected argument, must be '" + CONFIG_ARG + "'");
    }
    String path = args.get(1);
    if (path.trim().equals("-")) {
      return loadFromStdin();
    }
    return loadFromPath(path);
  }

  private static Properties loadFromStdin() {
    Properties properties = new Properties();
    try (InputStream is = new DataInputStream(System.in)) {
      properties.load(is);
      return properties;
    } catch (IOException e) {
      throw new IllegalArgumentException("Failed to read config properties from stdin", e);
    }
  }

  private static Properties loadFromPath(String path) {
    Properties properties = new Properties();
    try (InputStream is = Files.newInputStream(Paths.get(path))) {
      properties.load(is);
      return properties;
    } catch (IOException e) {
      throw new IllegalArgumentException("Failed to read config from file: '" + path + "'", e);
    }
  }

  /** Merge {@code otel.*} JVM system properties as defaults (file values take precedence). */
  static void mergeSystemProperties(Properties props) {
    Properties sys = System.getProperties();
    for (String key : sys.stringPropertyNames()) {
      if (key.startsWith("otel.") && props.getProperty(key) == null) {
        props.setProperty(key, sys.getProperty(key));
      }
    }
  }
}
