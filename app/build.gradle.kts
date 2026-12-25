import java.util.Properties

// The permanent signing key (see tools/signing-key.mjs). With it every build is an *update* of the
// installed app instead of a different app, so installing a new APK keeps the desktop layout.
// CI gets it from repository secrets; a local build reads signing/keystore.properties.
val localSigning = Properties().apply {
    val f = rootProject.file("signing/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val signingStore: File? = System.getenv("SIGNING_KEYSTORE_PATH")?.let { file(it) }
    ?: localSigning.getProperty("storeFile")?.let { rootProject.file(it) }
val signingPassword: String? = System.getenv("SIGNING_PASSWORD") ?: localSigning.getProperty("storePassword")
val hasStableKey = signingStore?.exists() == true && !signingPassword.isNullOrEmpty()

// Each CI run gets a higher build number, which Android needs to treat an APK as an update.
val buildNumber: Int? = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.win95.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.win95.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber ?: 1
        versionName = if (buildNumber != null) "0.1.$buildNumber" else "0.1-dev"
    }

    signingConfigs {
        if (hasStableKey) {
            create("stable") {
                storeFile = signingStore
                storePassword = signingPassword
                keyAlias = "win95"
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasStableKey) signingConfig = signingConfigs.getByName("stable")
        }
        // What phones get: not debuggable (faster, and other tools can't read the launcher's data).
        // Without the permanent key it falls back to the debug key so local builds still install.
        release {
            // R8: strips unused code and optimises the rest, so it starts and scrolls faster.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasStableKey) signingConfigs.getByName("stable") else signingConfigs.getByName("debug")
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
        buildConfig = true
    }

    // The PC editor (web/) is shared with the Electron app and served by the phone itself.
    sourceSets {
        getByName("main") {
            assets.srcDir("../web")
        }
    }
}

// So the CI log shows what couldn't be tested there.
tasks.withType<Test>().configureEach { testLogging { events("skipped", "failed") } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // The QR scanner for connecting to a PC. Part of Google Play services, so no camera permission.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // It would bring a years-old androidx.fragment with it, which lint rejects.
    implementation("androidx.fragment:fragment:1.8.5")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in unit tests; use the real thing.
    testImplementation("org.json:json:20240303")
}
