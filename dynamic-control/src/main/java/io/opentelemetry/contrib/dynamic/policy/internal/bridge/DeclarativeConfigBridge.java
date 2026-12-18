/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.dynamic.policy.internal.bridge;

import io.opentelemetry.api.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;

/**
 * Exposes flat {@link ConfigProperties} through the declarative configuration APIs.
 *
 * <p>This class is internal and is hence not for public use. Its APIs are unstable and can change
 * at any time.
 */
public final class DeclarativeConfigBridge {

  /**
   * Creates component-local declarative properties backed by flat {@link ConfigProperties}.
   *
   * <p>The returned properties translate scalar and string scalar-list reads relative to the
   * component root. For example, a component can read {@code enabled} while the bridge resolves the
   * value from {@code configPropertyPrefix + "enabled"}.
   *
   * <p>This bridge does not provide full parity with native declarative configuration: {@link
   * DeclarativeConfigProperties#getPropertyKeys()} is always empty, {@link
   * DeclarativeConfigProperties#getStructured(String)} returns a non-null view even when the child
   * is absent, scalar lists support only {@link String} elements, and structured lists are not
   * supported.
   */
  public static DeclarativeConfigProperties createComponentProperties(
      ConfigProperties configProperties, String configPropertyPrefix) {
    return ConfigPropertiesBackedDeclarativeConfigProperties.createComponentProperties(
        configProperties, configPropertyPrefix);
  }

  private DeclarativeConfigBridge() {}
}
