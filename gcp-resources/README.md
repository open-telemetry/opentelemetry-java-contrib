# GCP Resource Detectors for OpenTelemetry

[![Maven](https://img.shields.io/maven-central/v/io.opentelemetry.contrib/opentelemetry-gcp-resources?label=Maven&color=orange)](https://central.sonatype.com/artifact/io.opentelemetry.contrib/opentelemetry-gcp-resources)

This module provides GCP resource detectors for OpenTelemetry.

The following OpenTelemetry semantic conventions will be detected:

| Resource attribute                    | [GCE](https://cloud.google.com/compute/docs) | [GKE](https://cloud.google.com/kubernetes-engine/docs) | [GCR Service](https://cloud.google.com/run/docs) | [GCR Job](https://cloud.google.com/run/docs/create-jobs) | [GCR Worker Pool](https://cloud.google.com/run/docs/deploy-worker-pools) | [GCR Instance](https://cloud.google.com/run/docs/instances/create-and-manage-instances) | [GCF (1st gen)](https://cloud.google.com/functions/1stgendocs/concepts/overview) | [GAE](https://cloud.google.com/appengine/docs) |
| ------------------------------------- | -------------------------------------------- | ------------------------------------------------------ | ------------------------------------------------ | -------------------------------------------------------- | ------------------------------------------------------------------------ | --------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------- | ---------------------------------------------- |
| cloud.platform                        | gcp_compute_engine                           | gcp_kubernetes_engine                                  | gcp_cloud_run                                    | gcp_cloud_run                                            | gcp_cloud_run                                                            | gcp_cloud_run                                                                           | gcp_cloud_functions                                                              | gcp_app_engine                                 |
| cloud.provider                        | gcp                                          | gcp                                                    | gcp                                              | gcp                                                      | gcp                                                                      | gcp                                                                                     | gcp                                                                              | gcp                                            |
| cloud.account.id                      | auto                                         | auto                                                   | auto                                             | auto                                                     | auto                                                                     | auto                                                                                    | auto                                                                             | auto                                           |
| cloud.availability_zone               | auto                                         | auto                                                   | auto                                             |                                                          |                                                                          |                                                                                         | auto                                                                             | auto                                           |
| cloud.region                          | auto                                         | auto                                                   | auto                                             | auto                                                     | auto                                                                     | auto                                                                                    | auto                                                                             | auto                                           |
| cloud.resource_id                     |                                              |                                                        | auto                                             | auto                                                     | auto                                                                     | auto                                                                                    | auto                                                                             |                                                |
| host.id                               | auto                                         | auto                                                   |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| host.name                             | auto                                         | auto                                                   |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| host.type                             | auto                                         | auto                                                   |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.gce.instance.name                 | auto                                         |                                                        |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.gce.instance.hostname             | auto                                         |                                                        |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.gce.instance_group_manager.name   | auto                                         |                                                        |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.gce.instance_group_manager.region | auto                                         |                                                        |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.gce.instance_group_manager.zone   | auto                                         |                                                        |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| k8s.pod.name                          |                                              | downward API                                           |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| k8s.namespace.name                    |                                              | downward API                                           |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| k8s.container.name                    |                                              | hardcoded (manual)                                     |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| k8s.cluster.name                      |                                              | auto                                                   |                                                  |                                                          |                                                                          |                                                                                         |                                                                                  |                                                |
| faas.name                             |                                              |                                                        | auto                                             | auto                                                     | auto                                                                     | auto                                                                                    | auto                                                                             | auto                                           |
| faas.version                          |                                              |                                                        | auto                                             |                                                          | auto                                                                     |                                                                                         | auto                                                                             | auto                                           |
| faas.instance                         |                                              |                                                        | auto                                             | auto                                                     | auto                                                                     | auto                                                                                    | auto                                                                             | auto                                           |
| gcp.cloud_run.job.execution           |                                              |                                                        |                                                  | auto                                                     |                                                                          |                                                                                         |                                                                                  |                                                |
| gcp.cloud_run.job.task_index          |                                              |                                                        |                                                  | auto                                                     |                                                                          |                                                                                         |                                                                                  |                                                |

Note: [Cloud Run functions](https://cloud.google.com/run/docs/functions/comparison)
(formerly Cloud Functions 2nd gen) are deployed as Cloud Run services and are therefore
detected identically to `GCR Service` (emitting `cloud.platform = gcp_cloud_run` and
`//run.googleapis.com/.../services/...` as `cloud.resource_id`). Only
[Cloud Run functions (1st gen)](https://cloud.google.com/functions/1stgendocs/concepts/overview)
are detected as `GCF (1st gen)` (`gcp_cloud_functions`).

## Setting Kubernetes attributes

This resource detector does not detect the following resource attributes
`container.name`, `k8s.pod.name` and `k8s.namespace.name`. When using this detector,
you should use this in your Pod Spec to set these using
[`OTEL_RESOURCE_ATTRIBUTES`](https://github.com/open-telemetry/opentelemetry-specification/blob/v1.20.0/specification/resource/sdk.md#specifying-resource-information-via-an-environment-variable):

```yaml
env:
- name: POD_NAME
  valueFrom:
    fieldRef:
      fieldPath: metadata.name
- name: NAMESPACE_NAME
  valueFrom:
    fieldRef:
      fieldPath: metadata.namespace
- name: CONTAINER_NAME
  value: my-container-name
- name: OTEL_RESOURCE_ATTRIBUTES
  value: k8s.pod.name=$(POD_NAME),k8s.namespace.name=$(NAMESPACE_NAME),k8s.container.name=$(CONTAINER_NAME)
```

## Usage with Manual Instrumentation

It is recommended to use this resource detector with the
[OpenTelemetry SDK autoconfiguration](https://opentelemetry.io/docs/languages/java/configuration/#zero-code-sdk-autoconfigure).
The GCP resource detector automatically provides the detected resources via the
[autoconfigure-spi](https://opentelemetry.io/docs/languages/java/configuration/#spi-service-provider-interface)
SDK extension.

For a reference example showcasing the detected resource attributes and usage
with `autoconfigure-spi`, see the
[Resource detection example](https://github.com/open-telemetry/opentelemetry-java-examples/tree/main/resource-detection-gcp).

## Usage with Auto-Instrumentation

With the release of
[v2.2.0 of the OpenTelemetry Java Instrumentation](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.2.0),
the GCP resource detector is now included with the Java agent.

For users of Java Agent v2.2.0 and later, the GCP resource detectors can be
enabled by following the instructions provided in the
[agent configuration documentation](https://opentelemetry.io/docs/languages/java/automatic/configuration/#enable-resource-providers-that-are-disabled-by-default).

## Configuration

The detector queries the GCP metadata server at `metadata.google.internal` by default with a 2s
connect timeout and a 5s read timeout. To override the metadata server host (for example, when
testing against a local metadata emulator), set the `GCE_METADATA_HOST` environment variable to a
`host[:port]` value without a URL scheme:

```shell
export GCE_METADATA_HOST=127.0.0.1:8080
```

If `GCE_METADATA_HOST` is set to a malformed value, GCP resource detection is disabled rather than
falling back to `metadata.google.internal`.

## Component Owners

* [Josh Suereth](https://github.com/jsuereth), Google
* [Pranav Sharma](https://github.com/psx95), Google

See the [component maintenance policy](../MAINTENANCE.md#component-ownership) for owner responsibilities and
requirements.
