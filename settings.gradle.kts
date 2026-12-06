@file:Suppress("UnstableApiUsage")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}


include(
    ":androidApp",
    ":desktopApp",
    ":feature:home:api",
    ":feature:home:impl",
    ":feature:deeplink:api",
    ":feature:deeplink:impl",
    ":feature:deeplink:ui-component",
    ":feature:data-transfer:api",
    ":feature:data-transfer:impl",
    ":feature:settings:api",
    ":feature:settings:impl",
    ":library:device-bridge:api",
    ":library:device-bridge:impl",
    ":library:purchase:api",
    ":library:purchase:impl",
    ":library:analytics:api",
    ":library:analytics:impl",
    ":core:file",
    ":core:date",
    ":core:resources",
    ":core:navigation",
    ":core:designsystem",
    ":core:database",
    ":core:preferences",
    ":core:platform",
    ":core:coroutines",
    ":core:ui",
    ":core:ui-event",
    ":core:reflex",
    ":shared",
    ":baselineprofile",
    ":tools:reflex-cli"
)
