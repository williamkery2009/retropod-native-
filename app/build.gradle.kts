plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val nativeDir = file("native")
val nativeOutput = layout.buildDirectory.dir("hybridJni")
android {
 namespace = "com.retropod.app"
 compileSdk = 35
 defaultConfig {
  applicationId = "com.retropod.app"
  minSdk = 26
  targetSdk = 35
  versionCode = 2
  versionName = "2.0-alpha"
  ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
 }
 buildFeatures { compose = true }
 sourceSets.getByName("main").apply {
  java.setSrcDirs(listOf("src/hybrid/kotlin"))
  jniLibs.setSrcDirs(listOf(nativeOutput))
 }
 compileOptions {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
 }
 kotlinOptions { jvmTarget = "17" }
}
kotlin.sourceSets.getByName("main").kotlin.setSrcDirs(listOf("src/hybrid/kotlin"))
val buildNative by tasks.registering(Exec::class) {
 workingDir = nativeDir
 commandLine("cargo", "ndk", "-t", "arm64-v8a", "-t", "x86_64", "-o", nativeOutput.get().asFile.absolutePath, "build", "--release")
 inputs.dir(nativeDir.resolve("src"))
 inputs.file(nativeDir.resolve("Cargo.toml"))
 outputs.dir(nativeOutput)
}
tasks.named("preBuild") { dependsOn(buildNative) }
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
    implementation("androidx.media3:media3-exoplayer:1.4.1")

    // JNA runtime required by UniFFI Kotlin bindings
    implementation("net.java.dev.jna:jna:5.15.0@aar")

    // Coroutines & Coil 3 Image Loading
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.2")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
