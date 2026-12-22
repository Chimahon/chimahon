# Chimahon PC port — documentation index

Persistent handoff knowledge base for the desktop port (`feat/desktop` in `mihon-desktop`). Read [handoff.md](handoff.md) and [architecture.md](architecture.md) first; treat files marked ⚠ as historical pre-port audits superseded by the built tree.

## Quick start (fresh clone)

1. **Submodules:** clone with `--recursive`, or let `:apprun:buildNativeLibs` run `git submodule update --init --recursive` automatically against `.gitmodules` (`hoshidicts` plus the 9 `dictionary-renderer-core/third_party/*` C/C++ libraries).
2. **Prerequisites:** JDK 17+ (`JAVA_HOME` with `jlink`), `cmake`, plus `ninja` or MinGW `g++`/`strip` on Windows (`gcc`/`clang`/`strip` on Linux). Optional overrides: `-PmihonDir=<path>`, `-Pchimahon.cmake=<path>` (or `local.properties` `cmake.dir` / `sdk.dir`).
3. **Run & build** from `<repo-root>/desktop/`:
   - Quick UI smoke run: `./gradlew :apprun:desktopShow` (full launcher: `:apprun:desktopRun`)
   - Full bundle + bytecode link check: `./gradlew :apprun:prepareRelease :apprun:installDesktop :apprun:checkAndroidLinkage`
   - Release archive: `./gradlew :apprun:packageRelease` -> `desktop/apprun/build/release/chimahon-desktop.zip`
4. **Hard repo boundary:** never modify upstream Chimahon sources (`app/`, `chimahon/`, `domain/`, `data/`, etc.) — keep every desktop change under `desktop/`.

## Document map

| Doc | Contents |
|---|---|
| [handoff.md](handoff.md) | **Start here (2026-12-20):** repo layout, prerequisites, build/run commands, verified milestones, runtime data layout, and remaining backlog (backup round-trip + Google sign-in leaf, Anime playback click-through, Linux live smoke run, final-stage ProGuard). |
| [architecture.md](architecture.md) | **Current architecture as built (2026-12-20):** `desktop/` modules, `AndroidSqliteDriver`, `DesktopWorkManager`, Coil/MOKO/View bridges, direct JVM + `dex2jvm` extension loading, `:desktopand` + ASM linkage gate (`18,221` classes, `0` gaps), bundled `jlink` JRE + native libs (`238.20 MB`), Reader/Player activity parity + subtitle services, Manga details two-pane leaves, WebView/facade leaves, Novels/Word Audio/OCR/Anime status. |
| [constraints.md](constraints.md) | Hard project constraints (updated for bundled `jlink` + direct JVM extensions) and the **least-work / zero-upstream-edits** doctrine. |
| [strategy.md](strategy.md) | Two-axis port strategy: recompile upstream Kotlin + C++ verbatim under thin desktop leaves, plus in-process JVM/`.apk` (`dex2jvm`) extension execution. |
| [stub-registry.md](stub-registry.md) | Every generated stub, `desktopLibs` substitution, ASM bytecode check, and desktop Android runtime leaf (`:desktopand` + `apprun/src/jvmMain`). |
| [native-packages.md](native-packages.md) | Native C/C++ architecture (`desktop/native-build/CMakeLists.txt`, submodules, `dictionary_core`, `word_audio_jni`, `chimahon_screenai_jni`, plus `Chimahon/chimahon-local-models` `v2.9` OCR packs) above the original read-only source audit. |
| [test-results.md](test-results.md) | Chronological measured verification log (§1–§65): startup timing, downloads, Robolectric removal + `:desktopand` ASM gate, direct JVM + `dex2jvm` extensions, `jlink` sizing, Novels/Word Audio, live Paddle + Chrome ScreenAI `v2.9` dual-OCR, activity parity, player/Jimaku, novel lifecycle, Manga details two-pane + crash fixes, and backup/sync/Google/reader assessment. |
| [extension-gaps.md](extension-gaps.md) | ⚠ Historical TeaVM/Rhino transpiler spike audit (superseded by direct JVM extension loading + `dex2jvm`). |
| [module-audit.md](module-audit.md) | ⚠ Historical pre-port module/import audit (superseded by `architecture.md`). |
| [reader-deep.md](reader-deep.md) | ⚠ Historical pre-implementation reader inventory (superseded by `architecture.md`). |
| [reader-hybrid.md](reader-hybrid.md) | ⚠ Superseded Compose-shell reader design (`PagerViewer`/`WebtoonViewer`/SSIV now run verbatim via Skia `ViewHooks`). |
| [reader-port-methods.md](reader-port-methods.md) | ⚠ Historical pre-implementation reader porting trade-off matrix. |

## Repository paths

- Upstream Chimahon tree (kept clean; compiled directly via `mihonDir()`): `<repo-root>/` (`desktop/buildSrc` walks up automatically to the repo root; override via `-PmihonDir` or `CHIMAHON_MIHON_DIR`)
- Desktop Gradle build & docs: `<repo-root>/desktop/` (`:apprun`, `:desktopand`, `:native-build`, plus KMP wrappers `:domain`, `:data`, `:source-api`, `:core:*`, `:i18n*`, `:source-local`)
- Prepared standalone bundle: `<repo-root>/desktop/apprun/build/release/chimahon-desktop/` (synced to `<repo-root>/desktop/build/install/chimahon-desktop/` by `:apprun:installDesktop`)
- External OCR payload repo: `Chimahon/chimahon-local-models` (`v2.9` GitHub Releases for `paddle-ocr-<platform>.zip` + `screenai-<platform>.zip`)
