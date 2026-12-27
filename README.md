[CI on Jenkins](https://jenkins.oxbot.stream/job/meta/)

# Meta

Meta is a reusable Kotlin/libGDX runtime layer for JVM games. It combines scene2d UI, reactive state, asset loading,
input routing, dependency injection, persistence, audio, and desktop platform bindings. OxRox is a downstream
consumer; game-specific behavior stays outside this repository.

![Meta UI component showcase](https://github.com/user-attachments/assets/11e32da3-6df5-4d59-8673-a83b65619148)

## Modules

| Module | Purpose |
| --- | --- |
| `runtime` | Platform-neutral engine services, state, assets, input, audio, and UI. |
| `runtime-desktop` | LWJGL3 implementations for desktop games. |
| [`runtime-android`](runtime-android/) | Opt-in source build for Android consumers targeting Java 17. |
| `editor` | Optional scene and shader editor built on the runtime. |
| `editor-desktop` | Optional desktop editor launcher and UI playground. |

The runtime targets Java 25. Dependency versions are pinned in [`gradle.properties`](gradle.properties). Build with
the Gradle wrapper.

## Use from a game

Pin a tested JitPack commit. Add `runtime` to the core game and `runtime-desktop` only to the desktop launcher:

```groovy
repositories {
    maven { url = 'https://jitpack.io' }
}

dependencies {
    implementation "com.github.Frotty.Meta:runtime:<commit>"
    implementation "com.github.Frotty.Meta:runtime-desktop:<commit>" // desktop launcher only
}
```

Desktop distributions must use a Java 25 runtime. Enable compact object headers in every packaged launcher; JVM
startup options cannot be enabled by a library after the process has started:

```groovy
application {
    applicationDefaultJvmArgs = [
        '-XX:+UseCompactObjectHeaders',
        '--enable-native-access=ALL-UNNAMED', // LWJGL/native loading on Java 25
    ]
}
```

Meta's editor and playground launchers already apply these options. Custom launch scripts should pass the same
arguments to `java`. A trained Java 25 AOT cache is application- and classpath-specific, so create and ship it from
the final game's packaging pipeline rather than Meta's library build.

Meta is a [multi-module JitPack project](https://docs.jitpack.io/building/#multi-module-projects), so the repository
name is part of the group ID. Upgrade and verify Meta before changing a released game's pinned commit; avoid floating
branch versions.

Applications supply their own SLF4J 2.x provider. Update any SLF4J 1.7 binding when upgrading an existing launcher.

### Desktop graphics

Choose one graphics profile per process before starting `Lwjgl3Application`. You can configure the window
before or after constructing your `Meta` application. Meta preserves the shader prefixes set by the launcher.

```kotlin
val config = Lwjgl3ApplicationConfiguration()
val backend = MetaDesktopGraphics.configure2D(config, preferAngle = "--opengl" !in args)
Lwjgl3Application(game, config)
```

For sprite games, `configure2D` uses OpenGL 2.1 / GLSL 120 on Linux and macOS. On Windows x64 it prefers
ANGLE / Direct3D 11 when the game packages the following optional dependencies. Missing libraries or a
failed GLES JNI preflight select desktop OpenGL. If driver initialization itself fails, restart with
`--opengl`. The launcher above implements that override.

```groovy
runtimeOnly("com.badlogicgames.gdx:gdx-lwjgl3-angle:$gdxVersion") {
    exclude group: 'org.lwjgl', module: 'lwjgl-opengles'
}
runtimeOnly "org.lwjgl:lwjgl-opengles:$lwjglVersion"
runtimeOnly "org.lwjgl:lwjgl-opengles:$lwjglVersion:natives-windows"
```

For the editor, multisample textures or multiple render targets, use
`MetaDesktopGraphics.configureGL33(config)`. It requests desktop OpenGL 3.3 and supplies the GLSL 330
version directive and scene2d compatibility macros. Omit a separate `#version` in shaders using this prefix.
On macOS add `-XstartOnFirstThread` to the JVM arguments.

### Desktop audio

libGDX plays at most 16 sounds and music tracks at once and silently drops the rest. Call
`MetaDesktopAudio.configure(config)` before starting `Lwjgl3Application` to raise the limit to 48.

### Controllers

`MetaDesktopControllers.install()` reads gamepads through SDL3 instead of libGDX's older default backend. Desktop
games must call it before creating the application, because `runtime-desktop` no longer ships that default.
Button and axis codes are SDL's on every platform. `controller.mapping` keeps working, but raw codes saved with
the old backend need checking.

Check that each packaged target includes the `lwjgl-sdl` native library. If your dependency metadata
omits the native classifiers, add the matching `runtimeOnly` dependencies from
[`runtime-desktop/build.gradle`](runtime-desktop/build.gradle) using the same LWJGL version.

`MetaRumble.pulse(controller, heavy, light, milliseconds)` drives the two motors separately. Set
`MetaRumble.strength` from the player's setting; 0 turns rumble off. A weaker pulse never cuts off a stronger one.

### HUD and settings

Meta rasterizes regular, bold and monospace text with FreeType at the final physical size, with
light hinting, kerning and a single grayscale pass. A 16-unit label at 125% uses a 20 px face on
a 1× display and a 40 px face on a 2× display. Remix icons retain their own 2× sampling.
Use measured widget widths for wrapping because glyph advances can change with scale.

The UI font cache starts with basic Latin letters, digits and common punctuation. For localized
menus, lay out translated strings during startup to load additional glyphs before the first
visible frame.

`MetaSegmentedMeter(segments = 10)` shows a normalized `fraction` with a brief trail on loss. Set
`meter.fillColor.set(MetaColor.POSITIVE)` to change the fill. Bind the fraction in a screen effect or
write it directly during gameplay. Call `meter.snapTo(fraction)` when assigning a pooled widget to another
entity. The trail respects `MetaMotion.enabled`. Try the slider in the playground's **Selection & Progress** panel.

For settings that can stay live in memory if the disk is unavailable, `MetaData.trySave(key, value)`
returns false and logs the failure. Retry with the latest snapshot on the next change. Explicit saves
can keep using `save` to receive I/O exceptions. Both paths preserve the unreadable-key guard.

### Obfuscation and save files

Meta's display settings, window and dock layouts, and input profiles use generated Kotlin serializers.
The default store still reads libGDX minimal JSON and writes standard JSON with default values omitted.
Unregistered game types keep the reflective libGDX fallback. Register each game type before its first
use, then switch to `MetaData.strict()` to make a missing registration fail immediately. Apply
`org.jetbrains.kotlin.plugin.serialization` at the game's Kotlin version to generate serializers.

For exceptional old plaintext shapes, use `registerMigrating(Type::class, Type.serializer(), migrate, ::Type)`.
The callback receives a libGDX `JsonValue` tree only after direct decoding fails. Transform only recognized
legacy fields. Meta validates the result with the same generated serializer. Reads leave the file untouched,
and the next explicit save writes the current schema. Keep the old field names and omitted defaults stable.
In a strict store a failed decode returns `StoredValue.Unreadable` and blocks overwrites until a successful
reread. The default compatibility store still quarantines malformed plaintext files.

```kotlin
@Serializable
@SerialName("game.progress")
data class Progress(@SerialName("score") val points: Int = 0)

val progress = MetaDataKey<Progress>("progress")
val store = MetaData.strict().apply {
    register(Progress::class, Progress.serializer()) { Progress() }
}
```

Keep the serialized names, defaults and keys stable. The serializer and factory are called directly.
Avoid reflective serializers inside a custom format. Check any other users of a model, including
libGDX JSON and localization, before dropping their ProGuard rules.

For private records use `MetaData.encrypted(dedicatedRoot, deviceKey)` with the same registration.
Supply a persistent AES key from platform key storage. Never bundle a shared key or generate a new
one each launch. Plan key backup or recovery before shipping. The binary format uses AES-GCM with
a fresh nonce per rewrite and authenticates the version, logical key and serializer name. Keep keys
distinct across profiles sharing a secret. Directory names and filenames remain visible. A player
can restore an older valid file, and a client with access to the key can create valid records.
Keep authoritative multiplayer state on the server.

This store authenticates every read and verifies existing data before replacement. A wrong key,
changed record or plaintext file yields `StoredValue.Unreadable`. Handle that result before using
defaults. For migration, read the old store, write to the dedicated store and verify a fresh read
before retiring the original. Existing settings stay plaintext until the game opts in.

Use stable IDs in `ScreenConfig.screens()` and `WindowConfig.windows()`, for example
`register("play") { PlayScreen() }`, `registerTab<InventoryTab>("inventory")` and
`registerSingleton("map") { MapWindow() }`. The default migration looks for the old qualified
class name. Pass `legacyName` explicitly when names have already changed, or `null` for a new ID.
If using ProGuard's `-adaptclassstrings`, ensure it leaves legacy ID literals intact or migrate
before renaming classes. Unregistered tabs and unnamed registrations still use class names.

Run `./gradlew :runtime:verifyNativeMetadata` with a discoverable GraalVM 25 JDK and its platform
C/C++ build tools. This opt-in check uses ProGuard to rename the runtime, compiles a native executable
without custom reflection metadata and exercises the built-in settings, old files and encrypted records.
Inspect `runtime/build/metadataSmoke/mapping.txt` to see which names changed. The probe leaves dependencies
on the classpath unchanged. Test the final game separately with its own packaging and keep rules.

## Runtime conventions

- Build visible text with the TTF-backed `Meta*` widgets, not raw scene2d text controls.
- Compose ordinary layouts with `MetaFlexBox`, `MetaGrid`, or `MetaStack`; use `MetaTable` for real table semantics.
- Use `MetaType`, `MetaSpacing`, `MetaColor`, and `MetaButtonTier` instead of local style constants.
- Use bundled Remix glyphs (`MetaIcon`, `MetaIconButton`, `MetaIconTextButton`) for routine UI icons. Search
  [`assets/ui/icons/remixicon.tsv`](assets/ui/icons/remixicon.tsv) for supported names.
- Use `signal`, `computed`, `effect`, `batch`, and scope-owned bindings from `de.fatox.meta.reactive`. Runtime state and
  scene2d updates belong on the GL thread.
- Use `booleanSignal`, `intSignal`, `longSignal`, `floatSignal`, or `doubleSignal` when primitive reactive state is
  written frequently. Their specialized value/peek/update/subscribe paths avoid generic JVM boxing; each retains a
  `Signal<T>` surface for compatibility boundaries.
- Queue startup assets through `AssetProvider.load`. Use `SplashScreen` with `SplashCallbacks.startupLoad` to slice
  game-owned GL startup work across frames. See [`AGENTS.md`](AGENTS.md) for callback threading.

Create presentation-owned bindings in `onShown()` so cached windows can be hidden and shown without retaining stale
effects:

```kotlin
class CounterWindow : MetaWindow("Counter") {
    private val count = signal(0)
    private val label = MetaLabel("")

    init {
        contentTable.add(label)
    }

    override fun onShown() {
        reactiveScope.bindText(label) { "Count: ${count()}" }
    }
}
```

For independent couch-co-op cursors, give each later player a profile and helper, then assign that player's pad.
Player one keeps the traditional shared controller behaviour; later profiles start empty:

```kotlin
val two = MetaPlayer(1)
val p2Bindings = inputProfiles[two].apply { resetControllerDefaults() }
val p2Cursor = UiControlHelper(two, p2Bindings)
p2Cursor.focusFirstIn(playerTwoPanel)
MetaControllerListener.assignPlayer(playerTwoPad, two)

// A player-specific rebind dialog ignores every other player's pad.
MetaKeyRebindDialog(controllerPlayer = two)
```

Dispose screen-owned helpers when their screen exits. Reassigning or disconnecting a controller releases everything
it held, so an action cannot stay pressed or leak into its new player.

Screen changes can carry a typed destination through a reactive fade instead of burying navigation in a callback:

```kotlin
val transition = MetaScreenTransition<ScreenId>()
reactiveScope.effect("screen transition") {
    transition.finished()?.let { game.screen = screens[it] }
}

transition.fadeOutTo(ScreenId.GAME)
// render: transition.advance(delta); drawBlackOverlay(transition.alpha())
```

Window chrome, dialog actions, scrolling, docking, pointer cursors, and nested scroll focus have runtime-owned
defaults. Extend those primitives when a reusable behavior is missing instead of rebuilding them in a consumer.

### Navigating controls

Use `MetaMenuList` for title and pause screens. A reactive `MetaMenuStyle` sets the type size, colors,
spacing and alignment. The default marker uses the skin. Supply `marker = { … }` for a fresh actor per row.
Each row has a full-width hit area, so directional focus visits even a long translation between two short
labels. The list wraps at the top and bottom by default.

```kotlin
val choice = intSignal(0)
val menu = reactiveScope.register(MetaMenuList(
    entries = computed { listOf(strings["play"], strings["options"], strings["quit"]) },
    selected = choice,
    style = { MetaMenuStyle(fontSize = if (compact()) MetaType.TITLE else MetaType.DISPLAY) },
    onSelect = { choice.intValue = it },
    onActivate = ::openChoice,
))
panel.add(menu)
menu.takeFocus() // once the panel is visible on the stage
```

Use `releaseFocus()` when another layer covers the menu and `takeFocus()` when returning.
For an embedded list, set `confineFocus = false` to keep the surrounding focus context.
Set `wrapNavigation = false` when vertical navigation should reach neighboring controls.

`MetaScrollPane` fades edges that have more content and keeps the focused control clear of the fade where space
allows. Wheel input moves the innermost pane first and continues in the parent at the edge. Hold Shift to scroll
horizontally. Long `MetaMenu` popups scroll within the space available on screen.

Moving onto a `MetaSlider` leaves the directions free for navigation. Confirm starts adjustment, and each step
along the slider's axis commits immediately. Confirm again or Back finishes adjustment and keeps the value.
Dragging works directly. A prompt bar can read `UiControlHelper.focusedActor` and `MetaSlider.adjustingValue`
to show the relevant bindings. Confirm or a click also starts editing a `MetaTextArea`. While editing, the field
owns keyboard input and controller Back returns to navigation.

Use `MetaCheckBox("Show tooltips", initialChecked = true)` to make the caption and row clickable. For selectable
lists, call the `select` callback supplied to `MetaActionList` from the row's activation handler. Selection remains
visible when focus moves. Registered tooltips appear after focus rests for 0.6 seconds or the configured delay,
whichever is longer.

Use `MetaSearchList` to filter mounted rows in a panel. Use `MetaSettingsSearch` when results link across tabs.
Bind the query in the owning view's reactive scope. A cross-tab entry's `open` callback mounts the destination
and returns its `MetaHighlight` row so Meta can reveal the row and focus its first enabled control.

### Button prompts

For a saved raw gamepad binding, `MetaInputGlyphs.button(family, mapping, code, fallbackText)` lets a
loading screen warm the same glyphs that `button(device, code, fallbackText)` resolves during play.
Both overloads use the pad mapping for face buttons, shoulders, digital triggers, d-pad and menu controls.

`MetaPromptBar` is the floating strip of prompts along the bottom of a game screen. Each entry is one or more
`MetaInputGlyph`s and a label. The glyphs are Kenney's Input Prompts (CC0, bundled under `ui/prompts/` with a
name table per face): `MetaInputGlyphs` picks face buttons by position per pad family, triggers, the d-pad, the
menu button and any keyboard key. Each glyph is rasterized at the physical size it is drawn at, sized from the
label's font size and centred on its capitals, and the bar wraps rather than run off a narrow screen:

```kotlin
val bar = MetaPromptBar(fontSize = 28)
bar.setEntries(listOf(
    MetaPromptBar.Entry(listOf(MetaInputGlyphs.face(MetaPadFamily.XBOX, MetaFaceButton.SOUTH)), "Select"),
    MetaPromptBar.Entry(listOf(MetaInputGlyphs.key(Input.Keys.ESCAPE, "Esc")), "Back"),
))
```

For live menu prompts, inject `MetaInputDevices` and `MetaUiInputBindings`, then bind the entries to the current
device and profile. A slim bar fits inside a HUD or an existing `MetaBottomBar`.

```kotlin
val bar = MetaPromptBar(style = MetaPromptBar.Style.SLIM)
bar.bindEntries {
    val device = inputDevices.activeDevice()
    listOf(
        MetaPromptBar.Entry(inputBindings.promptGlyphs(device, MetaUiAction.CONFIRM), "Select"),
        MetaPromptBar.Entry(inputBindings.promptGlyphs(device, MetaUiAction.BACK), "Back"),
    )
}
```

`bindEntries` observes the signals read by its source while the bar is on stage. For gameplay prompts, read the
game's own reactive bindings and labels inside the same source. Custom input handlers can report physical activity
to `MetaInputDevices` on the GL thread and dispatch translated keys with `MetaInputProcessor.keyDownSynthetic`.

### Localization

`MetaLocalization` loads standard libGDX `base[_language].properties` catalogs, selects an advertised BCP 47
language, and falls back to the application's required fallback catalog and then the key itself. Language changes
are reactive, so labels and buttons can update in place without reconstructing their screen:

```kotlin
val localization: Localization = MetaLocalization(
    bundleFileHandle = Gdx.files.classpath("lang/MyGame"),
    languages = listOf(MetaLanguage("en", "English"), MetaLanguage("de", "Deutsch")),
    fallbackLanguageTag = "en",
    preferredLanguageTag = Locale.getDefault().toLanguageTag(),
)

reactiveScope.bindLocalizedText(titleLabel, localization, "menu.title")
localization.selectLanguage("de")
```

Applications own their catalogs and persist the selected language tag. `MetaLocalization` owns matching, loading,
formatting, fallback, and the reactive current-language state.

### Responsive layouts

`MetaFlexBox` supports reactive container breakpoints. The base declaration is the narrow-window fallback; larger
values cascade with `from`, and width ranges or height constraints use `MetaResponsiveQuery`. Resizing only the root
is enough: assigned bounds propagate through nested flex boxes and update their `responsiveState` signals.

```kotlin
val content = metaFlexRow {
    addItem(sidebar, basisWidth = 280f)
    addItem(page, grow = 1f)

    responsive {
        direction(MetaFlexDirection.COLUMN)
            .from(MetaBreakpoints.FULL_HD, MetaFlexDirection.ROW)
        gap(MetaSpacing.SM)
            .from(MetaBreakpoints.QHD, MetaSpacing.LG)
        item(sidebar) {
            visible(false).from(MetaBreakpoints.HD, true)
            width(220f).from(MetaBreakpoints.FULL_HD, 280f)
        }
    }
}
```

The sparse desktop scale is `NARROW`, `HD` (1280), `FULL_HD` (1920), `QHD` (2560), and `UHD` (3840), measured in
the container's logical Meta UI units. `NARROW` also covers phone-sized or heavily constrained windows. Use custom
`MetaBreakpoint` values when a component's content calls for a different transition; use
`MetaResponsiveQuery.heightBelow(...)` for short-window variants such as compact navigation at 720p-like heights.

For responsive state outside a flex box, create `MetaResponsiveState`, call `resize` from the owner's resize path,
and consume `breakpoint`, `matches(query)`, or `resolve(responsiveValue)` through normal `computed`/`effect` bindings.

## Develop and verify

Run the same compile and test gates as CI. The standalone Android consumer checks the Java 17 runtime
sources without an Android SDK. CI compiles both smoke fixtures and leaves execution to equipped hosts.

```powershell
.\gradlew.bat verifyKotlinIterationSafety verifyNoDuplicateClasses :runtime:compileKotlin :runtime-desktop:compileKotlin :editor:compileKotlin :editor-desktop:compileKotlin
.\gradlew.bat :runtime:metadataSmokeClasses :editor-desktop:graphicsSmokeClasses
.\gradlew.bat -p ci/android-consumer :runtime-android:compileKotlin
.\gradlew.bat :runtime:test :runtime-desktop:test :editor:test :runtime:reactiveCoverage -PreactiveFuzzSeeds=4096
.\gradlew.bat :runtime:perfCheck
```

The reactive coverage check runs the package tests with JaCoCo in a separate JVM. It requires every
executable line in `de.fatox.meta.reactive` and at least 98% of branches. Open
`runtime/build/reports/jacoco/reactiveCoverageReport/html/index.html` to see uncovered paths.
Normal tests and allocation budgets run without probes. The fuzzers and their assertions live in
the test source set. The runtime JAR contains no coverage instrumentation.

Three defensive checks remain in the coverage totals. A recursive read fails before subscribing
to itself, each live dependency has a matching observer to remove, and disposal removes queued
effects before the next flush can reach them.

Six deterministic fuzz tests share a seed range. The regular suite uses 256 seeds. Jenkins runs
the coverage suite with 4,096 seeds. Each seed exercises the following scenarios.

| Test | Steps | What it checks |
| --- | ---: | --- |
| Graph | 250 | Reads, subscription deliveries and retained observers against an eager model |
| Feedback | 24 | Reentrant writes, self-corrections, failed relays, cycle limits and recovery on the same graph |
| Cycle | 35 | Dynamic dependencies forming and breaking cycles with attached and dormant readers |
| Failure | 32 | Shared computed failures, fallbacks, error ordering and unrelated updates |
| Disposal | 32 | Closing or replacing owners mid-update, canceling queued peers and releasing each resource once |
| Interaction | 12 | Feedback, dependency cycles, exceptions and disposal in the same graph, followed by recovery after each flush |

Each interaction step drives several edits from inside callbacks. The first step of every seed
closes a dependency cycle, disposes a reader whose cleanup writes and throws, rejects an input
and trips the feedback limit. The surviving reader must handle the next update on the same graph.

Failures identify the seed and step. The first command runs the CI range. The second replays
one seed across all six tests. Replace `123` with the reported seed.

```powershell
.\gradlew.bat :runtime:reactiveCoverage -PreactiveFuzzSeeds=4096
.\gradlew.bat :runtime:reactiveTest --tests "*Reactive*FuzzTest" -PreactiveFuzzStart=123 -PreactiveFuzzSeeds=1
```

To inspect the current window chrome, docking, and controls, launch the playground:

```powershell
.\gradlew.bat :editor-desktop:runMetaUiPlayground
```

Run `.\gradlew.bat :editor-desktop:verifyEditorGraphics` on a desktop to check HUD pixels on OpenGL
and, on Windows x64, ANGLE/D3D11. The OpenGL 3.3 probes also compile the bundled shader pairs and
read back resized framebuffers with zero and four window samples. Each profile uses a hidden window
in a fresh JVM so GLFW callbacks from one application cannot leak into the next.

For UI changes, add geometry or behavior coverage using the runtime's test fixtures. Downstream Gradle builds
can use them with `testImplementation testFixtures("com.github.Frotty.Meta:runtime:<commit>")`. The fixture
includes the headless backend and its desktop natives.

The production Kotlin iteration guard runs before `compileKotlin` and `check`. See the
[iteration conventions](AGENTS.md#performance-and-collections) for allowed traversal patterns.

## Maintainer reference

[`AGENTS.md`](AGENTS.md) is the concise architecture and contribution contract: module ownership, public API
compatibility, lifecycle cleanup, reactive state, performance rules, startup boundaries, and required verification.
The icon catalog update procedure is documented in [`assets/ui/icons/README.md`](assets/ui/icons/README.md).
