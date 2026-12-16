# Azure Resource Detectors for OpenTelemetry

[![Maven](https://img.shields.io/maven-central/v/io.opentelemetry.contrib/opentelemetry-azure-resources?label=Maven&color=orange)](https://central.sonatype.com/artifact/io.opentelemetry.contrib/opentelemetry-azure-resources)

This module provides Azure resource detectors for OpenTelemetry.

The following OpenTelemetry semantic conventions will be detected:

| Resource attribute          | VM       | Functions       | App Service       | Containers           |
| --------------------------- | -------- | --------------- | ----------------- | -------------------- |
| cloud.account.id            |          | auto            | auto              |                      |
| cloud.platform              | azure.vm | azure.functions | azure.app_service | azure.container_apps |
| cloud.provider              | azure    | azure           | azure             | azure                |
| cloud.resource_id           | auto     |                 | auto              |                      |
| cloud.region                | auto     | auto            | auto              |                      |
| deployment.environment.name |          | auto            | auto              |                      |
| host.id                     | auto     |                 | auto              |                      |
| host.name                   | auto     |                 |                   |                      |
| host.type                   | auto     |                 |                   |                      |
| os.type                     | auto     |                 |                   |                      |
| os.version                  | auto     |                 |                   |                      |
| azure.vm.scaleset.name      | auto     |                 |                   |                      |
| azure.vm.sku                | auto     |                 |                   |                      |
| service.name                |          | auto            | auto              | auto                 |
| service.version             |          |                 |                   | auto                 |
| service.instance.id         |          |                 | auto              | auto                 |
| azure.app.service.stamp     |          |                 | auto              |                      |
| azure.resource_group.name   |          | auto            | auto              |                      |
| faas.name                   |          | auto            |                   |                      |
| faas.version                |          | auto            |                   |                      |
| faas.instance               |          | auto            |                   |                      |
| faas.max_memory             |          | auto            |                   |                      |

The Azure Functions detector does not emit `cloud.resource_id`. The
[FaaS resource convention](https://opentelemetry.io/docs/specs/semconv/resource/faas/#faas-resource-attributes)
requires this attribute to identify the invoked function, not the function app,
and to be set on the span because multiple functions can share a `TracerProvider`.

## Usage

Add `io.opentelemetry.contrib:opentelemetry-azure-resources` to the runtime classpath.

* **SDK autoconfiguration:** the App Service, Functions and VM detectors are registered through
  the `ResourceProvider` SPI and run automatically.

* **Declarative configuration:** add the `azure` detector, which also covers Container Apps and AKS:

  ```yaml
  file_format: "1.0"
  resource:
    detection/development:
      detectors:
        - azure:
  ```

* **OpenTelemetry Java agent:** the artifact is bundled, but the Azure providers are disabled by
  default. Enable them with `-Dotel.resource.providers.azure.enabled=true`.

With SDK autoconfiguration, each provider is skipped if an earlier resource provider (such as
another cloud detector) already set `cloud.provider`. The VM and AKS detectors call the Azure
Instance Metadata Service (`169.254.169.254`).

## Component Owners

* [Trask Stalnaker](https://github.com/trask), Microsoft
* [Gregor Zeitlinger](https://github.com/zeitlinger), Grafana

See the [component maintenance policy](../MAINTENANCE.md#component-ownership) for owner responsibilities and
requirements.
