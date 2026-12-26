plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.elsauron.phoneisland"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.elsauron.phoneisland"
        minSdk = 26
        targetSdk = 33
        versionCode = 1
        versionName = "0.1.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
}
