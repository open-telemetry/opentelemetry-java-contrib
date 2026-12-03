/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Watches the scraper's {@code targets.properties} file and live-reconciles the {@link
 * TargetRegistry} whenever it changes, so the eworker can add/remove/retarget JMX endpoints by
 * rewriting the file -- with no scraper process restart.
 *
 * <p>The eworker writes the file atomically (temp file + rename), which surfaces as a create/modify
 * event on the file's name inside its parent directory. A {@link WatchService} only watches
 * directories, so we register the parent directory and filter for our file name. Bursts of events
 * are coalesced by a short settle delay so a single rewrite triggers a single reconcile, and a
 * half-written file is never parsed.
 *
 * <p>Parse failures are logged and skipped: the previously applied target set keeps running, so a
 * malformed write cannot take the scraper down.
 */
public final class ConfigWatcher implements Runnable, AutoCloseable {

  private static final Logger logger = Logger.getLogger(ConfigWatcher.class.getName());

  private static final long DEFAULT_DEBOUNCE_MS = 750L;
  private static final long RETRY_SECONDS = 5L;

  private final Path configFile;
  private final Path configDir;
  private final String fileName;
  private final TargetRegistry registry;
  private final long debounceMs;

  private volatile boolean running = true;
  private volatile WatchService watchService;

  public ConfigWatcher(Path configFile, TargetRegistry registry) {
    this(configFile, registry, DEFAULT_DEBOUNCE_MS);
  }

  public ConfigWatcher(Path configFile, TargetRegistry registry, long debounceMs) {
    this.configFile = configFile.toAbsolutePath();
    Path parent = this.configFile.getParent();
    this.configDir = (parent != null) ? parent : Paths.get(".");
    Path name = this.configFile.getFileName();
    this.fileName = (name != null) ? name.toString() : "";
    this.registry = registry;
    this.debounceMs = debounceMs;
  }

  @Override
  public void run() {
    try (WatchService ws = configDir.getFileSystem().newWatchService()) {
      this.watchService = ws;
      configDir.register(
          ws,
          StandardWatchEventKinds.ENTRY_CREATE,
          StandardWatchEventKinds.ENTRY_MODIFY,
          StandardWatchEventKinds.ENTRY_DELETE);

      logger.info("watching " + configFile + " for live target reconfiguration");
      boolean retry = running && reloadAndReconcile();

      while (running) {
        WatchKey key;
        try {
          key = retry ? ws.poll(RETRY_SECONDS, TimeUnit.SECONDS) : ws.take();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        }

        if (key == null) {
          retry = running && reloadAndReconcile();
          continue;
        }

        boolean relevant = false;
        for (WatchEvent<?> event : key.pollEvents()) {
          Object context = event.context();
          if (event.kind() == StandardWatchEventKinds.OVERFLOW
              || (context instanceof Path && fileName.equals(((Path) context).toString()))) {
            relevant = true;
          }
        }

        // Always reset so the key keeps receiving events; stop watching only if the dir vanished.
        boolean valid = key.reset();

        if (relevant) {
          settle();
          if (running && !Thread.currentThread().isInterrupted()) {
            retry = reloadAndReconcile();
          }
        }

        if (!valid) {
          logger.warning("watch directory " + configDir + " is no longer valid; stopping watcher");
          break;
        }
      }
    } catch (ClosedWatchServiceException e) {
      if (running) {
        logger.log(Level.WARNING, "config watch service closed unexpectedly", e);
      }
    } catch (IOException e) {
      logger.log(Level.SEVERE, "config watcher failed to start on " + configDir, e);
    } finally {
      this.watchService = null;
    }
  }

  /**
   * Coalesce a burst of filesystem events into a single reconcile and avoid reading a partial file.
   */
  private void settle() {
    try {
      Thread.sleep(debounceMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private boolean reloadAndReconcile() {
    if (!Files.exists(configFile)) {
      // File removed: drop all targets but keep the process (and watcher) alive for its return.
      logger.info(configFile + " no longer exists; removing all targets");
      try {
        registry.reconcile(Collections.emptyList());
      } catch (IllegalStateException e) {
        if (running) {
          logger.log(Level.WARNING, "failed to remove targets", e);
        }
      }
      return false;
    }

    Properties props = new Properties();
    try (InputStream is = Files.newInputStream(configFile)) {
      props.load(is);
    } catch (IOException | IllegalArgumentException e) {
      logger.log(Level.WARNING, "failed to read " + configFile + "; keeping current targets", e);
      return false;
    }

    MultiTargetJmxScraper.mergeSystemProperties(props);

    List<TargetConfig> targets;
    try {
      targets = MultiTargetConfigParser.parse(props);
    } catch (RuntimeException e) {
      logger.log(
          Level.WARNING,
          "invalid config in " + configFile + "; keeping current targets: " + e.getMessage());
      return false;
    }

    try {
      return !registry.reconcile(targets);
    } catch (RuntimeException e) {
      if (running) {
        logger.log(Level.WARNING, "reconcile failed; some targets may have changed", e);
      }
      return false;
    }
  }

  @Override
  public void close() {
    running = false;
    WatchService ws = watchService;
    if (ws != null) {
      try {
        ws.close();
      } catch (IOException e) {
        logger.log(Level.FINE, "error closing watch service", e);
      }
    }
  }
}
