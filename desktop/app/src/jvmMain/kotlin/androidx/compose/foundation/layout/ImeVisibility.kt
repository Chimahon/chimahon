package androidx.compose.foundation.layout

/** Desktop shim: IME visibility (Android-only). Desktop has no soft keyboard. */
val WindowInsets.Companion.isImeVisible: Boolean
    get() = false
