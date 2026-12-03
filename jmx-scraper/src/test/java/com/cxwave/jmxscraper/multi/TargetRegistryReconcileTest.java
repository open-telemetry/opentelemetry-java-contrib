/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cxwave.jmxscraper.multi.TargetRegistry.ReconcilePlan;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import javax.management.remote.JMXConnectorServer;
import javax.management.remote.JMXConnectorServerFactory;
import javax.management.remote.JMXServiceURL;
import org.junit.jupiter.api.Test;

/** Unit tests for the pure live-reload diff {@link TargetRegistry#computePlan}. */
class TargetRegistryReconcileTest {

  private static Properties props(String url, String system) {
    Properties p = new Properties();
    p.setProperty("otel.jmx.service.url", url);
    p.setProperty("otel.jmx.target.system", system);
    return p;
  }

  private static TargetConfig target(String id, String url, String system) {
    return new TargetConfig(id, props(url, system));
  }

  private static List<String> ids(List<TargetConfig> configs) {
    return configs.stream().map(TargetConfig::getId).collect(Collectors.toList());
  }

  @Test
  void addsBrandNewTargets() {
    Map<String, Properties> current = new LinkedHashMap<>();
    List<TargetConfig> desired =
        Arrays.asList(target("a", "urlA", "jvm"), target("b", "urlB", "jvm"));

    ReconcilePlan plan = TargetRegistry.computePlan(current, desired);

    assertTrue(plan.toRemove.isEmpty());
    assertEquals(Arrays.asList("a", "b"), ids(plan.toAddOrReplace));
  }

  @Test
  void removesTargetsNoLongerDesired() {
    Map<String, Properties> current = new LinkedHashMap<>();
    current.put("a", props("urlA", "jvm"));
    current.put("b", props("urlB", "jvm"));
    List<TargetConfig> desired = Collections.singletonList(target("a", "urlA", "jvm"));

    ReconcilePlan plan = TargetRegistry.computePlan(current, desired);

    assertEquals(Collections.singletonList("b"), plan.toRemove);
    assertTrue(plan.toAddOrReplace.isEmpty(), "unchanged 'a' must not be touched");
  }

  @Test
  void leavesUnchangedTargetsUntouched() {
    Map<String, Properties> current = new LinkedHashMap<>();
    current.put("a", props("urlA", "jvm"));
    List<TargetConfig> desired = Collections.singletonList(target("a", "urlA", "jvm"));

    ReconcilePlan plan = TargetRegistry.computePlan(current, desired);

    assertTrue(plan.toRemove.isEmpty());
    assertTrue(plan.toAddOrReplace.isEmpty(), "identical config must produce no restart");
  }

  @Test
  void restartsOnlyTheTargetWhoseConfigChanged() {
    Map<String, Properties> current = new LinkedHashMap<>();
    current.put("a", props("urlA", "jvm"));
    current.put("b", props("urlB", "jvm"));
    List<TargetConfig> desired =
        Arrays.asList(
            target("a", "urlA", "jvm"), // unchanged
            target("b", "urlB", "jvm,tomcat")); // target.system changed

    ReconcilePlan plan = TargetRegistry.computePlan(current, desired);

    assertTrue(plan.toRemove.isEmpty());
    assertEquals(Collections.singletonList("b"), ids(plan.toAddOrReplace));
  }

  @Test
  void handlesSimultaneousAddRemoveAndChange() {
    Map<String, Properties> current = new LinkedHashMap<>();
    current.put("keep", props("urlKeep", "jvm"));
    current.put("drop", props("urlDrop", "jvm"));
    current.put("change", props("urlOld", "jvm"));
    List<TargetConfig> desired =
        Arrays.asList(
            target("keep", "urlKeep", "jvm"), // unchanged
            target("change", "urlNew", "jvm"), // url changed -> restart
            target("new", "urlNew2", "jvm")); // brand new

    ReconcilePlan plan = TargetRegistry.computePlan(current, desired);

    assertEquals(Collections.singletonList("drop"), plan.toRemove);
    assertEquals(new ArrayList<>(Arrays.asList("change", "new")), ids(plan.toAddOrReplace));
  }

  @Test
  void emptyDesiredRemovesEverything() {
    Map<String, Properties> current = new LinkedHashMap<>();
    current.put("a", props("urlA", "jvm"));
    current.put("b", props("urlB", "jvm"));

    ReconcilePlan plan = TargetRegistry.computePlan(current, Collections.emptyList());

    assertEquals(Arrays.asList("a", "b"), plan.toRemove);
    assertTrue(plan.toAddOrReplace.isEmpty());
  }

  @Test
  void rejectsOversizedOrFailedReplacementWithoutRemovingExistingTargets() throws Exception {
    JMXConnectorServer server =
        JMXConnectorServerFactory.newJMXConnectorServer(
            new JMXServiceURL("service:jmx:rmi://localhost:0"),
            null,
            ManagementFactory.getPlatformMBeanServer());
    server.start();
    TargetRegistry registry = new TargetRegistry(1);
    Properties valid = props(server.getAddress().toString(), "jvm");
    valid.setProperty("otel.metrics.exporter", "none");
    try {
      assertTrue(registry.reconcile(Collections.singletonList(new TargetConfig("old", valid))));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              registry.reconcile(
                  Arrays.asList(new TargetConfig("old", valid), target("new", "bad", "jvm"))));
      assertFalse(registry.reconcile(Collections.singletonList(target("old", "bad", "jvm"))));
      assertEquals(ScraperTarget.Status.CONNECTED, registry.statuses().get("old"));
      assertEquals(Collections.singletonList("old"), registry.targetIds());
      assertEquals(ScraperTarget.Status.CONNECTED, registry.statuses().get("old"));
      assertTrue(registry.reconcile(Collections.singletonList(new TargetConfig("new", valid))));
      assertEquals(Collections.singletonList("new"), registry.targetIds());
    } finally {
      registry.close();
      server.stop();
    }
  }

  @Test
  void closedRegistryCannotRestartTargets() {
    TargetRegistry registry = new TargetRegistry();
    registry.close();
    assertThrows(
        IllegalStateException.class,
        () -> registry.reconcile(Collections.singletonList(target("new", "bad", "jvm"))));
    assertTrue(registry.targetIds().isEmpty());
  }

  @Test
  void failedTargetDoesNotBlockOtherTargets() throws Exception {
    JMXConnectorServer server =
        JMXConnectorServerFactory.newJMXConnectorServer(
            new JMXServiceURL("service:jmx:rmi://localhost:0"),
            null,
            ManagementFactory.getPlatformMBeanServer());
    server.start();
    TargetRegistry registry = new TargetRegistry();
    Properties valid = props(server.getAddress().toString(), "jvm");
    valid.setProperty("otel.metrics.exporter", "none");
    try {
      assertFalse(
          registry.reconcile(
              Arrays.asList(target("bad", "bad", "jvm"), new TargetConfig("good", valid))));
      assertEquals(Collections.singletonList("good"), registry.targetIds());
      assertEquals(ScraperTarget.Status.CONNECTED, registry.statuses().get("good"));
    } finally {
      registry.close();
      server.stop();
    }
  }
}
