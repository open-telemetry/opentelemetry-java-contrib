/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Owns the set of live {@link ScraperTarget}s.
 *
 * <p>Targets are started in parallel (bounded pool) so a slow or unreachable target does not delay
 * the others, and each target is isolated: one failing to start does not abort the rest. The
 * registry also supports dynamic add/remove so a future file-watch control plane can reconfigure
 * targets without restarting the process.
 */
public final class TargetRegistry implements AutoCloseable {

  private static final Logger logger = Logger.getLogger(TargetRegistry.class.getName());

  private static final int DEFAULT_MAX_TARGETS = 256;
  private static final int MAX_STARTUP_THREADS = 16;

  private final ConcurrentMap<String, ScraperTarget> targets = new ConcurrentHashMap<>();
  private final int maxTargets;
  private boolean closed;

  public TargetRegistry() {
    this(DEFAULT_MAX_TARGETS);
  }

  public TargetRegistry(int maxTargets) {
    this.maxTargets = maxTargets;
  }

  /**
   * Starts all supplied target configs in parallel. Returns the number that started successfully.
   * Failures are isolated and logged; they do not abort the batch.
   */
  public synchronized int startAll(List<TargetConfig> configs) {
    ensureOpen();
    if (configs.size() > maxTargets) {
      throw new IllegalArgumentException(
          "too many targets: " + configs.size() + " > max " + maxTargets);
    }

    int poolSize = Math.max(1, Math.min(configs.size(), MAX_STARTUP_THREADS));
    ExecutorService pool = Executors.newFixedThreadPool(poolSize);
    try {
      Map<String, Future<Boolean>> futures = new LinkedHashMap<>();
      for (TargetConfig config : configs) {
        if (targets.containsKey(config.getId())) {
          logger.warning("duplicate target id ignored: " + config.getId());
          continue;
        }
        ScraperTarget target = new ScraperTarget(config);
        targets.put(config.getId(), target);
        futures.put(config.getId(), pool.submit(target::start));
      }

      int started = 0;
      for (Map.Entry<String, Future<Boolean>> entry : futures.entrySet()) {
        try {
          if (Boolean.TRUE.equals(entry.getValue().get())) {
            started++;
          } else {
            // Keep the failed target registered (status FAILED) for visibility; it will retry
            // its connection on subsequent cycles if it was a connectivity failure.
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          logger.log(Level.WARNING, "interrupted while starting target " + entry.getKey(), e);
        } catch (ExecutionException e) {
          logger.log(Level.WARNING, "error starting target " + entry.getKey(), e.getCause());
        }
      }
      logger.info("started " + started + "/" + configs.size() + " JMX target(s)");
      return started;
    } finally {
      pool.shutdown();
    }
  }

  /** Adds and starts a single new target. Returns {@code true} if it started successfully. */
  public synchronized boolean add(TargetConfig config) {
    ensureOpen();
    ScraperTarget existing = targets.get(config.getId());
    if (existing == null && targets.size() >= maxTargets) {
      throw new IllegalStateException("target limit reached: " + maxTargets);
    }
    ScraperTarget target = new ScraperTarget(config);
    boolean started = target.start();
    if (!started && existing != null) {
      logger.warning("keeping existing target " + config.getId() + " after replacement failed");
      return false;
    }
    targets.put(config.getId(), target);
    if (existing != null) {
      existing.close();
      logger.info("replaced target " + config.getId());
    }
    return started;
  }

  /** Stops and removes a target by id. */
  public synchronized void remove(String id) {
    ScraperTarget removed = targets.remove(id);
    if (removed != null) {
      removed.close();
      logger.info("removed target " + id);
    }
  }

  /**
   * Reconciles the live target set to match {@code desired}, touching only what changed:
   *
   * <ul>
   *   <li>ids present now but absent from {@code desired} are stopped and removed;
   *   <li>ids new in {@code desired} are added and started;
   *   <li>ids whose effective properties changed are replaced after the new target starts;
   *   <li>unchanged ids are left running untouched -- no scrape gap for them.
   * </ul>
   *
   * This is the live-reload path driven by {@link ConfigWatcher}: the eworker rewrites the config
   * file on every CR change and the scraper adapts in place, without a process restart. A failed
   * candidate leaves its existing target, if any, running for a later retry.
   *
   * @return true if the desired target set was applied
   */
  public synchronized boolean reconcile(List<TargetConfig> desired) {
    ensureOpen();
    if (desired.size() > maxTargets) {
      throw new IllegalArgumentException(
          "too many targets: " + desired.size() + " > max " + maxTargets);
    }

    Map<String, Properties> currentById = new LinkedHashMap<>();
    for (Map.Entry<String, ScraperTarget> entry : targets.entrySet()) {
      currentById.put(entry.getKey(), entry.getValue().getProperties());
    }

    ReconcilePlan plan = computePlan(currentById, desired);
    for (TargetConfig config : desired) {
      ScraperTarget current = targets.get(config.getId());
      if (current != null
          && current.getStatus() == ScraperTarget.Status.FAILED
          && !plan.toAddOrReplace.contains(config)) {
        plan.toAddOrReplace.add(config);
      }
    }

    Map<String, ScraperTarget> replacements = new LinkedHashMap<>();
    boolean success = true;
    for (TargetConfig config : plan.toAddOrReplace) {
      ScraperTarget candidate = new ScraperTarget(config);
      if (candidate.start()) {
        replacements.put(config.getId(), candidate);
      } else {
        candidate.close();
        logger.warning("target " + config.getId() + " failed to start; retrying");
        success = false;
      }
    }

    for (String id : plan.toRemove) {
      remove(id);
    }
    for (Map.Entry<String, ScraperTarget> entry : replacements.entrySet()) {
      ScraperTarget previous = targets.put(entry.getKey(), entry.getValue());
      if (previous != null) {
        previous.close();
      }
    }

    logger.info("reconciled to " + targets.size() + " target(s)");
    return success;
  }

  /**
   * Pure diff between the currently running targets (id -&gt; effective properties) and the desired
   * set. Extracted so the add/remove/restart decision is unit-testable without building real SDKs
   * or JMX connections.
   */
  static ReconcilePlan computePlan(
      Map<String, Properties> currentById, List<TargetConfig> desired) {
    Map<String, TargetConfig> desiredById = new LinkedHashMap<>();
    for (TargetConfig config : desired) {
      desiredById.put(config.getId(), config);
    }

    List<String> toRemove = new ArrayList<>();
    for (String id : currentById.keySet()) {
      if (!desiredById.containsKey(id)) {
        toRemove.add(id);
      }
    }

    List<TargetConfig> toAddOrReplace = new ArrayList<>();
    for (TargetConfig config : desired) {
      Properties current = currentById.get(config.getId());
      if (current == null || !current.equals(config.getProperties())) {
        // new id, or same id whose effective config changed (add() stops+restarts that one only).
        toAddOrReplace.add(config);
      }
      // else unchanged -> left running untouched, no scrape gap.
    }

    return new ReconcilePlan(toRemove, toAddOrReplace);
  }

  /** Result of {@link #computePlan}: ids to stop, and configs to (re)start. */
  static final class ReconcilePlan {
    final List<String> toRemove;
    final List<TargetConfig> toAddOrReplace;

    ReconcilePlan(List<String> toRemove, List<TargetConfig> toAddOrReplace) {
      this.toRemove = toRemove;
      this.toAddOrReplace = toAddOrReplace;
    }
  }

  public List<String> targetIds() {
    return new ArrayList<>(targets.keySet());
  }

  public int size() {
    return targets.size();
  }

  public Map<String, ScraperTarget.Status> statuses() {
    Map<String, ScraperTarget.Status> out = new LinkedHashMap<>();
    targets.forEach((id, t) -> out.put(id, t.getStatus()));
    return out;
  }

  @Override
  public synchronized void close() {
    closed = true;
    for (ScraperTarget target : targets.values()) {
      target.close();
    }
    targets.clear();
  }

  private void ensureOpen() {
    if (closed) {
      throw new IllegalStateException("target registry is closed");
    }
  }
}
