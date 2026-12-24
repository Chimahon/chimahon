// Desktop Android runtime leaf: the smallest android.* implementation needed to
// run real Chimahon Compose screens on the JVM. Product grows this module.
plugins {
    `java-library`
}

dependencies {
    // Skia backing for android.graphics leaves (same version Compose Desktop ships).
    implementation(desktopLibs.skikoAwt)
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.21")
    api(desktopLibs.kxml2)
    implementation(desktopLibs.mp3spi) {
        exclude(group = "junit", module = "junit")
    }
    implementation(desktopLibs.vorbisspi) {
        exclude(group = "junit", module = "junit")
    }
    implementation(desktopLibs.concentus)
    implementation(desktopLibs.pdfbox)
    implementation(desktopLibs.okhttpJvm)
    // Pages are drawn by OffscreenBrowser instead of JCEF's OpenGL canvas.
    implementation(desktopLibs.jcef) {
        exclude(module = "jogl-all")
        exclude(module = "gluegen-rt")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Compile-time Android framework API jar: exposes desktopand/*, android/*, and
// org/json/* directly to desktop modules (replacing org.robolectric:android-all)
// while excluding runtime-only androidx/* and tachiyomi/* overrides so they do
// not shadow full AndroidX/decoder AAR signatures at compile time.
val apiJar by tasks.registering(Jar::class) {
    archiveClassifier.set("api")
    from(sourceSets.main.get().output) {
        exclude("androidx/**", "tachiyomi/**")
    }
}

val bridgeApiElements by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add("bridgeApiElements", apiJar)
}
