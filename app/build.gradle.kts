plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing comes ONLY from environment variables / CI secrets.
// If any are missing, the release signingConfig is not created and release builds stay unsigned.
val releaseStoreFile: String? = System.getenv("VICTORSMS_RELEASE_STORE_FILE")
val releaseStorePassword: String? = System.getenv("VICTORSMS_RELEASE_STORE_PASSWORD")
val releaseKeyAlias: String? = System.getenv("VICTORSMS_RELEASE_KEY_ALIAS")
val releaseKeyPassword: String? = System.getenv("VICTORSMS_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() }

android {
    namespace = "com.victorious.sms"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.victorious.sms"
        minSdk = 26
        targetSdk = 36
        versionCode = 400
        versionName = "0.4.0"
        // Instrumented tests (app/src/androidTest): real Android Keystore, TLS and Telecom on an emulator or phone.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            // Project-owned debug key (NOT a release key). See README.
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // R8 code shrinking and resource shrinking (rules in proguard-rules.pro). Debug builds are not shrunk.
            // Not yet run on a phone: a shrunk release must pass a device check before it is published.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions { unitTests { isIncludeAndroidResources = true } }

    // Native libraries are stored compressed in the APK (about 64 MB of the 95 MB arm64 APK was the Matrix and Twilio
    // libraries stored uncompressed). This roughly halves the download; Android extracts them at install, so the space
    // used on the phone after install is larger than with uncompressed libraries. See docs/EDITIONS.md "APK size".
    packaging { jniLibs { useLegacyPackaging = true } }
    packaging { resources { excludes += listOf("META-INF/NOTICE*", "META-INF/LICENSE*", "META-INF/DEPENDENCIES", "META-INF/*.md", "META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties") } }

    // Two editions (see docs/EDITIONS.md):
    //   standard — Apache-2.0 sources + proprietary Twilio Voice SDK (alias calls over Twilio); no SIP engine.
    //   voip     — Linphone SDK (GPLv3) own-SIP-server calling; NO Twilio Voice SDK. Binaries of this edition are GPLv3.
    flavorDimensions += "edition"
    productFlavors {
        create("standard") { dimension = "edition" }
        create("voip") { dimension = "edition"; applicationIdSuffix = ".voip"; versionNameSuffix = "-voip" }
    }

    // One APK per ABI (the Matrix Rust SDK ships large native libs for every ABI).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    // Ship docs/MANUAL.md as an asset for the in-app Help screen.
    sourceSets.getByName("main").assets.srcDir(rootProject.file("docs"))
}

kotlin {
    jvmToolchain(17)
}

// Robolectric's Android SDK jar is resolved by Gradle, not downloaded by Robolectric at test time.
// Its own runtime fetch (MavenArtifactFetcher) failed with IOExceptions in CI on 2026-12-12 and
// turned 114 tests red. Gradle retries, and setup-gradle caches the jars between runs. The tests
// use @Config(sdk = [34]), and Robolectric also loads its newest supported SDK (35), so both
// jars are needed; CI showed it asking for the SDK 35 jar. Versions: Robolectric 4.14.1
// DefaultSdkProvider (34 = 14-robolectric-10818077, 35 = 15-robolectric-12650502,
// PREINSTRUMENTED_VERSION = 7). Update them when Robolectric is bumped.
// One configuration per SDK: two versions of the same module in one configuration would be
// resolved to the newest one only (Gradle conflict resolution).
val robolectricSdk34 by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
val robolectricSdk35 by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
val robolectricSdkJars = files(robolectricSdk34, robolectricSdk35)
val robolectricJarDir = layout.buildDirectory.dir("robolectric-sdk-jars")
val prepareRobolectricSdkJars by tasks.registering(Sync::class) {
    from(robolectricSdkJars)
    into(robolectricJarDir)
    val expected = listOf(
        "android-all-instrumented-14-robolectric-10818077-i7.jar",
        "android-all-instrumented-15-robolectric-12650502-i7.jar",
    )
    doLast {
        val dir = robolectricJarDir.get().asFile
        val names = dir.listFiles()?.map { "${it.name} (${it.length()} bytes)" }.orEmpty()
        logger.lifecycle("Robolectric SDK jars in $dir: $names")
        expected.forEach { jar -> check(dir.resolve(jar).isFile) { "Missing $jar in $dir; found $names" } }
    }
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdkJars)
    inputs.files(robolectricSdkJars).withPropertyName("robolectricSdkJars")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricJarDir.get().asFile.absolutePath)
    // Print the full message of a failing test (for example the exact jar Robolectric asked for).
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.matrix.sdk.android)
    implementation(project(":mail-core"))   // IMAP/SMTP, outbox, sanitiser (Angus Mail, jsoup)
    implementation(project(":comms-core"))  // conversation archive, import engine, automation gate (pure Kotlin)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.security.crypto)
    // Archive database encryption at rest: SQLCipher for Android Community Edition (Zetetic, BSD-style licence, bundles
    // OpenSSL under Apache-2.0); both are compatible with the standard edition (Apache-2.0) and the voip edition (GPLv3).
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.kotlinx.coroutines.android)
    // Alias calls: Twilio Voice SDK (Twilio TOS licence) + FCM for incoming-call pushes (Apache-2.0).
    "standardImplementation"(libs.twilio.voice.android)
    "standardImplementation"(libs.firebase.messaging)
    "voipImplementation"("org.linphone:linphone-sdk-android:5.3.+")   // GPLv3; repo: download.linphone.org/maven_repository
    // QR scanner (SIP provisioning in the voip edition, relay pairing in both) and QR encoder for the pairing code.
    // Apache-2.0; pulls com.google.zxing:core (Apache-2.0). Apache-2.0 is one-way compatible with the voip edition's GPLv3.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
    // Android SQLite on the JVM (native mode) to verify the archive adapter; not a device.
    testImplementation("org.robolectric:robolectric:4.14.1")
    robolectricSdk34("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    robolectricSdk35("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
    // Compose UI tests rendered by Robolectric on the JVM (not a device).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Real org.json on the JVM (android.jar stubs throw in local unit tests).
    testImplementation("org.json:json:20250517")
    // Instrumented tests (emulator/phone): Keystore identity, relay TLS + PeerPin, encrypted settings, Telecom account.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
