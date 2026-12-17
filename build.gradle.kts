// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.multiplatform) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.secrets) apply false
  alias(libs.plugins.google.services) apply false
}

// Supply-chain guard: fail fast if known RCE-prone server Java libraries
// (e.g. Log4Shell log4j-core, Spring4Shell spring-beans/spring-core, Text4Shell commons-text)
// ever sneak into any module's transitive dependency graph.
subprojects {
  configurations.configureEach {
    resolutionStrategy.eachDependency {
      val banned =
        setOf(
          "org.apache.logging.log4j:log4j-core",
          "org.springframework:spring-beans",
          "org.springframework:spring-core",
          "org.apache.commons:commons-text",
        )
      val coord = "${requested.group}:${requested.name}"
      if (coord in banned) {
        throw GradleException("Blocked prohibited Java dependency $coord (CVE policy)")
      }
    }
  }
}
