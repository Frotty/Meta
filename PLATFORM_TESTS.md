# Platform failure checks

For a new or changed platform integration, include a regression through its production caller with the feature
enabled. Exercise unavailable or partial initialization, loss after success, late callbacks after disposal and
recovery where applicable. Assert the visible fallback and guard the unsafe operation. Identify any substituted
boundary in the PR and name the passing case. Require this evidence before release.

Register the class and method in `gradle/platform-failures.gradle`. Jenkins runs `platformFailureTest` and checks
the named JUnit results, including results restored from the build cache. Missing, skipped and failed cases block
the build. For a new adapter, map its repository-relative path to the required test class in `adapterTests`.
Keep `gradle/platform-baseline.txt` frozen. It inventories existing files, without asserting coverage.
The source check recognizes common LWJGL, libGDX desktop, JNA and SteamAPI imports, native loads and HTTP dispatch.
Review changes inside existing files, indirect calls, other APIs and dependency upgrades separately.

For repeat hunts, record the previous verified revision and inspect all changes through the current head,
including CI filters, packaging and upstream pin ranges. Flag unknown baselines and unverified paths.
Check which tests actually ran for the candidate and call out mocks, disabled services and missing platforms.

Run `./gradlew platformFailureTest` on JDK 25. This includes the runtime and desktop unit suites plus a separate
desktop JVM for a live silent device. OpenAL Soft chooses its driver once per process.

| Path | Evidence and limits |
| --- | --- |
| No audio output | `DesktopSoundHandlerTest` plays through libGDX with audio enabled and an unavailable driver. ID zero can also be valid on a working device. |
| Context loss | `OpenALContextFailureTest` loops PCM on the null driver. It checks callbacks with no current context, a foreign context, restoration, disposal and a new backend. Physical unplug with a still-current context remains a hardware check. |
| Filtering | `OpenALMufflerTest` renders loopback samples. It bypasses the desktop handler and device initialization. |
| Controllers | `SdlDisconnectTest` pumps the production SDL manager with a virtual pad and a synchronous test application. Physical device drivers and the game event loop remain separate checks. |
| Display | `DesktopDisplayFailureTest` checks missing window state and GL configuration without ANGLE. Real context creation belongs in a headed consumer. |
| Persistence | `MetaDataTest` checks blocked writes, state retention and retry on disk. |
