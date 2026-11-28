plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Número da versão: no GitHub Actions vem do número da execução (-PciVersionCode=N).
val ciVersionCode = (project.findProperty("ciVersionCode") as String?)?.toIntOrNull() ?: 1

// Chave de assinatura fixa (opcional), fornecida pelo workflow via variáveis de ambiente.
val signingStoreFile = System.getenv("SIGNING_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.tvbox.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tvbox.launcher"
        minSdk = 26
        targetSdk = 34
        versionCode = ciVersionCode
        versionName = "1.0.$ciVersionCode"
    }

    signingConfigs {
        if (signingStoreFile != null) {
            create("fixed") {
                storeFile = signingStoreFile
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Usa a chave fixa quando existir; senão, a chave de debug (instalação direta).
            signingConfig = if (signingStoreFile != null) {
                signingConfigs.getByName("fixed")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            if (signingStoreFile != null) signingConfig = signingConfigs.getByName("fixed")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // Servidor HTTP + WebSocket leve na mesma porta (8080)
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.nanohttpd:nanohttpd-websocket:2.3.1")

    // Libera acesso à API oculta IWindowManager (wm size / wm density) no Android 9+
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
}
