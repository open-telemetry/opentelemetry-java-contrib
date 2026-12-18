plugins {
  `kotlin-dsl`
  // When updating, update below in dependencies too
  id("com.diffplug.spotless") version "8.12.0"
}

repositories {
  mavenCentral()
  gradlePluginPortal()
  if (providers.gradleProperty("useLocalMaven").isPresent) {
    mavenLocal()
  }
}

dependencies {
  // When updating, update above in plugins too
  implementation("com.diffplug.spotless:com.diffplug.spotless.gradle.plugin:8.12.0")
  implementation("net.ltgt.errorprone:net.ltgt.errorprone.gradle.plugin:5.2.0")
  implementation("net.ltgt.nullaway:net.ltgt.nullaway.gradle.plugin:3.3.0")
  implementation("org.sonatype.gradle.plugins:scan-gradle-plugin:4.2.0-02")
  implementation("ru.vyarus.animalsniffer:ru.vyarus.animalsniffer.gradle.plugin:2.0.1")
  implementation("com.gradle.develocity:com.gradle.develocity.gradle.plugin:4.6.1")
  implementation("me.champeau.gradle.japicmp:me.champeau.gradle.japicmp.gradle.plugin:0.4.6")
  implementation("com.google.auto.value:auto-value-annotations:1.11.1")
  implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.23.0")

  testImplementation(platform("org.junit:junit-bom:5.14.1"))
  testImplementation("org.junit.jupiter:junit-jupiter")
  testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
  useJUnitPlatform()
}

spotless {
  kotlinGradle {
    ktlint().editorConfigOverride(mapOf(
      "indent_size" to "2",
      "continuation_indent_size" to "2",
      "max_line_length" to "160",
      "insert_final_newline" to "true",
      "ktlint_standard_no-wildcard-imports" to "disabled",
      // ktlint does not break up long lines, it just fails on them
      "ktlint_standard_max-line-length" to "disabled",
      // ktlint makes it *very* hard to locate where this actually happened
      "ktlint_standard_trailing-comma-on-call-site" to "disabled",
      // depends on ktlint_standard_wrapping
      "ktlint_standard_trailing-comma-on-declaration-site" to "disabled",
      // also very hard to find out where this happens
      "ktlint_standard_wrapping" to "disabled"
    ))
    target("**/*.gradle.kts")
  }
}
