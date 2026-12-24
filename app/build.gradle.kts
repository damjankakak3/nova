plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "hu.xtn.nova"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "hu.xtn.nova"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        resourceConfigurations += listOf("en", "hu")
    }

    signingConfigs {
        // Signed with the debug key unless a release key is configured in ~/.gradle/gradle.properties.
        providers.gradleProperty("nova.keystore").orNull?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("nova.keystorePassword").get()
                keyAlias = providers.gradleProperty("nova.keyAlias").get()
                keyPassword = providers.gradleProperty("nova.keyPassword").get()
            }
        }
    }

    lint {
        disable += "ProduceStateDoesNotAssignValue" // reports every use, also those that do assign
        disable += "GradleDependency"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures.compose = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions.jvmTarget = "17"
    packaging.resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    testOptions.unitTests.all { it.useJUnitPlatform() }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.core)
    implementation(libs.androidx.emojipicker)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.exifinterface)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.video)
    implementation(libs.coil.network)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.bundles.camerax)
    implementation(libs.webrtc)
    implementation(libs.zxing.core)

    testImplementation(libs.bundles.unit.test)
    testRuntimeOnly(libs.junit.engine)
}
