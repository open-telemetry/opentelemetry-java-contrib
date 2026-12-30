/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CLOUD_PLATFORM;
import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CLOUD_PROVIDER;
import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CloudPlatformIncubatingValues.AWS_LAMBDA;
import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CloudProviderIncubatingValues.AWS;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ConditionalResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

/** {@link ResourceProvider} for automatically configuring {@link EksResource}. */
public final class EksResourceProvider implements ConditionalResourceProvider {
  @Override
  public Resource createResource(ConfigProperties config) {
    return EksResource.get();
  }

  @Override
  public boolean shouldApply(ConfigProperties config, Resource existing) {
    String cloudProvider = existing.getAttribute(CLOUD_PROVIDER);
    // skip when another cloud provider has been detected or when running on lambda
    return cloudProvider == null
        || (AWS.equals(cloudProvider) && !AWS_LAMBDA.equals(existing.getAttribute(CLOUD_PLATFORM)));
  }

  @Override
  public int order() {
    // runs after Ec2ResourceProvider
    return 200;
  }
}
