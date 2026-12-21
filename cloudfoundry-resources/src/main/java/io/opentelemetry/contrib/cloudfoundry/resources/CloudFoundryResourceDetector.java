/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.cloudfoundry.resources;

import io.opentelemetry.api.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.declarativeconfig.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;

/** Declarative configuration SPI implementation for {@link CloudFoundryResource}. */
public final class CloudFoundryResourceDetector implements ComponentProvider {

  @Override
  public Class<Resource> getType() {
    return Resource.class;
  }

  @Override
  public String getName() {
    return "cloud_foundry";
  }

  @Override
  public Resource create(DeclarativeConfigProperties config) {
    return CloudFoundryResource.get();
  }
}
