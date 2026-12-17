# Constraints and doctrine

## Hard constraints (user decisions)

1. **No JRE/JDK in the shipped product.** No bundled Java runtime, no
   `jpackage` JVM app. (Dev machine may use Java; user PCs must not need it.)
   *2026-12-16 note:* Compose Desktop runs on JVM 17, so requiring user-installed
   Java pushes bundling/size questions: a trimmed Zulu 17 `jlink` runtime measures
   `43.78 MB` raw / `29.87 MB` zip ([test-results.md](test-results.md) §41), and
   running on JVM enables dropping the `32.46 MB` TeaVM+Rhino transpiler layer in
   favor of direct `URLClassLoader` extension loading ([strategy.md](strategy.md)).
2. **No external server/process.** No Suwayomi-Server sidecar, no emulator,
   no WSA. Everything on-device in our own product.
3. **Chimahon is the only app-code base.** Reuse/recompile Chimahon's code
   (`F:\sohil\github\mihon`). Other projects (Zoukan, Alvif, Suwayomi,
   NanoYomi, Kagami, …) are **reference only** — never used as base, never
   copy their app code.
4. **Extensions are black boxes.** Take published Keiyoushi JARs as-is;
   never recompile from Keiyoushi source. Transpile on-device at
   install/use time.
5. **Storage is scarce.** Avoid multi-GB downloads/installs on the dev
   machine (VS BuildTools ~several GB was rejected). Prefer what's already
   installed (WSL Ubuntu+gcc, GitHub Actions runners, cached Maven jars).
   Delete duplicate tool copies; keep at most one archive per tool.
6. **Small product footprint.** Native transpiler 34.8 MB raw / 13.9 MB
   gzipped; extension modules ~365–434 KB gzipped at ADVANCED. Embedded
   JS host is Rhino 1.9.3 (single 1.7 MB jar, no native runtime); GraalJS
   (~62 MB) and Wasmtime (15–30 MB) are rejected for size.

## Least-work doctrine (applies to every task)

> **The more things rewritten (especially by AI), the worse it gets.**
> Behaviour drift compounds. Every rewrite is a liability; every verbatim
> reuse is an asset.

Ordered preference for any piece of functionality:

1. **Reuse Chimahon code unedited** — recompile it as-is (proven:
   `chimahon-cf` module = Chimahon CF interceptor trio, hash-verified
   byte-identical, compiled against real OkHttp). If it compiles with only
   build-file changes, stop there.
2. **Reuse Chimahon code with platform-leaf swaps only** — replace Android
   platform surface (Context, WebView, SQLite driver, file access) behind
   the same APIs; logic files untouched. Shim techniques that avoid editing
   call sites (e.g. desktop `LocalContext`, `android.webkit` stubs) are
   preferred over editing the callers.
3. **Reuse Chimahon's native C++ as-is** — compile for desktop via its
   existing portable CMake (`DC_PORTABLE_RENDERER`); only platform glue
   (e.g. `android/log.h` → stdio shim) may be added.
4. **Salvage logic, rewrite only the shell** — when a UI/interaction layer
   cannot compile (Android `View`/`ViewPager2`/`RecyclerView`, `Activity`),
   keep every logic/state class verbatim inside the new shell; port tests
   first; spec behaviour from settings/tests before writing shell code.
5. **Rewrite last, smallest surface possible** — only what cannot be reused
   or salvaged (app entry shell, viewer input/rendering mechanics). Name
   the exact files and why nothing above applied.

Corollary rules:

- **Hash-verify "verbatim" claims** (compare against `mihon/` originals).
- **One-line porting adaptations must be documented** in code (e.g. the
  `toHttpUrl` import note) — never silently edit copied Chimahon files;
  prefer making the environment satisfy the original code (real deps,
  stub leaves) over editing it.
- **Measure before deciding** (file/import counts, log evidence, live runs).
  Subagent audits write findings to `docs/` so they are never re-derived.
- **Extensions:** add stub/patcher support only when a real extension needs
  it (evidence from run logs), smallest addition first.
- **Downloads:** justify every download by size; default to cache/CI/WSL.
