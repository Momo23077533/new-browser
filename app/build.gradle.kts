plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ribat.browser"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "com.ribat.browser"
        minSdk = 26
        targetSdk = 37
        versionCode = 7
        versionName = "0.6.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/voice/assets").get().asFile)
    buildFeatures { compose = true }
    packaging { jniLibs.useLegacyPackaging = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "vision.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("org.mozilla.geckoview:geckoview-arm64-v8a:162.0.20261218144139")
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

val prepareVoice by tasks.registering(Exec::class) {
    inputs.files(rootProject.file("tools/voice/prepare.py"), rootProject.file("tools/voice/rn.wasm.b64"))
    outputs.dir(layout.buildDirectory.dir("generated/voice/assets"))
    commandLine("python3", rootProject.file("tools/voice/prepare.py"))
}
tasks.named("preBuild") { dependsOn(prepareVoice) }
