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

Run the same compile and test gates as CI:

```powershell
.\gradlew.bat verifyKotlinIterationSafety verifyNoDuplicateClasses :runtime:compileKotlin :runtime-desktop:compileKotlin :editor:compileKotlin :editor-desktop:compileKotlin
.\gradlew.bat :runtime:test :editor:test
.\gradlew.bat :runtime:perfCheck
```

To inspect the current window chrome, docking, and controls, launch the playground:

```powershell
.\gradlew.bat :editor-desktop:runMetaUiPlayground
```

Run `.\gradlew.bat :editor-desktop:verifyEditorGraphics` on a desktop with OpenGL to check the
bundled editor shader and read back rendered pixels before and after a framebuffer resize. The
fixture uses hidden windows with zero and four backbuffer samples and prints shader compilation
and resize timings. The runtime and editor unit tests cover render order, attachment combinations,
and shader discovery without a graphics driver.

For UI changes, add geometry or behavior coverage using the runtime's test fixtures. Downstream Gradle builds
can use them with `testImplementation testFixtures("com.github.Frotty.Meta:runtime:<commit>")`. The fixture
includes the headless backend and its desktop natives.

The production Kotlin iteration guard runs before `compileKotlin` and `check`. See the
[iteration conventions](AGENTS.md#performance-and-collections) for allowed traversal patterns.

## Maintainer reference

[`AGENTS.md`](AGENTS.md) is the concise architecture and contribution contract: module ownership, public API
compatibility, lifecycle cleanup, reactive state, performance rules, startup boundaries, and required verification.
The icon catalog update procedure is documented in [`assets/ui/icons/README.md`](assets/ui/icons/README.md).
