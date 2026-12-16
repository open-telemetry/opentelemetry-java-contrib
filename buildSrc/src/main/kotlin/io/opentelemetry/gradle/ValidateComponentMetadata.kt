/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.gradle

import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ProjectLayout
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

/** Validates the metadata.yaml of every project that has one, see docs/component-metadata.md. */
abstract class ValidateComponentMetadata : DefaultTask() {

  @get:Input
  abstract val projects: ListProperty<ComponentProject>

  @get:Inject
  abstract val layout: ProjectLayout

  @TaskAction
  fun validate() {
    val errors = mutableListOf<String>()
    var count = 0
    for (project in projects.get()) {
      val path = "${project.dir}/metadata.yaml"
      val file = layout.projectDirectory.file(path).asFile
      if (!file.exists()) continue
      count++
      ComponentMetadataValidator.validate(file.readText(), project).forEach { errors.add("$path: $it") }
    }

    if (errors.isNotEmpty()) {
      throw GradleException("Invalid component metadata:\n" + errors.joinToString("\n") { "  $it" })
    }
    logger.lifecycle("Validated $count component metadata file(s)")
  }
}
