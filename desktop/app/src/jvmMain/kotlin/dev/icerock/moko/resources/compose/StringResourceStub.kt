package dev.icerock.moko.resources.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.icerock.moko.resources.StringResource
import dev.icerock.moko.resources.format

@Composable
fun stringResource(resource: StringResource, vararg args: Any): String {
    val context = LocalContext.current
    return runCatching {
        if (args.isEmpty()) {
            resource.getString(context)
        } else {
            resource.format(*args).toString(context)
        }
    }.getOrDefault("")
}
