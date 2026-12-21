package androidx.compose.ui.window

/**
 * Desktop shim: Android's DialogProperties has `decorFitsSystemWindows`; the
 * desktop dialog host has no system bars. Factory shadows the constructor.
 */
fun DialogProperties(
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    usePlatformDefaultWidth: Boolean = true,
    decorFitsSystemWindows: Boolean = true,
): DialogProperties = DialogProperties(
    dismissOnBackPress = dismissOnBackPress,
    dismissOnClickOutside = dismissOnClickOutside,
    usePlatformDefaultWidth = usePlatformDefaultWidth,
)
