/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package com.cxwave.jmxscraper.multi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Properties;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class MultiTargetConfigParserTest {

  private static TargetConfig byId(List<TargetConfig> targets, String id) {
    return targets.stream()
        .filter(t -> t.getId().equals(id))
        .findFirst()
        .orElseThrow(NoSuchElementException::new);
  }

  @Test
  void parsesMultipleTargetsWithPerTargetOverrides() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.targets", "app1, app2");
    // global default applied to every target
    props.setProperty("otel.metric.export.interval", "30s");
    props.setProperty(
        "otel.jmx.targets.app1.otel.jmx.service.url",
        "service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi");
    props.setProperty("otel.jmx.targets.app1.otel.jmx.target.system", "jvm,tomcat");
    props.setProperty(
        "otel.jmx.targets.app2.otel.jmx.service.url",
        "service:jmx:rmi:///jndi/rmi://host-b:9010/jmxrmi");
    props.setProperty("otel.jmx.targets.app2.otel.jmx.target.system", "jvm");

    List<TargetConfig> targets = MultiTargetConfigParser.parse(props);

    assertEquals(2, targets.size());
    assertEquals(
        Arrays.asList("app1", "app2"),
        targets.stream().map(TargetConfig::getId).collect(Collectors.toList()));

    Properties a1 = byId(targets, "app1").getProperties();
    Properties a2 = byId(targets, "app2").getProperties();

    // per-target overrides land as real otel.* keys
    assertEquals(
        "service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi", a1.getProperty("otel.jmx.service.url"));
    assertEquals("jvm,tomcat", a1.getProperty("otel.jmx.target.system"));
    assertEquals("jvm", a2.getProperty("otel.jmx.target.system"));

    // global default is inherited by every target
    assertEquals("30s", a1.getProperty("otel.metric.export.interval"));
    assertEquals("30s", a2.getProperty("otel.metric.export.interval"));
  }

  @Test
  void defaultsServiceNameToTargetIdAndDisablesTracesLogs() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.targets", "app1");
    props.setProperty(
        "otel.jmx.targets.app1.otel.jmx.service.url",
        "service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi");

    Properties a1 = MultiTargetConfigParser.parse(props).get(0).getProperties();

    assertEquals("app1", a1.getProperty("otel.service.name"));
    assertEquals("none", a1.getProperty("otel.traces.exporter"));
    assertEquals("none", a1.getProperty("otel.logs.exporter"));
  }

  @Test
  void perTargetOverridesDoNotLeakAcrossTargetsOrBecomeGlobals() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.targets", "app1,app2");
    props.setProperty("otel.jmx.targets.app1.otel.jmx.username", "secret-a");
    props.setProperty("otel.jmx.targets.app1.otel.jmx.service.url", "a");
    props.setProperty("otel.jmx.targets.app2.otel.jmx.service.url", "b");

    List<TargetConfig> targets = MultiTargetConfigParser.parse(props);

    assertEquals(
        "secret-a", byId(targets, "app1").getProperties().getProperty("otel.jmx.username"));
    // app2 must not inherit app1's credential, and the raw target-list keys must not survive
    assertNull(byId(targets, "app2").getProperties().getProperty("otel.jmx.username"));
    assertNull(byId(targets, "app1").getProperties().getProperty("otel.jmx.targets"));
    assertTrue(
        byId(targets, "app1").getProperties().stringPropertyNames().stream()
            .noneMatch(k -> k.startsWith("otel.jmx.targets")));
  }

  @Test
  void legacySingleTargetWhenNoTargetsKey() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.service.url", "service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi");
    props.setProperty("otel.jmx.target.system", "jvm");
    props.setProperty("otel.service.name", "my-app");

    List<TargetConfig> targets = MultiTargetConfigParser.parse(props);

    assertEquals(1, targets.size());
    TargetConfig only = targets.get(0);
    assertEquals("my-app", only.getId());
    assertEquals("jvm", only.getProperties().getProperty("otel.jmx.target.system"));
  }

  @Test
  void legacySingleTargetDefaultsIdWhenNoServiceName() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.service.url", "service:jmx:rmi:///jndi/rmi://host-a:9010/jmxrmi");
    props.setProperty("otel.jmx.target.system", "jvm");

    TargetConfig only = MultiTargetConfigParser.parse(props).get(0);
    assertEquals("default", only.getId());
    assertEquals("default", only.getProperties().getProperty("otel.service.name"));
  }

  @Test
  void rejectsEmptyTargetsList() {
    Properties props = new Properties();
    props.setProperty("otel.jmx.targets", " , ");
    assertThrows(IllegalArgumentException.class, () -> MultiTargetConfigParser.parse(props));
  }
}
