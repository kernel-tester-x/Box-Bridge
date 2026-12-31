plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val persistentKeystore = file("box-bridge.jks")

android {
    namespace = "com.box.bridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.box.bridge"
        minSdk = 31
        targetSdk = 36
        versionCode = 10 + ciRunNumber
        versionName = "2.7.0"

        ndk.abiFilters += "arm64-v8a"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (persistentKeystore.exists()) {
            create("boxBridge") {
                storeFile = persistentKeystore
                storePassword = System.getenv("BOX_BRIDGE_STORE_PASS") ?: "boxbridge2026"
                keyAlias = System.getenv("BOX_BRIDGE_KEY_ALIAS") ?: "boxbridge"
                keyPassword = System.getenv("BOX_BRIDGE_KEY_PASS") ?: "boxbridge2026"
            }
        }
    }

    buildTypes {
        debug {
            if (persistentKeystore.exists()) {
                signingConfig = signingConfigs.getByName("boxBridge")
            }
        }
        release {
            isMinifyEnabled = false
            if (persistentKeystore.exists()) {
                signingConfig = signingConfigs.getByName("boxBridge")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,INDEX.LIST,io.netty.versions.properties}"
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    doFirst {
        listOf(
            "tools/ci/apply_ui_polish.py",
            "tools/ci/wire_v251_fixes.py",
            "tools/ci/wire_v260_upgrade.py",
            "tools/ci/wire_v261_smart_local.py",
            "tools/ci/wire_v270_skydive_brain.py",
        ).forEach { rel ->
            val script = rootProject.file(rel)
            if (script.exists()) {
                val proc = ProcessBuilder("python3", script.absolutePath)
                    .directory(rootProject.projectDir)
                    .inheritIO()
                    .start()
                val code = proc.waitFor()
                if (code != 0) {
                    throw GradleException("$rel failed with exit code $code")
                }
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Artefact Liquid Glass continuous squircles
    implementation("io.github.kyant0:shapes:1.0.0")

    // Shizuku UID 2000 shell (zero Termux, zero root)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Embedded Ktor CIO server for MCP Streamable HTTP (/mcp)
    implementation("io.ktor:ktor-server-core:3.0.3")
    implementation("io.ktor:ktor-server-cio:3.0.3")

    // Pure-JVM SSH2 client for zero-signup instant Pinggy HTTPS tunnel
    implementation("com.github.mwiede:jsch:2.28.8")

    // Networking & Serialization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
