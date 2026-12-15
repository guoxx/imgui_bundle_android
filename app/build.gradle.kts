plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

val pythonVersionProp = (findProperty("pythonVersion") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: "3.13"

val buildPythonProp = (findProperty("buildPython") as String?)
    ?.takeIf { it.isNotBlank() }

android {
    namespace = "com.imguibundle.androiddemo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.imguibundle.androiddemo"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

chaquopy {
    defaultConfig {
        version = pythonVersionProp

        if (buildPythonProp != null) {
            buildPython(buildPythonProp)
        }

        pip {
            options("--find-links", file("wheels").absolutePath)
            options("--only-binary=:all:")
            install("imgui-bundle")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")

    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
}
