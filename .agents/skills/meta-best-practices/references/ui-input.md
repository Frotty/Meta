# Scene2D UI and input

## Compose once, measure at the assigned size

- Use Meta's TTF widgets, `MetaType`, `MetaSpacing`, `MetaColor` and semantic `MetaButtonTier`. Clone skin styles before changing fonts and copy shared colors before tinting. Reuse composed controls and Remix actions. Keep VisUI and libktx out.
- Choose `MetaFlexBox` for flows, `MetaGrid` for equal tracks, `MetaStack` for overlays and `MetaTable` for cell or span semantics. Invalidate parent measurements when wrapped width, alignment or membership changes. Avoid rebuilding rows in `sizeChanged()`.
- Start narrow and cascade `responsive` overrides with `from` in container UI units. Use `MetaResponsiveQuery.heightBelow` for short windows. Responsive item `visible(false)` collapses its gap. Plain actor invisibility reserves space. A filtered or collapsed row stays bound so it can return. Release old item rules on removal or reparenting.
- Keep sticky controls in `MetaWindow.controlTable` and scrolling content in `contentTable`. Header options use `setOptionsMenu` with `MetaMenu`. Let `MetaDialog` own actions, `MetaScrollPane` own nested wheel focus and `MetaUiManager` own docking.
- Use `MetaSearchList.bindQuery` for mounted rows. After translating labels, call `refreshMatches()` even on reopen. Reassigning an unchanged query does nothing. A `MetaSettingsSearch` result opens the destination tab and returns its mounted `MetaHighlight` for reveal and focus.

## Presentation lifetime and bindings

- A `MetaWindow` renews its scope on stage attachment. Detach tears it down. Raw Scene2D listeners survive detach. Install once with access to the current owner, or remove them on teardown. Reopen the same instance and check one action reaches one live handler.
- Measure actual translated strings. FreeType text uses the final physical size. Remix uses 2× sampling. Check the owning `FontProvider` and refresh stale fonts before setters, measurement, layout and draw, including detached widgets. Use `FontPixelSnap.kt` to snap translated origins on the physical grid. Preserve fractional advances.
- Bind `textValue`, `checkedValue`, `disabledValue` and `selectedValue` directly. Publish accepted text and `inputValidValue` together after Scene2D filtering or cancellation. Test paste, append and cut. Use `SliderWithButtons.committedSignal` or `committedValue` for `UIRenderer.uiScale` so a drag cannot move its own target.
- Bind undo and redo to `MetaTaskManager.canUndo` and `canRedo`. In `MetaActionList` call the row’s `select` callback on activation so selection survives focus moves.
- For a pooled HUD meter call `MetaSegmentedMeter.snapTo` on reassignment so the previous damage trail disappears.
- Bind `MetaPromptBar` to device and profile with `bindEntries`. Use Kenney glyphs by button position. Warm `MetaInputPrompt.requiredFonts` and `prewarm` at the target density for first-frame prompts.

## Follow one press through release

- Route input through `MetaInputProcessor`. Pair `pushExclusiveProcessor` with `popExclusiveProcessor`. Dispose the lease from `UIManager.temporarilyHideOtherWindows(owner)` in `MetaDialog.onHidden()` along with grabs and capture listeners. Covering a rebind dialog suspends keyboard and raw pad capture together. Test both close orders, matching release and final cursor restoration.
- `MetaNavigationScope` contains directional focus unless `navigationExits` permits leaving. Confirm enters slider adjustment. Back keeps the value. Keyboard focus owns editing keys even if rebound. Controller Back exits text editing.
- For co-op use `MetaUiInputProfiles`, distinct save keys and one `UiControlHelper` per player. Dispose screen-owned helpers. Later profiles start empty. Use `focusFirstIn`, `MetaControllerListener.assignPlayer` and `MetaKeyRebindDialog(controllerPlayer = …)`. Release held actions on reassignment and disconnect. See `docs/local-coop-input.md` for synthetic keys and shared bindings.

Use `GdxTestEnvironment.ensure()` for plain actors or `MetaHeadlessUi.install()` for real widgets. Validate with `MetaLayout.assertValid(root)` at breakpoints, short heights and fractional scales. Switch scripts via `Localization.selectLanguage` and measure before drawing. Headless draws are discarded. Inspect pixels in `:editor-desktop:runMetaUiPlayground` when a desktop run is authorized.
