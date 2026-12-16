import io.opentelemetry.gradle.ComponentProject
import io.opentelemetry.gradle.OtelJavaExtension
import io.opentelemetry.gradle.ValidateComponentMetadata
import java.time.Duration

plugins {
  id("otel.spotless-conventions")

  id("idea")

  id("io.github.gradle-nexus.publish-plugin")
}

apply(from = "version.gradle.kts")

nexusPublishing {
  packageGroup.set("io.opentelemetry")

  repositories {
    // see https://central.sonatype.org/publish/publish-portal-ossrh-staging-api/#configuration
    sonatype {
      nexusUrl.set(uri("https://ossrh-staging-api.central.sonatype.com/service/local/"))
      snapshotRepositoryUrl.set(uri("https://central.sonatype.com/repository/maven-snapshots/"))
      username.set(System.getenv("SONATYPE_USER"))
      password.set(System.getenv("SONATYPE_KEY"))
    }
  }

  connectTimeout.set(Duration.ofMinutes(5))
  clientTimeout.set(Duration.ofMinutes(5))

  transitionCheckOptions {
    // We have many artifacts so Maven Central takes a long time on its compliance checks. This sets
    // the timeout for waiting for the repository to close to a comfortable 50 minutes.
    maxRetries.set(300)
    delayBetween.set(Duration.ofSeconds(10))
  }
}

description = "OpenTelemetry Contrib libraries and utilities for the JVM"

if (project.findProperty("skipTests") as String? == "true") {
  subprojects {
    tasks.withType<Test>().configureEach {
      enabled = false
    }
  }
}

val validateComponentMetadata by tasks.registering(ValidateComponentMetadata::class) {
  description = "Validates component metadata.yaml files, see docs/component-metadata.md"
  group = "verification"
  // evaluated lazily, after all projects are configured
  projects.set(
    provider {
      subprojects.map { p ->
        val maven = p.extensions.findByType<PublishingExtension>()?.publications?.withType<MavenPublication>()?.firstOrNull()
        ComponentProject(
          dir = p.projectDir.relativeTo(rootDir).invariantSeparatorsPath,
          group = maven?.groupId,
          artifactId = maven?.artifactId,
          minJavaVersion = p.extensions.findByType<OtelJavaExtension>()?.minJavaVersionSupported?.orNull?.majorVersion?.toInt(),
        )
      }
    },
  )
}

tasks.named("check") {
  dependsOn(validateComponentMetadata)
}
