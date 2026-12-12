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

dependencies {
  implementation(libs.kotlinx.coroutines.core)
  // AC-52's document is public and carries its own serializers, so a caller that reads or builds
  // one has kotlinx.serialization on its compile classpath too.
  api(libs.kotlinx.serialization.json)

  testImplementation(libs.junit)
  testImplementation(libs.coroutines.test)
}
