import com.android.build.api.dsl.LibraryExtension
import mihon.buildlogic.configureAndroid
import mihon.buildlogic.configureTest

plugins {
    id("com.android.library")

    id("mihon.code.lint")
}

// See mihon.library.compose.gradle.kts (public DSL type while android.newDsl=false).
extensions.configure<LibraryExtension> {
    configureAndroid(this)
    configureTest()
}
