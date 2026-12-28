import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.vishnu.veha"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vishnu.veha"
        // Android 10 is the first version that lets an app chain its own fallback font,
        // which is how the bundled Tamil font works in every piece of text.
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The release key lives outside the repository. Without it, release builds are simply unsigned.
    val signing = File(System.getProperty("user.home"), ".veha-signing/signing.properties")
    if (signing.exists()) {
        val p = Properties().apply { signing.reader().use(::load) }
        signingConfigs.create("release") {
            storeFile = File(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures { compose = true }

    testOptions.unitTests.isIncludeAndroidResources = true
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

// Screens and models shared with the laptop app.
android.sourceSets["main"].kotlin.directories += "../shared/src"

dependencies {
    implementation(project(":core"))
    implementation(project(":lan"))
    implementation(variantOf(libs.lazysodium.android) { artifactType("aar") })
    implementation(variantOf(libs.jna) { artifactType("aar") })

    implementation(platform(libs.compose.bom))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.compose)

    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    implementation(libs.work)
    implementation(libs.biometric)
    // The biometric library asks for 1.2.5, which breaks permission and file dialogs.
    implementation(libs.fragment)
    implementation(libs.nearby)
    implementation(libs.zxing)

    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("org.json:json:20251224")
    testImplementation(libs.sqlite.jdbc)
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
