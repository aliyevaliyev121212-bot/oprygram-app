plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "app.oprygram"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.damongram.messenger"
        minSdk = 26
        targetSdk = 34
        versionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (findProperty("versionName") as String?) ?: "0.1.$versionCode"
        // Адрес сервера задаётся при сборке: -PserverUrl=https://api.example.com
        val serverUrl = (findProperty("serverUrl") as String?)?.takeIf { it.isNotBlank() } ?: "https://damongram.onrender.com"
        buildConfigField("String", "SERVER_URL", "\"${serverUrl.trimEnd('/')}\"")
        manifestPlaceholders["cleartext"] = "false"
        ndk {
            // Убираем x86_64 (эмуляторы), чтобы APK уверенно укладывался в лимит Telegram Bot API (50 МиБ)
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // Подпись релиза берётся из переменных окружения (секреты GitHub), в репозитории ключей нет
    val keystorePath = System.getenv("KEYSTORE_PATH")
    if (keystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            manifestPlaceholders["cleartext"] = "true" // чтобы можно было проверять сервер по http в отладке
        }
        release {
            isMinifyEnabled = false // включим на этапе стабилизации вместе с правилами R8 для TDLib
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

chaquopy {
    defaultConfig {
        version = "3.11"
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.compose.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.vm.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.serialization.json)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
}
