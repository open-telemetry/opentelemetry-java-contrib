/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

/** {@link ResourceProvider} for automatically configuring {@link Ec2Resource}. */
public final class Ec2ResourceProvider extends CloudResourceProvider {
  @Override
  public int order() {
    // Run after HostResourceProvider and before the Beanstalk, ECS and EKS providers.
    return 100;
  }

  @Override
  public Resource createResource(ConfigProperties config) {
    return Ec2Resource.get();
  }
}
