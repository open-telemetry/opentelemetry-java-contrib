# OpenTelemetry Noop API

[![Maven](https://img.shields.io/maven-central/v/io.opentelemetry.contrib/opentelemetry-noop-api?label=Maven&color=orange)](https://central.sonatype.com/artifact/io.opentelemetry.contrib/opentelemetry-noop-api)

An implementation of `OpenTelemetry` that is completely no-op. Unlike `OpenTelemetry#noop()`, this
implementation does not support in-process context propagation at all. This means that no objects
are allocated nor `ThreadLocal`s used in an application using this implementation.

This can be a good option for frameworks shared across a large number of servers that want to
introduce instrumentation without forcing overhead on users of the framework. If such overhead is
not a concern, use `OpenTelemetry.noop()`, `OpenTelemetry.propagating(...)`, or the OpenTelemetry
SDK instead.

## Usage

```kotlin
dependencies {
  implementation("io.opentelemetry.contrib:opentelemetry-noop-api:<version>")
}
```

```java
OpenTelemetry openTelemetry = NoopOpenTelemetry.getInstance();
```

This artifact also registers a no-op `ContextStorageProvider`, which affects all code in the
application that uses the OpenTelemetry context API, not only code using `NoopOpenTelemetry`.

## Component owners

* [Jack Berg](https://github.com/jack-berg), Grafana Labs

See the [component maintenance policy](../MAINTENANCE.md#component-ownership) for owner responsibilities and
requirements.
