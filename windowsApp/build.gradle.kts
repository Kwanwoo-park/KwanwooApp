import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
}

tasks.test {
    environment("LOCALAPPDATA", layout.buildDirectory.dir("test-profile").get().asFile.absolutePath)
}

tasks.processResources {
    from(rootProject.file("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png"))
}

compose.desktop {
    application {
        mainClass = "com.kwanwoo.app.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "KwanwooApp"
            packageVersion = "1.0.0"
            vendor = "Kwanwoo"
            modules(
                "java.instrument", "java.management", "java.net.http", "java.scripting", "jdk.charsets", "jdk.crypto.ec",
                "jdk.jfr", "jdk.jsobject", "jdk.unsupported", "jdk.unsupported.desktop", "jdk.xml.dom", "jdk.zipfs",
            )
            windows {
                iconFile.set(project.file("KwanwooApp.ico"))
                perUserInstall = true
                menuGroup = "Kwanwoo"
                shortcut = true
                upgradeUuid = "98a01191-b8f9-437c-99aa-142f6fdedc50"
            }
        }
    }
}
