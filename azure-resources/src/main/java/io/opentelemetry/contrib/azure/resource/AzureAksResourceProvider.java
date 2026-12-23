/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.azure.resource;

import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.CLOUD_PLATFORM;
import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.CLOUD_PROVIDER;
import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.CloudPlatformIncubatingValues.AZURE_AKS;
import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.CloudPlatformIncubatingValues.AZURE_VM;
import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.CloudProviderIncubatingValues.AZURE;
import static io.opentelemetry.contrib.azure.resource.IncubatingAttributes.K8S_CLUSTER_NAME;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ConditionalResourceProvider;
import io.opentelemetry.sdk.resources.Resource;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/** Resource provider for Azure Kubernetes Service (AKS). */
public final class AzureAksResourceProvider implements ConditionalResourceProvider {

  private static final Map<String, AzureVmResourceProvider.Entry> COMPUTE_MAPPING = new HashMap<>();

  static {
    COMPUTE_MAPPING.put("resourceGroupName", new AzureVmResourceProvider.Entry(K8S_CLUSTER_NAME));
  }

  // visible for testing
  @Nullable
  static String parseClusterName(String resourceGroup) {
    // Code inspired by
    // https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/exporter/datadogexporter/internal/hostmetadata/internal/azure/provider.go#L36
    String[] splitAll = resourceGroup.split("_");
    if (splitAll.length == 4
        && splitAll[0].equalsIgnoreCase("mc")
        && !splitAll[1].isEmpty()
        && !splitAll[2].isEmpty()
        && !splitAll[3].isEmpty()) {
      return splitAll[splitAll.length - 2];
    }
    return null;
  }

  // Environment variable that is set when running on Kubernetes
  static final String KUBERNETES_SERVICE_HOST = "KUBERNETES_SERVICE_HOST";
  private final Supplier<Optional<String>> client;
  private final Map<String, String> environment;

  // SPI
  public AzureAksResourceProvider() {
    this(AzureMetadataService.defaultClient(), System.getenv());
  }

  // visible for testing
  AzureAksResourceProvider(Supplier<Optional<String>> client, Map<String, String> environment) {
    this.client = client;
    this.environment = environment;
  }

  @Override
  public int order() {
    // Run after the VM provider so AKS attributes override generic Azure VM attributes.
    return 200;
  }

  @Override
  public boolean shouldApply(ConfigProperties config, Resource existing) {
    String cloudProvider = existing.getAttribute(CLOUD_PROVIDER);
    String cloudPlatform = existing.getAttribute(CLOUD_PLATFORM);
    return cloudProvider == null
        || (AZURE.equals(cloudProvider)
            && (cloudPlatform == null || AZURE_VM.equals(cloudPlatform)));
  }

  @Override
  public Resource createResource(ConfigProperties config) {
    if (environment.get(KUBERNETES_SERVICE_HOST) == null) {
      return Resource.empty();
    }
    return client.get().map(AzureAksResourceProvider::parseAksMetadata).orElse(Resource.empty());
  }

  private static Resource parseAksMetadata(String body) {
    Resource metadata = AzureVmResourceProvider.parseMetadata(body, COMPUTE_MAPPING, AZURE_AKS);
    String resourceGroup = metadata.getAttribute(K8S_CLUSTER_NAME);
    String clusterName = resourceGroup == null ? null : parseClusterName(resourceGroup);
    if (clusterName == null) {
      return Resource.empty();
    }
    return Resource.create(
        Attributes.builder()
            .put(CLOUD_PROVIDER, AZURE)
            .put(CLOUD_PLATFORM, AZURE_AKS)
            .put(K8S_CLUSTER_NAME, clusterName)
            .build());
  }
}
