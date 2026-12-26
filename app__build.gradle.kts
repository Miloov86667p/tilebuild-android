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
        versionName = "3.0"
        // Адрес сайта TileBuild (если сайт переедет, замените здесь)
        buildConfigField("String", "SITE_URL", "\"https://tilebuild.web.app/\"")
    }
    // Сборка на GitHub подписана временным ключом. Настоящей подписью приложение подписывается отдельно,
    // ключ в репозитории не хранится; публикует его workflow publish.yml и только с нужной подписью.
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
    // Границы объектов для автоматической смены
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("androidx.annotation:annotation:1.8.0")
    // Камера внутри приложения
    val cam = "1.4.2"
    implementation("androidx.camera:camera-camera2:$cam")
    implementation("androidx.camera:camera-lifecycle:$cam")
    implementation("androidx.camera:camera-video:$cam")
    implementation("androidx.camera:camera-view:$cam")
    implementation("androidx.camera:camera-extensions:$cam")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
