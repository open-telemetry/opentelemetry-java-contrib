/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.gradle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComponentMetadataValidatorTest {

  private val project = ComponentProject("my-component", "io.opentelemetry.contrib", "opentelemetry-my-component", 8)

  private val valid = """
    name: my-component
    display_name: My Component
    description: Does things.
    source_path: my-component
    component_types: [library]
    docs_url: https://example.com/docs
    usage: Add the dependency.
    status:
      stability: beta
    artifact:
      group_id: io.opentelemetry.contrib
      artifact_id: opentelemetry-my-component
    min_java_version: 8
    distributions: []
    configurations:
      - type: declarative
        component_key: my/development
        location: tracer_provider.processors[]
        display_name: Declarative
        description: Configure it.
        example:
          language: yaml
          code: |-
            tracer_provider:
              processors:
                - my/development:
                    threshold: 10
        settings:
          - name: threshold
            type: int
            unit: ms
            default: 5
            description: Threshold.
  """.trimIndent()

  private fun assertError(yaml: String, expected: String, project: ComponentProject = this.project) {
    val errors = ComponentMetadataValidator.validate(yaml, project)
    assertTrue(errors.any { it.contains(expected) }, "expected '$expected' in $errors")
  }

  private fun String.replacing(old: String, new: String): String {
    check(contains(old)) { "test setup: '$old' not found" }
    return replace(old, new)
  }

  @Test
  fun valid() = assertEquals(emptyList<String>(), ComponentMetadataValidator.validate(valid, project))

  @Test
  fun unknownField() = assertError(valid + "\nextra: 1", "extra: is not a known field")

  @Test
  fun missingField() = assertError(valid.replacing("usage: Add the dependency.\n", ""), "usage: is required")

  @Test
  fun trailingDocument() = assertError(valid + "\n---\nextra: 1", "invalid YAML")

  @Test
  fun docsUrlMustBeHttpsWithHost() {
    assertError(valid.replacing("https://example.com/docs", "https://"), "docs_url: must be an absolute https URL")
    assertError(valid.replacing("https://example.com/docs", "https://a b"), "docs_url: must be an absolute https URL")
  }

  @Test
  fun badStability() = assertError(valid.replacing("beta", "great"), "status.stability: must be one of")

  @Test
  fun sourcePathMustMatchProject() =
    assertError(valid, "source_path: is 'my-component' but the build says 'elsewhere'", project.copy(dir = "elsewhere"))

  @Test
  fun artifactMismatch() =
    assertError(valid.replacing("opentelemetry-my-component", "opentelemetry-nope"), "artifact.artifact_id: is 'opentelemetry-nope'")

  @Test
  fun artifactRequiredWhenPublished() {
    val yaml = valid.replacing("artifact:\n  group_id: io.opentelemetry.contrib\n  artifact_id: opentelemetry-my-component\n", "")
    assertError(yaml, "artifact: is required")
  }

  @Test
  fun artifactForbiddenWhenNotPublished() =
    assertError(valid, "does not publish", project.copy(group = null, artifactId = null))

  @Test
  fun minJavaVersionMismatch() =
    assertError(valid.replacing("min_java_version: 8", "min_java_version: 11"), "min_java_version: is '11'")
}
