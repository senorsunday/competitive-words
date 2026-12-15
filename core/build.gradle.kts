import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.jvm)
}

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

dependencies {
  compileOnly(libs.zstd.jni)
  testImplementation(libs.zstd.jni)
  testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach {
  maxHeapSize = "768m"
  maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 2)
  testLogging {
    events("failed")
    exceptionFormat = TestExceptionFormat.FULL
    showCauses = true
    showExceptions = true
    showStackTraces = true
  }
}
