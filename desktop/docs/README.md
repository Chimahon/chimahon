# Chimahon Desktop — Documentation Index

Current architecture and reference documentation for the desktop port (`desktop/`).

## Quick start (fresh clone)

1. **Submodules:** clone with `--recursive`, or let `:desktop:app:buildNativeLibs` run `git submodule update --init --recursive` automatically against `.gitmodules`.
2. **Prerequisites:** JDK 17+ (`JAVA_HOME` with `jlink`), `cmake`, plus `ninja` or MinGW `g++`/`strip` on Windows (`gcc`/`clang`/`strip` on Linux).
3. **Build & run** from repo root:
   - Local fast loop: `spinel build :desktop:app "-Pchimahon.desktop=true"` / `spinel package :desktop:app --force --strip-natives "-Pchimahon.desktop=true"`
   - Gradle release: `./gradlew -Pchimahon.desktop=true :desktop:app:assembleDesktopRelease`
4. **Repo boundary:** keep desktop code under `desktop/` and `.github/workflows/`.

## Document map

| Doc | Contents |
|---|---|
| [handoff.md](handoff.md) | Repo layout, prerequisites, build/run commands, and runtime data layout. |
| [architecture.md](architecture.md) | Current desktop architecture: `desktop/` modules, `AndroidSqliteDriver`, `DesktopWorkManager`, Coil SPI / MOKO / View bridges, `dex2jvm` extension loading, `ResolveAndroidStubsTask`, `jlink` JRE, and native libraries. |
| [constraints.md](constraints.md) | Active project constraints and zero-upstream-edits doctrine. |
| [strategy.md](strategy.md) | Two-axis port strategy: compile upstream Kotlin + C++ under thin desktop leaves, plus in-process JVM / `.apk` (`dex2jvm`) extension loading. |
| [stub-registry.md](stub-registry.md) | Generated stubs, `desktopLibs` substitutions, bytecode linkage checks, and desktop runtime leaves. |
