# Chimahon PC port — documentation index

Persistent knowledge base for the port. **Read the relevant doc before
re-investigating anything** — findings here are measured, not guessed.
Update docs when new facts are verified; don't duplicate them in chat.

| Doc | Contents |
|---|---|
| [constraints.md](constraints.md) | Hard user decisions + the least-work doctrine. Read first. |
| [strategy.md](strategy.md) | Overall port strategy: recompile Chimahon, JVM vs TeaVM extensions, native packages, packaging roadmap. |
| [architecture.md](architecture.md) | **Current design as built (2026-12-16):** `desktop/` layout, `AndroidSqliteDriver`, `DesktopWorkManager`, Coil/MOKO/View bridges, unpacked transpiler/Rhino host, direct `:desktopand` compile + ASM linkage gate (zero Robolectric), bundle footprint (`jlink`), and Novels/Anime/OCR/Lookup status. |
| [handoff.md](handoff.md) | **Current status & active plan (2026-12-16):** working directories, verified milestones (Plan 2 + Plan 1 extension bugs complete), open runtime choice (Direct JVM vs TeaVM), and cleanup/size/packaging plans. |
| [module-audit.md](module-audit.md) | Per-module build/Android-coupling audit + conversion order ⚠ (historical audit; built outcome in architecture.md & test-results.md). |
| [reader-deep.md](reader-deep.md) | Manga + novel reader internals, behaviour inventory, reuse/rewrite split ⚠ (pre-implementation analysis). |
| [reader-port-methods.md](reader-port-methods.md) | Reader libraries + no-touch porting methods ⚠ (pre-implementation analysis). |
| [reader-hybrid.md](reader-hybrid.md) | Reader hybrid design: verbatim core + real-viewer Skia host (superseded Compose-shell design retained as historical rationale). |
| [test-results.md](test-results.md) | Measured test & benchmark log (§1–§42): startup timing, chapter downloads, `kisslove` transpile, Robolectric removal + ASM linkage gate (`0` gaps across `18,093` classes), live More/Settings/ExtensionDetails/Reader verification, TeaVM `SIMPLE` vs `ADVANCED`, `jlink`/bundle size audit. |
| [stub-registry.md](stub-registry.md) | **Every stub and desktop runtime leaf, why it exists, ASM missing-API inventory, and cleanup backlog.** Rule: never stub what Gradle can resolve. |
| [native-packages.md](native-packages.md) | C++ packages (`native_epub` engine, dictionary renderer, hoshidicts, word audio, OCR): portability + desktop build plan ⚠. |
| [extension-gaps.md](extension-gaps.md) | Transpiler spike: stub inventory, patcher rules, host bridges, `keiyoushi/source/a/a` reflection finding, verified results, prioritized gaps. |
| `../work/spike-teavm/README.md` | Spike pipeline details, sizes, run logs |
| `../work/spike-transpiler/README.md` | On-device transpiler results |

Key paths:

- Chimahon source (upstream read-only base compiled directly via `mihonDir()`): `F:\sohil\github\mihon`
- Desktop Gradle project: `F:\sohil\github\pc-port\desktop\` (`:apprun`, `:desktopand`, thin desktop overlays/stubs)
- Standalone runnable build: `F:\sohil\github\pc-port\chimahon-desktop\` (`chimahon.bat` / `chimahon.sh`, unpacked `transpiler/`, installed by `:apprun:installDesktop`)
- Spike archives (historical): `F:\sohil\github\pc-port\work\`
- Reference clones (read-only, never base code): `F:\sohil\github\pc-port\refs\`
- Tools (Maven, ASM, GraalVM tarball): `F:\sohil\github\pc-port\tools\`
