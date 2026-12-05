import com.android.build.api.dsl.ApplicationExtension
import mihon.buildlogic.configureCompose

plugins {
    id("com.android.application")

    id("mihon.code.lint")
}

// See mihon.android.application.gradle.kts (AGP 9 opt-outs).
apply(plugin = "org.jetbrains.kotlin.android")

extensions.configure<ApplicationExtension> {
    configureCompose(this)
}
