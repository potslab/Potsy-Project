plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.ksp)
  alias(libs.plugins.hilt)
}

android {
  namespace = "com.potslab.potsy"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.potslab.potsy"
    minSdk = 26
    targetSdk = 36
    versionCode = 1
    versionName = "0.1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  flavorDimensions += "mode"
  productFlavors {
    create("demo") {
      dimension = "mode"
      applicationIdSuffix = ".demo"
      versionNameSuffix = "-demo"
    }
    create("prod") {
      dimension = "mode"
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
    }
  }
}

dependencies {
  implementation(project(":core:model"))
  implementation(project(":core:common"))
  implementation(project(":core:contracts"))
  implementation(project(":core:designsystem"))
  implementation(project(":core:security"))
  implementation(project(":core:database"))
  add("demoImplementation", project(":core:mock"))
  add("prodImplementation", project(":core:engine-openai"))
  add("prodImplementation", project(":core:prod-support"))

  implementation(project(":feature:pulse"))
  implementation(project(":feature:core-agent"))
  implementation(project(":feature:stickers"))
  implementation(project(":feature:vault"))
  implementation(project(":feature:ai-hub"))
  implementation(project(":feature:companion"))
  implementation(project(":feature:telephony"))
  implementation(project(":feature:settings"))

  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.viewmodel.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)

  debugImplementation(libs.androidx.compose.ui.tooling)

  testImplementation(libs.junit)
  testImplementation(libs.truth)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
}
