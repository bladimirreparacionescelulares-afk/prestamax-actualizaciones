import java.util.Properties

// Vitrina Pedidos para Android: la app de los clientes (la página /pedidos de la nube) dentro de su propio ícono.
// Es una "Trusted Web Activity": abre la página en Chrome a pantalla completa, sin barra de dirección. Si el celular no
// tiene un navegador que lo permita, la abre dentro de la app (PedidosWebActivity). Lo nuevo de la página llega solo:
// esta app casi nunca necesita una versión nueva.
plugins {
    id("com.android.application")
}

// La firma es la misma de Vitrina POS (los mismos secretos VITRINA_KEYSTORE_*): con ella el servidor publica su huella
// en /.well-known/assetlinks.json y Chrome quita la barra de dirección.
val releaseProps = Properties().apply {
    rootProject.file("release/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val ksFile: String? = System.getenv("VITRINA_KEYSTORE_FILE") ?: releaseProps.getProperty("storeFile")?.let { rootProject.file("release/$it").path }

android {
    namespace = "com.vitrinapos.pedidos"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vitrinapos.pedidos"
        minSdk = 23
        targetSdk = 35
        // Versión propia, aparte de la de Vitrina POS (AppInfo.kt). El flujo de GitHub la lee de aquí para la entrega
        // "pedidos-v<versión>": súbela solo cuando cambie algo de esta app (no de la página).
        // 1.0.2: los avisos de "Avísame en este celular" (permiso de notificaciones y su ícono).
        versionCode = 3
        versionName = "1.0.2"
    }
    signingConfigs {
        if (ksFile != null && file(ksFile).exists()) create("release") {
            storeFile = file(ksFile)
            storePassword = System.getenv("VITRINA_KEYSTORE_PASSWORD") ?: releaseProps.getProperty("storePassword")
            keyAlias = System.getenv("VITRINA_KEY_ALIAS") ?: releaseProps.getProperty("keyAlias") ?: "androiddebugkey"
            keyPassword = System.getenv("VITRINA_KEY_PASSWORD") ?: releaseProps.getProperty("keyPassword") ?: storePassword
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sin la firma propia (por ejemplo, en una compilación de prueba) se usa la de depuración.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Google: abre la página como Trusted Web Activity (pantalla de entrada, colores, enlaces). La 2.5.0 a propósito:
    // las 2.6 piden compilar con Android 16 (compileSdk 36) y un plugin de Android más nuevo que el del proyecto.
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.5.0")
    // "Usar mi ubicación": Chrome le pregunta la ubicación a la app (el permiso que el cliente le dio a Vitrina Pedidos)
    // en vez de pedírsela a Chrome. Sin esto, aunque la app tuviera el permiso, la página decía que no se pudo.
    implementation("com.google.androidbrowserhelper:locationdelegation:1.1.2")
    // FileProvider (la pantalla de entrada que se le pasa a Chrome y la foto de la cámara).
    implementation("androidx.core:core:1.13.1")
}
