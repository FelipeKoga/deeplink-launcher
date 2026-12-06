plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvmToolchain(17)
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(projects.feature.home.impl)
            implementation(projects.feature.home.api)
            implementation(projects.feature.deeplink.impl)
            implementation(projects.feature.deeplink.api)
            implementation(projects.feature.deeplink.uiComponent)
            implementation(projects.library.analytics.api)
            implementation(projects.library.analytics.impl)
            implementation(projects.library.deviceBridge.api)
            implementation(projects.core.navigation)
            implementation(projects.core.coroutines)
            implementation(projects.core.database)
            implementation(projects.core.preferences)
            implementation(projects.core.uiEvent)

            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.sqldelight.jvm)
            implementation(libs.androidx.datastore.preferences.core)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(libs.compose.navigation)
            implementation(libs.kotlinx.immutable)
        }
    }
}

tasks.register<JavaExec>("runSpike") {
    val jvm = kotlin.jvm()
    val main = jvm.compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("dev.koga.deeplinklauncher.reflexspike.ReflexSpikeKt")
    standardInput = System.`in`
    systemProperty("java.awt.headless", "true")
    jvmArgs("-Djava.security.manager=allow")
    (project.findProperty("reflexOnly") as String?)?.let { systemProperty("reflex.only", it) }
    args = (project.findProperty("spikeArgs") as String?)?.split(" ") ?: emptyList()
}
