/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.resourceproviders;

import com.google.auto.service.AutoService;
import io.opentelemetry.api.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.declarativeconfig.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;

/** Declarative configuration SPI implementation for {@link AppServerServiceNameProvider}. */
@AutoService(ComponentProvider.class)
public final class AppServerResourceDetector implements ComponentProvider {

  @Override
  public Class<Resource> getType() {
    return Resource.class;
  }

  @Override
  public String getName() {
    return "app_server";
  }

  @Override
  public Resource create(DeclarativeConfigProperties config) {
    return new AppServerServiceNameProvider().create();
  }
}
