/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.inferredspans.internal.bridge;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;

import io.opentelemetry.api.config.DeclarativeConfigProperties;
import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigurationException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * Implementation of {@link DeclarativeConfigProperties} backed by {@link ConfigProperties}.
 *
 * <p>It tracks the navigation path and only resolves to system properties at the leaf node when a
 * value is actually requested.
 */
final class ConfigPropertiesBackedDeclarativeConfigProperties
    implements DeclarativeConfigProperties {

  private static final String JAVA_DECLARATIVE_PREFIX = "java.";
  private static final String INSTRUMENTATION_PROPERTY_PREFIX = "otel.instrumentation.";

  private final ConfigProperties configProperties;
  private final List<String> path;
  private final String configPropertyPrefix;
  private final Mode mode;

  static DeclarativeConfigProperties createInstrumentationConfig(
      ConfigProperties configProperties) {
    return new ConfigPropertiesBackedDeclarativeConfigProperties(
        configProperties, emptyList(), INSTRUMENTATION_PROPERTY_PREFIX, Mode.INSTRUMENTATION);
  }

  static DeclarativeConfigProperties createComponentProperties(
      ConfigProperties configProperties, String configPropertyPrefix) {
    return new ConfigPropertiesBackedDeclarativeConfigProperties(
        configProperties, emptyList(), configPropertyPrefix, Mode.COMPONENT);
  }

  private ConfigPropertiesBackedDeclarativeConfigProperties(
      ConfigProperties configProperties,
      List<String> path,
      String configPropertyPrefix,
      Mode mode) {
    this.configProperties = configProperties;
    this.path = new ArrayList<>(path);
    this.configPropertyPrefix = configPropertyPrefix;
    this.mode = mode;
  }

  @Nullable
  @Override
  public String getString(String name) {
    return configProperties.getString(resolvePropertyKey(name));
  }

  @Nullable
  @Override
  public Boolean getBoolean(String name) {
    return configProperties.getBoolean(resolvePropertyKey(name));
  }

  @Nullable
  @Override
  public Integer getInt(String name) {
    return configProperties.getInt(resolvePropertyKey(name));
  }

  @Nullable
  @Override
  public Long getLong(String name) {
    return configProperties.getLong(resolvePropertyKey(name));
  }

  @Nullable
  Duration getDuration(String name) {
    return configProperties.getDuration(resolvePropertyKey(name));
  }

  @Nullable
  @Override
  public Double getDouble(String name) {
    return configProperties.getDouble(resolvePropertyKey(name));
  }

  @Override
  public boolean isString(String name) {
    // Flat configuration stores strings, so no parsing can fail.
    return getString(name) != null;
  }

  @Override
  public boolean isBoolean(String name) {
    // Boolean.parseBoolean() returns false for unrecognized values instead of throwing.
    return getBoolean(name) != null;
  }

  @Override
  public boolean isInt(String name) {
    try {
      return getInt(name) != null;
    } catch (ConfigurationException ignored) {
      return false;
    }
  }

  @Override
  public boolean isLong(String name) {
    try {
      return getLong(name) != null;
    } catch (ConfigurationException ignored) {
      return false;
    }
  }

  @Override
  public boolean isDouble(String name) {
    try {
      return getDouble(name) != null;
    } catch (ConfigurationException ignored) {
      return false;
    }
  }

  /**
   * Important: this method should return null if there is no structured child with the given name,
   * but unfortunately that is not implementable on top of ConfigProperties.
   *
   * <p>This will be misleading if anyone is comparing the return value to null.
   */
  @Override
  public DeclarativeConfigProperties getStructured(String name) {
    List<String> newPath = new ArrayList<>(path);
    newPath.add(name);
    return new ConfigPropertiesBackedDeclarativeConfigProperties(
        configProperties, newPath, configPropertyPrefix, mode);
  }

  @Nullable
  @Override
  @SuppressWarnings("unchecked") // Safe because T is known to be String via scalarType check
  public <T> List<T> getScalarList(String name, Class<T> scalarType) {
    if (scalarType != String.class) {
      return null;
    }
    List<String> list = configProperties.getList(resolvePropertyKey(name));
    if (list.isEmpty()) {
      // returning null instead of empty list here has some implications,
      // such as that there's no way to explicitly set an empty list using env var / sys props,
      // e.g. for known_methods or sensitive_query_parameters,
      // but it seems safer to return null and use the default value in these cases
      return null;
    }
    return (List<T>) list;
  }

  @Nullable
  @Override
  public List<DeclarativeConfigProperties> getStructuredList(String name) {
    return null;
  }

  @Override
  public Set<String> getPropertyKeys() {
    // this is not supported when using system properties based configuration
    return emptySet();
  }

  @Override
  public ComponentLoader getComponentLoader() {
    return configProperties.getComponentLoader();
  }

  private String resolvePropertyKey(String name) {
    String fullPath = pathWithName(name);

    if (mode == Mode.FLATTENED) {
      return configPropertyPrefix + fullPath;
    }

    if (mode == Mode.INSTRUMENTATION) {
      if (!fullPath.startsWith(JAVA_DECLARATIVE_PREFIX)) {
        return "";
      }
      fullPath = fullPath.substring(JAVA_DECLARATIVE_PREFIX.length());
    }

    String[] segments = fullPath.split("\\.");
    StringBuilder translatedPath = new StringBuilder();

    for (int i = 0; i < segments.length; i++) {
      if (i > 0) {
        translatedPath.append(".");
      }
      translatedPath.append(translateName(segments[i]));
    }

    return configPropertyPrefix + translatedPath;
  }

  private String pathWithName(String name) {
    if (path.isEmpty()) {
      return name;
    }
    return String.join(".", path) + "." + name;
  }

  private static String translateName(String name) {
    if (name.endsWith("/development")) {
      name = name.substring(0, name.length() - "/development".length());
      if (!name.contains("experimental")) {
        name = "experimental." + name;
      }
    }
    return name.replace('_', '-');
  }

  private enum Mode {
    INSTRUMENTATION,
    COMPONENT,
    FLATTENED
  }
}
