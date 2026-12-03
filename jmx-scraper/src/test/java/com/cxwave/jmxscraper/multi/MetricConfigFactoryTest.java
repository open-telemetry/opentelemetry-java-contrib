/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.opentelemetry.contrib.jmxscraper.config.PropertiesCustomizer;
import io.opentelemetry.contrib.jmxscraper.config.PropertiesSupplier;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MetricConfigFactoryTest {
  @Test
  void legacyJvmRulesProduceMetricsAndStopOnClose() throws Exception {
    Properties properties = new Properties();
    properties.setProperty("otel.jmx.service.url", "service:jmx:rmi://localhost:1234");
    properties.setProperty("otel.jmx.target.system", "jvm");
    properties.setProperty("otel.jmx.target.source", "legacy");
    properties.setProperty("otel.metrics.exporter", "none");
    properties.setProperty("otel.traces.exporter", "none");
    properties.setProperty("otel.logs.exporter", "none");
    PropertiesCustomizer customizer = new PropertiesCustomizer();
    InMemoryMetricReader reader = InMemoryMetricReader.create();
    AutoConfiguredOpenTelemetrySdk configured =
        AutoConfiguredOpenTelemetrySdk.builder()
            .addPropertiesSupplier(new PropertiesSupplier(properties))
            .addPropertiesCustomizer(customizer)
            .addMeterProviderCustomizer((builder, config) -> builder.registerMetricReader(reader))
            .build();
    try {
      try (AutoCloseable telemetry =
          MetricConfigFactory.buildFor(
                  configured.getOpenTelemetrySdk(), customizer.getScraperConfig())
              .start(() -> Collections.singletonList(ManagementFactory.getPlatformMBeanServer()))) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean found = false;
        while (System.nanoTime() < deadline && !found) {
          found =
              reader.collectAllMetrics().stream()
                  .map(MetricData::getName)
                  .anyMatch("jvm.classes.loaded"::equals);
          if (!found) {
            Thread.sleep(25);
          }
        }
        assertTrue(found, "legacy JVM class-loading metric was not collected");
      }
      assertFalse(
          reader.collectAllMetrics().stream()
              .map(MetricData::getName)
              .anyMatch("jvm.classes.loaded"::equals));
    } finally {
      configured.getOpenTelemetrySdk().close();
    }
  }
}
