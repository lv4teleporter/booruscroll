import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Where the app looks for updates: a folder with latest.json, the APKs and the download page. Must end with a slash.
// Installed copies keep asking the address they were built with, so moving it later means keeping the old one alive.
// Not in the repository, and not needed to build: publish.properties says where updates come from and which key signs them.
val own = Properties().apply { rootProject.file("publish.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val updates = own.getProperty("updates", "")
val testUpdates = own.getProperty("testUpdates", "")
// What people see. The app's id stays app.danfeed, or installed copies couldn't update.
val appName = "booruscroll"
// -PtestApp: a separate app next to the installed one, with updates of its own.
val testApp = providers.gradleProperty("testApp").isPresent
android {
    namespace = "app.danfeed"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.danfeed"
        minSdk = 29
        targetSdk = 35
        versionCode = providers.gradleProperty("testCode").orNull?.toInt() ?: 31
        versionName = "1.2.1"
        manifestPlaceholders["label"] = appName
        buildConfigField("String", "NAME", "\"$appName\"")
    }
    // Android only installs updates signed with the same key, so this file must be kept.
    own.getProperty("keystore")?.let { key -> signingConfigs.getByName("debug") { storeFile = rootProject.file(key); storePassword = own.getProperty("password"); keyAlias = own.getProperty("alias"); keyPassword = own.getProperty("password") } }
    buildTypes {
        release {
            if (testApp) { applicationIdSuffix = ".test" }
            buildConfigField("String", "GELBOORU", "\"https://gelbooru.com\"")
            buildConfigField("String", "UPDATES", if (testApp) "\"$testUpdates\"" else "\"$updates\"")
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // The release app plus preview mode (a public profile, simulated likes), for the emulator only.
        create("preview") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".preview"
            buildConfigField("String", "UPDATES", "\"http://localhost:8765/\"") // a test server on the PC
            buildConfigField("String", "GELBOORU", "\"http://localhost:8766\"") // an imitation of the site, on the PC
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation("io.coil-kt.coil3:coil-gif:3.2.0")
    implementation("me.saket.telephoto:zoomable-image-coil3:0.16.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
