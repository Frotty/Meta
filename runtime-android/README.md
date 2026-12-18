# Android runtime source set

Include this folder as a Gradle subproject in the Android application. Provide the Kotlin JVM and Kotlin serialization plugins at the Kotlin version from Meta's root gradle.properties. The consumer supplies gdx-backend-android and native libGDX and FreeType libraries for each supported ABI. The module emits Java 17 bytecode. The main Meta build still targets JDK 25 and requires no Android SDK.

The shared runtime uses GLES 2 shader headers, the host crash handler and three I/O workers on Android. The JVM variant retains the desktop exception handler, GLSL 120 and virtual threads. Both variants use the same codecs, controllers API, Meta UI and job completion path. An Android host that owns the global graph should clear MetaInject before initializing a replacement application. Activity pause and resume keep the same graph.

The OxRox editor exercises startup, assets, fonts, touch input, the Meta stage, storage and lifecycle. Desktop launchers, the framework editor, crash uploads, XPK and full platform services are outside that smoke test.
