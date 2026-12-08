import java.util.Properties

plugins {
    id("com.android.application")
}

// Secrets live in local.properties (git-ignored), never in source.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.spellc"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.spellc"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        buildConfigField("String", "GEMINI_API_KEY", "\"${localProps.getProperty("GEMINI_API_KEY", "")}\"")
    }

    buildFeatures {
        buildConfig = true
    }
}
