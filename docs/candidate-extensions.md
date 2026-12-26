# Candidate extensions

Things found in a consuming game that look like they belong here instead: either
because Meta already has most of the machinery and the game is filling a gap, or
because the game solved something generic well enough that a second consumer
would rewrite it.

Sourced from an audit of **BabSky** (`../babs-sky`, a libGDX + Box2D v3 game) in
August 2026, while moving its menus onto `UiControlHelper`. Each entry records
what exists there, why it is generic, and what would have to be decided before it
moves. Nothing here is committed to: it is a list of leads, and a couple of them
are arguments *against* moving.

---

## 1. A menu-shaped focusable row

**In the game:** `MenuList` + `MenuRow`: a vertical list of choices with an
accent marker on the focused row. `MenuRow` implements `MetaFocusable` purely to
become navigable and to suppress `DefaultFocusRenderer`'s ring, and carries one
`ClickListener` so that confirm (which `UiControlHelper` synthesises as a click),
a real click, and a hover all land in one place.

**Why it is generic:** every game with a title screen writes this. The pieces it
needs from Meta already exist; what is missing is the *shape*.

**Why `MetaActionList` was not used:** its rows are tool-style: fixed
COMPACT/COMFORTABLE densities of 32 and 44 logical pixels, `MetaType.BODY` text,
button chrome. Right for an editor panel, wrong for a menu read from a couch,
where a row is 44px of *type* on a 4K display. That is a real gap rather than a
missed reuse, so the extension is a second list widget, not a change to that one.

**Open question:** whether the marker belongs to the widget or to the consumer.
BabSky's is a `SolidRect` in the game's accent colour, tinted from three states
(focused-and-enabled, focused-and-disabled, neither). A Meta version probably
wants that as a skin role.

**Playground prototype:** Open **Window → Couch menu rows** in the UI playground to try a
skin-backed focus marker with 32- and 48-unit text and independent row heights. The marker follows
`UiControlHelper.focusedActor` and reserves its layout space even when hidden.

Keep the prototype in the playground. BabSky's marker shows the transient menu cursor and its
row sizing follows the viewport. OxRox's `SidebarDestination` marker shows the current route
independently of focus, and its compact icon rows already use Meta buttons. Revisit a runtime widget
when a second game needs the same focus and sizing behavior as BabSky.

## 2. Custom focus rendering in headless tests

**What happened:** `MetaFocus.assign` calls `setMetaFocused` only when
`handlesMetaFocus` is true, and `DefaultFocusRenderer` skips a focusable that
handles its own focus. Both correct. But the *callback* only arrives if a
`UIRenderer` relays it, and `MetaHeadlessUi`'s `LayoutOnlyRenderer` implements
`setFocusedActor` as `Unit`.

So a widget that reacts in `setMetaFocused` works at runtime and is silently
inert under test. BabSky hit this and moved its selection onto
`UiControlHelper.focusedActor`: the reactive value, which `setFocusedActor` sets
unconditionally. That is the documented path and it is the right one; the trap is
that the interface makes the other path look equally available.

**Not the suggestion:** having `UiControlHelper` call `MetaFocus.assign` itself
instead of going through the renderer. `MetaUIRenderer` keeps its own private
`focusedActor` field, updated *only* in `setFocusedActor` and read in `draw` to
feed `DefaultFocusRenderer`, so bypassing it would leave ordinary buttons and
select boxes navigable but with no visible focus ring, which is a worse bug than
the one being fixed.

**Done** (the documentation half): `setMetaFocused`'s KDoc now says it is
presentation-only and points at `UiControlHelper.focusedActor` for state. If the
callback should *also* reach a headless consumer, that still needs an API change
keeping the renderer's tracking intact rather than routing around it.

## 3. Implemented extensions

- `MetaHeadlessUi.install(input = { DispatchingInput() })` exercises navigation without claiming
  `Gdx.input.inputProcessor` or the static `Controllers` registry. The default `LayoutOnlyInput` accepts
  registrations and dispatches nothing.
- Pass `toastManager = { MetaToastManager(toastStage()) }` to `MetaHeadlessUi.install` to exercise notifications.
  The default renderer throws when a test reaches an unconfigured toast manager.
- Per-player helpers and binding profiles support independent keyboard and assigned-controller navigation.
  See [local co-op UI input](local-coop-input.md) for the dispatch and focus constraints.
- `MetaScreenTransition<T>` publishes a typed destination through `finished` once fade-out fully covers the
  screen. It also owns entry fades, covered holds, and cancellation. See the
  [README example](../README.md#runtime-conventions) for wiring navigation.

## 4. Material-based collision sounds

**In the game:** `CollisionAudioSystem` (~430 lines) hand-rolls voice limiting
(`MAX_ACTIVE = 6`), a global cooldown and a per-pair cooldown, distance
attenuation between `MIN_DISTANCE` and `MAX_DISTANCE`, and round-robin banks
keyed by a material category.

`MetaSoundPlayer` already handles cooldowns, positional volume and pan, pitch variation and loops.
Two gaps remain for BabSky.

- **Voice limits.** Meta caps active handles per `MetaSoundDefinition`. BabSky limits all collision
  sounds to six voices combined. A pile-up involving several materials can exceed that budget even
  when every definition stays within its own limit.
- **Spatial playback.** BabSky uses miniaudio's attenuation and positioning. Meta's `SoundHandler`
  provides duration, muffling and per-frame updates. `MetaSoundPlayer` still creates sounds through
  `Gdx.audio.newSound` and calls `Sound.play` or `Sound.loop` directly. Supporting miniaudio would
  require a way to replace sound creation and playback together.

Material categories and impact-speed thresholds belong in the game.

## 5. Continuous contact sounds

A rolling sound could use one loop per contact, vary its gain and filter with speed, and fade
at the start and end of contact. Repeated physics events should update the existing loop.

## 6. Game preferences

BabSky uses `Preferences` for volume, bindings, GPU hints and level progress. Meta already provides
typed keys, serializer registration and best-effort writes. See [settings](../README.md#hud-and-settings)
and [save files](../README.md#obfuscation-and-save-files).

## 7. Responsive typography

`MetaType` is fixed pixels: `CAPTION 12`, `BODY 16`, `LABEL 18`, `SUBTITLE 21`,
`TITLE 24`, `HEADING 32`, `DISPLAY 48`, and `MetaResponsive` knows nothing about
type. Nothing joins them.

That is fine for a tool UI read at desk distance and unusable for one read from a
couch. BabSky's display face runs 96px at 1280 and 200px at QHD, four times
`MetaType.DISPLAY` at the top end, so it cannot use the scale at all: `UiScale`
rolls a full ramp (display/heading/item/body/caption/hint) on top of
`MetaResponsiveState`, and every `MetaLabel` in the game is sized from it rather
than from a semantic token.

An audit against Meta's own conventions flags that as a custom-rolled typography
scale bypassing `MetaType`, and it is, but the correction is not "use
`MetaType`", because `MetaType` cannot express it. The gap is Meta's.

**Suggestion:** a responsive `MetaType`: the same semantic roles, resolved per
breakpoint through `MetaResponsiveValue`, with today's constants as the base
tier so nothing changes for existing consumers. A game then overrides the tiers
it cares about and keeps using the role names, instead of inventing a parallel
vocabulary.

## 8. Deliberately **not** candidates

Recorded so the same ground is not re-covered:

- **`UiScale`**: looks like a duplicate of `MetaResponsive` and is not. It is
  already built on `MetaResponsiveState`, `responsive()` and `MetaBreakpoints`.
  The numbers in its ramp are content. See section 7a for the reusable part.
- **`PromptIcons`**: Meta now bundles Kenney glyphs through `MetaInputGlyphs`. Game action-to-glyph mappings belong
  in the consumer.
- **`InputBindings`**: overlaps `MetaUiInputBindings` for six UI actions, and
  the fix was to project one onto the other (`MenuInputBindings` in the game),
  not to move it. The rest of it is move/speed/grip/pause/restart, which are the
  game's verbs.
