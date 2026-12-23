package chimahon.anki

import android.content.Context

/** An Anki backend (on desktop, Anki Desktop via AnkiConnect v6). */
data class AnkiApp(
    val packageName: String,
    val label: String,
) {
    val authority: String get() = "$packageName.flashcards"
    val readWritePermission: String get() = "$packageName.permission.READ_WRITE_DATABASE"
}

val KNOWN_ANKI_APPS = listOf(
    AnkiApp("com.ichi2.anki", "Anki Desktop (AnkiConnect)"),
)

/**
 * Desktop replacement for upstream AnkiAppSelection: checks AnkiConnect v6
 * reachability at http://127.0.0.1:8765 instead of Android PackageManager
 * ContentProvider lookup.
 */
object AnkiAppSelection {
    const val DEFAULT_PACKAGE = "com.ichi2.anki"

    @Volatile
    var packageName: String = DEFAULT_PACKAGE

    fun app(packageName: String = this.packageName): AnkiApp =
        KNOWN_ANKI_APPS.firstOrNull { it.packageName == packageName }
            ?: AnkiApp(packageName, "Anki Desktop (AnkiConnect)")

    fun isInstalled(context: Context, packageName: String = this.packageName): Boolean =
        AnkiDroidBridge(context, packageName).hasPermission()

    fun canRequestPermission(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") packageName: String = this.packageName,
    ): Boolean = true
}
