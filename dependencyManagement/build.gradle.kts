plugins {
  `java-platform`
}

val otelSdkVersion = "1.69.1-alpha"
val otelInstrumentationVersion = "2.34.0-alpha"
val semconvVersion = "1.45.0"

javaPlatform {
  allowDependencies()
}

dependencies {
  // boms that are only used by tests should be added in otel.java-conventions.gradle.kts
  // under JvmTestSuite so they don't show up as runtime dependencies in license and vulnerability scans
  // (the constraints section below doesn't have this issue, and will only show up
  // as runtime dependencies if they are actually used as runtime dependencies)
  api(platform("io.opentelemetry.instrumentation:opentelemetry-instrumentation-bom-alpha:${otelInstrumentationVersion}"))
  api(platform("io.opentelemetry:opentelemetry-bom-alpha:${otelSdkVersion}"))
  api(platform("com.fasterxml.jackson:jackson-bom:2.23.0"))
  api(platform("com.google.protobuf:protobuf-bom:4.37.1"))
  api(platform("com.squareup.okhttp3:okhttp-bom:5.5.1"))
  api(platform("com.google.guava:guava-bom:33.8.0-jre"))

  constraints {
    api("io.opentelemetry.semconv:opentelemetry-semconv:${semconvVersion}")
    api("io.opentelemetry.semconv:opentelemetry-semconv-incubating:${semconvVersion}-alpha")

    api("com.google.auto.service:auto-service:1.1.1")
    api("com.google.auto.service:auto-service-annotations:1.1.1")
    api("com.google.auto.value:auto-value:1.11.1")
    api("com.google.auto.value:auto-value-annotations:1.11.1")
    api("com.google.errorprone:error_prone_annotations:2.54.0")
    api("com.google.errorprone:error_prone_core:2.54.0")
    api("com.google.errorprone:error_prone_test_helpers:2.54.0")
    api("io.github.netmikey.logunit:logunit-jul:2.0.0")
    api("io.opentelemetry.proto:opentelemetry-proto:1.12.0-alpha")
    api("io.prometheus:simpleclient:0.16.0")
    api("io.prometheus:simpleclient_common:0.16.0")
    api("io.prometheus:simpleclient_httpserver:0.16.0")
    api("org.mockito:mockito-core:4.11.0")
    api("org.mockito:mockito-inline:4.11.0")
    api("org.mockito:mockito-junit-jupiter:4.11.0")
    api("org.slf4j:slf4j-api:2.0.20")
    api("org.slf4j:slf4j-simple:2.0.20")
    api("org.slf4j:log4j-over-slf4j:2.0.20")
    api("org.slf4j:jcl-over-slf4j:2.0.20")
    api("org.slf4j:jul-to-slf4j:2.0.20")

    api("com.google.code.findbugs:annotations:3.0.1u2")
    api("com.google.code.findbugs:jsr305:3.0.2")
    api("com.uber.nullaway:nullaway:0.14.4")
    api("org.assertj:assertj-core:3.27.7")
    api("org.awaitility:awaitility:4.4.1")
    api("org.bouncycastle:bcpkix-jdk15on:1.70")
    api("org.bouncycastle:bcpkix-jdk18on:1.87")
    api("org.bouncycastle:bcprov-jdk18on:1.87")
    api("org.junit-pioneer:junit-pioneer:1.9.1")
    api("org.skyscreamer:jsonassert:1.5.3")
    api("org.apache.kafka:kafka-clients:4.4.0")
    // transitive deps of kafka-clients, pinned for CVE fixes (see kafka-exporter/build.gradle.kts)
    // remove once kafka-clients depends on fixed versions
    api("at.yawk.lz4:lz4-java:1.16.0")
    api("com.github.luben:zstd-jni:1.6.0-2")
    api("org.xerial.snappy:snappy-java:1.1.10.12")
    api("org.testcontainers:testcontainers-kafka:2.0.5")
    api("org.jctools:jctools-core:4.0.7")
    api("tools.profiler:async-profiler:4.6")
    api("com.blogspot.mydailyjava:weak-lock-free:0.18")
    api("com.github.f4b6a3:uuid-creator:6.1.1")
  }
}
