# AGENTS.md

GrimAC — a Minecraft anti-cheat (1.8–26.2) built on a packet-level movement simulation engine. All core logic lives in `common`; `bukkit` and `fabric` are thin platform adapters.

## Build

- Gradle 9.4.1 wrapper (`gradlew.bat` on Windows). Full build: `./gradlew build` → `bukkit/build/libs/grimac-bukkit-<version>.jar` and `fabric/build/libs/grimac-fabric-<version>.jar`.
- Version is derived from git; `./gradlew printVersion` prints `VERSION=...` (CI parses this). Base version is `2.3.74` in the root `build.gradle.kts`. `-Prelease=true` strips the branch/hash suffix.
- `build` auto-runs `spotlessApply` first (4-space indent, CRLF, `removeUnusedImports` — don't hand-format). `.editorconfig` enforces CRLF + 4-space + 100 cols.
- Base toolchain is JDK 21; `fabric/official` and `:bukkit:runServer` need JDK 25 (foojay resolver auto-provisions). Bytecode target stays Java 17 (`options.release.set(17)`) — keep new code Java 17 compatible.
- Local dev server: `./gradlew :bukkit:runServer` (downloads Paper 26.2 into `bukkit/run/26.2`, requires a JetBrains JDK 25).

## Build flags (resolved from `-P`, `-D`, or env — see `buildSrc/src/main/kotlin/versioning/BuildConfig.kt`)

- `-PshadePE=false` → "lite" jar: PacketEvents is NOT shaded and the plugin soft-depends on the packetevents plugin. Version gets `+lite`.
- `-Prelocate=false` → version gets `+no_relocate` modifier.
- `gradle.properties` sets `mavenLocalOverride=true` by default → artifacts for `ac.grim.grimac` and `com.github.retrooper` come from `~/.m2` first. Stale local GrimAPI/PacketEvents artifacts silently win over remote; pass `-PmavenLocalOverride=false` when dependency changes don't take effect.

## Module layout / architecture

- `common/` — the actual anticheat (~550 java files). Checks (`checks/`), movement simulation (`predictionengine/`), player state (`player/`), managers, commands all live here and are platform-agnostic (only `platform/api` abstractions). Make core changes here.
- `bukkit/` — Spigot/Paper/Folia adapter (thin).
- `fabric/` — three layers:
  - `fabric/shared/` — NMS-free Fabric code shared by both variants.
  - `fabric/intermediary/` — yarn-mapped (loom-remap), covers MC 1.16.1–1.21.11. Per-version NMS code goes ONLY in `intermediary/mc1161|mc1171|mc1194|mc1205|mc12111`, consumed via `configuration = "namedElements"`.
  - `fabric/official/` — mojmap (loom), MC 26.1–26.2 via `official/mc261`; JDK 25.
- PacketEvents (PE) is `compileOnly` in `common`; it's shaded into bukkit (unless lite) and JiJ'd once at the `fabric/` aggregator. Don't use `api()`/`implementation()` for PE in `common` — it would get nested a second time.
- All Maven repos go through the `exclusive()` helper (`buildSrc/src/main/kotlin/exclusive.kt`) with `exclusiveContent` filtering — never add a bare repository block.
- A gitignored `workspace.gradle.kts` at the repo root is auto-applied if present (local-only build overrides).

## Tests

- JUnit 5, only in `common`. Run: `./gradlew :common:test` (also runs as part of `build`).
- `VerboseTemplateAuditTest` (`common/src/test/.../checks/`) is a build-time audit of the `Verbose` verbose-message DSL. It scans `common/src/main/java/ac/grim/grimac/checks` and fails the build when a `Verbose.of(...)` template's field order drifts from its `V.write(verbose())...` writer chain, a tag is unregistered, or a shape selector goes out of range. When adding verbose output, template field order must equal writer-chain method order; statically unresolvable chains must be added to `PARTIALLY_AUDITED` (both sides are asserted, so the allowlist can't rot).

## Contribution constraints (CONTRIBUTING.md)

- Must run on Java 17+ and support MC 1.8+; Geyser/Floodgate players are fully exempt — don't break that.
- Heuristic-based checks are rejected; prefer prediction/simulation-based logic. Avoid checks tied to a single MC version or requiring large new dependencies.
