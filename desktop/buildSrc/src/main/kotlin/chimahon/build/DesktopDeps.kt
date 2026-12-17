package chimahon.build

import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.plugin.KotlinDependencyHandler
import java.io.File

/**
 * Resolves the sibling/upstream Mihon checkout used as shared source root.
 * Override with `-PmihonDir=...` or `CHIMAHON_MIHON_DIR`.
 */
fun Project.mihonDir(): File {
    val explicit = (findProperty("mihonDir") as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv("CHIMAHON_MIHON_DIR")?.takeIf { it.isNotBlank() }
    val dir = explicit?.let { File(it) } ?: rootProject.file("..")
    require(dir.isDirectory) { "Mihon source tree not found at ${dir.absolutePath}" }
    return dir
}

/**
 * Adds a non-transitive dependency from the desktop version catalog, targeting
 * either a plain JVM JAR (`"jar"`) or an Android AAR (`"aar"`, transformed to
 * its classes JAR by [AarToJar]).
 */
fun KotlinDependencyHandler.desktopJarImpl(
    dep: Provider<MinimalExternalModuleDependency>,
    ext: String = "jar",
) {
    val d = dep.get()
    implementation("${d.group}:${d.name}:${d.version}@$ext") { isTransitive = false }
}

/** Compile-only variant of [desktopJarImpl]. */
fun KotlinDependencyHandler.desktopJarCompileOnly(
    dep: Provider<MinimalExternalModuleDependency>,
    ext: String = "jar",
) {
    val d = dep.get()
    compileOnly("${d.group}:${d.name}:${d.version}@$ext") { isTransitive = false }
}
