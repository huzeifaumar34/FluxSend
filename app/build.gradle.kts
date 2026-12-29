plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.fluxsend"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.fluxsend"
        minSdk = 29
        targetSdk = 35
        versionCode = 10
        versionName = "1.0"
    }
    // Usa a chave dos Secrets quando existir; senão, a de debug padrão
    val ks = System.getenv("KEYSTORE_FILE")
    if (!ks.isNullOrEmpty()) signingConfigs.getByName("debug") {
        storeFile = file(ks)
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = System.getenv("KEY_ALIAS")
        keyPassword = System.getenv("KEY_PASSWORD")
    }
    // Release: a interface Compose fica bem mais rápida que no build de debug
    buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("debug") }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
