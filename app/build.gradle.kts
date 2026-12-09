plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.noithu.onetbot"
    compileSdk = 34

    defaultConfig {
        applicationId = "vn.noithu.onetbot"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "1.9"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // ký bằng khoá debug để cài thẳng được
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.all { it.systemProperty("shots", System.getProperty("shots") ?: "") } }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
