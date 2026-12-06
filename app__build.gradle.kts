plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.obekt.tracker"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.obekt.tracker"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // Адрес сайта TileBuild (если сайт переедет, замените здесь)
        buildConfigField("String", "SITE_URL", "\"https://tilebuild.web.app/\"")
    }
    buildFeatures { buildConfig = true }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
