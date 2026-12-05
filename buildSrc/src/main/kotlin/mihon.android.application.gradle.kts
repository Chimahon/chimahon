import com.android.build.api.dsl.ApplicationExtension
import mihon.buildlogic.AndroidConfig
import mihon.buildlogic.configureAndroid
import mihon.buildlogic.configureTest

plugins {
    id("com.android.application")

    id("mihon.code.lint")
}

// AGP 9 opt-out (android.builtInKotlin=false): applied imperatively because buildSrc accessor
// generation applies plugins{} entries without the root gradle.properties and AGP 9 rejects it there.
apply(plugin = "org.jetbrains.kotlin.android")

// Public DSL type instead of the generated android {} accessor (android.newDsl=false).
extensions.configure<ApplicationExtension> {
    defaultConfig.apply {
        targetSdk = AndroidConfig.TARGET_SDK
    }
    configureAndroid(this)
    configureTest()
}
