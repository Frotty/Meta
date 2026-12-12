# Local co-op UI input

Meta supports independent keyboard and assigned-controller navigation on one machine. See the
[README example](../README.md#runtime-conventions) for setting up a second cursor.

## Profile and controller ownership

`MetaUiInputProfiles` returns the injected `MetaUiInputBindings` for player one. Later profiles start empty.
If two profiles share a physical key, both receive it. Use `conflictingKeys` when committing a rebind and let
the game decide which player keeps the key.

`MetaControllerListener.assignPlayer` routes the controller through the assigned profile. Reassignment and
disconnect release held input from the previous route. Use `MetaKeyRebindDialog(controllerPlayer = ...)` to
capture the intended player's pad. Dispose each screen-owned `UiControlHelper` when the screen exits.

## Canonical key dispatch

Player one's pad sends canonical keys to screen-level `KeyListener` bindings. Navigation cursors use the pad's
player and action directly, so changing keyboard Confirm to Space leaves the pad's Confirm button working.
Player one also redispatches canonical keys for remapped keyboard actions. Every cursor must ignore this
redispatch, including any secondary cursor with a physical binding on that canonical key. `UiControlHelper`
uses a shared guard because global keyboard dispatch reaches every registered helper. Later players'
controller UI events are tagged by player.

## Focus presentation

The default overlay ring tracks player one. Give each cursor its own actor group with `focusFirstIn`.
A cell can draw its cursor state from the corresponding helper's reactive `focusedActor`. This also works
under the layout-only test renderer. If both helpers focus the same actor, the widget's boolean focus style
can clear when either helper moves away.

Any future per-player overlay must preserve existing `FocusRenderer.draw(Stage, Actor?, Float)` consumers.
A shared widget's boolean focus style would have to derive from whether any cursor still holds focus.

## Open design questions

Player-specific raw controller capture is supported. A general modal policy that captures only one player's
input would require a player-aware exclusive-processor stack. `saveProfile` and `loadProfile` operate on one
`MetaUiInputBindings` at a time. A game saving several profiles supplies a distinct metadata key for each player.
