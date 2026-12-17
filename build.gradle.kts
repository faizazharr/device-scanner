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
        // App identity when run from Gradle (menu bar, Dock, Cmd+Tab); the packaged .app gets it from nativeDistributions.
        jvmArgs += listOf(
            "-Xdock:name=Device Scanner",
            "-Xdock:icon=${project.file("src/main/resources/icon.png").absolutePath}",
            "-Dapple.awt.application.name=Device Scanner",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            modules("java.instrument", "jdk.unsupported")
            packageName = "Device Scanner"
            packageVersion = "1.0.0"
            description = "Inspect Android device originality, battery health, and financial locks over USB"
            vendor = "Device Scanner"
            macOS {
                bundleID = "id.devicescanner.app"
                dockName = "Device Scanner"
                appCategory = "public.app-category.utilities"
                iconFile.set(project.file("packaging/icon.icns"))
            }
        }
    }
}

tasks.register<JavaExec>("exportIcon") {
    description = "Render the app logo to src/main/resources/icon.png and packaging/icon.icns"
    mainClass.set("LogoKt")
    classpath = sourceSets["main"].runtimeClasspath
}
