package eu.kanade.tachiyomi.ui.dictionary.compose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * Represents an external app activity handling [Intent.ACTION_PROCESS_TEXT] for plain text.
 */
public data class ExternalTextAction(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: Drawable? = null,
)

private fun Context.hasActivityBase(): Boolean =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }.any { it is Activity }

/**
 * Returns exported external activities that advertise [Intent.ACTION_PROCESS_TEXT]
 * for plain text, excluding this app itself so menus never self-loop.
 */
public fun queryProcessTextActions(context: Context): List<ExternalTextAction> {
    val intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
    val pm = context.packageManager ?: return emptyList()
    val resolved = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }.getOrDefault(emptyList())

    return resolved
        .filter { info ->
            val activityInfo = info.activityInfo ?: return@filter false
            activityInfo.exported && activityInfo.packageName != context.packageName
        }
        .map { info ->
            val activityInfo = info.activityInfo
            val label = runCatching { info.loadLabel(pm).toString() }
                .getOrDefault("")
                .ifBlank { activityInfo.packageName }
            ExternalTextAction(
                label = label,
                packageName = activityInfo.packageName,
                activityName = activityInfo.name,
                icon = runCatching { info.loadIcon(pm) }.getOrNull(),
            )
        }
        .distinctBy { it.packageName to it.activityName }
}

public fun buildProcessTextIntent(
    action: ExternalTextAction,
    text: String,
    addNewTaskFlag: Boolean,
): Intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
    type = "text/plain"
    putExtra(Intent.EXTRA_PROCESS_TEXT, text)
    putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    setClassName(action.packageName, action.activityName)
    if (addNewTaskFlag) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

public fun launchProcessTextAction(context: Context, action: ExternalTextAction, text: String): Boolean {
    if (text.isBlank()) return false
    val intent = buildProcessTextIntent(
        action = action,
        text = text,
        addNewTaskFlag = !context.hasActivityBase(),
    )
    return runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

public fun launchShareText(context: Context, text: String): Boolean {
    if (text.isBlank()) return false
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(sendIntent, null).apply {
        if (!context.hasActivityBase()) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}
