package chimahon.player

internal enum class SingleTapAction {
    ShowControls,
    HideControls,
    TogglePause,
    None,
}

internal fun resolveSingleTapAction(
    controlsShown: Boolean,
    controlsLocked: Boolean,
    controlsOnLongTapOnly: Boolean,
    singleTapToPause: Boolean = false,
): SingleTapAction = when {
    controlsLocked -> if (controlsShown) SingleTapAction.HideControls else SingleTapAction.ShowControls
    controlsOnLongTapOnly -> if (controlsShown) SingleTapAction.HideControls else SingleTapAction.None
    singleTapToPause -> SingleTapAction.TogglePause
    controlsShown -> SingleTapAction.HideControls
    else -> SingleTapAction.ShowControls
}
