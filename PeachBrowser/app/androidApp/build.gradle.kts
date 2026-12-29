import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

dependencies {
    implementation(project(":app:shared"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    androidTestImplementation(libs.androidx.testExt.junit)
    androidTestImplementation(libs.androidx.testRunner)
    androidTestImplementation(libs.androidx.composeTest)
    androidTestImplementation(libs.androidx.webkit)
}

val releaseKeystoreFile = project.findProperty("PEACH_KEYSTORE_FILE") as? String
val allowDebugSigningForRelease = (project.findProperty("PEACH_ALLOW_DEBUG_SIGNING") as? String)?.toBoolean() == true

android {
    namespace = "com.example.peachbrowser"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.example.peachbrowser"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 520
        versionName = "5.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    signingConfigs {
        create("release") {
            if (!releaseKeystoreFile.isNullOrBlank() && file(releaseKeystoreFile).exists()) {
                storeFile = file(releaseKeystoreFile)
                storePassword = project.findProperty("PEACH_KEYSTORE_PASSWORD") as? String ?: ""
                keyAlias = project.findProperty("PEACH_KEY_ALIAS") as? String ?: ""
                keyPassword = project.findProperty("PEACH_KEY_PASSWORD") as? String ?: ""
            } else if (allowDebugSigningForRelease) {
                logger.warn("WARNING: Release build is explicitly signed with the debug keystore (PEACH_ALLOW_DEBUG_SIGNING=true). Do NOT upload this artifact to Google Play.")
                val debugSigning = getByName("debug")
                storeFile = debugSigning.storeFile
                storePassword = debugSigning.storePassword
                keyAlias = debugSigning.keyAlias
                keyPassword = debugSigning.keyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (!releaseKeystoreFile.isNullOrBlank() || allowDebugSigningForRelease) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

gradle.taskGraph.whenReady {
    val isReleaseTask = allTasks.any {
        it.project == project && (it.name.contains("packageRelease", ignoreCase = true) ||
            it.name.contains("signReleaseBundle", ignoreCase = true) ||
            it.name.equals("bundleRelease", ignoreCase = true) ||
            it.name.equals("assembleRelease", ignoreCase = true))
    }
    if (isReleaseTask && (releaseKeystoreFile.isNullOrBlank() || !file(releaseKeystoreFile).exists()) && !allowDebugSigningForRelease) {
        throw GradleException(
            "Missing release keystore! Pass -PPEACH_KEYSTORE_FILE=... -PPEACH_KEYSTORE_PASSWORD=... " +
                "-PPEACH_KEY_ALIAS=... -PPEACH_KEY_PASSWORD=... (or -PPEACH_ALLOW_DEBUG_SIGNING=true for local test builds only)."
        )
    }
}
