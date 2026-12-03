/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import io.opentelemetry.contrib.jmxscraper.config.JmxScraperConfig;
import io.opentelemetry.instrumentation.jmx.JmxTelemetry;
import io.opentelemetry.instrumentation.jmx.JmxTelemetryBuilder;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Paths;

final class MetricConfigFactory {

  private MetricConfigFactory() {}

  static JmxTelemetry buildFor(OpenTelemetrySdk sdk, JmxScraperConfig scraperConfig) {
    JmxTelemetryBuilder builder = JmxTelemetry.builder(sdk);
    builder.beanDiscoveryDelay(scraperConfig.getSamplingInterval());
    for (String system : scraperConfig.getTargetSystems()) {
      for (String path : scraperConfig.getTargetSystemRules(system)) {
        try (InputStream input =
            MetricConfigFactory.class.getClassLoader().getResourceAsStream(path)) {
          if (input == null) {
            throw new IllegalStateException("Missing JMX rules: " + path);
          }
          builder.addRules(input);
        } catch (IOException e) {
          throw new IllegalStateException("Error while loading rules for system: " + system, e);
        }
      }
    }
    for (String file : scraperConfig.getJmxConfig()) {
      builder.addRules(Paths.get(file));
    }
    return builder.build();
  }
}
