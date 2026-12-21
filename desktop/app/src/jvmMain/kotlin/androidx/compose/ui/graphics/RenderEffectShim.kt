package androidx.compose.ui.graphics

/** Desktop shim: Android RenderEffect bridge. Desktop drops the effect. */
fun android.graphics.RenderEffect.asComposeRenderEffect(): RenderEffect? = null
