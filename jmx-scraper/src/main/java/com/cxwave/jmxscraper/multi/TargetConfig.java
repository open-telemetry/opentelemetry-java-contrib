/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import java.util.Properties;

/**
 * Immutable description of a single JMX scrape target: a stable {@code id} plus the effective set
 * of {@code otel.*} properties that configure that target's own OpenTelemetry SDK and JMX
 * connection.
 *
 * <p>Each target is self-contained: it carries its own service url, credentials, target systems,
 * custom config files and resource attributes. This is what lets a single scraper process own N
 * independent {@link ScraperTarget} units, each with its own SDK/Resource, without series
 * collisions.
 */
public final class TargetConfig {

  private final String id;
  private final Properties properties;

  public TargetConfig(String id, Properties properties) {
    this.id = id;
    this.properties = properties;
  }

  /** Stable, unique identifier for this target (used as the default {@code service.name}). */
  public String getId() {
    return id;
  }

  /** Effective {@code otel.*} properties for this target, already merged with global defaults. */
  public Properties getProperties() {
    return properties;
  }

  @Override
  public String toString() {
    return "TargetConfig{id='"
        + id
        + "', serviceUrl='"
        + properties.getProperty("otel.jmx.service.url", "")
        + "'}";
  }
}
