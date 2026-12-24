# Desktop-specific R8 (--classfile) rules appended to upstream app/proguard-rules.pro.
# Keeps tree-shaking/shrinking active while preventing interface collapsing / vertical class merging.

-dontobfuscate
-dontoptimize
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,SourceFile,LineNumberTable

# Desktop entry point & host classes
-keep class desktop.MainKt { public static void main(java.lang.String[]); }
-keep class desktop.** { *; }

# Desktop Android shims and runtime bridges
-keep class android.** { *; }
-keep class desktopand.** { *; }
-keep class org.json.** { *; }

# Desktop-only native/OCR/decoder bridges
-keep class eu.kanade.tachiyomi.data.ocr.** { *; }
-keep class tachiyomi.decoder.** { *; }

# Extension APIs loaded at runtime via dex2jvm
-keep class eu.kanade.tachiyomi.source.** { *; }
-keep class eu.kanade.tachiyomi.animesource.** { *; }
-keep class eu.kanade.tachiyomi.network.** { *; }
-keep class eu.kanade.tachiyomi.util.lang.** { *; }
-keep class eu.kanade.tachiyomi.util.system.** { *; }

# Desktop Compose / Skiko / MOKO / Voyager / SQLDelight / reflection targets
-keep class org.jetbrains.skia.** { *; }
-keep class org.jetbrains.skiko.** { *; }
-keep class dev.icerock.moko.** { *; }
-keep class cafe.adriel.voyager.** { *; }
-keep class app.cash.sqldelight.** { *; }
-keep class androidx.compose.runtime.tooling.** { *; }
-keep class androidx.activity.compose.ActivityResultLauncherHolder { *; }
-keep class androidx.activity.compose.ManagedActivityResultLauncher { *; }
-keep class **.R { *; }
-keep class **.R$* { *; }
-keep class com.davemorrissey.labs.subscaleview.** { *; }
-keepclassmembers class eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonRecyclerView {
    boolean heightSet;
}
-keep class androidx.preference.** { *; }
-keep class androidx.fragment.** { *; }
-keep class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class org.apache.batik.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.cef.** { *; }
-keep class me.friwi.jcefmaven.** { *; }

# Google Drive sync transitives & WorkManager workers (reflective constructors)
-keep class com.google.auth.** { *; }
-keep class io.opencensus.** { *; }
-keep class io.grpc.Context** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * implements java.sql.Driver { *; }

# Suppress warnings for Android-only / optional JVM classes absent on desktop
-dontwarn **
-dontnote **
