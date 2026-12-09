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

android {
    namespace = "com.kwanwoo.app"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    buildFeatures { resValues = true }

    defaultConfig {
        applicationId = "com.kwanwoo.app"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        resValue("string", "google_app_id", providers.gradleProperty("studyFcmAppId").orElse("").get())
        resValue("string", "google_api_key", providers.gradleProperty("studyFcmApiKey").orElse("").get())
        resValue("string", "gcm_defaultSenderId", providers.gradleProperty("studyFcmSenderId").orElse("").get())
        resValue("string", "project_id", providers.gradleProperty("studyFcmProjectId").orElse("").get())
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
