plugins { alias(libs.plugins.android.library) }

android {
    namespace = "ru.teaform.speech"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 29 }
}
