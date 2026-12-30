plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.findtheirphone"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.findtheirphone"
        // Android 10, the newest version a Galaxy S9 can run.
        minSdk = 29
        // Stays at 34 on purpose. From 35, Android no longer lets an app turn
        // Do Not Disturb off, so a ring could stay silent.
        targetSdk = 34
        versionCode = (project.findProperty("buildNumber") as String?)?.toInt() ?: 1
        versionName = "0.$versionCode"
        // Where this build finds its server and Firebase project. None of it is secret,
        // but it isn't in the repo: a build without it can only ring its own phone.
        for (name in listOf("SERVER_URL", "FCM_PROJECT_ID", "FCM_APP_ID", "FCM_API_KEY", "FCM_SENDER_ID")) {
            buildConfigField("String", name, "\"${System.getenv(name).orEmpty().trim()}\"")
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The signing key is not in this public repo. Without SIGNING_KEY_FILE set,
    // a release build comes out unsigned.
    val keyFile = System.getenv("SIGNING_KEY_FILE")
    if (keyFile != null) {
        signingConfigs {
            create("app") {
                storeFile = file(keyFile)
                storePassword = System.getenv("SIGNING_KEY_PASSWORD")
                keyAlias = "findphone"
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("app") }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    lint {
        // This app isn't on Google Play, so Play's target version rule doesn't apply.
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

// Maven Central sometimes refuses GitHub's machines, which failed a release once. This is Google's copy of it.
tasks.withType<Test>().configureEach {
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("com.google.firebase:firebase-messaging:24.1.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
