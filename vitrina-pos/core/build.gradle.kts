import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Núcleo de Vitrina POS: reglas del negocio, base de datos, red, facturación electrónica y actualizaciones.
// Lo usan la app (Android, Windows, Mac) y, desde la 2.0, el servidor en la nube. No tiene pantallas.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.library")
    id("app.cash.sqldelight")
}

// Llaves públicas con las que la app revisa la firma de sus actualizaciones (S6, fase 3 de seguridad). Salen del archivo
// llaves-de-actualizacion.txt (una por línea) y de la variable VITRINA_FIRMA_APPS_PUB (la pone la publicación desde la
// variable de GitHub del mismo nombre). No son secretas. Sin ninguna, la app revisa solo la huella, como antes.
val updateKeys: List<String> = run {
    val fromFile = file("llaves-de-actualizacion.txt").takeIf { it.isFile }?.readLines().orEmpty()
    val fromEnv = System.getenv("VITRINA_FIRMA_APPS_PUB").orEmpty().split(',', ' ', '\n')
    (fromFile + fromEnv).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.distinct().onEach {
        require(Regex("[A-Za-z0-9+/=]{80,400}").matches(it)) { "Llave de actualización con formato raro: revisa llaves-de-actualizacion.txt o VITRINA_FIRMA_APPS_PUB" }
    }
}
val updateKeysDir: File = layout.buildDirectory.dir("generated/llaves/kotlin").get().asFile
run {
    val f = File(updateKeysDir, "com/vitrinapos/data/UpdateKeys.kt")
    val text = "package com.vitrinapos.data\n\n/** Generado por core/build.gradle.kts: llaves públicas de la firma de las actualizaciones. */\n" +
        "object UpdateKeys {\n    val KEYS: List<String> = listOf(" + updateKeys.joinToString(", ") { "\"$it\"" } + ")\n}\n"
    if (!f.isFile || f.readText() != text) { f.parentFile.mkdirs(); f.writeText(text) }
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain { kotlin.srcDir(updateKeysDir) }
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            api("app.cash.sqldelight:runtime:2.0.2")
            api("app.cash.sqldelight:coroutines-extensions:2.0.2")
            // Códigos QR y de barras (Java puro)
            api("com.google.zxing:core:3.5.3")
            // Estado observable de los estados del taller (solo el runtime, sin pantallas)
            api("org.jetbrains.compose.runtime:runtime:1.7.3")
        }
        // Computadora y servidor: el controlador de SQLite con conexiones reutilizables (2.7e).
        jvmMain.dependencies {
            api("app.cash.sqldelight:sqlite-driver:2.0.2")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            // Solo en las pruebas: PDF de reportes de inventario hechos a mano para leerlos sin librerías.
            implementation("org.apache.pdfbox:pdfbox:3.0.3")
            // Solo en las pruebas: el mismo lector de certificados .p12 que lleva la app de Android (Android 8–11).
            implementation("org.bouncycastle:bcprov-jdk18on:1.87")
        }
    }
}

sqldelight {
    databases {
        create("VitrinaDb") {
            packageName.set("com.vitrinapos.db")
        }
    }
}

android {
    namespace = "com.vitrinapos.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
