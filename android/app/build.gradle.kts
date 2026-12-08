import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val signing = Properties().apply {
    val f = rootProject.file("signing.properties")   // written by tools/build_apk.sh (local key, never committed)
    if (f.isFile) f.inputStream().use { load(it) }
}

android {
    namespace = "id.jstars.port"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "id.jstars.port"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_STL=c++_static") }
        }
    }

    signingConfigs {
        create("local") {
            if (signing.getProperty("storeFile") != null) {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signing.getProperty("storeFile") != null) signingConfig = signingConfigs.getByName("local")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../../native/host/CMakeLists.txt")
            version = "3.22.1+"
        }
    }

    packaging {
        // libadrenotools loads its hook libraries from nativeLibraryDir: they must be extracted on install.
        jniLibs { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")   // the real org.json for JVM tests (android.jar has stubs only)
}
