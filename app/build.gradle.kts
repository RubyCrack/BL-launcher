import java.util.Properties

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) load(file.inputStream())
}

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.ruben.launcherruby"
    compileSdk = 35

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true

    defaultConfig {
        applicationId = "com.ruben.launcherruby"
        minSdk = 28
        targetSdk = 35
        versionCode = 61
        versionName = "3.8.0"

        manifestPlaceholders["MAPS_API_KEY"] =
            localProperties.getProperty("MAPS_API_KEY") ?: ""
        val spotifyClientId = localProperties.getProperty("SPOTIFY_CLIENT_ID") ?: ""
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("benchmark") {
            initWith(getByName("debug"))
            matchingFallbacks += "release"
        }
    }
    sourceSets.getByName("benchmark").kotlin.directories += "src/release/java"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// A real, higher-version package for OTA verification; never installed by the tests.
val otaFixtureAssets = objects.directoryProperty().value(layout.buildDirectory.dir("generated/otaTestAssets"))
val otaFixtureUnsigned = layout.buildDirectory.file("intermediates/otaFixture/unsigned.apk")
val otaFixtureCode = android.defaultConfig.versionCode!! + 1
val otaFixturePackage = android.defaultConfig.applicationId!!
val otaFixtureSdk = androidComponents.sdkComponents.sdkDirectory
val otaFixtureBuildTools = android.buildToolsVersion
val linkOtaTestApk = tasks.register<Exec>("linkOtaTestApk") {
    inputs.property("versionCode", otaFixtureCode)
    inputs.property("packageName", otaFixturePackage)
    outputs.file(otaFixtureUnsigned)
    doFirst {
        val manifest = otaFixtureUnsigned.get().asFile.resolveSibling("AndroidManifest.xml")
        manifest.parentFile.mkdirs()
        manifest.writeText("""
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="$otaFixturePackage" android:versionCode="$otaFixtureCode" android:versionName="ota-test">
                <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="35" />
                <application android:hasCode="false" android:label="OTA test fixture" />
            </manifest>
        """.trimIndent())
        val sdk = otaFixtureSdk.get().asFile
        commandLine(sdk.resolve("build-tools/$otaFixtureBuildTools/aapt2"), "link",
            "--manifest", manifest, "-I", sdk.resolve("platforms/android-35/android.jar"),
            "-o", otaFixtureUnsigned.get().asFile)
    }
}
val signOtaTestApk = tasks.register<Exec>("signOtaTestApk") {
    dependsOn(linkOtaTestApk, "validateSigningDebug")
    inputs.file(otaFixtureUnsigned)
    val signing = android.signingConfigs.getByName("debug")
    inputs.file(signing.storeFile!!)
    outputs.dir(otaFixtureAssets)
    doFirst {
        val output = otaFixtureAssets.get().asFile.resolve("ota-update.apk")
        output.parentFile.mkdirs()
        commandLine(otaFixtureSdk.get().asFile.resolve("build-tools/$otaFixtureBuildTools/apksigner"),
            "sign", "--ks", signing.storeFile!!, "--ks-key-alias", signing.keyAlias!!,
            "--ks-pass", "pass:${signing.storePassword}", "--key-pass", "pass:${signing.keyPassword}",
            "--out", output, otaFixtureUnsigned.get().asFile)
    }
}
androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(signOtaTestApk) { otaFixtureAssets }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.okhttp)
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)
    implementation(libs.androidx.media)
    implementation(libs.androidx.palette.ktx)

    // Instala el Baseline Profile (cuando exista) para compilar AOT los hot-paths de arranque.
    implementation(libs.androidx.profileinstaller)

    // Herramienta de detección de fugas de memoria para desarrollo
    debugImplementation(libs.leakcanary.android)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
