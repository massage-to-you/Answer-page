plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.massage_to_you.answersite"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.massage_to_you.answersite"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
