// Release signing comes only from these environment variables, never from a file in the repo. The upload key
// lives outside the repo (C:\dev\keys\lockin-upload.jks); the passwords are never written down by the build.
val uploadEnv = listOf("LOCKIN_UPLOAD_STORE", "LOCKIN_UPLOAD_STORE_PW", "LOCKIN_UPLOAD_KEY_ALIAS", "LOCKIN_UPLOAD_KEY_PW")
fun uploadVar(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.google.services)
}

android {
    namespace = "com.lockin.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lockin.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        // Plain in release ("Version 0.6.0" in Settings); debug adds "-dev" below.
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // Left empty when the variables are missing; checkUploadKey (below) stops a release build with a clear
            // message before anything is signed. Debug builds never touch this.
            uploadVar("LOCKIN_UPLOAD_STORE")?.let { storeFile = file(it) }
            storePassword = uploadVar("LOCKIN_UPLOAD_STORE_PW")
            keyAlias = uploadVar("LOCKIN_UPLOAD_KEY_ALIAS")
            keyPassword = uploadVar("LOCKIN_UPLOAD_KEY_PW")
        }
    }

    buildTypes {
        debug {
            // Settings shows "Version 0.6.0-dev" on debug builds.
            versionNameSuffix = "-dev"
            // com.lockin.android.debug installs beside the Play build instead of over it (it's labelled "Lock-In dev":
            // src/debug/res/values/strings.xml). Release stays exactly com.lockin.android.
            applicationIdSuffix = ".debug"
            // Play Billing groundwork (billing/BillingRepository.kt): on in debug so it can be exercised with
            // license testers; off in release until the paywall ships.
            buildConfigField("boolean", "BILLING_ENABLED", "true")
            // The phone reporting in (cloud/DeviceReport.kt): on in debug and release.
            buildConfigField("boolean", "DEVICE_REPORT", "true")
        }
        release {
            // -Plockin.unsigned: an unsigned release APK to inspect or test (nothing is signed; Play won't take it).
            signingConfig = if (project.hasProperty("lockin.unsigned")) null else signingConfigs.getByName("release")
            // Off in release for now: BillingRepository never connects to Play or launches a purchase.
            buildConfigField("boolean", "BILLING_ENABLED", "false")
            // On in release from 0.6.0 (8): the live database rules (rules-2026-12-15) allow lastSeen, kind and sessionDevices.
            buildConfigField("boolean", "DEVICE_REPORT", "true")
            // R8: shrink and obfuscate. kotlinx-serialization and Firebase bring their own keep rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // Robolectric tests see the merged manifest, so context.packageName is the real applicationId.
        unitTests.isIncludeAndroidResources = true
        // SpecSyncTest reads docs/spec (the iOS spec): a change there must rerun the unit tests, not skip them.
        unitTests.all { it.inputs.dir(rootProject.file("../../docs/spec")).optional().withPropertyName("specDocs").withPathSensitivity(PathSensitivity.RELATIVE) }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    // The laptop's session wakes this phone: a high-priority data message from onSessionStateWritten (functions/).
    implementation(libs.firebase.messaging)
    // A push whose sessionState read was too slow: the reconcile goes to an expedited job (SessionWakeWorker).
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.play.services)
    // Google Play's in-app review card (finish screen, from the 2nd completed session, at most once in 30 days).
    implementation(libs.play.review.ktx)
    // Google Play Billing (product lockin_pro). Brings com.android.vending.BILLING through its manifest.
    implementation(libs.play.billing.ktx)
    // verifyPlayPurchase, the callable in functions/ (asia-southeast1) that turns a purchase into an entitlement.
    implementation(libs.firebase.functions)
    // "Continue with Google": Credential Manager's Sign in with Google, its Play services backend, and the Google ID token.
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Play's FakeReviewManager needs a real Context and PendingIntent: those tests run under Robolectric.
    testImplementation(libs.robolectric)
    // Compose checks under Robolectric (the tabs stay reachable during a session). Test-only, not in the APK.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    // On-device Compose tests (the bail-out accessibility action). Not in the APK.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    debugImplementation(libs.androidx.ui.test.manifest)
}

// Fails a release build (APK or bundle) early and plainly when the upload key isn't set up. Names only, never values.
val checkUploadKey by tasks.registering {
    group = "verification"
    description = "Checks the four LOCKIN_UPLOAD_* variables needed to sign a release build."
    doLast {
        val missing = uploadEnv.filter { uploadVar(it) == null }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing isn't set up: missing environment variable(s) ${missing.joinToString()}. " +
                    "Set all four (LOCKIN_UPLOAD_STORE, LOCKIN_UPLOAD_STORE_PW, LOCKIN_UPLOAD_KEY_ALIAS, " +
                    "LOCKIN_UPLOAD_KEY_PW) in this PowerShell session, then build again. Debug builds don't need them.",
            )
        }
        val store = file(uploadVar("LOCKIN_UPLOAD_STORE")!!)
        if (!store.isFile) throw GradleException("LOCKIN_UPLOAD_STORE points to $store, which doesn't exist.")
    }
}
// Every task that signs or validates release signing waits for the check.
tasks.configureEach {
    if (!project.hasProperty("lockin.unsigned") &&
        (name == "validateSigningRelease" || name == "signReleaseBundle" || name == "packageRelease" || name == "packageReleaseBundle")
    ) {
        dependsOn(checkUploadKey)
    }
}
