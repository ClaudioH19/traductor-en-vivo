plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.traductorenvivo"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.traductorenvivo"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.3-hito3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // x86_64 solo sirve para el emulador. Para un APK más liviano: -Pabis=arm64-v8a
        ndk { abiFilters += (findProperty("abis") as String? ?: "arm64-v8a,x86_64").split(",") }
    }

    signingConfigs {
        // Clave de depuración compartida, sin valor secreto: permite instalar una versión
        // nueva encima de la anterior aunque se haya compilado en otra máquina.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Interfaces de sherpa-onnx para C y C++: la app solo usa la de Kotlin.
    packaging { jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so") }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric descarga Android por su cuenta: mismo espejo que en settings.gradle.kts.
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.dependency.repo.id", "maven-central-google")
        }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.k2fsa.sherpa:sherpa-onnx:2.0.4@aar")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// Las pruebas en un Android emulado necesitan otra app que reproduzca audio.
tasks.matching { it.name == "connectedDebugAndroidTest" }.configureEach {
    dependsOn(":reproductor:installDebug")
}
