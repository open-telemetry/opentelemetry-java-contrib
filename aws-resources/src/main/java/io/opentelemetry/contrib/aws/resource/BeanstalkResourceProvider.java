/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

/** {@link ResourceProvider} for automatically configuring {@link BeanstalkResource}. */
public final class BeanstalkResourceProvider extends CloudResourceProvider {
  @Override
  public int order() {
    // Run after the EC2 provider so Beanstalk attributes override generic EC2 attributes.
    return 200;
  }

  @Override
  public Resource createResource(ConfigProperties config) {
    return BeanstalkResource.get();
  }
}
