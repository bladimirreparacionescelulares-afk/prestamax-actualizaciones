// Controladores USB-serie para Android (usb-serial-for-android v3.8.1, licencia MIT): leen la báscula
// conectada a la caja por cable OTG. Copiados aquí porque jitpack no siempre está disponible al compilar.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.hoho.android.usbserial"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.8.0")
}
