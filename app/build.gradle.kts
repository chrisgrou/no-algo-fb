plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chrisgrou.sanebook"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.chrisgrou.sanebook"
        minSdk = 29
        targetSdk = 34
        // CI sets GITHUB_RUN_NUMBER, giving every build a unique, increasing code the
        // in-app update checker can compare against; local builds fall back to 1.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        buildConfigField("String", "GITHUB_REPO", "\"chrisgrou/no-algo-fb\"")
        // Fixed release tag this app updates from; CI replaces it on every push. The old
        // app has its own ("latest"), so neither can ever offer the other one's build.
        buildConfigField("String", "UPDATE_TAG", "\"next-latest\"")
    }

    signingConfigs {
        // Committed on purpose: this is a debug-only key (never used for a Play
        // Store release), fixed so every CI build is signed identically. Without
        // this, AGP falls back to ~/.android/debug.keystore, which CI regenerates
        // fresh on every run — a new signature each time means Android treats
        // the next APK as a different app and refuses to "update" over the last
        // one, forcing an uninstall before every install.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // What CI ships. A debuggable build runs Compose unoptimized, which shows as
            // stutter while scrolling, and carries every unused class and icon along.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Same key as always, so it installs over the earlier debug builds.
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // Lets a composable with lambda or list parameters be skipped when nothing about it
        // changed; without it every visible post is redrawn whenever the screen's state does.
        freeCompilerArgs += listOf(
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:experimentalStrongSkipping=true",
        )
    }

    testOptions {
        unitTests {
            // The screenshot tests draw real screens, which need the app's resources.
            isIncludeAndroidResources = true
            all { it.systemProperty("roborazzi.test.record", "true") }
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDirs("src/main/kotlin")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-gif:2.6.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    testImplementation(composeBom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.20.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
