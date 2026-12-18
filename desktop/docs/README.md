# Chimahon PC port — documentation index

Persistent knowledge base for the port. **Read the relevant doc before
re-investigating anything** — findings here are measured, not guessed.
Update docs when new facts are verified; don't duplicate them in chat.

| Doc | Contents |
|---|---|
| [constraints.md](constraints.md) | Hard user decisions + the least-work doctrine. Read first. |
| [strategy.md](strategy.md) | Overall port strategy: recompile Chimahon, JVM vs TeaVM extensions, native packages, packaging roadmap. |
| [architecture.md](architecture.md) | **Current design as built (2026-12-18):** `desktop/` layout, `AndroidSqliteDriver`, `DesktopWorkManager`, Coil/MOKO/View bridges, direct JVM + `dex2jvm` extension loading, direct `:desktopand` compile + ASM linkage gate, bundled `jlink` JRE + native DLLs, and Novels/Anime/OCR/Lookup status. |
| [handoff.md](handoff.md) | **Current status & active plan (2026-12-18):** working directories, verified milestones (Direct JVM extensions, `:desktopand`, single-repo `feat/desktop` migration, Novels/Word Audio, Paddle + ScreenAI `v2.9` live OCR), and final-stage ProGuard plan. |
| [module-audit.md](module-audit.md) | Per-module build/Android-coupling audit + conversion order ⚠ (historical audit; built outcome in architecture.md & test-results.md). |
| [reader-deep.md](reader-deep.md) | Manga + novel reader internals, behaviour inventory, reuse/rewrite split ⚠ (pre-implementation analysis). |
| [reader-port-methods.md](reader-port-methods.md) | Reader libraries + no-touch porting methods ⚠ (pre-implementation analysis). |
| [reader-hybrid.md](reader-hybrid.md) | Reader hybrid design: verbatim core + real-viewer Skia host (superseded Compose-shell design retained as historical rationale). |
| [test-results.md](test-results.md) | Measured test & benchmark log (§1–§57): startup timing, chapter downloads, Robolectric removal + ASM linkage gate (`0` gaps), direct JVM + `dex2jvm` extensions, `jlink` sizing, Novels/Word Audio, and live Paddle + Chrome ScreenAI `v2.9` dual-OCR verification. |
| [stub-registry.md](stub-registry.md) | **Every stub and desktop runtime leaf, why it exists, ASM missing-API inventory, and cleanup backlog.** Rule: never stub what Gradle can resolve. |
| [native-packages.md](native-packages.md) | C++ packages (`native_epub` engine, dictionary renderer, hoshidicts, word audio, OCR): portability + desktop build status. |
| [extension-gaps.md](extension-gaps.md) | Historical transpiler spike notes (superseded by direct JVM extension loading + `dex2jvm`). |

Key paths:

- Repository root (upstream Chimahon untouched; compiled directly via `mihonDir()`): `F:\sohil\github\mihon-desktop`
- Desktop Gradle project: `F:\sohil\github\mihon-desktop\desktop\` (`:apprun`, `:desktopand`, `:native-build`)
- Standalone runnable build: `F:\sohil\github\mihon-desktop\desktop\apprun\build\release\chimahon-desktop\` (`chimahon.bat` / `chimahon.sh`, synced to `desktop\build\install\chimahon-desktop\` via `:apprun:installDesktop`)
