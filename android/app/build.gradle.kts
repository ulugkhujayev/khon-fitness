import java.time.Duration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.mirzohidkhon.khonfitness"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.mirzohidkhon.khonfitness"
        minSdk = 28
        targetSdk = 35
        versionCode = 37
        versionName = "0.10.4"
    }

    signingConfigs {
        create("release") {
            val props = Properties()
            val f = file(System.getProperty("user.home") + "/.khon/keystore.properties")
            if (f.exists()) {
                f.inputStream().use { props.load(it) }
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // The app is English only; drop library translations from the APK.
    androidResources {
        localeFilters += "en"
        ignoreAssetsPatterns += "kits"
    }
    // Robolectric tests run Room and Compose on the JVM.
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// On macOS 27 a thread of a Robolectric test worker now and then spins in compiled code and never reaches a
// safepoint, so the worker hangs for ever. With these flags the JVM ends itself after 30 s of waiting.
// A hang that blocks no safepoint ends at the task timeout: Gradle then stops the workers it started.
// -PtestTimeoutSeconds=<n> shortens it.
val testTaskTimeout: Duration = Duration.ofSeconds((findProperty("testTimeoutSeconds") as String?)?.toLong() ?: 600)
tasks.withType<Test>().configureEach {
    maxParallelForks = (findProperty("testForks") as String?)?.toInt() ?: 4
    forkEvery = 100
    jvmArgs(
        "-XX:+UnlockDiagnosticVMOptions", "-XX:+SafepointTimeout", "-XX:SafepointTimeoutDelay=30000",
        "-XX:+AbortVMOnSafepointTimeout", "-XX:ErrorFile=${layout.buildDirectory.get().asFile}/hs_err_%p.log",
    )
    timeout.set(testTaskTimeout)
    systemProperty("testTaskTimeoutSeconds", testTaskTimeout.seconds)
}

ksp {
    arg("room.generateKotlin", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.health.connect)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.filament.android)
    implementation(libs.filament.gltfio)
    implementation(libs.filament.utils)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.bouncycastle.prov)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
