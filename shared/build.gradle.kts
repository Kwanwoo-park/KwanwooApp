import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

// Xcode exports the same settings to its Gradle build phase and its extensions.
val environment = providers.environmentVariable("STUDY_ENVIRONMENT")
    .orElse(providers.gradleProperty("studyEnvironment")).orElse("production").get()
val hostOverride = providers.environmentVariable("STUDY_HOST")
    .orElse(providers.gradleProperty("studyHost")).orElse("").get()
val productionHost = "www.kwanwoo.site"
val serverHost = if (environment == "production") {
    require(hostOverride.isBlank() || hostOverride == productionHost) { "Production host cannot be overridden" }
    productionHost
} else {
    require(environment in setOf("development", "test")) { "Use development, test or production" }
    val label = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    require(hostOverride.length <= 200 && hostOverride != productionHost && hostOverride.split('.').all(label::matches)) {
        "Set studyHost to a separate HTTPS hostname without protocol, port or path"
    }
    hostOverride
}

val generateEnvironment = tasks.register("generateEnvironment") {
    val host = serverHost
    val target = environment
    val directory = layout.buildDirectory.dir("generated/environment/commonMain")
    inputs.property("environment", environment)
    inputs.property("host", serverHost)
    outputs.dir(directory)
    doLast {
        val output = directory.get().file("ServerEnvironment.kt").asFile
        output.parentFile.mkdirs()
        output.writeText(
            """
            package com.kwanwoo.app.data

            internal const val SERVER_BASE_URL = "https://$host"
            internal const val SERVER_ENVIRONMENT = "$target"
            """.trimIndent() + "\n",
        )
    }
}

kotlin {
    jvm()

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    android {
        namespace = "com.kwanwoo.app.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        androidResources {
            enable = true
        }
        withHostTest {}
    }

    sourceSets {
        commonMain { kotlin.srcDir(generateEnvironment) }
        androidMain.dependencies {
            implementation(libs.kvault)
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.webrtc.android)
            implementation(libs.androidx.core.telecom)
        }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.material.icons.extended)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.kotlinx.serialization.json)
        }
        iosMain.dependencies {
            implementation(libs.kvault)
            implementation(libs.ktor.client.darwin)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.jna.platform)
            val webrtc = libs.webrtc.desktop.get().toString()
            implementation(webrtc) { isTransitive = false }
            runtimeOnly("$webrtc:windows-x86_64") { isTransitive = false }
            for (component in listOf("base", "graphics", "media", "swing", "controls", "web")) {
                implementation("org.openjfx:javafx-$component:${libs.versions.javafx.get()}:win") {
                    isTransitive = false
                }
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.resources {
    packageOfResClass = "com.kwanwoo.app.generated.resources"
}

// A standalone checkout uses its own fixture. Local integration builds also check the Spring checkout.
val serverSpec = rootProject.layout.projectDirectory.file("../study/docs/mobile.openapi.json")
tasks.withType<Test>().configureEach {
    if (serverSpec.asFile.isFile) {
        inputs.file(serverSpec)
        systemProperty("study.serverSpec", serverSpec.asFile.absolutePath)
    }
}
