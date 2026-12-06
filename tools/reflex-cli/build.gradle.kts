plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlinSerialization)
}

// Reflex CLI: drives the app's ViewModels headlessly over NDJSON (stdin/stdout) with fixtures at the
// OS edges. App shell for agents; must never depend on a :ui module or Compose UI.
kotlin {
    jvmToolchain(17)
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(projects.core.reflex)
            implementation(projects.core.navigation)
            implementation(projects.core.coroutines)
            implementation(projects.core.database)
            implementation(projects.core.preferences)
            implementation(projects.core.platform)
            implementation(projects.core.uiEvent)
            implementation(projects.feature.home.impl)
            implementation(projects.feature.deeplink.api)
            implementation(projects.feature.deeplink.impl)
            implementation(projects.library.analytics.api)
            implementation(projects.library.analytics.impl)
            implementation(projects.library.deviceBridge.api)

            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
            // Dispatchers.setMain: the CLI owns a single "UI" thread for the ViewModels.
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotlinx.serialization.json)
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.junit)
        }
    }
}

val reflexJvmArgs = listOf("-Djava.awt.headless=true", "-Djava.security.manager=allow")

tasks.withType<Test>().configureEach {
    jvmArgs(reflexJvmArgs)
}

tasks.register<JavaExec>("run") {
    group = "application"
    description = "Starts the Reflex CLI. Send NDJSON commands on stdin."
    val main = kotlin.jvm().compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("dev.koga.deeplinklauncher.reflexcli.ReflexCliKt")
    standardInput = System.`in`
    jvmArgs(reflexJvmArgs)
}
