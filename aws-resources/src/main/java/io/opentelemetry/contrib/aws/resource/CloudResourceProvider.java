/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CLOUD_PLATFORM;
import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CLOUD_PROVIDER;
import static io.opentelemetry.contrib.aws.resource.IncubatingAttributes.CloudPlatformIncubatingValues.AWS_EC2;

import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.internal.ConditionalResourceProvider;
import io.opentelemetry.sdk.resources.Resource;

abstract class CloudResourceProvider implements ConditionalResourceProvider {
  @Override
  public final boolean shouldApply(ConfigProperties config, Resource existing) {
    // Providers ordered after EC2 add to its attributes.
    return existing.getAttribute(CLOUD_PROVIDER) == null
        || AWS_EC2.equals(existing.getAttribute(CLOUD_PLATFORM));
  }
}
