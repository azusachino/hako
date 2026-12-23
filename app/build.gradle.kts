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
 * Machine-specific build properties from gitignored `local.properties`, which an owner's checkout
 * fills in; a checkout without them still builds. `local.properties` is never committed, so no
 * value read here reaches the repository, a test, a fixture or a log.
 */
fun localProperty(name: String): String =
  Properties()
    .apply {
      val file = rootProject.file("local.properties")
      if (file.exists()) file.inputStream().use { load(it) }
    }
    .getProperty(name)
    .orEmpty()
    .trim()

/**
 * AC-3: AniList's implicit grant needs this app's client id, which is machine-specific and lives in
 * gitignored `local.properties` as `hako.anilist.clientId`. Absent, the build still succeeds and
 * the OAuth button is disabled; token paste is the fallback.
 */
val aniListClientId: String = localProperty("hako.anilist.clientId")

/**
 * AC-39: Bangumi's authorization code grant needs both halves of its OAuth client, read from the
 * same untracked file (`docs/decisions/0003-coil-and-the-bangumi-oauth-client.md`). Absent, the
 * build still succeeds and the Bangumi button is disabled; token paste is the fallback.
 */
val bangumiClientId: String = localProperty("hako.bangumi.clientId")

val bangumiClientSecret: String = localProperty("hako.bangumi.clientSecret")

fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
  namespace = "com.azusachino.hako"
  compileSdk {
    version =
      release(37) {
        minorApiLevel = 1
      }
  }

  defaultConfig {
    applicationId = "com.azusachino.hako"
    minSdk = 33
    targetSdk = 37
    versionCode = 1
    versionName = "0.1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "ANILIST_CLIENT_ID", quoted(aniListClientId))
    buildConfigField("String", "BANGUMI_CLIENT_ID", quoted(bangumiClientId))
    buildConfigField("String", "BANGUMI_CLIENT_SECRET", quoted(bangumiClientSecret))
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
  /**
   * AC-44 to AC-48: the settings live outside Room, in a Preferences DataStore of their own
   * (`docs/decisions/0004-settings-appearance-and-backup.md`). Source:
   * <https://developer.android.com/topic/libraries/architecture/datastore>.
   */
  implementation(libs.datastore.preferences)
  implementation(libs.ktor.client.okhttp)

  implementation(platform(libs.compose.bom))
  implementation(libs.compose.material3)
  implementation(libs.compose.material.icons.core)
  implementation(libs.compose.ui)
  implementation(libs.activity.compose)

  /**
   * AC-44: the theme schemes come from MaterialKolor's `dynamicColorScheme` with
   * `PaletteStyle.TonalSpot`, which is the Material Color Utilities variant Kazumi's
   * `ThemeData(colorSchemeSeed:)` generates — the default a fresh install must match. The
   * dependency exists for exactly that (the lead's fix round on 8237491); it ships the tonal-spot
   * engine (`material-color-utilities`) as an api dependency, so the tests read hues from its `Hct`
   * without another coordinate.
   */
  implementation(libs.materialkolor)

  /**
   * AC-29, AC-31, AC-34: a tracker's cover image loads from its URL. Coil ships no networking in
   * 3.x, so the OkHttp fetcher is a second artifact and hako already carries OkHttp through Ktor.
   * Sources: <https://coil-kt.github.io/coil/quick-start/#quick-start>,
   * <https://coil-kt.github.io/coil/network/#network-images>.
   */
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)

  api(libs.circuit.codegen.annotations)
  implementation(libs.circuit.runtime)
  implementation(libs.circuit.foundation)
  implementation(libs.circuit.backstack)
  implementation(libs.circuit.serialization)
  ksp(libs.circuit.codegen)

  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  /**
   * AC-39: the token exchange and the refresh are checked against a fake Bangumi engine, so no test
   * reaches the network or needs a real client id and secret. Source:
   * <https://ktor.io/docs/client-testing.html>.
   */
  testImplementation(libs.ktor.client.mock)
  testImplementation(libs.coroutines.test)
  testImplementation(libs.circuit.test)
  testImplementation(libs.work.testing)
  testImplementation(libs.room.testing)
  /**
   * AC-29: the cover composable is checked with Compose's own test APIs under Robolectric, so the
   * same rule that drives the instrumented journey reads semantics in a JVM unit test. Source:
   * <https://developer.android.com/develop/ui/compose/testing>.
   */
  testImplementation(platform(libs.compose.bom))
  testImplementation(libs.compose.ui.test.junit4)
  /**
   * The Robolectric idling strategy runs through Espresso, and the 3.5.0 that ui-test-junit4 brings
   * still calls `InputManager.getInstance()`, which Android 37 removed. Sources:
   * <https://github.com/robolectric/robolectric/issues/11344>,
   * <https://github.com/android/android-test/issues/2507>.
   */
  testImplementation(libs.espresso.core)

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
