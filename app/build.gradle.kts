import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.metro)
  alias(libs.plugins.ktfmt)
}

/**
 * AC-3: AniList's implicit grant needs this app's client id, which is machine-specific and lives in
 * gitignored `local.properties` as `hako.anilist.clientId`. Absent, the build still succeeds and
 * the OAuth button is disabled; token paste is the fallback.
 */
val aniListClientId: String =
  Properties()
    .apply {
      val file = rootProject.file("local.properties")
      if (file.exists()) file.inputStream().use { load(it) }
    }
    .getProperty("hako.anilist.clientId")
    .orEmpty()
    .trim()

android {
  namespace = "com.azusachino.hako"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.azusachino.hako"
    minSdk = 33
    targetSdk = 37
    versionCode = 1
    versionName = "0.1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField(
      "String",
      "ANILIST_CLIENT_ID",
      "\"${aniListClientId.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
    )
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  testOptions { unitTests.isIncludeAndroidResources = true }
}

/**
 * Room 3's MigrationTestHelper reads the exported schemas from the app's assets, so the debug
 * variant carries them — the variant unit tests run against — and a release APK does not. Source:
 * https://developer.android.com/training/data-storage/room/migrating-db-versions#export-schema
 */
androidComponents {
  onVariants(selector().withBuildType("debug")) { variant ->
    variant.sources.assets?.addStaticSourceDirectory("$projectDir/schemas")
  }
}

ksp {
  arg("circuit.codegen.mode", "metro")
  /**
   * Every schema version's JSON is committed so a migration can be tested against the schema it
   * upgrades from, and AC-19's import and AC-22's inbox each add a version. Source:
   * https://developer.android.com/training/data-storage/room/migrating-db-versions#export-schema
   */
  arg("room.schemaLocation", "$projectDir/schemas")
}

ktfmt { googleStyle() }

dependencies {
  implementation(project(":core"))
  implementation(project(":trackers"))

  implementation(libs.room.runtime)
  ksp(libs.room.compiler)
  implementation(libs.sqlite.framework)
  implementation(libs.work.runtime)
  implementation(libs.ktor.client.okhttp)

  implementation(platform(libs.compose.bom))
  implementation(libs.compose.material3)
  implementation(libs.compose.ui)
  implementation(libs.activity.compose)

  api(libs.circuit.codegen.annotations)
  implementation(libs.circuit.runtime)
  implementation(libs.circuit.foundation)
  implementation(libs.circuit.backstack)
  implementation(libs.circuit.serialization)
  ksp(libs.circuit.codegen)

  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.coroutines.test)
  testImplementation(libs.circuit.test)
  testImplementation(libs.work.testing)
  testImplementation(libs.room.testing)

  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.junit)
  androidTestImplementation(libs.work.testing)
  /**
   * AC-24: the journey drives the real UI with Compose's test APIs. Source:
   * <https://developer.android.com/develop/ui/compose/testing>. The manifest artifact is debug-only
   * so a release APK carries nothing of the test harness.
   */
  androidTestImplementation(platform(libs.compose.bom))
  androidTestImplementation(libs.compose.ui.test.junit4)
  debugImplementation(libs.compose.ui.test.manifest)
}
