import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.activity.compose)
}

val environment = providers.environmentVariable("STUDY_ENVIRONMENT")
    .orElse(providers.gradleProperty("studyEnvironment")).orElse("production").get()
val fcmPrefix = if (environment == "production") "study" else "study" + environment.replaceFirstChar { it.uppercase() }

android {
    namespace = "com.kwanwoo.app"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    buildFeatures { resValues = true }

    defaultConfig {
        applicationId = "com.kwanwoo.app"
        if (environment != "production") applicationIdSuffix = ".$environment"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        resValue("string", "google_app_id", providers.gradleProperty("${fcmPrefix}FcmAppId").orElse("").get())
        resValue("string", "google_api_key", providers.gradleProperty("${fcmPrefix}FcmApiKey").orElse("").get())
        resValue("string", "gcm_defaultSenderId", providers.gradleProperty("${fcmPrefix}FcmSenderId").orElse("").get())
        resValue("string", "project_id", providers.gradleProperty("${fcmPrefix}FcmProjectId").orElse("").get())
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
