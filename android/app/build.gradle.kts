plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The web app (../../index.html, merge.js, icons) is the UI: copied into the APK's assets on every build.
val webAssets = layout.buildDirectory.dir("web")
val copyWeb by tasks.registering(Copy::class) {
    from(rootDir.parentFile) { include("index.html", "merge.js", "icon.svg", "icon-192.png", "icon-512.png", "manifest.webmanifest") }
    into(webAssets)
}

android {
    namespace = "app.taskpocket"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.taskpocket"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3"
    }
    sourceSets["main"].assets.srcDir(webAssets)
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
tasks.named("preBuild") { dependsOn(copyWeb) }
