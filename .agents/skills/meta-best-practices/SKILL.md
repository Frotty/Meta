---
name: meta-best-practices
description: Implement, review or tune Kotlin/libGDX games and desktop apps using Frotty/Meta. Use for Meta runtime and consumer code, reactive UI, input, asset loading, frame costs, shaders, saves and packaging. Skip unrelated Kotlin or libGDX projects.
---

# Meta best practices

Start with the target revision. In Meta, read `AGENTS.md` and applicable nested guidance. In a consumer, resolve the pinned JitPack commit or local substitution and inspect its source before recommending APIs. Verify Meta before advancing a consumer pin. Keep reusable behavior in `runtime`, LWJGL3 bindings in `runtime-desktop`, and gameplay, content and service policy in the app. The editor is optional.

Read the relevant references as needed.

- [UI and input](references/ui-input.md) covers layout, fonts, focus, dialogs and local co-op.
- [Runtime services](references/runtime.md) covers startup, assets, audio, saves and migrations.
- [Desktop and shipping](references/desktop.md) covers graphics profiles, shader passes, launchers, ProGuard, GraalVM and the Android boundary.

## Follow ownership through the next update

- Extend `Meta`. Resolve window, monitor, graphics and sound handlers through injection. `Meta.create()` installs them before defaults. Avoid `Meta.instance` for service lookup.
- Keep Scene2D, GL and reactive writes on the render thread. Resolve lazy services and snapshot worker inputs there. In `onShown()`, use `val jobs = reactiveScope.register(MetaJobScope())`. Submit blocking work with `jobs.io` and CPU work with `jobs.compute`. Apply results in `onDone`. Guard separately posted progress and superseded requests against a stale owner.
- Keep `super.dispose()` and normally `super.render()`. If replacing the latter, call `MetaJobs.drainCompletions()` before drawing and `MetaEntityWorld.endFrame()` afterward. Test shutdown with work queued, then create another session.

## Keep state observable and local

- Use `de.fatox.meta.reactive` as the single source of application state. Translate platform events at the boundary. Avoid parallel listener registries, polling and mirrored widget fields.
- Own mutable state with `signal`. Keep `computed` and equality callbacks pure. Use `reactiveScope.bindText(label) { … }` and other `MetaBind.kt` helpers for properties. An `effect` runs immediately and tracks reads. `subscribe` skips the initial delivery and runs its callback untracked. Use `peek()` or `untracked` for incidental reads.
- `batch` defers effects. Writes still commit if the block throws. Register per-run releases with `onCleanup`. Use the renewable `reactiveScope` in `onShown()` on `ReactiveScreenAdapter`, windows and dialogs. Dispose standalone scopes explicitly. A dormant computed releases upstream links and revalidates on demand.
- Handle `ReactiveCycleException` at the loop boundary. Name effects to locate feedback. For reactive core changes, combine reentrant writes, failures, cycles and mid-update disposal in one graph. Check exact deliveries, error order, cleanup and the next healthy update before a direct read can mask a missed notification.

## Protect the frame budget

- Keep simulation and render loops on primitive fields or reusable buffers. Publish only what the UI needs. For frequent reactive writes use primitive signals such as `intSignal` with `intValue`, `peekInt()` and `updateInt`. Generic `Signal<Int>` and derived numbers can box.
- Keep `act`, `draw`, measurement and layout free of per-frame allocations. Reuse scratch storage safely across nested calls. Iterate libGDX `Array` by index or `forEachValue` since its iterators cannot nest. Keep loop headers on one line. Reserve allocating `forEachEntryReentrant` for setup and teardown.
- For expensive culling, update `MetaSpatialIndex` incrementally and query with a margin covering the largest extent. It indexes origins. A simple scan may win for cheap bounds tests. Preserve slot order and test nested queries.
- Measure warmed updates and churn, including the cost after a thousand views close. Check outputs as well as allocations, texture binds and invalidations. Use `:runtime:perfCheck` and `AllocationProbe` for deterministic budgets. Compare timing separately across repeated equivalent runs without coverage probes.

## Verify the contract

For Meta runtime changes run `:runtime:compileKotlin :runtime:test` via the wrapper. Compile dependent modules for shared APIs. Run `:runtime:reactiveCoverage -PreactiveFuzzSeeds=4096` for reactive core changes. It enforces full line coverage and at least 98% of branches. Replay a reported seed with `:runtime:reactiveTest --tests "*Reactive*FuzzTest" -PreactiveFuzzStart=123 -PreactiveFuzzSeeds=1`. See the repository README for all gates.

For reviews, follow a real caller through failure, replacement or teardown. Report reachable defects by severity with file and line, impact, smallest compatible fix and regression case. State verification gaps. Keep review-only requests read-only.
