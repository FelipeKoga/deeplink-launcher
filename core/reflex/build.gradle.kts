plugins {
    alias(libs.plugins.deeplinkLauncher.multiplatform)
    alias(libs.plugins.kotlinSerialization)
}

// Reflex runtime: introspection contract shared by every feature impl, plus the headless session
// used by the CLI and behavior tests. Must never depend on Compose UI.
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.navigation)
            api(libs.androidx.lifecycle.viewmodel)
            api(libs.kotlinx.serialization.json)
            api(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
