import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

val releaseSigningPropertiesPath =
    providers.gradleProperty("seliaSheetsKeystoreProperties").orNull
        ?: providers.environmentVariable("SELIA_SHEETS_KEYSTORE_PROPERTIES").orNull
        ?: providers.environmentVariable("SELIADOCS_KEYSTORE_PROPERTIES").orNull
val releaseSigningProperties =
    releaseSigningPropertiesPath?.let { path ->
        val propertiesFile = file(path)
        require(propertiesFile.isFile) { "SeliaSheets signing properties file not found: $path" }
        Properties().apply { propertiesFile.inputStream().use(::load) }
    }

plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
}

val distributionChannel = providers.gradleProperty("distributionChannel").orNull
require(distributionChannel == null || distributionChannel in setOf("play", "github")) {
    "distributionChannel must be play or github"
}

android {
    ndkVersion = "28.2.13676358"
    namespace = "com.majkeylab.seliadocs"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.majkeylab.seliadocs"
        minSdk = 29
        targetSdk = 37
        versionCode = 37
        versionName = "0.13.1"
        testInstrumentationRunner = "com.majkeylab.seliadocs.SeliaSheetsTestRunner"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        buildConfigField("boolean", "EXTERNAL_DONATIONS_ENABLED", (distributionChannel == "github").toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (releaseSigningProperties != null) {
            create("release") {
                storeFile = file(requireNotNull(releaseSigningProperties.getProperty("storeFile")))
                storePassword = requireNotNull(releaseSigningProperties.getProperty("storePassword"))
                keyAlias = requireNotNull(releaseSigningProperties.getProperty("keyAlias"))
                keyPassword = requireNotNull(releaseSigningProperties.getProperty("keyPassword"))
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "EXTERNAL_DONATIONS_ENABLED", (distributionChannel != "play").toString())
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "SeliaSheets Debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
}

tasks.matching { it.name == "packageReleaseBundle" }.configureEach {
    val githubChannel = distributionChannel == "github"
    doFirst { check(!githubChannel) { "Google Play bundles must use distributionChannel=play" } }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val inkVersion = "1.1.0-alpha14"

val bloodJni = layout.buildDirectory.dir("generated/blood/jniLibs")
val ndkHome = androidComponents.sdkComponents.ndkDirectory
val buildBlood = tasks.register<Exec>("buildBlood") {
    val script = rootProject.file("tools/build-blood.py")
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    inputs.file(script)
    inputs.files(rootProject.fileTree("blood") { include("*.blood", "*.c", "*.h") })
    inputs.property("ndkVersion", android.ndkVersion)
    outputs.dir(bloodJni)
    commandLine(python, script, "seliaink", ndkHome.get(), bloodJni.get())
}
android.sourceSets.getByName("main").jniLibs.directories.add(bloodJni.get().asFile.absolutePath)
tasks.named("preBuild") { dependsOn(buildBlood) }

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.ink:ink-authoring:$inkVersion")
    implementation("androidx.ink:ink-brush:$inkVersion")
    implementation("androidx.ink:ink-geometry:$inkVersion")
    implementation("androidx.ink:ink-rendering:$inkVersion")
    implementation("androidx.ink:ink-storage:$inkVersion")
    implementation("androidx.ink:ink-strokes:$inkVersion")
    implementation("androidx.input:input-motionprediction:1.0.0")
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1") {
        because("ML Kit's OkHttp 3.12.1 is affected by CVE-2021-0341")
    }
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.compose.ui:ui:1.12.1")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    ksp("androidx.room:room-compiler:2.8.5")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.room:room-testing:2.8.5")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.12.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.1")
    debugImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0") {
        because("Room migration tests need the serialization 1.8 ABI in the target APK")
    }
}
