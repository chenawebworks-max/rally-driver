import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
    id("app.cash.paparazzi")
}

android {
    namespace = "net.akadventure.bendcast"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.akadventure.bendcast"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "1.2.0"
    }

    signingConfigs {
        create("release") {
            val props = Properties()
            val propsFile = rootProject.file("keystore.properties")
            if (propsFile.exists()) {
                propsFile.inputStream().use { props.load(it) }
            }
            fun signingValue(property: String, envName: String): String? {
                val fromFile = props.getProperty(property)
                val fromEnv = System.getenv(envName)
                return when {
                    !fromFile.isNullOrBlank() -> fromFile
                    !fromEnv.isNullOrBlank() -> fromEnv
                    else -> null
                }
            }
            val storePath = signingValue("storeFile", "BENDCAST_STORE_FILE") ?: "keystore/bendcast.jks"
            val store = rootProject.file(storePath)
            val storePass = signingValue("storePassword", "BENDCAST_STORE_PASSWORD")
            val alias = signingValue("keyAlias", "BENDCAST_KEY_ALIAS")
            val keyPass = signingValue("keyPassword", "BENDCAST_KEY_PASSWORD")
            if (store.exists() && storePass != null && alias != null && keyPass != null) {
                storeFile = store
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
