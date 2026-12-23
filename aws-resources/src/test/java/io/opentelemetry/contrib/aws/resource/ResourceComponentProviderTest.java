/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import static io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat;
import static org.mockito.Mockito.mockStatic;

import io.opentelemetry.api.incubator.config.DeclarativeConfigProperties;
import io.opentelemetry.contrib.aws.resource.internal.AwsResourceDetector;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.internal.ExtendedOpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.semconv.incubating.CloudIncubatingAttributes;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class ResourceComponentProviderTest {
  @Test
  void endToEnd() {
    ExtendedOpenTelemetrySdk sdk =
        (ExtendedOpenTelemetrySdk)
            AutoConfiguredOpenTelemetrySdk.builder().build().getOpenTelemetrySdk();

    assertThat(sdk.getSdkResourceProvider().getResource().getAttributes())
        .containsEntry(
            CloudIncubatingAttributes.CLOUD_PROVIDER,
            CloudIncubatingAttributes.CloudProviderIncubatingValues.AWS);
  }

  @Test
  void ec2SkippedOnLambda() {
    try (MockedStatic<Ec2Resource> ec2 = mockStatic(Ec2Resource.class)) {
      Resource resource = new AwsResourceDetector().create(DeclarativeConfigProperties.empty());

      assertThat(resource.getAttributes())
          .containsEntry(
              CloudIncubatingAttributes.CLOUD_PLATFORM,
              CloudIncubatingAttributes.CloudPlatformIncubatingValues.AWS_LAMBDA);
      ec2.verifyNoInteractions();
    }
  }
}
