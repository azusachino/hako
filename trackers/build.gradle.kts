import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ktfmt)
}

ktfmt { googleStyle() }

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

// `:trackers` holds the tracker clients only: `:core`'s interface plus Ktor and
// kotlinx-serialization.
// The HTTP engine is a constructor argument, so nothing here depends on Android.
dependencies {
  implementation(project(":core"))
  implementation(libs.ktor.client.core)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.junit)
  testImplementation(libs.ktor.client.mock)
  testImplementation(libs.kotlinx.coroutines.core)
}
