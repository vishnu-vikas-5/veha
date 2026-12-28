import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_21 } }

sourceSets.main {
    kotlin.srcDir("../shared/src")
    // The same bundled fonts and licences as the phone app.
    resources.srcDirs("../android/src/main/res/font", "../android/src/main/assets/licenses")
}

dependencies {
    implementation(project(":jvm"))
    implementation(project(":lan"))
    implementation(compose.desktop.currentOs)
    implementation(compose.foundation)
    implementation(compose.animation)
    implementation(libs.coroutines.swing)
    implementation(libs.zxing.core)
    implementation(libs.zxing.javase)

    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

compose.desktop {
    application {
        mainClass = "com.vishnu.veha.DesktopMainKt"
        // Homebrew's Java makes apps that fail on other Macs. Pass -Pveha.jdk=/path/to/Temurin when packaging to share.
        providers.gradleProperty("veha.jdk").orNull?.let { javaHome = it }
        jvmArgs("--enable-native-access=ALL-UNNAMED", "-Xmx512m")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "Veha"
            packageVersion = "1.0.0"
            description = "Messages that hop, offline."
            modules("java.instrument", "java.sql", "java.naming", "jdk.unsupported")
            macOS {
                bundleID = "com.vishnu.veha.desktop"
                iconFile = file("icons/veha.icns")
                infoPlist {
                    extraKeysRawXml = "<key>NSLocalNetworkUsageDescription</key><string>Veha finds other Veha devices on this network and passes messages to them directly. Nothing goes to the internet.</string>"
                }
            }
            windows {
                iconFile = file("icons/veha.ico")
                menu = true
                shortcut = true
                perUserInstall = true
                // Must never change, or updates install beside the old version.
                upgradeUuid = "6b0c9f2e-5d0c-4a57-9a55-3f6b7a1d2c48"
            }
            linux { iconFile = file("icons/veha.png") }
        }
    }
}
