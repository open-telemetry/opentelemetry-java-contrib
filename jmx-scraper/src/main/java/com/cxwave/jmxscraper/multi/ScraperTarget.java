/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import io.opentelemetry.contrib.jmxscraper.JmxConnectorBuilder;
import io.opentelemetry.contrib.jmxscraper.config.JmxScraperConfig;
import io.opentelemetry.contrib.jmxscraper.config.PropertiesCustomizer;
import io.opentelemetry.contrib.jmxscraper.config.PropertiesSupplier;
import io.opentelemetry.instrumentation.jmx.JmxTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nullable;
import javax.management.MBeanServerConnection;
import javax.management.remote.JMXConnector;

/**
 * A single, self-contained JMX scrape unit.
 *
 * <p>Each target owns its <b>own</b> {@link OpenTelemetrySdk} (and therefore its own Resource /
 * {@code service.name} / {@code service.instance.id}), its own {@link JmxTelemetry} engine and its
 * own JMX connection. This is the key to multi-target: upstream builds one global SDK, so feeding N
 * JVMs into it would collide their metric series. Giving every target its own SDK keeps their
 * series cleanly separated.
 *
 * <p>Targets are isolated from one another: a connection failure on one target does not stop the
 * others, and a failed/broken connection is transparently re-established on the next scrape cycle.
 */
public final class ScraperTarget implements AutoCloseable {

  private static final Logger logger = Logger.getLogger(ScraperTarget.class.getName());

  /** Lifecycle status of a target. */
  public enum Status {
    STARTING,
    CONNECTED,
    DISCONNECTED,
    FAILED,
    STOPPING,
    STOPPED
  }

  private final String id;
  private final Properties properties;

  private final AtomicReference<Status> status = new AtomicReference<>(Status.STARTING);

  @Nullable private OpenTelemetrySdk sdk;
  @Nullable private AutoCloseable telemetry;
  @Nullable private JmxConnectorBuilder connectorBuilder;
  @Nullable private volatile JMXConnector connector;

  public ScraperTarget(TargetConfig config) {
    this.id = config.getId();
    this.properties = config.getProperties();
  }

  public String getId() {
    return id;
  }

  /**
   * Effective {@code otel.*} properties this target is running with (used for live-reload diffing).
   */
  public Properties getProperties() {
    return properties;
  }

  public Status getStatus() {
    return status.get();
  }

  /**
   * Builds this target's SDK + engine and starts remote scraping. Never throws for a target-level
   * failure (e.g. target unreachable); such failures are isolated, logged and marked {@link
   * Status#FAILED} so the caller can keep starting other targets.
   *
   * @return {@code true} if scraping started, {@code false} if the target failed to start
   */
  public boolean start() {
    status.set(Status.STARTING);
    try {
      propagateSslSystemProperties(properties);

      // Per-target SDK: autoconfigure but DO NOT register as global.
      PropertiesCustomizer configCustomizer = new PropertiesCustomizer();
      Properties effectiveProperties = new Properties();
      effectiveProperties.putAll(properties);
      effectiveProperties.putIfAbsent("otel.jmx.target.source", "legacy");
      AutoConfiguredOpenTelemetrySdk autoConfigured =
          AutoConfiguredOpenTelemetrySdk.builder()
              .addPropertiesSupplier(new PropertiesSupplier(effectiveProperties))
              .addPropertiesCustomizer(configCustomizer)
              .build();
      this.sdk = autoConfigured.getOpenTelemetrySdk();

      JmxScraperConfig scraperConfig = configCustomizer.getScraperConfig();

      JmxTelemetry service = MetricConfigFactory.buildFor(sdk, scraperConfig);

      this.connectorBuilder = JmxConnectorBuilder.createNew(scraperConfig.getServiceUrl());
      Optional.ofNullable(scraperConfig.getUsername()).ifPresent(connectorBuilder::withUser);
      Optional.ofNullable(scraperConfig.getPassword()).ifPresent(connectorBuilder::withPassword);
      Optional.ofNullable(scraperConfig.getRemoteProfile())
          .ifPresent(connectorBuilder::withRemoteProfile);
      Optional.ofNullable(scraperConfig.getRealm()).ifPresent(connectorBuilder::withRealm);
      if (scraperConfig.isRegistrySsl()) {
        connectorBuilder.withSslRegistry();
      }

      // Establish the initial connection eagerly so startup failures are visible per target.
      this.connector = connectorBuilder.build();
      status.set(Status.CONNECTED);

      // The engine calls this supplier each scrape cycle; returning a freshly validated connection
      // (and rebuilding a broken one) gives us transparent per-target reconnect.
      this.telemetry = service.start(this::currentConnections);

      logger.info("[" + id + "] JMX scraping started for " + scraperConfig.getServiceUrl());
      return true;
    } catch (RuntimeException | IOException e) {
      status.set(Status.FAILED);
      logger.log(Level.WARNING, "[" + id + "] failed to start JMX scraping: " + e.getMessage(), e);
      closeQuietly();
      return false;
    }
  }

  /**
   * Returns the current live connection for this target, rebuilding it if missing or broken.
   * Returns an empty list (rather than throwing) when the target is unreachable, so one bad cycle
   * does not tear down scraping; the next cycle will retry.
   */
  private List<MBeanServerConnection> currentConnections() {
    JMXConnector current = connector;
    if (current != null && isHealthy(current)) {
      status.set(Status.CONNECTED);
      try {
        return Collections.singletonList(current.getMBeanServerConnection());
      } catch (IOException e) {
        // fall through to rebuild
      }
    }

    synchronized (this) {
      if (connector != null && isHealthy(connector)) {
        try {
          return Collections.singletonList(connector.getMBeanServerConnection());
        } catch (IOException e) {
          // fall through to rebuild
        }
      }
      closeConnectorQuietly();
      JmxConnectorBuilder builder = connectorBuilder;
      if (builder == null) {
        status.set(Status.FAILED);
        return Collections.emptyList();
      }
      try {
        connector = builder.build();
        status.set(Status.CONNECTED);
        logger.info("[" + id + "] JMX connection (re)established");
        return Collections.singletonList(connector.getMBeanServerConnection());
      } catch (IOException e) {
        status.set(Status.DISCONNECTED);
        logger.log(
            Level.WARNING,
            "[" + id + "] JMX connection unavailable, will retry next cycle: " + e.getMessage());
        return Collections.emptyList();
      }
    }
  }

  private static boolean isHealthy(JMXConnector connector) {
    try {
      connector.getMBeanServerConnection().getMBeanCount();
      return true;
    } catch (IOException | RuntimeException e) {
      return false;
    }
  }

  @Override
  public void close() {
    status.set(Status.STOPPING);
    closeQuietly();
    status.set(Status.STOPPED);
  }

  private void closeQuietly() {
    AutoCloseable localTelemetry = telemetry;
    if (localTelemetry != null) {
      try {
        localTelemetry.close();
      } catch (Exception e) {
        logger.log(Level.FINE, "[" + id + "] error closing JMX telemetry", e);
      }
      telemetry = null;
    }
    closeConnectorQuietly();
    OpenTelemetrySdk localSdk = sdk;
    if (localSdk != null) {
      try {
        localSdk.close();
      } catch (RuntimeException e) {
        logger.log(Level.FINE, "[" + id + "] error closing SDK", e);
      }
      sdk = null;
    }
  }

  private void closeConnectorQuietly() {
    JMXConnector current = connector;
    if (current != null) {
      try {
        current.close();
      } catch (IOException e) {
        logger.log(Level.FINE, "[" + id + "] error closing JMX connector", e);
      }
      connector = null;
    }
  }

  private static void propagateSslSystemProperties(Properties properties) {
    for (Map.Entry<Object, Object> entry : properties.entrySet()) {
      String key = entry.getKey().toString();
      String value = entry.getValue().toString();
      if (key.startsWith("javax.net.ssl.keyStore") || key.startsWith("javax.net.ssl.trustStore")) {
        if (System.getProperty(key) == null) {
          System.setProperty(key, value);
        }
      }
    }
  }
}
