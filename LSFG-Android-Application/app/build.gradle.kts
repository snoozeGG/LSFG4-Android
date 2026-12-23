plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lsfg.android"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.lsfg.android"
        // Project page for the in-app bug report button; empty hides the button.
        buildConfigField("String", "REPO_URL", "\"${project.findProperty("repoUrl") ?: "https://github.com/snoozeGG/LSFG4-Android"}\"")
        minSdk = 29
        targetSdk = 35
        // Goes up with every build, or Android refuses the update.
        versionCode = 53
        // versionName (+0.0.1) and devNumber (+1) go up when a release goes up on GitHub. Until then only buildFix does;
        // 0 leaves it out of the name, for the build that is published.
        versionName = "0.1.6"

        // ABI filtering is handled by the splits { abi } block below (which
        // both restricts the build set to arm64-v8a/x86_64 and emits per-ABI
        // APKs). Setting ndk.abiFilters here as well is a Gradle conflict
        // ("ndk abiFilters cannot be present when splits abi filters are set")
        // and is redundant — the splits filters already gate which ABIs the
        // NDK toolchain ever gets invoked for.

        externalNativeBuild {
            cmake {
                cppFlags += listOf(
                    "-std=c++20",
                    "-DNDEBUG",
                    "-fvisibility=hidden",
                    "-fvisibility-inlines-hidden",
                    "-ffunction-sections",
                    "-fdata-sections"
                )
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-29",
                    "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,--gc-sections,--icf=safe"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // -PwithAccessibility keeps the accessibility service in test builds. It gives a fully opaque
    // overlay with working touch, but Play Protect blocks that APK unless it is installed over adb.
    if (project.hasProperty("withAccessibility")) {
        sourceSets.getByName("debug").manifest.srcFile("src/debug/full/AndroidManifest.xml")
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = project.findProperty("LSFGAndroid_STORE_FILE") as String?
            val storePwd = project.findProperty("LSFGAndroid_STORE_PASSWORD") as String?
            val keyAliasProp = project.findProperty("LSFGAndroid_KEY_ALIAS") as String?
            val keyPwd = project.findProperty("LSFGAndroid_KEY_PASSWORD") as String?
            if (storeFilePath != null && storePwd != null && keyAliasProp != null && keyPwd != null) {
                storeFile = file(storeFilePath)
                storePassword = storePwd
                keyAlias = keyAliasProp
                keyPassword = keyPwd
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "none"
            }
            val relCfg = signingConfigs.getByName("release")
            signingConfig = if (relCfg.storeFile != null) relCfg else signingConfigs.getByName("debug")
            // ThinLTO: cross-TU inlining between lsfg_render_loop.cpp, framegen,
            // dxbc and volk. NDK r27 supports it stably. Release-only because
            // LTO link times are noticeably slower.
            externalNativeBuild {
                cmake {
                    cppFlags += "-flto=thin"
                    arguments += "-DCMAKE_SHARED_LINKER_FLAGS=-flto=thin -Wl,--gc-sections,--icf=safe"
                }
            }
        }
        debug {
            isMinifyEnabled = false
            // Without this the native code, shader conversion included, is built with -O0.
            externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
            // Installs next to the original app instead of replacing it.
            applicationIdSuffix = ".lsfg4"
            val devNumber = 15
            val buildFix = 12
            versionNameSuffix = "-dev$devNumber" + (if (buildFix > 0) " build fix $buildFix" else "") + if (project.hasProperty("withAccessibility")) "-full" else ""
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            // -Parm64Only skips the emulator build.
            if (project.hasProperty("arm64Only")) include("arm64-v8a") else include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

composeCompiler {
    enableStrongSkippingMode = true
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.github.topjohnwu.libsu:core:5.3.0")
    implementation("com.github.topjohnwu.libsu:service:5.3.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

}
