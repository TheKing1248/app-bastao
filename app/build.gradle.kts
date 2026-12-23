plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.com.bastao"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.bastao"
        minSdk = 23
        targetSdk = 36
        versionCode = 16
        versionName = "0.12.1"
    }
    signingConfigs {
        // Chave de teste fixa: um APK novo atualiza o anterior sem desinstalar.
        // Para publicar na Play Store, crie uma chave própria e não a guarde aqui.
        getByName("debug") { storeFile = file("debug.keystore") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core:1.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // no celular, o Android já traz
}
