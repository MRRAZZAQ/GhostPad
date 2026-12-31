plugins {
    id("com.android.application")
}

android {
    namespace = "com.phonepad.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.phonepad.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "0.6.3"
    }

    sourceSets.named("main") {
        kotlin.srcDir("src/main/kotlin")
        kotlin.srcDir("../protocol/src/main/kotlin")
        kotlin.srcDir("../core/input/src/main/kotlin")
        kotlin.srcDir("../core/net/src/main/kotlin")
        kotlin.srcDir("../core/haptics/src/main/kotlin")
        kotlin.srcDir("../core/settings/src/main/kotlin")
    }
}
