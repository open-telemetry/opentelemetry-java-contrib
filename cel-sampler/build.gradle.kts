plugins {
  id("otel.java-conventions")
  id("otel.publish-conventions")
  id("com.gradleup.shadow")
}

description = "Sampler which makes its decision based on semantic attributes values"
otelJava.moduleName.set("io.opentelemetry.contrib.sampler.cel")

val agent = configurations.create("agent") {
  isCanBeResolved = true
  isCanBeConsumed = false
}

dependencies {
  api("io.opentelemetry:opentelemetry-sdk")

  implementation("dev.cel:cel:0.16.0")
  // can be removed when cel updates the guava version
  implementation("com.google.guava:guava") {
    because("Versions before 33.7.2 are affected by CVE-2026-102554")
  }

  compileOnly("io.opentelemetry:opentelemetry-sdk-extension-autoconfigure-spi")
  compileOnly("io.opentelemetry:opentelemetry-sdk-extension-declarative-config")

  testImplementation("io.opentelemetry.semconv:opentelemetry-semconv-incubating")
  testImplementation("io.opentelemetry:opentelemetry-sdk-extension-autoconfigure")
  testImplementation("io.opentelemetry:opentelemetry-sdk-extension-declarative-config")

  // TODO: use the version from dependencyManagement once an agent with SDK 1.69+ is released, older
  // agents don't have the ComponentProvider SPI that this module implements
  agent("io.opentelemetry.javaagent:opentelemetry-javaagent:3.0.0-SNAPSHOT")
}

testing {
  suites {
    register<JvmTestSuite>("integrationTest") {
      targets.all {
        testTask.configure {
          val agentFiles: FileCollection = agent
          val extensionJar = tasks.shadowJar.flatMap { it.archiveFile }
          inputs.files(agentFiles, extensionJar)

          jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf(
              "-Dtest.agent.path=${agentFiles.singleFile.absolutePath}",
              "-Dtest.extension.path=${extensionJar.get().asFile.absolutePath}",
            )
          })
        }
      }
    }
  }
}

tasks {
  shadowJar {
    // Self-contained variant for use as a Java agent extension.
    archiveClassifier.set("shadow")

    dependencies {
      // provided by the agent
      exclude(dependency("io.opentelemetry:.*"))
    }

    // Classes bundled in the agent take precedence over those in extensions. The agent has its own
    // protobuf, which fails at runtime when older than the version CEL was generated with.
    listOf(
      "com.google.common",
      "com.google.protobuf",
      "com.google.re2j",
      "com.google.thirdparty",
      "org.antlr",
      "org.yaml.snakeyaml",
    ).forEach {
      relocate(it, "io.opentelemetry.contrib.sampler.cel.shaded.$it")
    }

    // These dependencies are not Apache licensed and don't include their license in their jars.
    from("src/shadow/licenses") {
      into("META-INF/licenses")
    }
  }

  jar {
    // Otherwise the shadow plugin changes the classifier of the standard jar to "plain".
    archiveClassifier.set("")
  }

  assemble {
    dependsOn(shadowJar)
  }
}
