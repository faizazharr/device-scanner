import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
    id("org.jetbrains.compose") version "1.12.0"
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("dev.mobile:dadb:2.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    testImplementation(kotlin("test"))
}

compose.desktop {
    application {
        mainClass = "MainKt"
        jvmArgs += listOf("-Xdock:name=Device Scanner")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "DeviceScanner"
            packageVersion = "1.0.0"
            macOS { iconFile.set(project.file("packaging/icon.icns")) }
        }
    }
}

tasks.register<JavaExec>("exportIcon") {
    description = "Render the app logo to src/main/resources/icon.png and packaging/icon.icns"
    mainClass.set("LogoKt")
    classpath = sourceSets["main"].runtimeClasspath
}
