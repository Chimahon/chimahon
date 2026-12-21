package androidx.core.net

import android.net.Uri

// Desktop test shim: androidx.core.content String.toUri equivalent.
fun String.toUri(): Uri = Uri.parse(this)
