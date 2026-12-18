/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.azure.resource;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.incubator.config.DeclarativeConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ComponentProvider;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.resources.ResourceBuilder;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/** Declarative configuration SPI implementation for Azure resource detection. */
public final class AzureResourceDetector implements ComponentProvider {

  @Override
  public Class<Resource> getType() {
    return Resource.class;
  }

  @Override
  public String getName() {
    return "azure";
  }

  @Override
  public Resource create(DeclarativeConfigProperties config) {
    Builder builder = new Builder();
    // Check platforms identified from environment variables before querying the VM metadata
    // service.
    builder.add(new AzureFunctionsResourceProvider());
    builder.add(new AzureAppServiceResourceProvider());
    builder.add(new AzureContainersResourceProvider());
    if (builder.isEmpty()) {
      // Apply generic Azure VM attributes first so AKS attributes can enrich them.
      builder.add(new AzureVmResourceProvider());
      builder.add(new AzureAksResourceProvider());
    }
    return builder.builder.build();
  }

  private static class Builder {
    final ResourceBuilder builder = Resource.builder();
    int attributesCount;

    private void add(ResourceProvider provider) {
      Attributes attributes =
          provider.createResource(EmptyConfigProperties.INSTANCE).getAttributes();
      builder.putAll(attributes);
      attributesCount += attributes.size();
    }

    private boolean isEmpty() {
      return attributesCount == 0;
    }
  }

  private enum EmptyConfigProperties implements ConfigProperties {
    INSTANCE;

    @Nullable
    @Override
    public String getString(String name) {
      return null;
    }

    @Nullable
    @Override
    public Boolean getBoolean(String name) {
      return null;
    }

    @Nullable
    @Override
    public Integer getInt(String name) {
      return null;
    }

    @Nullable
    @Override
    public Long getLong(String name) {
      return null;
    }

    @Nullable
    @Override
    public Double getDouble(String name) {
      return null;
    }

    @Nullable
    @Override
    public Duration getDuration(String name) {
      return null;
    }

    @Override
    public List<String> getList(String name) {
      return Collections.emptyList();
    }

    @Override
    public Map<String, String> getMap(String name) {
      return Collections.emptyMap();
    }
  }
}
