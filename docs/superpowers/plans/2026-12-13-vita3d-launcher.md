# Vita3D PlayStation Vita × Material 3 Expressive 3D Launcher Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn Pico3D into a daily-driver Android Home Launcher rendering everything in pure-Java OpenGL ES 2.0 (sparkling PS Vita silk wave, thick glossy 3D PS Vita jewel app orbs, gooey M3E metaball-merging Category Bar / Niagara A–Z rail / 3D LiveArea Orbit with `▶ START` gate, 0-frame-locked GL labels, and pinch-in 3D PS Vita Pool Table) with modal-only Compose overlays for Search IME and Settings.

**Architecture:** Unified zero-copy `GLSurfaceView` OpenGL ES 2.0 renderer (`VitaLauncherRenderer` delegated from `Tiny3DRenderer`) paired with pure-Java zero-GC state/physics engines (`LauncherWorld`, `PoolPhysics3D`), async GPU icon & label atlases (`AppIconAtlas`, `GlLabelAtlas`), and Kotlin `LauncherApps` repository/preferences (`AppRepository`, `LauncherPrefs`). `ComposeView` mounts deferred via `root.post` strictly for Search Island keyboard input, Launcher Settings, Move Category picker, and the preserved 3D Physics Chamber HUD.

**Tech Stack:** Pure-Java OpenGL ES 2.0 (FP16 GLSL ES 1.00), Kotlin + Jetpack Compose Material 3 (modal sheets only), Android `LauncherApps` / `SoundPool` / `SharedPreferences`, JUnit 4 + Robolectric unit tests, Gradle `fast` R8 build.

**Spec:** `docs/superpowers/specs/2026-12-13-vita3d-launcher-design.md` (visual reference: `vita3d_authentic_vita_preview.png`).

## Global Constraints

- Target hardware: Pixel 9 Pro (GrapheneOS Android 16 / API 36, 120 Hz LTPO OLED, Mali-G715 via ANGLE-on-Vulkan); `minSdk = 24`, `compileSdk = 36`, `targetSdk = 36`.
- Preserve `signingConfigs` and `debug`/`release` `signingConfig` assignments in `app/build.gradle.kts`; keep `fast` R8 build (`isDebuggable = false`, `isMinifyEnabled = true`, `isShrinkResources = true`).
- Do **not** add `material-icons-core` or `material-icons-extended`; add any needed vector icons inline in `PicoIcons.kt`.
- Keep zero-copy `GLSurfaceView` HWC scanout (`0× MSAA`, opaque `RGB888 + 16-bit depth`), 3-tier LTPO pacing (`30 Hz` idle / `60 Hz` active / `120 Hz` Pool & benchmark), `15 Hz` idle sensors, `< 2 ms` active GL frames, `< 6 MB` idle launcher VRAM (lazy-load legacy sandbox PBR textures), and `< 60 ms` hot Home return.
- Preserve all 12 existing unit tests in `ExampleUnitTest.kt` and `ExampleRobolectricTest.kt`.
- Authentic **PS Vita × Material 3 Expressive** aesthetic (solid glossy 3D Vita domes + saturated M3E tonal gooey pills + electric Vita silk wave + sparkles — zero hollow clear iOS glass and zero Apple icons).
- Run Gradle via Windows PowerShell + JDK 21:
  `$env:ANDROID_HOME = 'C:\Users\lilly\AppData\Local\Android\Sdk'; $env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; & 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot\bin\java.exe' -cp gradle\wrapper\gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain <tasks> --no-daemon`

## Review Focus

1. **Mid-session uninstall / package removal:** Uninstalling a pinned app or an app currently open in 3D Orbit must prune cleanly without crashes, stale indices, or ghost orbs -> pinned in Task 1 & Task 2 tests.
2. **Non-default Home `SecurityException` on shortcuts:** Calling `LauncherApps.getShortcuts()` before Vita3D is default Home throws `SecurityException`; must return empty list cleanly so short-tap launches apps and long-press Orbit works -> pinned in Task 1 test.
3. **Dense A–Z letters (`>6` apps) and empty letters (`0` apps):** Two-zone A–Z drag must lock letter, scroll smoothly through apps #1..N, and gracefully ignore/skip empty letters -> pinned in Task 2 test.
4. **Pool pocket jaws and head-spot scratch collisions:** Fast shots into pocket mouths must pot cleanly (never tunnel or stick), and cue-ball scratch respawn when head spot is occupied must find a clear spot -> pinned in Task 5 test.
5. **Corner-orb LiveArea Orbit bounds clamping:** Opening 3D Orbit on a top-left, top-right, or bottom-right orb must keep all 4 sub-orbs and `▶ START` pill completely inside safe viewport margins without overlapping the top Category Bar or right A–Z rail -> pinned in Task 2 test.

---

## File Structure Overview

- **Launcher Data & Android Integration (`com.example.launcher`):**
  - `LauncherCategory.kt` — 5 looping categories (`HOME`, `ALL`, `TALK`, `MEDIA`, `PLAY`), wave theme mapping, accent colors.
  - `LauncherApp.kt` — immutable app & shortcut models (`LauncherApp`, `AppShortcutInfo`).
  - `AppClassifier.kt` — deterministic auto-categorization, initial `★ Home` seeding, A–Z bucketing, fuzzy search.
  - `LauncherPrefs.kt` — `SharedPreferences` store for pins, category overrides, settings.
  - `AppRepository.kt` — async `LauncherApps` loader, live package observer, safe shortcuts, launch/info/uninstall intents.
  - `AndroidManifest.xml` — `CATEGORY_HOME`, `CATEGORY_DEFAULT`, `singleTask`, `<queries>` for launcher activities.
- **3D Launcher State & Pool Physics (`com.example.engine`):**
  - `LauncherWorld.java` — pure-Java zero-GC 3D honeycomb layout, spring sway/ripple, category/page state, 3D LiveArea Orbit layout & metaball progress, two-zone Niagara A–Z rail state, pinch-to-Pool progress, idle predicate.
  - `PoolPhysics3D.java` — pure-Java Newtonian 3D pool physics reusing `Body3D` & `Quat` (`5/7` solid-sphere rolling, cushions, 6 pockets, cue-ball scratch, analytic ghost-ball aim raycast).
  - `PoolSoundEngine.java` — lazily synthesized PCM `SoundPool` (clack, cushion, pocket, cue strike).
- **GPU Atlases, Meshes & OpenGL ES 2.0 Shaders (`com.example.engine`):**
  - `AppIconAtlas.java` — background adaptive/legacy icon compositor into `1024×1024` mipmapped GL atlas (Page 1 Favorites first).
  - `GlLabelAtlas.java` — cached `512×512` `Space Grotesk` Canvas-to-GL label/glyph atlas + batched quad uploader (`0-frame lock`).
  - `PoolTableMesh.java` — 3D rosewood rails, pearl diamonds, brass collars, cushions, lit felt, 6 pockets, top ball tray, 3D cue stick, aim line.
  - `ShaderProgram.java` — adds `VITA_SPARKLE`, `VITA_ORB`, `GOOEY_CHROME` (FP16 SDF `smin` metaball merging), `GL_LABEL_QUAD`, and `POOL_TABLE` shaders.
  - `TextureManager.java` — splits `loadWaveOnly()` (boot, ~85 KB) vs lazy `loadSandboxMaterialsIfNeeded()`.
  - `VitaLauncherRenderer.java` — renders sparkling Vita wave, batched 3D Vita orbs, 0-frame GL labels, sculpted/gooey Category Bar + A–Z rail + pulsing corner orb + LiveArea Orbit, and 3D Pool table.
  - `Tiny3DRenderer.java` & `Pico3DSurfaceView.java` — routes between `MODE_LAUNCHER`, `MODE_POOL`, and `MODE_SANDBOX`, handles multi-touch launcher/pool gestures, and drives 3-tier LTPO frame pacing.
- **Activity & Modal Compose Overlays (`com.example`, `com.example.ui`):**
  - `MainActivity.kt` — native-first `Pico3DSurfaceView`, `onNewIntent` Home reset, Back press handling, deferred modal-only `ComposeView`.
  - `LauncherModals.kt` — Search Island (IME + fuzzy apps + shortcuts + web/URL), Launcher Settings sheet, Move Category sheet.
  - `PicoIcons.kt` — adds lightweight inline vector icons for launcher modals (search, star, info, delete, pool, settings, home).

---

### Task 1: Launcher Data Model, Classifier, Preferences, `AppRepository`, & `HOME` Manifest

**Files:**
- Create: `app/src/main/java/com/example/launcher/LauncherCategory.kt`
- Create: `app/src/main/java/com/example/launcher/LauncherApp.kt`
- Create: `app/src/main/java/com/example/launcher/AppClassifier.kt`
- Create: `app/src/main/java/com/example/launcher/LauncherPrefs.kt`
- Create: `app/src/main/java/com/example/launcher/AppRepository.kt`
- Modify: `app/src/main/AndroidManifest.xml:13-35`
- Test: `app/src/test/java/com/example/LauncherCoreTest.kt`

**Interfaces:**
- Consumes: `VitaWaveTheme.PRESETS` (`id` 0..7), Android `LauncherApps`, `SharedPreferences`.
- Produces:
  - `enum class LauncherCategory(val index: Int, val label: String, val waveThemeId: Int, val pillArgb: Int)` with `HOME(0, "Home", 1, 0xFFE3F7FF)`, `ALL(1, "All", 0, 0xFF2858C8)`, `TALK(2, "Talk", 2, 0xFF3E4BC8)`, `MEDIA(3, "Media", 6, 0xFF7B3EC8)`, `PLAY(4, "Play", 3, 0xFF1F9A58)`.
  - `data class AppShortcutInfo(val id: String, val packageName: String, val shortLabel: String)`
  - `data class LauncherApp(val key: String, val packageName: String, val activityName: String, val label: String, val sortLetter: Char, val category: LauncherCategory, val isSystemApp: Boolean, val shortcuts: List<AppShortcutInfo>)`
  - `object AppClassifier`: `classify(packageName: String, label: String, appCategory: Int): LauncherCategory`, `seedDefaultFavorites(apps: List<LauncherApp>, maxCount: Int = 10): List<String>`, `sortLetterFor(label: String): Char`, `fuzzyFilter(apps: List<LauncherApp>, query: String): List<LauncherApp>`.
  - `class LauncherPrefs(context: Context)`: `getPinnedKeys(): List<String>`, `togglePin(key: String): Boolean`, `setCategoryOverride(key: String, cat: LauncherCategory)`, `getCategoryOverride(key: String): LauncherCategory?`, `pruneMissingKeys(validKeys: Set<String>)`, plus settings getters/setters (`waveThemeMode: Int` where `-1` = Auto per category, `showHomeLabels: Boolean`, `tiltEnabled: Boolean`, `hapticsEnabled: Boolean`, `poolSoundsEnabled: Boolean`).
  - `class AppRepository(context: Context, prefs: LauncherPrefs)`: `loadAsync(onUpdated: (List<LauncherApp>, List<LauncherApp>) -> Unit)`, `registerCallbacks()`, `unregisterCallbacks()`, `queryShortcutsSafely(packageName: String): List<AppShortcutInfo>`, `launchApp(app: LauncherApp): Boolean`, `launchShortcut(shortcut: AppShortcutInfo): Boolean`, `openAppInfo(packageName: String)`, `requestUninstall(packageName: String)`, `isDefaultHome(): Boolean`, `openDefaultHomeSettings()`.

- [ ] **Step 1: Write failing unit tests in `app/src/test/java/com/example/LauncherCoreTest.kt`**

Test cases to include (using JUnit + Robolectric for `LauncherPrefs` & safe shortcut fallback):
- `classifier_routesCategoriesDeterministically()`: verifies `ApplicationInfo.CATEGORY_GAME` -> `PLAY`, `CATEGORY_SOCIAL` / `com.whatsapp` -> `TALK`, `CATEGORY_AUDIO`/`CATEGORY_VIDEO`/`camera` -> `MEDIA`, unknown utility -> `PLAY`, and `seedDefaultFavorites` picks up to 10 installed apps prioritizing core apps (dialer, messaging, camera, browser, settings).
- `classifier_fuzzyFilter_ranksPrefixBeforeSubstring()`: query `"ca"` ranks `"Camera"` and `"Calendar"` ahead of `"Podcast"`; empty query returns empty list.
- `prefs_pinUnpinAndPruneMissingKeys()`: pinning/unpinning preserves pin order, category override persists, and `pruneMissingKeys(validKeys)` removes uninstalled package keys cleanly (Review Focus #1).
- `repository_queryShortcutsSafely_returnsEmptyWhenNotDefaultHome()`: verifies `queryShortcutsSafely("com.example.test")` catches `SecurityException` and returns `emptyList()` without crashing (Review Focus #2).

- [ ] **Step 2: Run unit test to verify failure**

Run: Gradle `testDebugUnitTest --tests com.example.LauncherCoreTest`
Expected: FAIL (classes not defined).

- [ ] **Step 3: Implement `LauncherCategory.kt`, `LauncherApp.kt`, `AppClassifier.kt`, `LauncherPrefs.kt`, `AppRepository.kt`, and update `AndroidManifest.xml`**

- In `AndroidManifest.xml`: add `<queries><intent><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent></queries>`, set `android:launchMode="singleTask"` and `android:clearTaskOnLaunch="true"` on `.MainActivity`, and add `<category android:name="android.intent.category.HOME"/>` and `<category android:name="android.intent.category.DEFAULT"/>` to `MainActivity`'s intent-filter.
- In `AppRepository.kt`: exclude `context.packageName` (the launcher itself) from the launchable app list; load icons/activities on a single background `ExecutorService`; wrap `launcherApps.getShortcuts(...)` in `try/catch (SecurityException | IllegalStateException)` returning `emptyList()`.

- [ ] **Step 4: Run tests to verify pass**

Run: Gradle `testDebugUnitTest`
Expected: PASS (all 12 existing tests + 4 new `LauncherCoreTest` tests pass).

- [ ] **Step 5: Commit**

`git add app/src/main/AndroidManifest.xml app/src/main/java/com/example/launcher app/src/test/java/com/example/LauncherCoreTest.kt && git commit -m "feat(launcher): add core app model, classifier, prefs, repository, and HOME intent"`

---

### Task 2: 3D Vita Honeycomb Layout, Springs, LiveArea Orbit, & Two-Zone A–Z State Machine (`LauncherWorld.java`)

**Files:**
- Create: `app/src/main/java/com/example/engine/LauncherWorld.java`
- Test: `app/src/test/java/com/example/LauncherWorldTest.kt`

**Interfaces:**
- Consumes: `LauncherCategory` count (`5`), normalized screen coordinates `(0..1, 0..1)` & world camera frustum bounds.
- Produces (`LauncherWorld` — pure Java, zero-GC, GL-thread driven, testable on JVM without OpenGL):
  - Data snapshot buffers (flat primitive arrays for zero-GC rendering):
    - Visible honeycomb orbs (up to 16 active slots during page crossfade): `orbX[]`, `orbY[]`, `orbZ[]`, `orbRadius[]`, `orbScale[]`, `orbAlpha[]`, `orbAtlasSlot[]`, `orbAppIdx[]`, `orbTiltX[]`, `orbTiltY[]`, `visibleOrbCount`.
    - Active Orbit state: `orbitOpen`, `orbitIsSystemMode`, `orbitParentAppIdx`, `orbitProgress` (`0..1`), `orbitCenterX/Y/Z`, `orbitSubCount` (`0..4`), `orbitSubX/Y/Radius[]`, `orbitSubColorArgb[]`, `orbitSubBridge[]`, `orbitStartX/Y/W/H`.
    - Active A–Z rail state: `scrubberActive`, `scrubberKeepOpen`, `scrubberLetterLocked`, `scrubberLetterIdx`, `scrubberDropletY`, `scrubberDropletSwell` (`0..1`), `scrubberFanCount` (`0..6`), `scrubberFanScrollOffset`, `scrubberFanAppIdx[]`, `scrubberFanX/Y/Radius[]`, `scrubberFocusedSlot` (`-1..5`).
    - Category bar state: `categoryIndex` (`0..4`), `categoryVisualPos` (smooth spring float), `categoryMergeActive`, `pageIndex`, `pageCount`, `pageVisualPos`.
    - Pinch-to-Pool state: `pinchProgress` (`0..1`), `poolActive`.
  - Methods:
    - `setViewport(float widthPx, float heightPx, float topInsetPx, float bottomInsetPx)`
    - `setCatalog(int totalApps, int[] categoryMaskOrId, char[] sortLetters, int[] pinnedOrder, int[] atlasSlots)` (safe mid-session update that closes Orbit/Scrubber if target app disappeared!)
    - `step(float dt, float gx, float gy, float gz, float inertX, float inertY)`
    - `boolean isIdleSettled()`
    - `int hitTestOrb(float normX, float normY)` (returns app index or `-1`)
    - `int hitTestCategoryBar(float normX, float normY)` (`0..4` or `-1`)
    - `boolean hitTestCornerOrb(float normX, float normY)`
    - `boolean isInsideAzRail(float normX, float normY)`
    - `void onHorizontalDrag(float deltaNormX)`, `void onHorizontalRelease(float velocityNormX)`
    - `void onVerticalDrag(float deltaNormY)`, `boolean onVerticalRelease(float velocityNormY)` (returns `true` if Pull-Down Search triggered past `72 dp` / fast fling on Page 1!)
    - `void openOrbit(int appIdx, boolean systemMode, int subCount)`, `void closeOrbit()`, `int hitTestOrbit(float normX, float normY)` (`-2` = outside, `-1` = center orb / `▶ START`, `0..3` = sub-orb)
    - `void onAzTouchMove(float normX, float normY)`, `int onAzTouchUp(float normX, float normY)` (returns launched appIdx or `-1`)
    - `void onPinchProgress(float progress)`, `boolean onPinchRelease()` (returns `true` if crossed `0.80` -> enters Pool!)
    - `void pressOrbRipple(int appIdx)` (triggers `0.90×` Z press + outward spring wave to neighbors).

- [ ] **Step 1: Write failing JVM unit tests in `app/src/test/java/com/example/LauncherWorldTest.kt`**

Test cases:
- `honeycombLayout_placesTenOrbsIn3232PatternInsideSafeViewport()`: verifies 10 orbs on a `1080×2400` viewport arrange in 3-2-3-2 rows with zero overlap, clear of top category bar (`y > topInset + categoryBar`) and right A–Z rail (`x + r < railLeft`).
- `orbitLayout_cornerOrbsStayCompletelyInsideSafeBounds()`: opens Orbit on orbs at index `0` (top-left), `2` (top-right adjacent to A–Z rail), and `9` (bottom-right); asserts all 4 sub-orbs AND `▶ START` pill stay strictly inside safe margins with zero overlap (Review Focus #5).
- `azScrubber_denseLetterLocksAndScrollsAllFifteenApps_andEmptyLetterSkipsCleanly()`: loads 15 apps starting with `'S'` and 0 starting with `'X'`; drags on rail to `'S'`, slides left into fan zone to lock `'S'`, drags vertically to scroll through index 14 without changing letter, releases to launch app #14; confirms `'X'` produces `scrubberFanCount == 0` with no crash (Review Focus #3).
- `catalogRemoval_prunesOpenOrbitSafely()`: opens Orbit on app #3, calls `setCatalog(...)` with app #3 removed; asserts `orbitOpen == false` and zero out-of-bounds indices (Review Focus #1).
- `idleSettled_becomesTrueAfterSpringsConverge()`: triggers horizontal swipe + press ripple, steps 120 frames (`2.0s`), asserts `isIdleSettled() == true`.

- [ ] **Step 2: Run unit test to verify failure**

Run: Gradle `testDebugUnitTest --tests com.example.LauncherWorldTest`
Expected: FAIL (`LauncherWorld` not defined).

- [ ] **Step 3: Implement `LauncherWorld.java`**

Use damped harmonic oscillators matching spec spring tokens (`bouncy`: ζ=0.55, ω=20; `firm`: ζ=0.86, ω=22; `gentle`: ζ=1.0, ω=14). Ensure category swipe loops modulo 5 (`(cat + 5) % 5`), vertical paging loops past last page (`(page + 1) % pageCount`) while pulling down on Page 1 accumulates `pullSearchProgress`, and `orbitLayout` tests candidate arc angles (upper-left, upper-right, lower-left, lower-right, 2-col side cluster) picking the first placement with 100% safe-bounds clearance.

- [ ] **Step 4: Run tests to verify pass**

Run: Gradle `testDebugUnitTest`
Expected: PASS (all existing + `LauncherCoreTest` + `LauncherWorldTest`).

- [ ] **Step 5: Commit**

`git add app/src/main/java/com/example/engine/LauncherWorld.java app/src/test/java/com/example/LauncherWorldTest.kt && git commit -m "feat(engine): add zero-GC 3D Vita honeycomb, Orbit, and A-Z state machine"`

---

### Task 3: Async GPU `AppIconAtlas`, 0-Frame-Locked `GlLabelAtlas`, & Lazy Sandbox PBR Textures

**Files:**
- Create: `app/src/main/java/com/example/engine/AppIconAtlas.java`
- Create: `app/src/main/java/com/example/engine/GlLabelAtlas.java`
- Modify: `app/src/main/java/com/example/engine/TextureManager.java`
- Test: `app/src/test/java/com/example/AtlasLayoutTest.kt`

**Interfaces:**
- Consumes: `PackageManager` / `LauncherApps` icons, `res/font/space_grotesk.ttf` (with sans-serif fallback), `GLES20`.
- Produces:
  - `AppIconAtlas`:
    - `static final int ATLAS_SIZE = 1024;`, `static final int TILE_SIZE = 96;`, `static final int COLS = 10;`, `static final int MAX_TILES = 100;` (10×10 grid inside 1024×1024 -> `4.0 MB` base / `5.3 MB` mipmapped, or `80px` tiles if >100 apps -> up to 144 apps in a single `1024×1024` texture!). Let's standardize **`TILE_SIZE = 80`, `COLS = 12`, `MAX_TILES = 144`** in a single `1024×1024` texture (80px crisp mipmapped tiles hold 144 apps in ONE texture = **~4.0 MB** VRAM with `GL_LINEAR` or `5.3 MB` mipmapped, single draw call for ALL apps!).
    - `static void getTileUvRect(int slot, float[] out4)` -> `[u0, v0, uScale, vScale]` (pure math, unit-tested!).
    - `int allocateOrGetSlot(String key)`, `void rasterizeIconAsync(Context ctx, String key, Drawable icon, boolean highPriority)`, `int uploadPendingBatchOnGlThread(int maxPerFrame)` (uploads up to 8 dirty tiles/frame via `glTexSubImage2D` with `GL_LINEAR_MIPMAP_NEAREST`, returning uploaded count), `int getTextureId()`, `int getGpuBytes()`, `void delete()`.
    - Icon compositing: extracts vibrant background color + renders centered `AdaptiveIconDrawable` foreground (or harmonious radial Vita enamel backdrop for legacy icons) so every orb has rich, uniform full-bleed PS Vita dome art + dominant rim color `int getDominantColorArgb(int slot)` for colored caustic bounce!
  - `GlLabelAtlas`:
    - `512×512` `RGBA_8888` Canvas-to-GL texture atlas (`1.0 MB` VRAM, `GL_LINEAR`, no mipmaps needed) packed into clean rows:
      - Row bands for cached single-line app labels (`128×28` px cells -> 4 cols × 12 rows = 48 LRU-cached crisp `Space Grotesk` white-with-shadow labels, re-baked only on cache miss!)
      - Fixed bottom strip for Category names (`Home`, `All`, `Talk`, `Media`, `Play`), A–Z ticks (`★`, `A`–`Z`, `#`), `▶ START`, Orbit labels (`Pin`, `Category`, `App Info`, `Uninstall`, `Pool`, `Settings`), and Pool `SHOTS` digits `0–9`!
    - `void ensureInitialized(Context ctx)`, `void getLabelUv(String text, boolean pillStyle, float[] outUv4, float[] outAspect1)`, `void flushDirtyToGl()`, `int getTextureId()`, `int getGpuBytes()`, `void delete()`.
  - `TextureManager`:
    - Add `public void loadWaveOnly(Context context)` (loads only slot 5 — the `128×128` silk wave texture, **85 KB VRAM** — so launcher cold boot skips the 5 legacy marble/wood/copper/stone/checker textures!).
    - Add `public void ensureSandboxMaterialsLoaded(Context context)` (lazy-loads slots `0..4` only if the user opens the "3D Physics Chamber" mode!).

- [ ] **Step 1: Write failing unit tests in `app/src/test/java/com/example/AtlasLayoutTest.kt`**

Test cases:
- `iconAtlas_uvRects_areInsetInsideBoundsWithZeroBleed()`: verifies all 144 slots stay strictly within `[0, 1]` with half-texel inset and never overlap neighboring tiles.
- `iconAtlas_slotAllocation_recyclesAndCapsGracefully()`: allocates 150 keys without throwing and returns valid slot indices `< 144`.
- `textureManager_waveOnlyVram_staysTiny()`: verifies `TextureManager.WAVE_ONLY_GPU_BYTES < 128 * 1024`.

- [ ] **Step 2: Run unit test to verify failure**

Run: Gradle `testDebugUnitTest --tests com.example.AtlasLayoutTest`
Expected: FAIL (`AppIconAtlas` not defined).

- [ ] **Step 3: Implement `AppIconAtlas.java`, `GlLabelAtlas.java`, and lazy split in `TextureManager.java`**

- Ensure `AppIconAtlas` uses `Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, ARGB_8888)` on a single reusable scratch tile per worker, extracts dominant saturated hue for caustic glow, and queues raw RGBA `ByteBuffer` slices into a lock-free concurrent queue drained `maxPerFrame = 8` tiles per frame on the GL thread (Favorites queued first -> Page 1 crisp on Frame 1–2!).
- Ensure `GlLabelAtlas` loads `ResourcesCompat.getFont(ctx, R.font.space_grotesk)` (with `Typeface.DEFAULT_BOLD` fallback), draws white text with crisp 2px dark shadow, and only calls `GLUtils.texSubImage2D` on dirty cells (`0` uploads at idle!).

- [ ] **Step 4: Run tests to verify pass**

Run: Gradle `testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Commit**

`git add app/src/main/java/com/example/engine/AppIconAtlas.java app/src/main/java/com/example/engine/GlLabelAtlas.java app/src/main/java/com/example/engine/TextureManager.java app/src/test/java/com/example/AtlasLayoutTest.kt && git commit -m "feat(gl): add async GPU app icon atlas, 0-frame GL label atlas, and lazy sandbox textures"`

---

### Task 4: OpenGL ES 2.0 Shaders & `VitaLauncherRenderer` (Sparkling Wave, 3D Vita Orbs, Gooey M3E Chrome, GL Labels)

**Files:**
- Modify: `app/src/main/java/com/example/engine/ShaderProgram.java`
- Create: `app/src/main/java/com/example/engine/VitaLauncherRenderer.java`
- Test: `app/src/test/java/com/example/ShaderAuditTest.kt`

**Interfaces:**
- Consumes: `VitaWaveMesh`, `BatchedSphereMesh`, `VitaWaveTheme`, `AppIconAtlas`, `GlLabelAtlas`, `LauncherWorld`, `TextureManager.getWaveTextureId()`.
- Produces:
  - New GLSL ES 1.00 FP16 shaders in `ShaderProgram.java`:
    1. `VITA_SPARKLE_VERTEX_SHADER` / `VITA_SPARKLE_FRAGMENT_SHADER` — draws 24 drifting, twinkling soft circular bokeh motes over the silk wave (1 draw call, additive blend).
    2. `VITA_ORB_VERTEX_SHADER` / `VITA_ORB_FRAGMENT_SHADER` — renders up to `16` batched 3D PS Vita jewel orbs per draw call with per-orb `uOrbPosR[16]`, `uOrbUvRect[16]`, `uOrbAccentAlpha[16]` (dominant rim RGB + opacity/halo flag), view-aligned curved dome projection + tilt inner-roll parallax, crisp bright inner bevel ring, strong curved upper PS Vita gloss crescent, colored caustic bottom bounce light, and pulsing cyan selection halo on the lifted Orbit orb!
    3. `GOOEY_CHROME_VERTEX_SHADER` / `GOOEY_CHROME_FRAGMENT_SHADER` — FP16 analytical SDF polynomial smooth-minimum (`smin(a, b, k)`) shader taking up to `uPrimCount` (`≤ 12`) rounded-capsule/circle primitives (`uPrimBox[12]` = `(cx, cy, halfW, halfH)`, `uPrimRadK[12]` = `(radius, mergeGroup, gloss, alpha)`, `uPrimCol[12]` = `vec4(r,g,b,bevel)`). Evaluates signed distance + analytic gradient normal -> renders solid glossy sculpted M3E tonal pills/droplets/orbit-bridges with smooth color-blended necks, bright top specular bevel, and soft drop shadow! At idle (no active merge), runs with `uPrimCount <= 6` and `k = 0.0` (tight fast path ~0.05 ms).
    4. `GL_QUAD_VERTEX_SHADER` / `GL_QUAD_FRAGMENT_SHADER` — batched alpha-blended textured 2D quads for 0-frame-locked `GlLabelAtlas` text, category labels, A–Z ticks, pulsing top-right Vita corner orb, left page dots, and `▶ START` gate pill.
  - `VitaLauncherRenderer`:
    - `void onSurfaceCreated(Context ctx, TextureManager textures, VitaWaveMesh waveMesh, BatchedSphereMesh orbBatch, AppIconAtlas iconAtlas, GlLabelAtlas labelAtlas)`
    - `void onSurfaceChanged(int w, int h, float[] vpMatrix, float cameraZ)`
    - `void drawLauncherFrame(LauncherWorld world, float waveTimeSec, float tiltX, float tiltY, float[] curTheme, int[] outDrawCallsAndTris)`
    - `int getGpuBytes()`

- [ ] **Step 1: Write failing static shader uniform/attribute/varying audit test in `app/src/test/java/com/example/ShaderAuditTest.kt`**

Parses all shader source strings in `ShaderProgram.java` (`VITA_SPARKLE_*`, `VITA_ORB_*`, `GOOEY_CHROME_*`, `GL_QUAD_*`, plus existing shaders) and asserts:
- Every `varying` in a fragment shader is declared in its paired vertex shader with matching type.
- Zero `smoothstep(a, b, x)` calls with literal `a >= b`.
- Every shader uses `precision mediump float;` (FP16) and respects GLES 2.0 uniform limits (`<= 128` vec4s).

- [ ] **Step 2: Run test to verify failure**

Run: Gradle `testDebugUnitTest --tests com.example.ShaderAuditTest`
Expected: FAIL (new shader constants not defined yet).

- [ ] **Step 3: Add the 4 GLES 2.0 shaders to `ShaderProgram.java` and implement `VitaLauncherRenderer.java`**

- Render order in `drawLauncherFrame()`:
  1. Pass 1 (Opaque Early-Z): Batched 3D PS Vita jewel orbs (`VITA_ORB`) for Home honeycomb + Orbit lifted orb/sub-orbs + A–Z fanned orbs.
  2. Pass 2 (Depth `GL_LEQUAL` behind orbs): Native-res FP16 PS Vita silk wave (`vitaBgShader`) + 24 twinkling bokeh sparkles (`vitaSparkleShader`).
  3. Pass 3 (Blended 2D/2.5D UI Chrome — 0-frame locked!):
     - Soft drop shadows beneath orbs.
     - Smoked-sapphire top status strip + pulsing cyan top-right Vita corner orb.
     - `GOOEY_CHROME` pass for Top Category Bar (active cyan-white capsule gooey-merging into colored category pills), Right Niagara A–Z rail + emerging `M` droplet, and Orbit color-blended gooey bridges + `▶ START` pill.
     - `GL_QUAD` single batched draw call for all `GlLabelAtlas` single-line orb labels, category names, A–Z letter ticks/droplet letter, Orbit tooltips, and `▶ START` text + left-edge Vita page dots!
- Keep all float arrays pre-allocated as fields (`0` per-frame heap allocations!).

- [ ] **Step 4: Run tests to verify pass**

Run: Gradle `testDebugUnitTest`
Expected: PASS (including `ShaderAuditTest`).

- [ ] **Step 5: Commit**

`git add app/src/main/java/com/example/engine/ShaderProgram.java app/src/main/java/com/example/engine/VitaLauncherRenderer.java app/src/test/java/com/example/ShaderAuditTest.kt && git commit -m "feat(gl): add sparkling Vita wave, 3D Vita jewel orb, gooey M3E chrome, and GL label renderer"`

---

### Task 5: 3D PS Vita Pool Table Physics (`PoolPhysics3D`), 3D Table Mesh (`PoolTableMesh`), & Procedural Audio (`PoolSoundEngine`)

**Files:**
- Create: `app/src/main/java/com/example/engine/PoolPhysics3D.java`
- Create: `app/src/main/java/com/example/engine/PoolTableMesh.java`
- Create: `app/src/main/java/com/example/engine/PoolSoundEngine.java`
- Modify: `app/src/main/java/com/example/engine/ShaderProgram.java` (add `POOL_TABLE` shader)
- Test: `app/src/test/java/com/example/PoolPhysics3DTest.kt`

**Interfaces:**
- Consumes: `Body3D`, `Quat`, `BatchedSphereMesh`, `AppIconAtlas`, `GlLabelAtlas`, `TactileHapticsEngine`.
- Produces:
  - `PoolPhysics3D` (pure Java, zero-GC, JVM unit-tested):
    - Table play area bounds `(playHalfW, playHalfH)`, 6 pockets (4 corners radius `2.9 * ballR`, 2 sides radius `2.2 * ballR`, jaws cut out of cushions).
    - `void rackFromApps(int[] atlasSlots, int count, float playHalfW, float playHalfH)` (racks up to 10 app balls in tight triangle/cluster on upper half + cue ball on lower head spot).
    - `void aimByAngleDelta(float deltaRad)`, `void setCueAngle(float angleRad)`, `void setPowerPull(float norm01)`, `boolean shoot()` (strikes cue ball up to `13.5 u/s`, increments `shots`, returns true if fired).
    - `void step(float dt)` (8 substeps/frame: real Coulomb cloth sliding friction -> exact `5/7` solid-sphere rolling transition, rolling resistance, elastic ball-on-ball clacks `e = 0.92`, cushion rebounds `e = 0.72` outside pocket jaws, pocket drops into `pottedAtlasSlots[]`, cue-ball scratch respawn at clear head spot once balls stop!).
    - `void computeAimGuide(float[] out7)` -> `[hitX, hitY, hitType (0=cushion,1=ball), objDirX, objDirY, ghostX, ghostY]`.
    - `boolean areAllBallsStopped()`, `boolean isCleared()`, `int getShots()`, `int getPottedCount()`, `int getPottedAtlasSlot(int i)`.
    - Per-frame audio/haptic event fields: `frameClackSpeed`, `frameCushionSpeed`, `framePocketDrop`, `frameCueStrike`.
  - `PoolTableMesh`: builds 3D beveled rosewood-mahogany rails, pearl diamond sights, brass pocket collars, shaded green rubber cushions, lit teal-emerald felt, 6 recessed dark pockets, recessed top wood tray, 3D tapered maple-and-ebony cue stick, and dashed cyan-white ghost-ball aim guide.
  - `PoolSoundEngine`: lazily generates 4 short 16-bit mono 22050 Hz PCM buffers in memory (phenolic clack, cushion thump, pocket thunk+rattle, cue strike) into `SoundPool` only on first Pool entry; respects `enabled` toggle and media volume.

- [ ] **Step 1: Write failing unit tests in `app/src/test/java/com/example/PoolPhysics3DTest.kt`**

Test cases:
- `cueShot_slidesThenTransitionsToFiveSeventhsNoSlipRoll()`: shoots cue ball with 0 spin on open felt; verifies initial slip slows linear speed while building rolling angular velocity until `|w * r - v| < 0.08` near `5/7` speed, then coasts smoothly to full stop.
- `fastShotIntoCornerPocketJaw_potsBallCleanlyWithoutTunneling()`: aims directly at top-left pocket mouth at full power (`norm = 1.0`); asserts ball pots (`pottedCount == 1`) and never escapes rail bounds (Review Focus #4).
- `cueBallScratch_respawnsAtClearSpotWhenHeadSpotOccupied()`: pots cue ball while an object ball is parked on exact head spot; steps until balls stop; asserts cue ball respawns inside play area with `dist >= 2 * r` from the parked object ball (Review Focus #4).
- `aimGuide_predictsObjectBallHitAndDeflectionDirection()`: places object ball straight ahead of cue ball; asserts `computeAimGuide` returns `hitType == 1` and `objDir` aligned along center-to-center line.

- [ ] **Step 2: Run unit test to verify failure**

Run: Gradle `testDebugUnitTest --tests com.example.PoolPhysics3DTest`
Expected: FAIL (`PoolPhysics3D` not defined).

- [ ] **Step 3: Implement `PoolPhysics3D.java`, `PoolTableMesh.java`, `PoolSoundEngine.java`, and `POOL_TABLE` shader in `ShaderProgram.java`**

- Render Pool app balls using the exact same `VITA_ORB` shader + `BatchedSphereMesh` + `AppIconAtlas` (giving gleaming 3D phenolic PS Vita billiard balls rotating with their true `Quat` orientation!), plus a pure-ivory glossy cue ball, the top-rail potted ball tray, `SHOTS N` M3E badge via `GlLabelAtlas`, and the glowing cyan-to-amber vertical M3E power slider via `GOOEY_CHROME`!

- [ ] **Step 4: Run tests to verify pass**

Run: Gradle `testDebugUnitTest`
Expected: PASS (all existing + Tasks 1–5 tests, including `ShaderAuditTest` & `PoolPhysics3DTest`).

- [ ] **Step 5: Commit**

`git add app/src/main/java/com/example/engine/PoolPhysics3D.java app/src/main/java/com/example/engine/PoolTableMesh.java app/src/main/java/com/example/engine/PoolSoundEngine.java app/src/main/java/com/example/engine/ShaderProgram.java app/src/test/java/com/example/PoolPhysics3DTest.kt && git commit -m "feat(pool): add 3D Vita pool physics, 3D rosewood table mesh, and procedural clack audio"`

---

### Task 6: Wire Full Launcher (`Tiny3DRenderer`, `Pico3DSurfaceView`, `MainActivity`, Modal Compose Search & Settings) + Live Pixel 9 Pro Verification

**Files:**
- Modify: `app/src/main/java/com/example/engine/Tiny3DRenderer.java`
- Modify: `app/src/main/java/com/example/engine/Pico3DSurfaceView.java`
- Modify: `app/src/main/java/com/example/MainActivity.kt`
- Create: `app/src/main/java/com/example/ui/LauncherModals.kt`
- Modify: `app/src/main/java/com/example/ui/PicoIcons.kt`
- Modify: `app/src/main/java/com/example/ui/SandboxScreen.kt` (add clean back-to-Launcher button when opened from Settings -> "3D Physics Chamber")

**Interfaces:**
- Consumes: `AppRepository`, `LauncherPrefs`, `LauncherWorld`, `AppIconAtlas`, `GlLabelAtlas`, `VitaLauncherRenderer`, `PoolPhysics3D`, `PoolTableMesh`, `PoolSoundEngine`, `TactileHapticsEngine`, `AdaptiveSensorController`.
- Produces:
  - Engine modes in `Tiny3DRenderer` / `Pico3DSurfaceView`: `MODE_LAUNCHER` (default on boot!), `MODE_POOL`, `MODE_SANDBOX` (optional preserved 3D Marble Chamber, lazy-loading `pico3d_textures.pack`).
  - `Pico3DSurfaceView.LauncherCallback`: `onOpenSearch()`, `onOpenSettings()`, `onOpenCategoryPicker(appKey: String)`, `onLaunchApp(appKey: String)`, `onLaunchShortcut(appKey: String, shortcutId: String)`, `onAppInfo(appKey: String)`, `onUninstallApp(appKey: String)`, `onTogglePin(appKey: String)`, `onModeChanged(mode: Int)`.
  - `LauncherModals.kt`:
    - `SearchIslandOverlay(...)` — M3E tonal search capsule with auto-focused `BasicTextField`, fuzzy app results + top-hit shortcuts, Enter-to-launch (app / URL / `ACTION_WEB_SEARCH`), discreet Settings button.
    - `LauncherSettingsSheet(...)` — Set Default Home App, Wave Theme (Auto per Category vs Locked preset), Show/Hide Home Labels, Tilt & Inertia toggle, Haptics toggle, Pool Sounds toggle, Quick-Launch **3D Pool Table**, and **Open 3D Physics Chamber**.
    - `CategoryPickerSheet(...)` — compact M3E tonal selector to move an app between `Talk`, `Media`, `Play`, or toggle `★ Home` pin.
  - `MainActivity.kt`:
    - Starts `AppRepository.loadAsync()` + `TextureManager.prewarmAsync()` immediately in `onCreate()`, mounts `Pico3DSurfaceView` natively first (instant Frame 1!), defers modal-only `ComposeView` to `root.post`.
    - Handles `onNewIntent()` (Home press -> dismiss modals / close Orbit / exit Pool / return to `★ Home` page 0) and `OnBackPressedCallback` (dismiss modal -> close Orbit -> close A–Z fan -> exit Pool -> exit Sandbox -> stay on Home without killing Activity!).

- [ ] **Step 1: Add missing inline vector icons to `PicoIcons.kt`**

Add lightweight 24dp vectors: `Search`, `Star`, `Settings`, `Info`, `Delete`, `Home`, `SportsEsports` (for Pool/Games), `ArrowBack`.

- [ ] **Step 2: Wire `VitaLauncherRenderer`, `LauncherWorld`, `PoolPhysics3D`, `AppIconAtlas`, `GlLabelAtlas`, and mode switching into `Tiny3DRenderer.java` and `Pico3DSurfaceView.java`**

- Multi-touch handler in `Pico3DSurfaceView.onTouchEvent`:
  - `MODE_LAUNCHER`: routes two-finger pinch (`ScaleGestureDetector`) to `LauncherWorld.onPinchProgress()`, right-edge touches to A–Z two-zone scrubber, top bar taps to category switching, top-right corner orb tap to Settings, short tap to Orbit (if shortcuts) or direct launch, long-press (`420 ms` runnable cancelled on drag slop) to System Action Orbit (or Settings on empty space), horizontal drag to category swipe, vertical drag to page swipe / Pull-Down Search!
  - `MODE_POOL`: routes right-edge power slider drag to `PoolPhysics3D.setPowerPull()` / `shoot()`, felt drag to `aimByAngleDelta()`, two-finger pinch-out or long-press felt to exit / re-rack, firing `PoolSoundEngine` + `TactileHapticsEngine` events each frame!
  - `MODE_SANDBOX`: preserves existing raycast grab/flick/wave behavior verbatim!
- Idle pacing: in `MODE_LAUNCHER`, drops cleanly to `30 Hz` LTPO (`RENDERMODE_WHEN_DIRTY` + 33 ms wave pulse) and `15 Hz` sensors whenever `launcherWorld.isIdleSettled()` AND all pending icon tiles are uploaded!

- [ ] **Step 3: Build `LauncherModals.kt` and wire `MainActivity.kt` + `SandboxScreen.kt` back button**

- Keep `ComposeView` completely invisible/empty when no modal or Sandbox HUD is open so idle Home runs zero Compose compositions!

- [ ] **Step 4: Run full unit test suite & build `assembleDebug` + `assembleFast`**

Run: Gradle `testDebugUnitTest assembleDebug assembleFast`
Expected: `BUILD SUCCESSFUL`, all unit tests (12 existing + Tasks 1–5 new tests) pass with 0 failures and 0 R8 issues.

- [ ] **Step 5: Deploy `app-fast.apk` to Pixel 9 Pro and verify visually & thermally**

Run: `android.exe run --device 54111FDAP001RW --apks app\build\outputs\apk\fast\app-fast.apk --activity com.example.MainActivity`
Capture and visually inspect live screenshots on Pixel 9 Pro covering:
1. Home screen (`★ Home` 3D Vita orbs + labels + sparkling wave + Category Bar + A–Z rail + corner orb)
2. Category swipe / A–Z droplet gooey merge
3. 3D LiveArea Orbit with `▶ START` gate
4. Pinch-in 3D Pool Table mode
5. Pull-down Search Island & Launcher Settings + 3D Physics Chamber fallback
Verify: 0 crashes/exceptions in logcat, smooth 30 Hz LTPO idle settling, fast boot & hot Home return.

- [ ] **Step 6: Final commit**

`git add -A && git commit -m "feat(launcher): ship Vita3D PlayStation Vita x M3E 3D Android launcher"`
