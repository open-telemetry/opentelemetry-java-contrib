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
    // run after the other AWS providers: Beanstalk, ECS and EKS can also run on EC2, and only the
    // first provider that sets cloud.provider is applied
    return 100;
  }

  @Override
  public Resource createResource(ConfigProperties config) {
    return Ec2Resource.get();
  }
}
