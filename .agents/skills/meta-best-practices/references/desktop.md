# Desktop graphics and shipping

## Choose the backend before LWJGL starts

Set one `MetaDesktopGraphics` profile per process before `Lwjgl3Application`. Shader prefixes are global and supply `#version`. Omit a second directive in shader sources.

- `configure2D` targets desktop GL 2.1 / GLSL 120 or optional Windows x64 ANGLE / GLES 2. Package matching LWJGL GLES bindings and natives as shown in Meta's README. Preflight can fall back to OpenGL. For driver startup failures offer a restart with `preferAngle = false`.
- `configureGL33` supplies GLSL 330 core and Scene2D compatibility macros for the editor, multiple render targets and multisample textures. Give fragment outputs explicit, unique locations contiguous from zero. `GLShaderHandle` maps attachments by location.

## Review a frame across passes

- Reduce texture switches while preserving draw order. [SpriteBatch](https://libgdx.com/wiki/graphics/2d/spritebatch-textureregions-and-sprites) defers submission. Flush pending geometry before changing uniforms it depends on. Restore texture unit, viewport and blend state for the next pass.
- Use backbuffer pixels for full-resolution render targets and logical units for UI. Recheck both after display changes. Apply display settings through `MetaAudioVideoState.update(applyDisplay = true) { … }`. Ignore transitional bounds while `MetaDisplayTransition.inProgress`.
- Use `RenderBufferHandle.ensureAttachments` to reuse compatible targets. Build replacements before releasing working resources. Pair `begin()` and `end()` so multisample attachments resolve before readback or sampling. Bind current textures only from completed passes. Cache uniform names, never stale texture references. Plain libGDX [framebuffers](https://libgdx.com/wiki/graphics/opengl-utils/frame-buffer-objects) do not restore an enclosing FBO automatically.
- For HUD pixels, bundled shaders and resized FBO readback use `:editor-desktop:verifyEditorGraphics` on an authorized desktop. It runs hidden windows in fresh JVMs per profile. Test the game's passes separately. `:editor-desktop:graphicsSmokeClasses` only compiles the probe.

## Verify the shipped app

- Ship Java 25 for JVM desktop builds. Match `gradle.properties` pins and ship one SLF4J 2 provider. Put `-XX:+UseCompactObjectHeaders` and `--enable-native-access=ALL-UNNAMED` in launchers. Add `-XstartOnFirstThread` on macOS, including cross-built scripts. Train JVM AOT caches on the final app classpath. For frame stalls compare allocation and CPU samples in a short [JFR recording](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).
- Inspect installed scripts, ZIP and TAR. The editor already bundles dependencies into one JAR. Avoid duplicating its classpath in Windows scripts or distributions. Check native libraries, service descriptors, reflective controller loading and notices.
- Check reflective users such as libGDX JSON before dropping keep rules. [ProGuard](https://www.guardsquare.com/manual/configuration/usage) `-adaptclassstrings` can rewrite historical class-name literals. Test migrations on the renamed artifact. For native executables, verify reflection, JNI and resources against [Native Image reachability metadata](https://www.graalvm.org/jdk25/reference-manual/native-image/metadata/) for the packaged app.
- `:runtime:metadataSmokeClasses` only compiles the fixture. The optional `:runtime:verifyNativeMetadata` needs GraalVM 25 and native build tools. It obfuscates runtime code with shrinking and optimization disabled, leaves dependencies unchanged and runs a native save probe. Inspect `runtime/build/metadataSmoke/mapping.txt`. Retest the game with its real rules.
- Shared `runtime/src/main` also targets Java 17 through `runtime-android`. Isolate platform APIs behind the JVM and Android `RuntimePlatform` implementations. Run the wrapper with `-p ci/android-consumer :runtime-android:compileKotlin` for SDK-free compilation. Device behavior and bundled natives need separate verification. Preserve the graph across pause/resume and clear host-owned injection before replacing the app.
