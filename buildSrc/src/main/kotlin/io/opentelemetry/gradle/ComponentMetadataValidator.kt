/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.gradle

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import java.io.Serializable

/** The Gradle project a component's `metadata.yaml` is checked against. */
data class ComponentProject(
  val dir: String,
  val group: String?,
  val artifactId: String?,
  val minJavaVersion: Int?,
) : Serializable

/**
 * Validates a component `metadata.yaml` against the format in docs/component-metadata.md, and
 * against the Gradle project whose directory contains it.
 */
object ComponentMetadataValidator {

  private val mapper = YAMLMapper.builder()
    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    .build()

  private val STABILITIES = setOf("development", "alpha", "beta", "stable", "deprecated")
  private val COMPONENT_TYPES = setOf("library", "agent-extension", "standalone")
  private val DISTRIBUTIONS = setOf("javaagent")
  private val CONFIG_TYPES = setOf("sdk-autoconfiguration", "declarative")
  private val LANGUAGES = setOf("yaml", "shell", "properties", "java", "kotlin", "xml")
  private val SETTING_TYPES = setOf("string", "boolean", "int", "double", "duration", "list", "map")

  fun validate(yaml: String, project: ComponentProject): List<String> {
    val root = try {
      mapper.readTree(yaml)
    } catch (e: Exception) {
      return listOf("invalid YAML: ${e.message?.lineSequence()?.first()}")
    }
    val errors = mutableListOf<String>()
    Checker(errors, project).root(root)
    return errors
  }

  private class Checker(val errors: MutableList<String>, val project: ComponentProject) {

    fun root(node: JsonNode) {
      val o = obj(
        node,
        "",
        required = setOf(
          "name", "display_name", "description", "source_path", "component_types", "docs_url",
          "usage", "status", "min_java_version", "distributions", "configurations",
        ),
        optional = setOf("artifact"),
      ) ?: return

      text(o, "name")
      text(o, "display_name")
      text(o, "description")
      text(o, "usage")
      expect("source_path", text(o, "source_path"), project.dir)
      componentTypes(o)
      docsUrl(o)
      status(o)
      artifact(o)
      minJavaVersion(o)
      distributions(o)
      configurations(o)
    }

    fun componentTypes(o: JsonNode) {
      val types = list(o, "component_types") ?: return
      if (types.isEmpty) err("component_types", "must not be empty")
      types.forEachIndexed { i, n -> enum(n, "component_types[$i]", COMPONENT_TYPES) }
    }

    fun docsUrl(o: JsonNode) {
      val url = text(o, "docs_url") ?: return
      val uri = try {
        java.net.URI(url)
      } catch (e: java.net.URISyntaxException) {
        null
      }
      if (uri == null || !"https".equals(uri.scheme, ignoreCase = true) || uri.host.isNullOrEmpty()) {
        err("docs_url", "must be an absolute https URL")
      }
    }

    fun status(o: JsonNode) {
      val s = obj(o["status"], "status", required = setOf("stability"), optional = setOf("replaced_by")) ?: return
      val stability = enum(s["stability"], "status.stability", STABILITIES)
      text(s, "replaced_by", "status.replaced_by")
      if (s.has("replaced_by") && stability != "deprecated") {
        err("status.replaced_by", "is only allowed with stability 'deprecated'")
      }
    }

    fun artifact(o: JsonNode) {
      val a = obj(o["artifact"], "artifact", required = setOf("group_id", "artifact_id"))
      if (project.artifactId == null) {
        if (o.has("artifact")) err("artifact", "is set but the project does not publish a Maven artifact")
      } else if (!o.has("artifact")) {
        err("artifact", "is required: the project publishes ${project.group}:${project.artifactId}")
      } else if (a != null) {
        expect("artifact.group_id", text(a, "group_id", "artifact.group_id"), project.group)
        expect("artifact.artifact_id", text(a, "artifact_id", "artifact.artifact_id"), project.artifactId)
      }
    }

    fun minJavaVersion(o: JsonNode) {
      val v = o["min_java_version"] ?: return
      if (!v.isIntegralNumber) {
        err("min_java_version", "must be an integer")
      } else if (project.minJavaVersion != null) {
        expect("min_java_version", v.asText(), project.minJavaVersion.toString())
      }
    }

    fun distributions(o: JsonNode) {
      list(o, "distributions")?.forEachIndexed { i, d ->
        val p = "distributions[$i]"
        val dist = obj(d, p, required = setOf("name", "repository_url")) ?: return@forEachIndexed
        enum(dist["name"], "$p.name", DISTRIBUTIONS)
        text(dist, "repository_url", "$p.repository_url")
      }
    }

    fun configurations(o: JsonNode) {
      list(o, "configurations")?.forEachIndexed { i, c -> configuration(c, "configurations[$i]") }
    }

    fun configuration(node: JsonNode, p: String) {
      val c = obj(
        node,
        p,
        required = setOf("type", "display_name", "description", "example", "settings"),
        optional = setOf("component_key", "location"),
      ) ?: return
      val type = enum(c["type"], "$p.type", CONFIG_TYPES)
      text(c, "display_name", "$p.display_name")
      text(c, "description", "$p.description")

      text(c, "component_key", "$p.component_key")
      text(c, "location", "$p.location")
      if (c.has("component_key") != c.has("location")) {
        err(p, "component_key and location must be supplied together")
      }
      if (type != "declarative" && (c.has("component_key") || c.has("location"))) {
        err(p, "component_key and location are only allowed on declarative methods")
      }

      obj(c["example"], "$p.example", required = setOf("language", "code"))?.let { example ->
        val language = enum(example["language"], "$p.example.language", LANGUAGES)
        text(example, "code", "$p.example.code")
        if (type == "declarative" && language != null && language != "yaml") {
          err("$p.example.language", "must be 'yaml' for declarative methods")
        }
      }

      list(c, "settings", "$p.settings")?.forEachIndexed { i, s -> setting(s, "$p.settings[$i]") }
    }

    fun setting(node: JsonNode, p: String) {
      val s = obj(
        node,
        p,
        required = setOf("name", "type", "default", "description"),
        optional = setOf("allowed_values", "unit"),
      ) ?: return
      text(s, "name", "$p.name")
      enum(s["type"], "$p.type", SETTING_TYPES)
      text(s, "description", "$p.description")
      text(s, "unit", "$p.unit")
      list(s, "allowed_values", "$p.allowed_values")?.forEachIndexed { i, v ->
        textValue(v, "$p.allowed_values[$i]")
      }
    }

    fun expect(path: String, actual: String?, expected: String?) {
      if (actual != null && actual != expected) err(path, "is '$actual' but the build says '$expected'")
    }

    fun err(path: String, message: String) {
      errors.add(if (path.isEmpty()) message else "$path: $message")
    }

    fun obj(node: JsonNode?, path: String, required: Set<String>, optional: Set<String> = emptySet()): JsonNode? {
      // a missing node was already reported as a missing required field by the parent
      if (node == null) return null
      if (!node.isObject) {
        err(path, "must be a mapping")
        return null
      }
      val prefix = if (path.isEmpty()) "" else "$path."
      required.filter { !node.has(it) }.forEach { err("$prefix$it", "is required") }
      node.fieldNames().asSequence().filter { it !in required && it !in optional }
        .forEach { err("$prefix$it", "is not a known field") }
      return node
    }

    fun text(parent: JsonNode, field: String, path: String = field): String? {
      val n = parent[field] ?: return null
      return textValue(n, path)
    }

    fun textValue(n: JsonNode, path: String): String? {
      if (!n.isTextual || n.textValue().isBlank()) {
        err(path, "must be a nonempty string")
        return null
      }
      return n.textValue()
    }

    fun list(parent: JsonNode, field: String, path: String = field): JsonNode? {
      val n = parent[field] ?: return null
      if (!n.isArray) {
        err(path, "must be a list")
        return null
      }
      return n
    }

    fun enum(n: JsonNode?, path: String, values: Set<String>): String? {
      if (n == null) return null
      if (!n.isTextual || n.textValue() !in values) {
        err(path, "must be one of ${values.joinToString(", ")}")
        return null
      }
      return n.textValue()
    }
  }
}
