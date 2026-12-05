import com.android.build.api.dsl.LibraryExtension
import mihon.buildlogic.configureCompose

plugins {
    id("com.android.library")

    id("mihon.code.lint")
}

// Public DSL type instead of the generated android {} accessor, which casts to the new-DSL
// implementation class and fails while android.newDsl=false.
extensions.configure<LibraryExtension> {
    configureCompose(this)
}
