# Vita3D — PlayStation Vita × Material 3 Expressive 3D Android Launcher Design Spec

Date: 2026-12-13  
Project: `c:\Users\lilly\pico3d` (`com.aistudio.pico3d.kvrxmp`)  
Visual Reference Approved: `vita3d_authentic_vita_preview.png`  
Target Hardware: Pixel 9 Pro (GrapheneOS Android 16 / API 36, 120 Hz LTPO OLED, Mali-G715 via ANGLE-on-Vulkan), minSdk 24, compileSdk 36.

---

## 1. Intent & Why

Transform Pico3D's ultra-lightweight pure-Java OpenGL ES 2.0 + Newtonian 3D physics engine into a **daily-driver Android Home Launcher** that runs coolly and instantaneously every time the user closes an app.

The user wants:
- **Unmistakable PlayStation Vita LiveArea soul** (NOT sterile iPhone minimalism and NOT hollow clear iOS Liquid Glass): electric cobalt-azure silk waves with twinkling light motes, thick jewel-like glossy 3D domes with beveled specular rims, pulsing Vita corner status orb, colorful glossy sub-orbs + `▶ START` gate pill, and PlayStation mini-game polish.
- **Material 3 Expressive (`M3E`) fluidity & boldness:** vibrant color-coded tonal pills, expressive spring physics (`bouncy`, `firm`, `gentle`), crisp readable typography, and **fluid gooey metaball merging** where active category pills, the Niagara A–Z droplet, and Orbit sub-orbs stretch, neck, and merge smoothly out of their parent bars and orbs.
- **Niagara Launcher ergonomics:** cohesive uniform icon presentation inside the glossy Vita domes + a right-edge **A–Z thumb bar** for effortless one-handed access to any installed app.
- **`phone2`-inspired launcher flows elevated into real 3D:** staggered 3-2-3-2 honeycomb grid, swipeable looping Categories, tap/long-press **3D LiveArea Orbit ("sub thingies")**, pull-down Search Island, and **pinch-in 3D Pool Table** mode.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
1. **Real Android Home Launcher:** Register `MainActivity` with `CATEGORY_HOME` + `CATEGORY_DEFAULT`, handle `onNewIntent` (Home press cleanly returns to `★ Home` / dismisses Orbit / exits Pool), load all installed launchable apps via `LauncherApps`, and react live to package installs/uninstalls/changes.
2. **Authentic 3D PS Vita Jewel Orbs:** Render every app as a solid, vibrant, thick-walled glossy 3D sphere (`BatchedSphereMesh` + `VITA_ORB` shader + async GPU `AppIconAtlas`) featuring full-bleed cohesive icon artwork, bright curved inner bevel ring, strong Vita top crescent gloss, colored bottom caustic bounce, tilt-driven depth parallax, soft drop shadow, and a crisp single-line white app label underneath (rendered in GL for 0-frame lock).
3. **Sparkling PS Vita Silk Wave + Corner Status Jewel:** Extend our native-res FP16 silk wave with subtle twinkling floating bokeh light motes (~24 analytic/instanced particles, near-zero GPU cost), per-category dynamic palette morphing (`★ Home` Electric Vita Blue, `All` Deep Cobalt, `Talk` Oceanic Teal, `Media` Rose-Amethyst, `Play` Emerald-Aurora), a sleek smoked-sapphire top header, and the pulsing cyan **Vita corner status orb** (tapping opens quick Settings / Pool / 3D Chamber).
4. **Fluid Gooey Metaball Merging (M3E × Vita Surfaces):** An FP16 analytical SDF smooth-minimum (`smin`) GL pass rendering color-blended, specular-beveled glossy solid/tonal bridges (zero hollow clear glass!) for:
   - Top **Category Bar** (`★ Home`, `All`, `Talk`, `Media`, `Play`): bright cyan-white active capsule stretching and gooey-merging smoothly into neighboring colored category pills on swipe/tap.
   - Right-edge **Niagara A–Z Rail**: gleaming cyan-white letter droplet swelling and gooey-merging smoothly *out* of the beveled sapphire vertical rail during thumb scrubbing.
   - **3D LiveArea Orbit:** Color-coded glossy jewel sub-orbs budding out of / melting back into the lifted parent orb via smooth color-blended gooey bridges.
5. **3D LiveArea Orbit ("Sub Thingies") + `▶ START` Gate:** Tap an orb with shortcuts (or long-press any orb for system actions: `Pin/Unpin`, `Category`, `App Info`, `Uninstall`) -> orb lifts forward in 3D with a pulsing cyan Vita halo, color-coded glossy jewel sub-orbs bud out on `spring/bouncy` (40 ms stagger), and a crisp **PS Vita `▶ START` pill** appears underneath (tap orb or `▶ START` to open the app; apps with zero shortcuts launch immediately on short tap).
6. **Pull-Down Search Island:** Pull down past Page 1 to reveal a clean M3E tonal Search capsule with instant fuzzy app search, top-hit shortcuts, web/URL launch, and a discreet Settings button.
7. **Pinch-In 3D PS Vita Pool Table Mode:** Pinch in on any Home page to shrink and rack the visible page's 3D Vita orbs onto a real 3D OpenGL ES 2.0 rosewood-and-brass pool table (beveled mahogany/rosewood rails, pearl diamond sights, brass pocket collars, radial-lit teal-emerald felt, 6 deep pockets, top-rail potted ball tray & `SHOTS` pill, white 3D cue ball, maple-and-ebony 3D cue stick + dashed cyan-white ghost-ball aim guide, glowing cyan-to-amber vertical M3E power slider), powered by our Newtonian rigid-body physics (`5/7` solid-sphere rolling, spin, pockets, HD LRA haptics) and lazily synthesized `SoundPool` clack audio.
8. **Ice-Cool Daily Launcher Efficiency:** Preserve zero-copy `GLSurfaceView` HWC scanout, `0× MSAA`, 3-tier LTPO pacing (`30 Hz` idle / `60 Hz` active / `120 Hz` Pool & physics bursts), `15 Hz` idle sensors, `< 2 ms` active GL frames, `< 6 MB` idle VRAM, and `< 60 ms` hot Home return.

### Non-Goals (v1)
- Android `NotificationListenerService` / `Unread` reverse-sheet (deferred so v1 requires zero Notification Access permission).
- Manual drag-and-drop orb slot reordering on `★ Home` (pin/unpin via Long-Press Orbit in v1; keeps long-press cleanly mapped to Orbit with zero gesture arbitration conflict).
- Pinned browser shortcuts / Vanadium PWAs (`ACTION_CONFIRM_PIN_SHORTCUT`) in v1 (launchable `LauncherActivityInfo` apps + dynamic/manifest shortcuts in Orbit first; cleanly extensible later).
- Home screen `AppWidgetHost` widgets, third-party icon-pack APKs, work-profile tabs, or cloud sync.

### Anti-Goals
- **iPhone/iOS look or hollow clear glass:** Flat iOS springboard icons, washed-out transparent hollow glass rings, or sterile gray minimalism.
- **Phone warming up on Home:** Using `TextureView`, continuous full-screen blur FBOs, or keeping GPU/HWUI awake at 60–120 Hz when idle.
- **Dual-surface label lag:** Rendering moving Home orb labels or bar glyphs in `ComposeView` where they visibly slip 1–2 frames behind `GLSurfaceView`.
- **Slow boot or Home return:** Blocking `onCreate()` or `onSurfaceCreated()` on synchronous decoding of all installed app icons.

---

## 3. Technical Constraints

- **Engine Foundation:** Build directly on the existing pure-Java OpenGL ES 2.0 engine (`Pico3DSurfaceView`, `Tiny3DRenderer`, `ShaderProgram`, `VitaWaveMesh`, `BatchedSphereMesh`, `PhysicsWorld`, `Body3D`, `Quat`, `AdaptiveSensorController`, `TactileHapticsEngine`) and minimal Kotlin/Compose modal UI (`MainActivity`, `PicoIcons`, `Theme`).
- **Build & Signing Rules:** Preserve `signingConfigs` and the `debug` / `release` `signingConfig` assignments in `app/build.gradle.kts`. Maintain the R8-minified non-debuggable `fast` buildType (`isMinifyEnabled = true`, `isShrinkResources = true`). Keep `material-icons-*` removed (use lightweight inline vectors in `PicoIcons.kt`).
- **Existing Tests:** All 12 existing tests in `ExampleUnitTest.kt` and `ExampleRobolectricTest.kt` remain green.
- **Android `LauncherApps` Shortcuts Constraint:** Android only returns app shortcuts from `LauncherApps.getShortcuts()` once the app is set as the system's **default Home app**. Before then, short-tap launches apps directly and long-press opens the 3D LiveArea Orbit with system actions (`Pin`, `Category`, `App Info`, `Uninstall` / `Set Default Home`).
- **Portrait-First, Rotation-Safe:** Designed for one-handed portrait use on Pixel 9 Pro while staying crash-free and cleanly framed on landscape rotation via our FOV-clamped camera.

---

## 4. Approaches Considered & Chosen Approach

1. **Approach 1 — Unified OpenGL ES 2.0 3D + Analytical FP16 Gooey-Merge Engine, Modal-Only Compose Overlay *(Chosen)*:**
   - Keep zero-copy `GLSurfaceView` (`0.8 ms` frame time, `30 Hz` LTPO idle, `51 ms` hot launch).
   - **GL owns the entire 3D scene AND tightly-coupled chrome (0-frame lock, 0 idle pop):** Vita silk wave + twinkling motes, batched 3D PS Vita jewel orbs (`AppIconAtlas`), 3D Pool table, persistent top Category Bar & right A–Z rail (tight non-`smin` glossy beveled quads at idle, seamlessly engaging the 12-primitive FP16 color-blended `smin` metaball pass during swipes, scrubs, and Orbit!), **and** a cached Canvas-to-GL `Space Grotesk` label/glyph atlas for orb labels, category names, A–Z ticks/droplet, and Orbit tooltips.
   - **Modal-only `ComposeView`:** Used strictly for Pull-down Search Island (real Android IME keyboard input), Launcher Settings bottom sheet, and Move Category picker sheet — preserving `MainActivity`'s instant native-first boot (`root.post` deferred Compose mount with a complete Frame 1!).
   - *Trade-off:* Adds a small Canvas-to-GL text/glyph atlas helper, in exchange for 0-frame lock between 3D orbs and labels, zero HWUI/Compose idle wakeups, best thermals, and zero-copy HWC scanout.

2. **Approach 2 — Hybrid OpenGL 3D Orbs + Android 13+ AGSL (`RuntimeShader`) Compose Bars *(Rejected)*:**
   - Dual-surface SurfaceFlinger commit desync causes visible 1–2 frame slip between moving 3D orbs/bars and Compose labels/glyphs and wakes HWUI at 60 Hz on tilt/scroll.

3. **Approach 3 — `TextureView` + Full Compose Backdrop Blur *(Rejected)*:**
   - Breaks zero-copy HWC scanout, adds latency, and raises phone thermals — directly violating our cool daily-launcher requirement.

---

## 5. Detailed UX & System Specification

### 5.1 Categories & Sparkling PS Vita Silk Wave
- **5 Looping Categories:**
  1. `★ Home` — Electric PS Vita Cobalt-Azure wave (default landing page; auto-seeded with common core apps like Phone, Messages, Camera, Browser, Music, Maps, Photos, Games, Notes, Settings if present, editable via Pin/Unpin).
  2. `All` — Deep Sapphire-Indigo wave (all installed apps alphabetically across vertical pages).
  3. `Talk` — Oceanic Cyan-Teal wave (messaging, phone, mail, social).
  4. `Media` — Luminous Rose-Amethyst wave (camera, photos, music, video).
  5. `Play` — Vibrant Emerald-Aurora wave (games, tools, utilities).
- Auto-classified via `ApplicationInfo.category` + lightweight package heuristics; user pins and category overrides saved in `SharedPreferences`.
- **Sparkling Atmosphere:** ~24 lightweight drifting/twinkling bokeh light motes rendered in a single batched draw call over our native-res FP16 silk wave; wave & sparkles shift smoothly with horizontal category swipe parallax (`spring/firm`).
- **Top Smoked-Sapphire Vita Strip & Corner Status Orb:** Subtle glossy dark-sapphire top header framing Android's status bar, with the iconic **glowing pulsing cyan PS Vita corner orb** at top-right (tap opens Launcher Settings / Pool quick-launch / 3D Physics Chamber).

### 5.2 Top Sculpted Category Bar (Gooey M3E Merging)
- Sits cleanly below the status bar: active pill (`★ Home`) expands into a gleaming bright cyan-white beveled glossy capsule; inactive categories appear as saturated color-coded M3E sculpted pills/circles (`All` cobalt, `Talk` indigo, `Media` violet, `Play` emerald) with bright top-bevel highlights.
- Swiping horizontally or tapping a category drives continuous `smin` color-blended gooey merging between the active capsule and adjacent pill on `spring/firm`, paired with `Tick` haptics.

### 5.3 3D PS Vita Jewel Honeycomb Grid
- Staggered 3-2-3-2 Vita honeycomb (up to 10 orbs per portrait page) with crisp left-edge vertical Vita page dots when a category spans multiple pages.
- **Uniform Jewel-Dome Icon Treatment (`AppIconAtlas`):** Renders each installed app's adaptive icon (extracting vibrant background + crisp centered foreground, or harmonious radial-tinted backdrop for legacy icons) into a 1024×1024 RGBA mipmapped GPU atlas asynchronously (loading `★ Home` page icons first so Frame 1 is instant).
- **3D Vita Jewel Shader:** Batched `16×24` sphere mesh with bright inner specular bevel ring, strong curved Vita upper-dome gloss crescent, subtle tilt-driven inner depth roll, colored caustic bottom bounce light, and soft ambient shadow.
- **0-Frame-Locked GL Labels:** Single-line `Space Grotesk` white app name with soft dark shadow cached in a `512×512` GL label atlas and rendered directly underneath each orb in 1 batched quad draw call (with an optional "Hide Home labels" toggle in Settings).
- **Spring-Coupled 3D Feel:** Tilt & directional phone inertia gently sway the orbs; tapping compresses the orb in Z (`0.90×` on `spring/bouncy`) and ripples neighbors; vertical swipe snaps pages (`spring/firm`) and loops at the bottom while pulling down from Page 1 opens Search.

### 5.4 Right-Edge Niagara A–Z Bar (Two-Zone + Lift-to-Keep-Open)
- Glossy beveled sapphire vertical pill rail docked along the right edge (`~26 dp` visual, `44 dp` touch target) with crisp `★`, `A`–`Z`, `#` ticks.
- **Fluid Gooey Merge & Dense-Letter Scrubbing:**
  1. Touching/dragging vertically on the rail swells a gleaming cyan-white **M3E Letter Droplet** smoothly *out* to the left of the rail with a solid color-blended `smin` meniscus neck, while up to 6 matching 3D Vita app orbs fan out ergonomically along a left arc with crisp name pills.
  2. **Dense letters (`> 6` apps):** Vertical drag *on* the rail switches letters (`R → S → T`); sliding slightly left into the fan zone **locks the active letter** and repurposes vertical drag to scroll smoothly through apps `#1..N` (`Tick` haptic per step), launching on release. Alternatively, lifting directly on the rail keeps the scrollable 3D fan open for 1-tap launch; tapping outside or pressing Back melts the droplet smoothly back into the rail.

### 5.5 3D LiveArea Orbit ("Sub Thingies") + `▶ START` Gate
- **Short Tap:** If the app has `LauncherApps` shortcuts (up to 4, when default Home), opens **3D LiveArea Orbit** (`Focus` haptic); otherwise launches immediately.
- **Long-Press:** Always opens **3D System Orbit** (`LongPress` haptic) with color-coded glossy jewel sub-orbs: **Pin/Unpin** (gold), **Category** (violet), **App Info** (teal), and **Uninstall** (coral, non-system apps only — or **Set Default Home** if not yet default).
- **Animation:** Selected 3D Vita orb lifts forward in Z (`1.24×` on `spring/firm`) with a radiant pulsing cyan selection halo; background orbs recede in Z and dim; up to 4 color-coded glossy jewel sub-orbs bud out on `spring/bouncy` (40 ms stagger) via smooth color-blended gooey bridges; a signature simplified **PS Vita `▶ START` pill** pops below the lifted orb. Tap center orb or `▶ START` to open; tap sub-orb to execute shortcut/action; tap outside / Back / Home to melt everything cleanly back.

### 5.6 Pull-Down Search Island
- Pulling down from Page 1 (`> 72 dp` threshold or fast downward fling) drops a compact M3E tonal Search capsule (`ComposeView`) with auto-focused keyboard, instant fuzzy app filtering, top-hit shortcuts, direct URL / `ACTION_WEB_SEARCH` Enter launch, and a discreet gear icon for Launcher Settings.

### 5.7 Pinch-In 3D PS Vita Pool Table Mode
- Two-finger pinch-in on Home (`progress 0 -> 1`, haptic threshold `0.80`) hides bars, shrinks visible page orbs into solid glossy 3D PS Vita billiard balls racked on a **real 3D OpenGL ES 2.0 Pool Table**:
  - Beveled dark rosewood-mahogany rails, pearl diamond sights, polished brass pocket collars, shaded cushions with pocket jaws, radial-lit teal-emerald tournament felt with subtle cloth grain, 6 deep pockets, recessed top-rail wooden ball tray showing potted app balls, and a glossy M3E `SHOTS N` pill.
  - Powered by our Newtonian solid-sphere physics (`I = 2/5 m r^2`, exact `5/7` slide-to-roll transition, elastic clacks `e ≈ 0.92`, cushion rebound `e ≈ 0.72`, spin damping, 6 pockets, HD LRA haptics) + lazily synthesized pure-Java `SoundPool` audio (phenolic clack, cushion thump, pocket thunk/rattle, cue strike — 0 ms cold-boot cost, 0 asset files).
  - Drag felt to rotate the 3D maple-and-ebony cue around the ivory cue ball with an analytic dashed cyan-white ghost-ball aim line; drag down on the glowing cyan-to-amber vertical M3E power slider and release to shoot.
  - Pinch out, long-press felt (2-action Orbit: **Home** / **Rack Again**), Back, or Home smoothly flies app orbs back to Home without altering Home layout.

### 5.8 Launcher Settings & Preserved 3D Marble Chamber
- Opened via the pulsing cyan top-right Vita corner orb, long-pressing empty Home space, or the gear icon in Search.
- Compact M3E tonal bottom sheet: **Set Default Home App**, **Wave Theme (Auto per Category vs Locked)**, **Show/Hide Home Labels**, **Tilt & Inertia**, **Haptics**, **Pool Sounds**, **Play 3D Pool**, and **3D Physics Chamber** (launches the original Pico3D 5-marble PBR chamber & 100×/200× benchmark — lazy-loading `pico3d_textures.pack` only when opened so idle launcher VRAM stays `< 6 MB`!).

---

## 6. Decisions Made by User vs Proposed Calls vs Left to Builder

### Explicitly Decided by User
- Daily-driver Android Home Launcher on Pixel 9 Pro; must stay ice-cool, lightweight, and boot/return near-instantly.
- Authentic **PlayStation Vita LiveArea** soul (electric silk wave + sparkles, thick glossy 3D jewel domes with clean labels underneath, pulsing corner orb, LiveArea `▶ START` gate) fused with **Material 3 Expressive** bold color, sculpted shapes, and smooth **gooey metaball merging** across bars and orbs — **NOT** iPhone-y and **NOT** hollow clear Liquid Glass.
- Niagara-style cohesive uniform icon look + right-edge A–Z thumb bar.
- `phone2`-style staggered honeycomb grid, swipeable Categories bar, tap/long-press Orbit ("sub thingies"), and pinch-in Pool Table mode.

### Our Calls (Please Check While Reviewing)
1. **GL-owned moving chrome & labels (Approach 1):** OpenGL renders persistent glossy bars (static non-`smin` quads at idle -> `smin` metaball merge when active) AND a cached Canvas-to-GL `Space Grotesk` label/glyph atlas for 0-frame lock and zero Compose idle wakeups; `ComposeView` handles only Search Island IME, Settings sheet, and Category Picker.
2. **A–Z dense-letter scrubbing:** Two-zone drag + lift-to-keep-open (vertical on rail picks letter; slide left locks letter & scrolls through apps `#1..N`; or lift on rail to keep the scrollable 3D fan open).
3. **`★ Home` ordering (v1):** Simple Pin/Unpin via Long-Press Orbit (ordered by pin order; manual drag-reordering deferred out of v1 so long-press stays cleanly dedicated to Orbit).
4. **App scope (v1):** Installed launchable Android apps + dynamic/manifest shortcuts in 3D Orbit (skipping `ACTION_CONFIRM_PIN_SHORTCUT` pinned browser PWAs and Notification Listener / `Unread` sheet in v1).
5. **Lazy-loaded Legacy Sandbox:** Original marble PBR textures (`pico3d_textures.pack`) load lazily only when opening "3D Physics Chamber" from Settings so idle launcher VRAM stays `< 6 MB` and all 12 unit tests remain green.

### Left to the Builder
- Exact GLSL shader constants (`smin` smoothing radius `k`, bevel/gloss curves, sparkle drift speeds, felt grain).
- Exact `AppIconAtlas` tile size (`96px` vs `128px`) and multi-page atlas allocation for >100 installed apps.
- Exact `PoolPhysics3D` vs extending `PhysicsWorld` split (preserving all 12 existing unit tests).
- Phased implementation plan & internal package organization under `com.example.launcher` / `com.example.engine` / `com.example.ui`.
