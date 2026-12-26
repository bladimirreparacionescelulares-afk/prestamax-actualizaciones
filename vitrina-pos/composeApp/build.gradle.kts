import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("org.jetbrains.compose")
    id("com.android.application")
}

// La versión se escribe en un solo lugar: core/src/commonMain/kotlin/com/vitrinapos/AppInfo.kt
val appInfo = rootProject.file("core/src/commonMain/kotlin/com/vitrinapos/AppInfo.kt").readText()
val appVersionName = Regex("VERSION = \"([^\"]+)\"").find(appInfo)!!.groupValues[1]
val releaseProps = Properties().apply {
    rootProject.file("release/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val ksFile: String? = System.getenv("VITRINA_KEYSTORE_FILE") ?: releaseProps.getProperty("storeFile")?.let { rootProject.file("release/$it").path }
val appVersionCode = Regex("BUILD = (\\d+)").find(appInfo)!!.groupValues[1].toInt()

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        val desktopMain by getting

        commonMain.dependencies {
            implementation(project(":core"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            implementation("app.cash.sqldelight:coroutines-extensions:2.0.2")
            // Códigos QR y de barras (Java puro: funciona en Android y en Windows)
            implementation("com.google.zxing:core:3.5.3")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.core:core-ktx:1.13.1")
            implementation("androidx.exifinterface:exifinterface:1.3.7")
            implementation("app.cash.sqldelight:android-driver:2.0.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
            implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
            // Escáner continuo con la cámara
            implementation("androidx.camera:camera-camera2:1.3.4")
            implementation("androidx.camera:camera-lifecycle:1.3.4")
            implementation("androidx.camera:camera-view:1.3.4")
            implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
            // Lector de certificados .p12 modernos (AES/PBES2) que Android 8–11 no abre solo
            implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
            // Báscula conectada a la caja (1.69): controladores USB-serie (cable OTG).
            implementation(project(":usbserial"))
        }
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation("app.cash.sqldelight:sqlite-driver:2.0.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
            implementation("org.apache.pdfbox:pdfbox:3.0.3")
            // Tema (2.5): leer el modo oscuro de Windows y oscurecer la barra de título.
            implementation("net.java.dev.jna:jna-platform:5.14.0")
            // Báscula conectada a la caja (1.69): puertos serie / USB-serie en Windows y Mac.
            implementation("com.fazecast:jSerialComm:2.11.0")
            // Báscula USB directa (HID, "báscula de punto de venta") en Windows, Mac y Linux. Trae hidapi adentro;
            // usa la misma JNA de arriba (sin esto pediría "la más nueva" y cambiaría sola).
            implementation("org.hid4java:hid4java:0.8.0") { exclude(group = "net.java.dev.jna", module = "jna") }
            // Modo ponchador (60): la webcam de la computadora (foto de cada marca y lectura del carnet con QR).
            implementation("com.github.sarxos:webcam-capture:0.3.12")
            // Impresora de tickets por USB directo en la Mac (sin instalarla en el sistema). usb4java (licencia MIT) trae
            // libusb (LGPL 2.1) dentro de su librería nativa, que va aparte y se puede cambiar. Solo las de la Mac: en
            // Windows se imprime por la impresora instalada (el USB directo ahí pide cambiar el controlador).
            implementation("org.usb4java:usb4java:1.3.0") { exclude(group = "org.usb4java", module = "libusb4java") }
            runtimeOnly("org.usb4java:libusb4java:1.3.0:darwin-x86-64")
        }
        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.uiTestJUnit4)
                implementation("com.google.zxing:javase:3.5.3")
            }
        }
    }
}

// La librería USB para las Mac con Apple (M1 en adelante): usb4java no la publica, así que se toma la de
// usb4java-native-libraries (licencia Apache 2.0, la misma librería con libusb adentro, para macOS 12 o más nuevo) y se
// pone donde usb4java la busca (org/usb4java/darwin-aarch64).
val usbNativesArm: Configuration by configurations.creating { isTransitive = false }
dependencies { usbNativesArm("io.github.dsheirer:usb4java-native-libraries:1.3.3") }
val extractUsbNatives by tasks.registering(Sync::class) {
    from({ zipTree(usbNativesArm.singleFile) }) {
        include("org/usb4java/darwin-legacy-aarch64/libusb4java.dylib")
        eachFile { path = "org/usb4java/darwin-aarch64/libusb4java.dylib" }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/usbNatives"))
}
kotlin.sourceSets.getByName("desktopMain").resources.srcDir(extractUsbNatives)

android {
    namespace = "com.vitrinapos"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vitrinapos.app"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
    // Firma propia de la app (la misma siempre: sin ella Android no acepta las actualizaciones).
    // Local: release/keystore.properties (no se sube al repositorio). En GitHub: secretos VITRINA_KEYSTORE_*.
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

compose.desktop {
    application {
        mainClass = "com.vitrinapos.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg)
            packageName = "Vitrina POS"
            packageVersion = appVersionName
            description = "Punto de venta con catálogo por fotos"
            vendor = "Vitrina POS"
            modules("java.sql", "java.desktop")
            windows {
                iconFile.set(project.file("icons/vitrina-pos.ico"))
                menu = true
                shortcut = true
                dirChooser = true
                menuGroup = "Vitrina POS"
                upgradeUuid = "7d8a2b0e-4c1f-4a8e-9a2d-3f1b6c5e9a10"
                // Se instala para toda la computadora (perUserInstall queda en false a propósito): las cajas ya instaladas
                // lo están así, y un instalador "solo para este usuario" no reemplazaría esa instalación sino que pondría
                // una segunda al lado (Windows no actualiza entre los dos tipos). Por eso la actualización pide permiso
                // de administrador; la app solo se cierra cuando el instalador ya está abierto.
            }
            macOS {
                iconFile.set(project.file("icons/vitrina-pos.icns"))
                bundleID = "com.vitrinapos.app"
                appCategory = "public.app-category.business"
                // macOS exige que la versión empiece en 1 o más (1.10.1 está bien).
                packageVersion = appVersionName
                // Sin este texto macOS nunca le da la cámara a la app (el ponchador decía "La cámara no está disponible"
                // aunque la Mac tenga cámara). Con él, la primera vez macOS pregunta si la deja usar.
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSCameraUsageDescription</key>
                        <string>Vitrina POS usa la cámara en el ponchador: toma la foto de cada marca de entrada y salida y lee el carnet con QR.</string>
                    """.trimIndent()
                }
            }
        }
    }
}

// Capturas de pantalla: ./gradlew :composeApp:desktopTest -Dscreenshots=/ruta/carpeta
tasks.withType<Test>().configureEach {
    // En GitHub se ve el motivo exacto de una prueba que falla.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; events("failed") }
    systemProperty("vitrina.noUpdates", "true")
    // Las pruebas de pantalla dibujan con Skia (memoria fuera del heap) y se acumula de una clase a otra: con todas en
    // una sola JVM, el sistema la mataba por memoria (código 137). Un heap acotado y una JVM nueva cada tanto lo evitan.
    maxHeapSize = "2g"
    forkEvery = 30
    System.getProperty("screenshots")?.let { systemProperty("screenshots", it) }
    // Prueba de la app con un servidor de la nube corriendo: -DcloudUrl=http://127.0.0.1:8080
    System.getProperty("cloudUrl")?.let { systemProperty("cloudUrl", it) }
    // Capturas de la Guía de uso: -Dguia=.../server/src/main/resources/guia/capturas (ver el README de esa carpeta).
    listOf("phoneCode", "phonePort", "labeldebug", "fiscalOut", "dgiiLive", "logo", "carga", "guia", "guia.solo", "ponchador.solo", "ecfcompra.solo", "basculaenvio.solo").forEach { k -> System.getProperty(k)?.let { systemProperty(k, it) } }
    outputs.upToDateWhen { System.getProperty("screenshots") == null && System.getProperty("phoneCode") == null && System.getProperty("dgiiLive") == null && System.getProperty("carga") == null && System.getProperty("guia") == null }
}
