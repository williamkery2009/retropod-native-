plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val rustDir = file("${rootDir}/rust")
val jniLibsDir = layout.projectDirectory.dir("src/main/jniLibs")
val generatedUniFFIDir = layout.buildDirectory.dir("generated/source/uniffi/main/java")

val buildRustHost by tasks.registering(Exec::class) {
    workingDir = rustDir
    commandLine("cargo", "build", "-p", "music_core", "--lib")
}

kotlin {
    sourceSets.getByName("main").kotlin.srcDir(generatedUniFFIDir)
}

android {
    namespace = "com.retropod.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.retropod.app"
        minSdk = 26 // Required for native AAudio low-latency output
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
    }

    sourceSets {
        getByName("main") {
            java.srcDir(generatedUniFFIDir)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

val buildRustAndroid by tasks.registering(Exec::class) {
    group = "rust"
    description = "Cross-compile Rust music_core for Android ABIs via cargo-ndk"
    workingDir = rustDir
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-t", "x86_64",
        "-o", jniLibsDir.asFile.absolutePath,
        "build", "--release", "-p", "music_core"
    )
}

val generateUniFFIBindings by tasks.registering(Exec::class) {
    group = "rust"
    description = "Generate Kotlin UniFFI bindings from libmusic_core.so"
    dependsOn(buildRustAndroid, buildRustHost)
    workingDir = rustDir
    val libPath = rustDir.resolve("target/debug/libmusic_core.so").absolutePath
    val outDir = generatedUniFFIDir.get().asFile.absolutePath
    outputs.dir(generatedUniFFIDir)
    outputs.upToDateWhen { false }
    commandLine(
        "cargo", "run", "-p", "music_core", "--bin", "uniffi-bindgen", "--",
        "generate",
        "--library", libPath,
        "--language", "kotlin",
        "--out-dir", outDir
    )
    doLast {
        val bindings = fileTree(outDir).matching { include("**/*.kt") }.files
        check(bindings.any { it.readText().contains("package uniffi.music_core") && it.readText().contains("class MusicCore") }) {
            "UniFFI did not generate the expected music_core Kotlin bindings: $bindings"
        }
        logger.lifecycle("Generated UniFFI bindings: $bindings")
    }
}

tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    dependsOn(generateUniFFIBindings)
}

tasks.named("preBuild") {
    dependsOn(generateUniFFIBindings)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // AndroidX Media3 (modern MediaSessionService + SimpleBasePlayer)
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")

    // JNA runtime required by UniFFI Kotlin bindings
    implementation("net.java.dev.jna:jna:5.15.0@aar")

    // Coroutines & Coil 3 Image Loading
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.2")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
