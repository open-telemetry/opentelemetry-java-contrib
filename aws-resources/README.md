# OpenTelemetry AWS Resource Support

[![Maven](https://img.shields.io/maven-central/v/io.opentelemetry.contrib/opentelemetry-aws-resources?label=Maven&color=orange)](https://central.sonatype.com/artifact/io.opentelemetry.contrib/opentelemetry-aws-resources)

This module contains AWS resource detectors including Beanstalk, EC2, ECS, EKS, and Lambda.

## Usage

Add `io.opentelemetry.contrib:opentelemetry-aws-resources` to the runtime classpath.

* **SDK autoconfiguration:** the Beanstalk, EC2, ECS, EKS and Lambda detectors are registered
  through the `ResourceProvider` SPI and run automatically.

* **Declarative configuration:** add the `aws` detector, which runs all five detectors:

  ```yaml
  file_format: "1.0"
  resource:
    detection/development:
      detectors:
        - aws:
  ```

* **OpenTelemetry Java agent:** the artifact is bundled, but the AWS providers are disabled by
  default. Enable them with `-Dotel.resource.providers.aws.enabled=true`.

With SDK autoconfiguration, each provider is skipped if an earlier resource provider (such as
another cloud detector) already set `cloud.provider`. The EC2 detector calls the EC2 Instance
Metadata Service (`169.254.169.254`) and the ECS detector calls the ECS task metadata endpoint
(only if `ECS_CONTAINER_METADATA_URI_V4` or `ECS_CONTAINER_METADATA_URI` is set). The EKS
detector calls the Kubernetes API server. The Lambda detector reads `/tmp/.otel-aws-account-id`
if present.

## Component owners

* [Lei Wang](https://github.com/wangzlei), AWS
* [Prashant Srivastava](https://github.com/srprash), AWS

See the [component maintenance policy](../MAINTENANCE.md#component-ownership) for owner responsibilities and
requirements.
