/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.contrib.aws.resource;

import static io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat;
import static io.opentelemetry.semconv.K8sAttributes.K8S_CLUSTER_NAME;
import static io.opentelemetry.semconv.ServiceAttributes.SERVICE_INSTANCE_ID;
import static io.opentelemetry.semconv.incubating.AwsIncubatingAttributes.AWS_ECS_TASK_ARN;
import static io.opentelemetry.semconv.incubating.CloudIncubatingAttributes.CLOUD_ACCOUNT_ID;
import static io.opentelemetry.semconv.incubating.CloudIncubatingAttributes.CLOUD_AVAILABILITY_ZONE;
import static io.opentelemetry.semconv.incubating.CloudIncubatingAttributes.CLOUD_PLATFORM;
import static io.opentelemetry.semconv.incubating.CloudIncubatingAttributes.CLOUD_PROVIDER;
import static io.opentelemetry.semconv.incubating.CloudIncubatingAttributes.CLOUD_REGION;
import static io.opentelemetry.semconv.incubating.FaasIncubatingAttributes.FAAS_NAME;
import static io.opentelemetry.semconv.incubating.HostIncubatingAttributes.HOST_ID;
import static io.opentelemetry.semconv.incubating.HostIncubatingAttributes.HOST_IMAGE_ID;
import static io.opentelemetry.semconv.incubating.HostIncubatingAttributes.HOST_NAME;
import static io.opentelemetry.semconv.incubating.HostIncubatingAttributes.HOST_TYPE;
import static java.util.Collections.emptyMap;
import static java.util.stream.Collectors.toList;
import static org.assertj.core.api.Assertions.entry;

import com.google.common.collect.ImmutableMap;
import com.linecorp.armeria.common.AggregatedHttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.testing.junit5.server.mock.MockWebServerExtension;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.Ordered;
import io.opentelemetry.sdk.autoconfigure.spi.ResourceProvider;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.semconv.SchemaUrls;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class Ec2ResourceTest {

  // From https://docs.amazonaws.cn/en_us/AWSEC2/latest/UserGuide/instance-identity-documents.html
  private static final String IDENTITY_DOCUMENT =
      "{\n"
          + "    \"devpayProductCodes\" : null,\n"
          + "    \"marketplaceProductCodes\" : [ \"1abc2defghijklm3nopqrs4tu\" ], \n"
          + "    \"availabilityZone\" : \"us-west-2b\",\n"
          + "    \"privateIp\" : \"10.158.112.84\",\n"
          + "    \"version\" : \"2017-09-30\",\n"
          + "    \"instanceId\" : \"i-1234567890abcdef0\",\n"
          + "    \"billingProducts\" : null,\n"
          + "    \"instanceType\" : \"t2.micro\",\n"
          + "    \"accountId\" : \"123456789012\",\n"
          + "    \"imageId\" : \"ami-5fb8c835\",\n"
          + "    \"pendingTime\" : \"2016-11-19T16:32:11Z\",\n"
          + "    \"architecture\" : \"x86_64\",\n"
          + "    \"kernelId\" : null,\n"
          + "    \"ramdiskId\" : null,\n"
          + "    \"region\" : \"us-west-2\"\n"
          + "}";

  private static final ConfigProperties CONFIG = DefaultConfigProperties.createFromMap(emptyMap());

  private static final Resource LAMBDA =
      Resource.create(
          Attributes.of(
              CLOUD_PROVIDER, "aws", CLOUD_PLATFORM, "aws_lambda", FAAS_NAME, "my-function"));
  private static final Resource EC2 =
      Resource.create(
          Attributes.of(
              CLOUD_PROVIDER, "aws", CLOUD_PLATFORM, "aws_ec2", HOST_ID, "i-1234567890abcdef0"));
  private static final Resource BEANSTALK =
      Resource.create(
          Attributes.of(
              CLOUD_PROVIDER,
              "aws",
              CLOUD_PLATFORM,
              "aws_elastic_beanstalk",
              SERVICE_INSTANCE_ID,
              "4"));
  private static final Resource ECS =
      Resource.create(
          Attributes.of(
              CLOUD_PROVIDER,
              "aws",
              CLOUD_PLATFORM,
              "aws_ecs",
              AWS_ECS_TASK_ARN,
              "arn:aws:ecs:us-west-2:123456789012:task/my-cluster/1234"));
  private static final Resource EKS =
      Resource.create(
          Attributes.of(
              CLOUD_PROVIDER, "aws", CLOUD_PLATFORM, "aws_eks", K8S_CLUSTER_NAME, "my-cluster"));

  @RegisterExtension
  public static final MockWebServerExtension server = new MockWebServerExtension();

  @Test
  void imdsv2() {
    server.enqueue(HttpResponse.of("token"));
    server.enqueue(HttpResponse.of(MediaType.JSON_UTF_8, IDENTITY_DOCUMENT));
    server.enqueue(HttpResponse.of("ec2-1-2-3-4"));

    Resource resource = Ec2Resource.buildResource("localhost:" + server.httpPort());
    assertThat(resource.getSchemaUrl()).isEqualTo(SchemaUrls.V1_40_0);
    Attributes attributes = resource.getAttributes();

    assertThat(attributes)
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_ec2"),
            entry(HOST_ID, "i-1234567890abcdef0"),
            entry(CLOUD_AVAILABILITY_ZONE, "us-west-2b"),
            entry(HOST_TYPE, "t2.micro"),
            entry(HOST_IMAGE_ID, "ami-5fb8c835"),
            entry(CLOUD_ACCOUNT_ID, "123456789012"),
            entry(CLOUD_REGION, "us-west-2"),
            entry(HOST_NAME, "ec2-1-2-3-4"));

    AggregatedHttpRequest request1 = server.takeRequest().request();
    assertThat(request1.path()).isEqualTo("/latest/api/token");
    assertThat(request1.headers().get("X-aws-ec2-metadata-token-ttl-seconds")).isEqualTo("60");

    AggregatedHttpRequest request2 = server.takeRequest().request();
    assertThat(request2.path()).isEqualTo("/latest/dynamic/instance-identity/document");
    assertThat(request2.headers().get("X-aws-ec2-metadata-token")).isEqualTo("token");

    AggregatedHttpRequest request3 = server.takeRequest().request();
    assertThat(request3.path()).isEqualTo("/latest/meta-data/hostname");
    assertThat(request3.headers().get("X-aws-ec2-metadata-token")).isEqualTo("token");
  }

  @Test
  void imdsv1() {
    server.enqueue(HttpResponse.of(HttpStatus.NOT_FOUND));
    server.enqueue(HttpResponse.of(MediaType.JSON_UTF_8, IDENTITY_DOCUMENT));
    server.enqueue(HttpResponse.of("ec2-1-2-3-4"));

    Resource resource = Ec2Resource.buildResource("localhost:" + server.httpPort());
    assertThat(resource.getSchemaUrl()).isEqualTo(SchemaUrls.V1_40_0);
    Attributes attributes = resource.getAttributes();

    assertThat(attributes)
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_ec2"),
            entry(HOST_ID, "i-1234567890abcdef0"),
            entry(CLOUD_AVAILABILITY_ZONE, "us-west-2b"),
            entry(HOST_TYPE, "t2.micro"),
            entry(HOST_IMAGE_ID, "ami-5fb8c835"),
            entry(CLOUD_ACCOUNT_ID, "123456789012"),
            entry(CLOUD_REGION, "us-west-2"),
            entry(HOST_NAME, "ec2-1-2-3-4"));

    AggregatedHttpRequest request1 = server.takeRequest().request();
    assertThat(request1.path()).isEqualTo("/latest/api/token");
    assertThat(request1.headers().get("X-aws-ec2-metadata-token-ttl-seconds")).isEqualTo("60");

    AggregatedHttpRequest request2 = server.takeRequest().request();
    assertThat(request2.path()).isEqualTo("/latest/dynamic/instance-identity/document");
    assertThat(request2.headers().get("X-aws-ec2-metadata-token")).isNull();
  }

  @Test
  void badJson() {
    server.enqueue(HttpResponse.of(HttpStatus.NOT_FOUND));
    server.enqueue(HttpResponse.of(MediaType.JSON_UTF_8, "I'm not JSON"));

    Attributes attributes =
        Ec2Resource.buildResource("localhost:" + server.httpPort()).getAttributes();
    assertThat(attributes).isEmpty();

    AggregatedHttpRequest request1 = server.takeRequest().request();
    assertThat(request1.path()).isEqualTo("/latest/api/token");
    assertThat(request1.headers().get("X-aws-ec2-metadata-token-ttl-seconds")).isEqualTo("60");

    AggregatedHttpRequest request2 = server.takeRequest().request();
    assertThat(request2.path()).isEqualTo("/latest/dynamic/instance-identity/document");
    assertThat(request2.headers().get("X-aws-ec2-metadata-token")).isNull();
  }

  @Test
  void inServiceLoader() {
    // No practical way to test the attributes themselves so at least check the service loader picks
    // it up.
    assertThat(ServiceLoader.load(ResourceProvider.class))
        .anyMatch(Ec2ResourceProvider.class::isInstance);
  }

  @Test
  void orderedBetweenLambdaAndOtherProviders() {
    assertThat(awsProviders())
        .map(Object::getClass)
        .startsWith(LambdaResourceProvider.class, Ec2ResourceProvider.class)
        .containsExactlyInAnyOrder(
            LambdaResourceProvider.class,
            Ec2ResourceProvider.class,
            BeanstalkResourceProvider.class,
            EcsResourceProvider.class,
            EksResourceProvider.class);
  }

  @Test
  void skippedOnLambda() {
    Resource resource =
        applyProviders(
            ImmutableMap.of(
                LambdaResourceProvider.class, LAMBDA,
                Ec2ResourceProvider.class, EC2,
                BeanstalkResourceProvider.class, BEANSTALK,
                EcsResourceProvider.class, ECS,
                EksResourceProvider.class, EKS));

    assertThat(resource.getAttributes()).isEqualTo(LAMBDA.getAttributes());
  }

  @Test
  void ecsOnEc2() {
    Resource resource =
        applyProviders(
            ImmutableMap.of(Ec2ResourceProvider.class, EC2, EcsResourceProvider.class, ECS));

    assertThat(resource.getAttributes())
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_ecs"),
            entry(AWS_ECS_TASK_ARN, "arn:aws:ecs:us-west-2:123456789012:task/my-cluster/1234"),
            entry(HOST_ID, "i-1234567890abcdef0"));
  }

  @Test
  void ecsOnFargate() {
    Resource resource = applyProviders(ImmutableMap.of(EcsResourceProvider.class, ECS));

    assertThat(resource.getAttributes()).isEqualTo(ECS.getAttributes());
  }

  @Test
  void eksOnEc2() {
    Resource resource =
        applyProviders(
            ImmutableMap.of(Ec2ResourceProvider.class, EC2, EksResourceProvider.class, EKS));

    assertThat(resource.getAttributes())
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_eks"),
            entry(K8S_CLUSTER_NAME, "my-cluster"),
            entry(HOST_ID, "i-1234567890abcdef0"));
  }

  @Test
  void beanstalkOnEc2() {
    Resource resource =
        applyProviders(
            ImmutableMap.of(
                Ec2ResourceProvider.class, EC2, BeanstalkResourceProvider.class, BEANSTALK));

    assertThat(resource.getAttributes())
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_elastic_beanstalk"),
            entry(SERVICE_INSTANCE_ID, "4"),
            entry(HOST_ID, "i-1234567890abcdef0"));
  }

  @Test
  void firstPlatformWins() {
    Resource resource =
        applyProviders(
            ImmutableMap.of(
                Ec2ResourceProvider.class, EC2,
                BeanstalkResourceProvider.class, BEANSTALK,
                EcsResourceProvider.class, ECS,
                EksResourceProvider.class, EKS));

    assertThat(resource.getAttributes())
        .containsOnly(
            entry(CLOUD_PROVIDER, "aws"),
            entry(CLOUD_PLATFORM, "aws_elastic_beanstalk"),
            entry(SERVICE_INSTANCE_ID, "4"),
            entry(HOST_ID, "i-1234567890abcdef0"));
  }

  private static List<CloudResourceProvider> awsProviders() {
    return Ordered.loadOrderedList(
            ComponentLoader.forClassLoader(Ec2ResourceTest.class.getClassLoader()),
            ResourceProvider.class)
        .stream()
        .filter(CloudResourceProvider.class::isInstance)
        .map(CloudResourceProvider.class::cast)
        .collect(toList());
  }

  // Applies the AWS providers the way the SDK does, each one returning its resource from detected.
  private static Resource applyProviders(Map<?, Resource> detected) {
    Resource result = Resource.empty();
    for (CloudResourceProvider provider : awsProviders()) {
      if (provider.shouldApply(CONFIG, result)) {
        result = result.merge(detected.getOrDefault(provider.getClass(), Resource.empty()));
      }
    }
    return result;
  }
}
