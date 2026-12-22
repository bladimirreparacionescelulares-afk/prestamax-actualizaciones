rootProject.name = "VitrinaPOS"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":core")
include(":composeApp")
include(":server")
include(":usbserial")
include(":pedidosApp")
