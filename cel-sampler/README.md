# CEL-Based Sampler

[![Maven](https://img.shields.io/maven-central/v/io.opentelemetry.contrib/opentelemetry-cel-sampler?label=Maven&color=orange)](https://central.sonatype.com/artifact/io.opentelemetry.contrib/opentelemetry-cel-sampler)

## Declarative configuration

The `CelBasedSampler` supports
[declarative configuration](https://opentelemetry.io/docs/languages/java/configuration/#declarative-configuration).

To use:

* Add the sampler to your application:
  * With the SDK, add a dependency on `io.opentelemetry.contrib:opentelemetry-cel-sampler:<version>`.
  * With the Java agent, see [Usage with the Java agent](#usage-with-the-java-agent).
* Follow the
  [instructions](https://github.com/open-telemetry/opentelemetry-java/blob/main/sdk-extensions/incubator/README.md#declarative-configuration)
  to configure OpenTelemetry with declarative configuration.
* Configure the `.tracer_provider.sampler` to include the `cel_based` sampler.

### Usage with the Java agent

Download the `shadow` variant of the jar, which bundles the dependencies of the sampler:

```text
https://repo1.maven.org/maven2/io/opentelemetry/contrib/opentelemetry-cel-sampler/<version>/opentelemetry-cel-sampler-<version>-shadow.jar
```

Then load it as an
[extension](https://opentelemetry.io/docs/zero-code/java/agent/extensions/#loading-extensions-at-runtime):

```shell
java -javaagent:opentelemetry-javaagent.jar \
  -Dotel.javaagent.extensions=opentelemetry-cel-sampler-<version>-shadow.jar \
  -Dotel.config.file=otel-config.yaml \
  -jar app.jar
```

The agent must include OpenTelemetry SDK 1.69.0 or later. The standard jar (without the `shadow`
classifier) does not work as an extension.

## Overview

The `CelBasedSampler` uses [Common Expression Language (CEL)](https://github.com/google/cel-spec)
to create advanced sampling rules based on span attributes.
CEL provides a powerful, yet simple expression language that allows you to create
complex matching conditions.

## Schema

Schema for `cel_based` sampler:

```yaml
# The fallback sampler to use if no expressions match.
fallback_sampler:
  always_on:
# List of CEL expressions to evaluate. Expressions are evaluated in order.
expressions:
  # The action to take when the expression evaluates to true. Must be one of: DROP, RECORD_AND_SAMPLE.
  - action: DROP
    # The CEL expression to evaluate. Must return a boolean.
    expression: attribute['url.path'].startsWith('/actuator')
  - action: RECORD_AND_SAMPLE
    expression: attribute['http.method'] == 'GET' && attribute['http.status_code'] < 400
```

## Available variables

Available variables in CEL expressions:

* `name` (string): The span name
* `spanKind` (string): The span kind (e.g., "SERVER", "CLIENT")
* `attribute` (map): A map of span attributes

## Example configuration

Example of using `cel_based` sampler as the root sampler in `parent_based` sampler configuration:

```yaml
tracer_provider:
  sampler:
    parent_based:
      root:
        cel_based:
          fallback_sampler:
            always_on:
          expressions:
            # Drop health check endpoints
            - action: DROP
              expression: spanKind == 'SERVER' && attribute['url.path'].startsWith('/health')
            # Drop actuator endpoints
            - action: DROP
              expression: spanKind == 'SERVER' && attribute['url.path'].startsWith('/actuator')
            # Sample only HTTP GET requests with successful responses
            - action: RECORD_AND_SAMPLE
              expression: spanKind == 'SERVER' && attribute['http.method'] == 'GET' && attribute['http.status_code'] < 400
            # Selectively sample based on span name
            - action: RECORD_AND_SAMPLE
              expression: name.contains('checkout') || name.contains('payment')
            # Drop spans with specific name patterns
            - action: DROP
              expression: name.matches('.*internal.*') && spanKind == 'INTERNAL'
```

## Component owners

* [Dominic Lüchinger](https://github.com/dol), SIX Group
* [Jack Berg](https://github.com/jack-berg), Grafana Labs
* [Jason Plumb](https://github.com/breedx-splk), Splunk
* [Trask Stalnaker](https://github.com/trask), Microsoft

See the [component maintenance policy](../MAINTENANCE.md#component-ownership) for owner responsibilities and
requirements.
