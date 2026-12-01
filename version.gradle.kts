val stableVersion = "1.64.0-SNAPSHOT"
val alphaVersion = "1.64.0-alpha-SNAPSHOT"
val apidiffBaselineVersion = "1.63.0"
extra["tagVersion"] = "v$stableVersion"

allprojects {
  if (findProperty("otel.stable") != "true") {
    version = alphaVersion
  } else {
    version = stableVersion
  }
  extra["apidiffBaselineVersion"] = apidiffBaselineVersion
}
