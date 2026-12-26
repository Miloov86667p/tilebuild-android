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
        // Номер сборки берётся из GitHub (run_number + 1000), чтобы приложение само узнавало о новых версиях
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1) + 1000
        versionName = "2.4"
        // Адрес сайта TileBuild (если сайт переедет, замените здесь)
        buildConfigField("String", "SITE_URL", "\"https://tilebuild.web.app/\"")
    }
    // Постоянный ключ подписи: новые версии ставятся поверх старых как обновление
    signingConfigs {
        getByName("debug") {
            storeFile = file("tb.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Снимки виджетов для проверки (в приложение не попадают)
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Push-уведомления включаются, когда рядом лежит google-services.json
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.annotation:annotation:1.8.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
