plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.casero.punchin"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.casero.punchin"
        minSdk = 29
        targetSdk = 36
        versionCode = 4
        versionName = "1.3"
    }

    signingConfigs {
        create("casero") {
            storeFile = file("casero.keystore")
            storePassword = "punchcasero"
            keyAlias = "casero"
            keyPassword = "punchcasero"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("casero")
        }
        debug {
            signingConfig = signingConfigs.getByName("casero")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("de.sciss:jump3r:1.0.5")
}
