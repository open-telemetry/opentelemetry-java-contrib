val snapshot = true
val apidiffBaselineVersion = "1.63.0"
val baseVersion = "1.64.0"
extra["tagVersion"] = "v$baseVersion" + if (snapshot) "-SNAPSHOT" else ""

allprojects {
  var ver = baseVersion
  val release = findProperty("otel.release")
  if (release != null) {
    ver += "-" + release
  }
  if (snapshot) {
    ver += "-SNAPSHOT"
  }
  version = ver
  extra["apidiffBaselineVersion"] = apidiffBaselineVersion
}
