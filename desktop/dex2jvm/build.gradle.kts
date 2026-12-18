// dex2jvm (Apache-2.0, https://github.com/kksimp/dex2jvm) built from the
// pinned git submodule in ../dex2jvm-src instead of shipping a vendored jar.
// Pure Java, no dependencies; compiled at --release 17 to match the app's
// bytecode target. Only src/main is built (bench/tests/tools stay out).
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

sourceSets {
    main {
        java.srcDir("../dex2jvm-src/src/main/java")
        resources.srcDir("../dex2jvm-src/src/main/resources")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
    options.encoding = "UTF-8"
}
