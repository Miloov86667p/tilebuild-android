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
        versionCode = 4
        versionName = "1.3"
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
}

// Push-уведомления включаются, когда рядом лежит google-services.json
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-messaging")
}
