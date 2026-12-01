val stableVersion = "1.63.0"
val alphaVersion = "1.63.0-alpha"
val apidiffBaselineVersion = "1.62.1"
extra["tagVersion"] = "v$stableVersion"

allprojects {
  if (findProperty("otel.stable") != "true") {
    version = alphaVersion
  } else {
    version = stableVersion
  }
  extra["apidiffBaselineVersion"] = apidiffBaselineVersion
}
