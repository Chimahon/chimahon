package chimahon.player

internal enum class SingleTapAction {
    ShowControls,
    HideControls,
    None,
}

internal fun resolveSingleTapAction(
    controlsShown: Boolean,
    controlsLocked: Boolean,
    controlsOnLongTapOnly: Boolean,
): SingleTapAction = when {
    controlsShown -> SingleTapAction.HideControls
    controlsLocked -> SingleTapAction.ShowControls
    controlsOnLongTapOnly -> SingleTapAction.None
    else -> SingleTapAction.ShowControls
}
