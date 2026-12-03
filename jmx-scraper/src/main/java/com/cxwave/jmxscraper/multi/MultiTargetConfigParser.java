/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * Parses a flat {@link Properties} document into a list of {@link TargetConfig}s.
 *
 * <p>Multi-target model:
 *
 * <pre>
 *   otel.jmx.targets = app1, app2
 *
 *   # global defaults applied to every target (any otel.* key that is NOT a per-target override)
 *   otel.metric.export.interval = 30s
 *   otel.exporter.otlp.endpoint = http://localhost:4317
 *
 *   # per-target overrides: otel.jmx.targets.&lt;id&gt;.&lt;property&gt; = value
 *   otel.jmx.targets.app1.otel.jmx.service.url   = service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi
 *   otel.jmx.targets.app1.otel.jmx.target.system = jvm,tomcat
 *   otel.jmx.targets.app2.otel.jmx.service.url   = service:jmx:rmi:///jndi/rmi://host-b:9010/jmxrmi
 *   otel.jmx.targets.app2.otel.jmx.target.system = jvm
 * </pre>
 *
 * <p>If {@code otel.jmx.targets} is absent, the document is treated as a single legacy target so
 * the original upstream single-target configuration keeps working unchanged.
 */
public final class MultiTargetConfigParser {

  private static final Logger logger = Logger.getLogger(MultiTargetConfigParser.class.getName());

  static final String TARGETS_LIST = "otel.jmx.targets";
  static final String TARGET_PREFIX = "otel.jmx.targets.";
  static final String SERVICE_NAME = "otel.service.name";
  static final String LEGACY_TARGET_ID = "default";

  private MultiTargetConfigParser() {}

  /**
   * Parse the supplied properties into one or more targets.
   *
   * @param props raw properties (from a config file, stdin or system properties)
   * @return non-empty list of targets
   */
  public static List<TargetConfig> parse(Properties props) {
    String targetsCsv = props.getProperty(TARGETS_LIST);

    if (targetsCsv == null || targetsCsv.trim().isEmpty()) {
      // Legacy single-target mode: behave exactly like upstream.
      Properties single = copyExcludingTargetKeys(props);
      String id = single.getProperty(SERVICE_NAME, LEGACY_TARGET_ID);
      applyDefaultServiceName(single, id);
      return new ArrayList<>(Collections.singletonList(new TargetConfig(id, single)));
    }

    List<String> ids = new ArrayList<>();
    for (String raw : targetsCsv.split(",")) {
      String id = raw.trim();
      if (!id.isEmpty() && !ids.contains(id)) {
        ids.add(id);
      }
    }
    if (ids.isEmpty()) {
      throw new IllegalArgumentException(
          TARGETS_LIST + " is set but contains no usable target ids");
    }

    List<TargetConfig> targets = new ArrayList<>(ids.size());
    for (String id : ids) {
      // Start from global defaults (everything that is not a target-list/override key).
      Properties effective = copyExcludingTargetKeys(props);
      // Apply this target's overrides, stripping the "otel.jmx.targets.<id>." prefix.
      String overridePrefix = TARGET_PREFIX + id + ".";
      for (Map.Entry<Object, Object> entry : props.entrySet()) {
        String key = entry.getKey().toString();
        if (key.startsWith(overridePrefix)) {
          String realKey = key.substring(overridePrefix.length());
          if (!realKey.isEmpty()) {
            effective.setProperty(realKey, entry.getValue().toString());
          }
        }
      }
      applyDefaultServiceName(effective, id);
      targets.add(new TargetConfig(id, effective));
    }

    logger.info("parsed " + targets.size() + " JMX target(s): " + ids);
    return targets;
  }

  /** Copy every property except the target list key and any per-target override keys. */
  private static Properties copyExcludingTargetKeys(Properties props) {
    Properties out = new Properties();
    for (Map.Entry<Object, Object> entry : props.entrySet()) {
      String key = entry.getKey().toString();
      if (key.equals(TARGETS_LIST) || key.startsWith(TARGET_PREFIX)) {
        continue;
      }
      out.setProperty(key, entry.getValue().toString());
    }
    return out;
  }

  /** Default a target's {@code service.name} to its id so each target gets a distinct Resource. */
  private static void applyDefaultServiceName(Properties props, String id) {
    boolean hasServiceName =
        props.getProperty(SERVICE_NAME) != null
            || (props.getProperty("otel.resource.attributes") != null
                && props.getProperty("otel.resource.attributes").contains("service.name"));
    if (!hasServiceName) {
      props.setProperty(SERVICE_NAME, id);
    }
    applyScraperDefaults(props);
  }

  /**
   * The scraper only produces metrics, but SDK autoconfiguration also wires traces and logs
   * exporters (defaulting to {@code otlp}). Disable those unless the user explicitly asks for them,
   * so a metrics-only classpath/config does not fail autoconfiguration.
   */
  private static void applyScraperDefaults(Properties props) {
    if (props.getProperty("otel.traces.exporter") == null) {
      props.setProperty("otel.traces.exporter", "none");
    }
    if (props.getProperty("otel.logs.exporter") == null) {
      props.setProperty("otel.logs.exporter", "none");
    }
  }
}
