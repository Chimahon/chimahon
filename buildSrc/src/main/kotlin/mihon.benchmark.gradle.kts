import com.android.build.api.dsl.TestExtension
import mihon.buildlogic.configureAndroid
import mihon.buildlogic.configureTest

plugins {
    id("com.android.test")

    id("mihon.code.lint")
}

// See mihon.android.application.gradle.kts (AGP 9 opt-outs).
apply(plugin = "org.jetbrains.kotlin.android")

extensions.configure<TestExtension> {
    configureAndroid(this)
    configureTest()
}
