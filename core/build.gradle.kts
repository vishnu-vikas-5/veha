import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_21 } }

dependencies {
    // Compile against the libsodium API only. The app supplies lazysodium-android,
    // computers supply lazysodium-java; both provide the same LazySodium class.
    compileOnly(libs.lazysodium.java)
    compileOnly(libs.jna)

    testFixturesApi(libs.lazysodium.java)
    testFixturesApi(libs.jna)
    testFixturesApi(libs.sqlite.jdbc)
    testFixturesRuntimeOnly(libs.slf4j.nop)

    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
