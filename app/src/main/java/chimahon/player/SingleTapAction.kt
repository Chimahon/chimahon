package chimahon.player

internal enum class SingleTapAction {
    ShowControls,
    HideControls,
    None,
}

internal fun resolveSingleTapAction(
    controlsShown: Boolean,
    controlsOnLongTapOnly: Boolean,
): SingleTapAction = when {
    controlsShown -> SingleTapAction.HideControls
    controlsOnLongTapOnly -> SingleTapAction.None
    else -> SingleTapAction.ShowControls
}
