plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.potslab.potsy.prod"
  compileSdk = 36

  defaultConfig {
    minSdk = 26
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
    }
  }
}

dependencies {
  implementation(project(":core:contracts"))
  implementation(project(":core:model"))
  implementation(project(":core:common"))
  implementation(project(":core:security"))
  implementation(project(":core:database"))
  implementation(project(":core:engine-openai"))
  api(libs.androidx.datastore.preferences)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)

  testImplementation(libs.junit)
  testImplementation(libs.truth)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.mockwebserver)
  testImplementation(libs.androidx.room.testing)
}

tasks.register("testDemoDebugUnitTest") {
  dependsOn("testDebugUnitTest")
}
