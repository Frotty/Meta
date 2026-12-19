# Runtime services

## Load without blocking the splash

Use `SplashScreen(SplashCallbacks(...))`. The overload determines where queueing runs.

| Work | Where it belongs |
| --- | --- |
| Discovery, indexing, queue construction | `prepareAssets` then `queueAssets` on the worker, even with only the latter supplied. Capture services on the GL thread first. The legacy two-callback `SplashScreen(queueAssets, onLoaded)` queues on GL. |
| Textures, localized glyphs, Scene2D, app-owned GL resources | Slice work across frames in `startupLoad`. Return true only when complete. |
| First screen handoff | `onLoaded` on GL after loading. Keep it short. |

- Queue through `AssetProvider.load`. Advance on GL with `update(millis)`. A positive budget is soft and zero only polls. Check `isLoaded` before retrieval. Avoid `finish()` and unqueued reads during animation. Show real progress when known. Reserve space with `MetaLoadingSkeleton` or show `MetaLoadingSpinner` for a pending action. Exercise failure, retry and disposal while work is pending.
- Keep the original raw `FileHandle` through queued resolution. Test same-name internal assets, conflicting aliases and staged uploads. Let the provider dispose its assets, including pooled music. For XPK or store changes read `runtime/src/main/kotlin/de/fatox/meta/assets/AGENTS.md`. Open a solid v1 archive once and dispose it. V2 needs the game's injected `XpkProfile`.
- For deferred sound, check cancellation before start and use the current mixer at playback. Unknown duration needs the fallback. A successful short clip still has a cooldown. A failed start must allow retry. Use `minimumPauseMs = 0f` for cues that must preserve every request.

## Preserve data across releases

- Reuse typed `MetaDataKey<T>`. Branch on `MetaData.read`. Initialize `Absent`, use `Present` and preserve `Unreadable` for retry. The store blocks overwrites after a failed read until a successful reread. Read externally edited project files with `cached = false` since timestamps can repeat.
- Use `trySave` for autosaves where settings can stay live after an I/O failure. On `false`, retry the latest snapshot after recovery. Serialization errors still propagate. Use `save` for explicit saves requiring I/O exceptions. Persist the snapshot before subscribers can publish a newer change, as in `MetaAudioVideoState.replace`.
- Keep keys, `@SerialName` values and defaults stable. Omitted fields inherit new defaults on reload. Use explicit screen, window and tab IDs via `register`, `registerSingleton` and `registerTab`. Unnamed registrations and unregistered tabs depend on class names. Treat first obfuscation as a rename and supply the original `legacyName`. Test old minimal JSON in a fresh store, including numeric-looking strings such as `001`. Check `PersistedFieldNamesTest` and `MetaDataFormatsTest`.
- For game records, generate serializers with the matching Kotlin serialization plugin. Register before first access, e.g. `MetaData.strict().apply { register(Progress::class, Progress.serializer()) { Progress() } }`. The default store retains a reflective fallback. For encrypted records use a dedicated root, persistent platform key and stable serializer name. Verify migration by reopening before retiring the original. See the README's obfuscation and save files section.
