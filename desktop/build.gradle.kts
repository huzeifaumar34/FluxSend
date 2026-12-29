import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}
dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
}
kotlin { jvmToolchain(17) }
compose.desktop.application {
    mainClass = "com.fluxsend.desktop.MainKt"
    nativeDistributions {
        targetFormats(TargetFormat.Exe)
        packageName = "FluxSend"
        packageVersion = "1.0.0"
        includeAllModules = true // TLS precisa dos módulos de criptografia
    }
}
