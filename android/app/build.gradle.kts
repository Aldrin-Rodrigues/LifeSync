import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lifesync"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lifesync"
        // EncryptedSharedPreferences (Task 12) needs the Keystore APIs Room/WorkManager
        // and Compose already assume at this floor — no reason to support lower.
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing, read from a gitignored keystore.properties so no
    // password is ever committed. Absent (a fresh clone, CI), the release build
    // still assembles — unsigned, and therefore not installable, which is the
    // honest outcome rather than a silent fallback to the debug key.
    val keystoreProperties = Properties()
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // The APK is sideloaded, so the signature is what stops a tampered
            // build installing over this one — and, being non-debuggable, what
            // keeps `run-as` away from the decrypted Gemini and Sheets keys.
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        // BuildConfig.DEBUG gates logging of entry text and macros.
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }

    sourceSets["main"].kotlin.srcDirs("src/main/kotlin")
    sourceSets["androidTest"].kotlin.srcDirs("src/androidTest/kotlin")
    // Room's exported schema JSONs, so MigrationTestHelper can build a real
    // old-version database instead of one hand-written in the test.
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
    sourceSets["test"].kotlin.srcDirs("src/test/kotlin")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // WorkManager: background sync retries (Task 12).
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    // EncryptedSharedPreferences: on-device bearer token storage (Task 12,
    // CLAUDE.md invariant — never plain SharedPreferences).
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // POST /entries client.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Glance: the home-screen streak widget (Task 13).
    implementation("androidx.glance:glance-appwidget:1.0.0")
    // DataStore: last-successful-sync timestamp shown in the widget header.
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.work:work-testing:2.9.0")

    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.work:work-testing:2.9.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(composeBom)
}
