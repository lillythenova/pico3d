package com.example.engine;

/**
 * Pure-Java, zero-allocation 3D Vita3D Launcher state & spring physics engine.
 *
 * Manages:
 * - 5 looping categories (★ Home, All, Talk, Media, Play) with smooth horizontal swipe & gooey merge.
 * - Staggered 3-2-3-2 PS Vita LiveArea honeycomb (10 orbs/page) with damped 3D spring tethers,
 *   tilt/inertia sway, press ripples, and vertical paging (looping at bottom, Pull-Down Search at top).
 * - 3D LiveArea Orbit ("sub thingies"): lifts orb in Z, computes guaranteed safe-bounds arc
 *   positions for up to 4 color-coded sub-orbs + ▶ START gate pill, animates 40ms-staggered gooey budding.
 * - Niagara-style right-edge A-Z rail: two-zone drag (rail switches letter, slide-left locks letter
 *   and scrolls dense 7..30+ app lists) + lift-on-rail keeps scrollable 3D fan open.
 * - Pinch-in continuous progress (0..1) transitioning visible page orbs into 3D Physics Sandbox mode.
 */
public final class LauncherWorld {

    public static final int CATEGORY_COUNT = 6;
    public static final int ORBS_PER_PAGE = 10;
    public static final int MAX_VISIBLE_ORBS = 20;
    public static final int MAX_ORBIT_SUBS = 4;
    public static final int MAX_SCRUBBER_FAN = 6;
    public static final int AZ_TICK_COUNT = 27; // 0..25='A'..'Z', 26='#' (zero star!)
    public static final int MAX_APPS = 256;

    public static final float PINCH_ENTER_THRESHOLD = 0.80f;

    // Color-coded PS Vita LiveArea Orbit sub-orb hues: Gold(Pin), Violet(Category), Teal(Info), Coral(Uninstall)
    public static final int[] ORBIT_SUB_COLORS = new int[]{
            0xFFE6B438, // Gold (Pin / Favorite)
            0xFF8A4CE8, // Violet (Category)
            0xFF28B5B5, // Teal (App Info)
            0xFFE84C6E  // Coral (Uninstall / Settings)
    };

    // Staggered 3-2-3-2 portrait grid pattern (fractions of grid width [0..1] and row [0..3])
    private static final float[] SLOT_COL_FRAC = new float[]{
            0.18f, 0.50f, 0.82f,
            0.34f, 0.66f,
            0.18f, 0.50f, 0.82f,
            0.34f, 0.66f
    };
    private static final int[] SLOT_ROW_IDX = new int[]{
            0, 0, 0,
            1, 1,
            2, 2, 2,
            3, 3
    };
    // Authentic PS Vita widescreen 5-5 staggered landscape honeycomb (2 rows across wide screen!)
    private static final float[] SLOT_COL_FRAC_LAND = new float[]{
            0.10f, 0.29f, 0.48f, 0.67f, 0.86f,
            0.15f, 0.34f, 0.53f, 0.72f, 0.91f
    };
    private static final int[] SLOT_ROW_IDX_LAND = new int[]{
            0, 0, 0, 0, 0,
            1, 1, 1, 1, 1
    };

    // Viewport geometry (normalized screen coords: X in [0..1] L->R, Y in [0..1] T->B)
    public float viewportW = 1080f;
    public float viewportH = 2400f;
    public float aspect = 1080f / 2400f;
    public float topInsetNorm = 0.055f;
    public float bottomInsetNorm = 0.035f;

    public float catBarNormY = 0.105f;
    public float catBarHalfH = 0.0155f;
    public float cornerOrbNormX = -1f;
    public float cornerOrbNormY = -1f;
    public float cornerOrbNormR = 0f;

    public float gridTopNorm = 0.155f;
    public float gridBotNorm = 0.920f;
    public float gridLeftNorm = 0.068f;
    public float azRailLeftNorm = 0.912f;
    public float azRailCenterNormX = 0.954f;
    public float azRailTopNorm = 0.175f;
    public float azRailBotNorm = 0.925f;
    public float baseOrbNormR = 0.094f;

    // Catalog storage (zero-GC primitive arrays)
    private int totalApps = 0;
    private final int[] appCategory = new int[MAX_APPS];
    private final char[] appSortLetter = new char[MAX_APPS];
    private final int[] appAtlasSlot = new int[MAX_APPS];
    private int pinnedCount = 0;
    private final int[] pinnedIndices = new int[MAX_APPS];

    // Precomputed per-category lists for true dual-category horizontal gliding (zero mid-animation vanish!)
    private final int[][] catApps = new int[CATEGORY_COUNT][MAX_APPS];
    private final int[] catCounts = new int[CATEGORY_COUNT];

    // Dynamic active-only A-Z sidebar (empty letters with 0 apps are removed automatically!)
    public int activeAzCount = 1;
    public final int[] activeAzOrigIdx = new int[AZ_TICK_COUNT];
    public final char[] activeAzChars = new char[AZ_TICK_COUNT];
    private final boolean[] azPresentTmp = new boolean[AZ_TICK_COUNT];

    // Current category filtered app list
    private int filteredCount = 0;
    private final int[] filteredApps = new int[MAX_APPS];

    // Category & page spring state
    public int categoryIndex = 0;
    public float categoryVisualPos = 0f; // continuous wrap-aware position
    private float categoryVel = 0f;
    private boolean categoryWrapSwipe = false;
    private int outgoingCategoryIdx = -1;
    private int outgoingCategoryPage = 0;
    private float horizDragAccum = 0f;
    private boolean horizDragging = false;
    public float categoryMergeStrength = 0f;

    public int pageIndex = 0;
    public int pageCount = 1;
    public float pageVisualPos = 0f;
    private float pageVel = 0f;
    private boolean vertDragging = false;
    public float pullSearchProgress = 0f; // 0..1+ when pulling down from page 0
    public float swipeUpDrawerProgress = 0f; // 0..1+ when swiping up from Home into 3D All-Apps Drawer!
    public boolean allAppsDrawerOpen = false;
    public float drawerAnimProgress = 0f;
    private float drawerAnimVel = 0f;

    // Isolated 3D Private Space Bubbles view (apps never leak into normal categories or A-Z tube!)
    public static final int MAX_PRIVATE_APPS = 128;
    public static final int PRIVATE_APP_IDX_BASE = 10000;
    public static final int PRIV_ACT_NONE = -1;
    public static final int PRIV_ACT_LOCK = 0;
    public static final int PRIV_ACT_MANAGE = 1;
    public static final int PRIV_ACT_EXIT = 2;
    public static final int PRIV_ACT_COUNT = 3;
    public static final float[] PRIV_BAR_CX = new float[]{0.22f, 0.47f, 0.72f};
    public static final float PRIV_BAR_Y = 0.915f;
    public static final float PRIV_BAR_HW = 0.108f;
    public static final float PRIV_BAR_HH = 0.024f;

    private int privateAppCount = 0;
    private final int[] privateAppAtlasSlot = new int[MAX_PRIVATE_APPS];
    public boolean privateSpaceOpen = false;
    public float privateSpaceAnimProgress = 0f;
    private float privateSpaceAnimVel = 0f;

    public static boolean isPrivateAppIdx(int appIdx) {
        return appIdx >= PRIVATE_APP_IDX_BASE;
    }

    public static int toPrivateSlotIdx(int appIdx) {
        return appIdx - PRIVATE_APP_IDX_BASE;
    }

    public int getPrivateAppCount() {
        return privateAppCount;
    }

    // 3D floating Favorite toast feedback ("Added to Home" / "Removed from Home")
    public String toastMessage = "";
    public float toastTimerSec = 0f;

    // 3D Floating Settings Deck control IDs (shared identically between VitaLauncherRenderer & touch hit-test)
    public static final int SET_NONE = -1;
    public static final int SET_SANDBOX = 0;
    public static final int SET_PRIVATE_SPACE = 1;
    public static final int SET_WP_VITA = 2;
    public static final int SET_WP_PHONE = 3;
    public static final int SET_WP_PHOTO = 4;
    public static final int SET_THEME_AUTO = 5;
    public static final int SET_COLOR_PICKER = 6;
    public static final int SET_TOGGLE_SPARKLES = 7;
    public static final int SET_TOGGLE_LABELS = 8;
    public static final int SET_TOGGLE_TILT = 9;
    public static final int SET_TOGGLE_HAPTICS = 10;
    public static final int SET_ICON_GLOSS = 11;
    public static final int SET_DEFAULT_HOME = 12;
    public static final int SET_PICK_HOME = 13;
    public static final int SET_CLOSE = 14;
    public static final int SET_TOTAL = 15;

    // 3D Settings Hub normalized layout geometry (cx, cy, halfW, halfH) — clean symmetric Vita hardware tiles
    public static final float[] SET_CX = new float[]{
            0.300f, 0.700f,                 // Physics Box (0), Private Space (1)
            0.225f, 0.500f, 0.775f,         // Vita Wave (2), Phone Wall (3), Photo (4)
            0.285f, 0.680f,                 // Auto Wave (5), Wave Color Picker (6) — visible ONLY on Vita Wave!
            0.225f, 0.500f, 0.775f,         // Sparkles (7), Labels (8), Tilt (9)
            0.300f, 0.700f,                 // Haptics (10), Icon Gloss (11)
            0.700f, 0.300f,                 // Set Home (12), Home Apps (13)
            0.855f                          // Close (14)
    };
    public static final float[] SET_CY = new float[]{
            0.312f, 0.312f,
            0.402f, 0.402f, 0.402f,
            0.488f, 0.488f,
            0.578f, 0.578f, 0.578f,
            0.662f, 0.662f,
            0.748f, 0.748f,
            0.238f
    };
    public static final float[] SET_HW = new float[]{
            0.178f, 0.178f,
            0.120f, 0.120f, 0.120f,
            0.162f, 0.198f,
            0.120f, 0.120f, 0.120f,
            0.178f, 0.178f,
            0.178f, 0.178f,
            0.042f
    };
    public static final float[] SET_HH = new float[]{
            0.030f, 0.030f,
            0.026f, 0.026f, 0.026f,
            0.026f, 0.026f,
            0.025f, 0.025f, 0.025f,
            0.026f, 0.026f,
            0.027f, 0.027f,
            0.022f
    };

    // Active wallpaper mode mirrored here so Settings Hub hides Wave Color row on Phone Wall & Photo!
    public volatile int settingsWallpaperMode = 0;

    // Visible 3D honeycomb orb snapshot arrays (read directly by VitaLauncherRenderer!)
    public int visibleOrbCount = 0;
    public final int[] orbAppIdx = new int[MAX_VISIBLE_ORBS];
    public final int[] orbAtlasSlot = new int[MAX_VISIBLE_ORBS];
    public final float[] orbNormX = new float[MAX_VISIBLE_ORBS];
    public final float[] orbNormY = new float[MAX_VISIBLE_ORBS];
    public final float[] orbDepthZ = new float[MAX_VISIBLE_ORBS];
    public final float[] orbNormR = new float[MAX_VISIBLE_ORBS];
    public final float[] orbScale = new float[MAX_VISIBLE_ORBS];
    public final float[] orbAlpha = new float[MAX_VISIBLE_ORBS];
    public final float[] orbTiltX = new float[MAX_VISIBLE_ORBS];
    public final float[] orbTiltY = new float[MAX_VISIBLE_ORBS];
    public final float[] orbQuat = new float[MAX_VISIBLE_ORBS * 4]; // Live 3D rolling/tilting orientation per orb!

    // Per-slot reactive 3D elastic spring offsets & rotation velocities
    private final float[] slotOffX = new float[ORBS_PER_PAGE];
    private final float[] slotOffY = new float[ORBS_PER_PAGE];
    private final float[] slotOffZ = new float[ORBS_PER_PAGE];
    private final float[] slotVelX = new float[ORBS_PER_PAGE];
    private final float[] slotVelY = new float[ORBS_PER_PAGE];
    private final float[] slotVelZ = new float[ORBS_PER_PAGE];
    private final float[] slotScale = new float[ORBS_PER_PAGE];
    private final float[] slotScaleVel = new float[ORBS_PER_PAGE];
    private final float[] slotRotX = new float[ORBS_PER_PAGE];
    private final float[] slotRotY = new float[ORBS_PER_PAGE];
    private final float[] slotRotVelX = new float[ORBS_PER_PAGE];
    private final float[] slotRotVelY = new float[ORBS_PER_PAGE];

    // Smoothed tilt/inertia sway
    private float swayX = 0f;
    private float swayY = 0f;
    public float waveParallaxX = 0f;
    public float waveTimePulse = 0f;

    // 3D Glass Tube A-Z in-grid filter + rolling 3D marble inside the tube + smooth zero-bounce letter glide
    public boolean tubeFilterActive = false;
    public int tubeFilterLetterIdx = 0;
    public float tubeBallNormY = 0.34f;
    public float tubeBallVelY = 0f;
    public float tubeBallSpinRad = 0f;
    public float tubeGlow = 0f;
    private float lastAzTouchY = 0.5f;
    private float scrubberFingerY = 0.5f;
    private float scrollPitchDrive = 0f; // >0 pitches logos downward (scrolling down), <0 pitches upward!
    private final int[] prevLetterApps = new int[ORBS_PER_PAGE];
    private int prevLetterCount = 0;
    public float letterGlideOffset = 0f;
    private float letterGlideVel = 0f;
    private float letterGlideDir = 1f;
    private float letterGlideSpan = 0.52f;

    // 3D Floating Settings Deck state
    public boolean settingsOpen = false;
    public float settingsProgress = 0f;
    private float settingsVel = 0f;
    public int settingsPressedId = SET_NONE;
    public float settingsPressAnim = 0f;

    // 3D LiveArea Orbit ("sub thingies") state
    public boolean orbitOpen = false;
    public boolean orbitIsSystemMode = false;
    public int orbitParentAppIdx = -1;
    public int orbitParentAtlasSlot = -1;
    public float orbitProgress = 0f;
    private float orbitVel = 0f;
    public float orbitOriginNormX = 0.5f;
    public float orbitOriginNormY = 0.5f;
    public float orbitCenterNormX = 0.5f;
    public float orbitCenterNormY = 0.5f;
    public float orbitCenterNormR = 0.115f;
    public int orbitSubCount = 0;
    public final float[] orbitSubTargetX = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubTargetY = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubNormX = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubNormY = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubNormR = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubProgress = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubVel = new float[MAX_ORBIT_SUBS];
    public final float[] orbitSubBridge = new float[MAX_ORBIT_SUBS];
    public final int[] orbitSubColorArgb = new int[MAX_ORBIT_SUBS];
    private float orbitElapsedSec = 0f;
    public float orbitStartNormX = 0.5f;
    public float orbitStartNormY = 0.65f;
    public float orbitStartNormHalfW = 0.135f;
    public float orbitStartNormHalfH = 0.023f;
    public float orbitRingNormR = 0.23f;

    // Right-edge Niagara A-Z scrubber state (two-zone + lift-to-keep-open)
    public boolean scrubberActive = false;
    public boolean scrubberKeepOpen = false;
    public boolean scrubberLetterLocked = false;
    public int scrubberLetterIdx = 0; // 0='★', 1..26='A'..'Z', 27='#'
    public float scrubberDropletY = 0.5f;
    public float scrubberDropletTargetY = 0.5f;
    public float scrubberDropletSwell = 0f;
    private float scrubberDropletVel = 0f;
    public int scrubberLetterTotalApps = 0;
    public int scrubberFanCount = 0;
    public int scrubberFanScrollOffset = 0;
    private float scrubberLockAnchorY = 0.5f;
    private int scrubberLockBaseOffset = 0;
    public int scrubberFocusedSlot = -1;
    private final int[] letterApps = new int[MAX_APPS];
    public final int[] scrubberFanAppIdx = new int[MAX_SCRUBBER_FAN];
    public final int[] scrubberFanAtlasSlot = new int[MAX_SCRUBBER_FAN];
    public final float[] scrubberFanNormX = new float[MAX_SCRUBBER_FAN];
    public final float[] scrubberFanNormY = new float[MAX_SCRUBBER_FAN];
    public final float[] scrubberFanNormR = new float[MAX_SCRUBBER_FAN];

    // Pinch-in to 3D Physics Sandbox state
    public float pinchProgress = 0f;
    private float pinchTarget = 0f;
    public boolean sandboxActive = false;

    // Idle tracking
    private float settledTimerSec = 0f;

    public LauncherWorld() {
        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            slotScale[i] = 1.0f;
        }
        for (int i = 0; i < MAX_VISIBLE_ORBS; i++) {
            orbQuat[i * 4 + 3] = 1.0f;
        }
        for (int i = 0; i < MAX_ORBIT_SUBS; i++) {
            orbitSubColorArgb[i] = ORBIT_SUB_COLORS[i];
        }
        activeAzCount = 1;
        activeAzOrigIdx[0] = 0;
        activeAzChars[0] = 'A';
        setViewport(1080f, 2400f, 120f, 60f);
        tubeBallNormY = getAzTickNormY(0);
    }

    public void setViewport(float widthPx, float heightPx, float topInsetPx, float bottomInsetPx) {
        viewportW = Math.max(1f, widthPx);
        viewportH = Math.max(1f, heightPx);
        aspect = viewportW / viewportH;
        topInsetNorm = clamp(topInsetPx / viewportH, 0.02f, 0.12f);
        bottomInsetNorm = clamp(bottomInsetPx / viewportH, 0.015f, 0.10f);

        boolean landscape = aspect >= 1.0f;
        // Sleek single-row PS Vita category strip (Settings opens via hold-down!)
        catBarNormY = topInsetNorm + (landscape ? 0.068f : 0.036f);
        catBarHalfH = landscape ? 0.034f : 0.0155f;

        // Settings orb removed (Settings opens via hold-down on empty Home space or top bar!)
        cornerOrbNormX = -1f;
        cornerOrbNormY = -1f;
        cornerOrbNormR = 0f;

        gridTopNorm = catBarNormY + catBarHalfH + (landscape ? 0.042f : 0.024f);
        // Generous bottom breathing room in both portrait and landscape!
        gridBotNorm = 1.0f - bottomInsetNorm - (landscape ? 0.085f : 0.095f);
        gridLeftNorm = landscape ? 0.065f : 0.058f;
        // Larger, comfortable Niagara-style right sidebar running full grid height
        azRailLeftNorm = landscape ? 0.922f : 0.892f;
        azRailCenterNormX = 0.5f * (azRailLeftNorm + 0.992f);
        azRailTopNorm = gridTopNorm + (landscape ? 0.032f : 0.022f);
        azRailBotNorm = gridBotNorm - (landscape ? 0.032f : 0.020f);

        float availW = (azRailLeftNorm - 0.024f) - gridLeftNorm;
        float availH = gridBotNorm - gridTopNorm;
        if (landscape) {
            float maxRByWidth = availW * 0.078f;
            float maxRByHeight = (availH / 4.8f) / Math.max(1.0f, aspect);
            baseOrbNormR = clamp(Math.min(maxRByWidth, maxRByHeight), 0.032f, 0.060f);
        } else {
            float maxRByWidth = availW * 0.125f;
            float maxRByHeight = (availH / 8.9f) / Math.max(0.35f, aspect);
            baseOrbNormR = clamp(Math.min(maxRByWidth, maxRByHeight), 0.046f, 0.090f);
        }

        if (orbitOpen) {
            computeOrbitTargets();
        }
        rebuildVisibleOrbs();
    }

    public void setCatalog(
            int count,
            int[] categories,
            char[] sortLetters,
            int[] pinnedOrder,
            int[] atlasSlots
    ) {
        int clamped = Math.max(0, Math.min(MAX_APPS, count));
        this.totalApps = clamped;
        for (int i = 0; i < clamped; i++) {
            appCategory[i] = (categories != null && i < categories.length) ? categories[i] : 5;
            char raw = (sortLetters != null && i < sortLetters.length) ? sortLetters[i] : '#';
            if (raw >= 'a' && raw <= 'z') raw = (char) (raw - 'a' + 'A');
            appSortLetter[i] = (raw >= 'A' && raw <= 'Z') ? raw : '#';
            appAtlasSlot[i] = (atlasSlots != null && i < atlasSlots.length) ? atlasSlots[i] : i;
        }
        int pCount = (pinnedOrder != null) ? Math.min(MAX_APPS, pinnedOrder.length) : 0;
        this.pinnedCount = 0;
        for (int i = 0; i < pCount; i++) {
            int idx = pinnedOrder[i];
            if (idx >= 0 && idx < clamped) {
                pinnedIndices[this.pinnedCount++] = idx;
            }
        }

        // Precompute all 6 category buckets once on catalog update for zero-GC dual-category sliding!
        for (int c = 0; c < CATEGORY_COUNT; c++) {
            catCounts[c] = 0;
        }
        for (int i = 0; i < this.pinnedCount; i++) {
            catApps[0][catCounts[0]++] = pinnedIndices[i];
        }
        for (int i = 0; i < clamped; i++) {
            int c = appCategory[i];
            if (c >= 1 && c < CATEGORY_COUNT && catCounts[c] < MAX_APPS) {
                catApps[c][catCounts[c]++] = i;
            }
        }

        // Rebuild dynamic active-only A-Z sidebar (omit any letter with 0 installed apps!)
        for (int t = 0; t < AZ_TICK_COUNT; t++) azPresentTmp[t] = false;
        for (int i = 0; i < clamped; i++) {
            char ch = appSortLetter[i];
            int orig = (ch >= 'A' && ch <= 'Z') ? (ch - 'A') : 26;
            azPresentTmp[orig] = true;
        }
        activeAzCount = 0;
        for (int t = 0; t < AZ_TICK_COUNT; t++) {
            if (azPresentTmp[t]) {
                activeAzOrigIdx[activeAzCount] = t;
                activeAzChars[activeAzCount] = getAzTickChar(t);
                activeAzCount++;
            }
        }
        if (activeAzCount == 0) {
            activeAzCount = 1;
            activeAzOrigIdx[0] = 0;
            activeAzChars[0] = 'A';
        }
        scrubberLetterIdx = clampInt(scrubberLetterIdx, 0, activeAzCount - 1);
        tubeFilterLetterIdx = clampInt(tubeFilterLetterIdx, 0, activeAzCount - 1);
        if (!scrubberActive && Math.abs(tubeBallVelY) < 0.01f) {
            tubeBallNormY = getAzTickNormY(tubeFilterActive ? tubeFilterLetterIdx : 0);
            scrubberFingerY = tubeBallNormY;
        }

        // Prune open Orbit or Scrubber safely if an app was uninstalled/shifted mid-session
        if (orbitOpen && !isPrivateAppIdx(orbitParentAppIdx) && (orbitParentAppIdx < 0
                || orbitParentAppIdx >= totalApps
                || appAtlasSlot[orbitParentAppIdx] != orbitParentAtlasSlot)) {
            orbitOpen = false;
            orbitProgress = 0f;
            orbitVel = 0f;
            orbitParentAppIdx = -1;
            orbitParentAtlasSlot = -1;
            orbitSubCount = 0;
        }
        if (scrubberActive) {
            rebuildLetterApps(scrubberLetterIdx);
            if (scrubberFanCount == 0 && scrubberKeepOpen) {
                closeScrubber();
            }
        }

        rebuildFilteredCategory();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void updateAtlasSlots(int[] atlasSlots) {
        if (atlasSlots == null) return;
        int n = Math.min(totalApps, atlasSlots.length);
        for (int i = 0; i < n; i++) {
            appAtlasSlot[i] = atlasSlots[i];
        }
        rebuildVisibleOrbs();
    }

    /** Updates the isolated Private Space bubble catalog (never touches public categories or A-Z rail). */
    public void setPrivateCatalog(int count, int[] atlasSlots) {
        int clamped = Math.max(0, Math.min(MAX_PRIVATE_APPS, count));
        this.privateAppCount = clamped;
        for (int i = 0; i < clamped; i++) {
            privateAppAtlasSlot[i] = (atlasSlots != null && i < atlasSlots.length) ? atlasSlots[i] : 0;
        }
        if (orbitOpen && isPrivateAppIdx(orbitParentAppIdx)) {
            int pIdx = toPrivateSlotIdx(orbitParentAppIdx);
            if (pIdx < 0 || pIdx >= privateAppCount || privateAppAtlasSlot[pIdx] != orbitParentAtlasSlot) {
                orbitOpen = false;
                orbitProgress = 0f;
                orbitVel = 0f;
                orbitParentAppIdx = -1;
                orbitParentAtlasSlot = -1;
                orbitSubCount = 0;
            }
        }
        if (privateSpaceOpen) {
            rebuildFilteredCategory();
            rebuildVisibleOrbs();
            settledTimerSec = 0f;
        }
    }

    public void openPrivateSpace() {
        closeOrbit();
        closeScrubber();
        closeSettings();
        allAppsDrawerOpen = false;
        tubeFilterActive = false;
        tubeFilterLetterIdx = 0;
        prevLetterCount = 0;
        letterGlideOffset = 0f;
        letterGlideVel = 0f;
        privateSpaceOpen = true;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        popVisibleOrbsCascade();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void closePrivateSpace() {
        if (!privateSpaceOpen) return;
        if (orbitOpen && isPrivateAppIdx(orbitParentAppIdx)) {
            closeOrbit();
        }
        privateSpaceOpen = false;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        popVisibleOrbsCascade();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public int hitTestPrivateBar(float normX, float normY) {
        if (!privateSpaceOpen || orbitOpen || settingsOpen || sandboxActive) return PRIV_ACT_NONE;
        if (Math.abs(normY - PRIV_BAR_Y) > PRIV_BAR_HH * 1.45f) return PRIV_ACT_NONE;
        for (int i = 0; i < PRIV_ACT_COUNT; i++) {
            if (Math.abs(normX - PRIV_BAR_CX[i]) <= PRIV_BAR_HW * 1.12f) {
                return i;
            }
        }
        return PRIV_ACT_NONE;
    }

    public void setCategory(int newIndex) {
        int wrapped = ((newIndex % CATEGORY_COUNT) + CATEGORY_COUNT) % CATEGORY_COUNT;
        boolean clearingTube = tubeFilterActive;
        boolean closingDrawer = allAppsDrawerOpen || privateSpaceOpen;
        tubeFilterActive = false;
        tubeFilterLetterIdx = 0;
        allAppsDrawerOpen = false;
        privateSpaceOpen = false;
        prevLetterCount = 0;
        letterGlideOffset = 0f;
        letterGlideVel = 0f;
        if (!clearingTube && !closingDrawer && wrapped == categoryIndex && Math.abs(categoryVisualPos - categoryIndex) < 0.01f) return;
        closeOrbit();
        closeScrubber();
        closeSettings();
        // Direct tab tap glides linearly across the top bar (e.g. Tools/Misc -> Home) with zero edge wrap/tweak!
        while (categoryVisualPos < 0f) categoryVisualPos += CATEGORY_COUNT;
        while (categoryVisualPos >= CATEGORY_COUNT) categoryVisualPos -= CATEGORY_COUNT;
        outgoingCategoryIdx = categoryIndex;
        outgoingCategoryPage = pageIndex;
        categoryWrapSwipe = false;
        categoryIndex = wrapped;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        if (clearingTube || closingDrawer) {
            popVisibleOrbsCascade();
        }
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void openAllAppsDrawer() {
        if (allAppsDrawerOpen) return;
        closeOrbit();
        closeScrubber();
        closeSettings();
        privateSpaceOpen = false;
        tubeFilterActive = false;
        tubeFilterLetterIdx = 0;
        prevLetterCount = 0;
        letterGlideOffset = 0f;
        letterGlideVel = 0f;
        allAppsDrawerOpen = true;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        popVisibleOrbsCascade();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void closeAllAppsDrawer() {
        if (!allAppsDrawerOpen) return;
        allAppsDrawerOpen = false;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        popVisibleOrbsCascade();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void showFavoriteToast(int appIdx, boolean favorited) {
        int slot = findVisibleSlotForApp(appIdx);
        if (slot >= 0 && slot < ORBS_PER_PAGE) {
            slotScaleVel[slot] += 4.2f;
            slotVelZ[slot] += 2.4f;
        }
        toastMessage = favorited ? "Added to Home" : "Removed from Home";
        toastTimerSec = 1.65f;
        settledTimerSec = 0f;
    }

    public void returnToHomeRoot() {
        boolean wasSpecialMode = allAppsDrawerOpen || privateSpaceOpen || tubeFilterActive;
        closeOrbit();
        closeScrubber();
        closeSettings();
        allAppsDrawerOpen = false;
        privateSpaceOpen = false;
        tubeFilterActive = false;
        tubeFilterLetterIdx = 0;
        prevLetterCount = 0;
        letterGlideOffset = 0f;
        letterGlideVel = 0f;
        sandboxActive = false;
        pinchTarget = 0f;
        pullSearchProgress = 0f;
        swipeUpDrawerProgress = 0f;
        setCategory(0);
        if (wasSpecialMode) {
            rebuildFilteredCategory();
            popVisibleOrbsCascade();
            rebuildVisibleOrbs();
        }
    }

    /** Called when returning to the launcher from an app: preserves active Private Space & its bottom Lock bar! */
    public void onReturnFromLaunchedApp() {
        closeOrbit();
        closeScrubber();
        closeSettings();
        sandboxActive = false;
        pinchTarget = 0f;
        pullSearchProgress = 0f;
        swipeUpDrawerProgress = 0f;
        settledTimerSec = 0f;
    }

    public void openSettings() {
        closeOrbit();
        closeScrubber();
        settingsOpen = true;
        settledTimerSec = 0f;
    }

    public void closeSettings() {
        if (!settingsOpen && settingsProgress <= 0.001f) return;
        settingsOpen = false;
        settledTimerSec = 0f;
    }

    public boolean isSettingControlVisible(int id) {
        if (id < 0 || id >= SET_TOTAL) return false;
        if (settingsWallpaperMode != 0 && (id == SET_THEME_AUTO || id == SET_COLOR_PICKER)) {
            return false;
        }
        return true;
    }

    public float getSettingsPanelHalfW() {
        return (aspect >= 1.0f) ? 0.380f : 0.425f;
    }

    public float getSettingsHeaderY() {
        if (aspect >= 1.0f) {
            return (settingsWallpaperMode == 0) ? 0.212f : 0.258f;
        }
        return (settingsWallpaperMode == 0) ? 0.238f : 0.272f;
    }

    public float getSettingsPanelCenterY() {
        if (aspect >= 1.0f) {
            return 0.538f;
        }
        return (settingsWallpaperMode == 0) ? 0.502f : 0.494f;
    }

    public float getSettingsPanelHalfH() {
        if (aspect >= 1.0f) {
            return (settingsWallpaperMode == 0) ? 0.390f : 0.342f;
        }
        return (settingsWallpaperMode == 0) ? 0.305f : 0.264f;
    }

    public float getSettingControlCenterX(int id) {
        if (id < 0 || id >= SET_TOTAL) return 0.5f;
        if (aspect < 1.0f) return SET_CX[id];
        if (id == SET_CLOSE) return 0.832f;
        return 0.50f + (SET_CX[id] - 0.50f) * 0.88f;
    }

    public float getSettingControlHalfW(int id) {
        if (id < 0 || id >= SET_TOTAL) return 0.10f;
        if (aspect < 1.0f) return SET_HW[id];
        if (id == SET_CLOSE) return 0.028f;
        return SET_HW[id] * 0.86f;
    }

    public float getSettingControlHalfH(int id) {
        if (id < 0 || id >= SET_TOTAL) return 0.026f;
        if (aspect < 1.0f) return SET_HH[id];
        if (id == SET_CLOSE) return 0.036f;
        return (settingsWallpaperMode == 0) ? 0.040f : 0.042f;
    }

    public float getSettingControlCenterY(int id) {
        if (id < 0 || id >= SET_TOTAL) return 0.5f;
        if (aspect >= 1.0f) {
            if (id == SET_CLOSE) return getSettingsHeaderY();
            boolean hasWave = (settingsWallpaperMode == 0);
            int row;
            if (id <= SET_PRIVATE_SPACE) row = 0;
            else if (id <= SET_WP_PHOTO) row = 1;
            else if (id <= SET_COLOR_PICKER) row = 2;
            else if (id <= SET_TOGGLE_TILT) row = hasWave ? 3 : 2;
            else if (id <= SET_ICON_GLOSS) row = hasWave ? 4 : 3;
            else row = hasWave ? 5 : 4;
            return hasWave ? (0.312f + row * 0.104f) : (0.356f + row * 0.110f);
        }
        float base = SET_CY[id];
        if (settingsWallpaperMode == 0) return base;
        // Compact rows seamlessly when Wave Color row is hidden on Phone Wall / Photo!
        if (id == SET_CLOSE || id <= SET_WP_PHOTO) {
            return base + 0.034f;
        }
        return base - 0.052f;
    }

    public boolean isInsideSettingsPanel(float normX, float normY) {
        float hw = getSettingsPanelHalfW() + 0.008f;
        float cy = getSettingsPanelCenterY();
        float hh = getSettingsPanelHalfH() + 0.010f;
        return Math.abs(normX - 0.50f) <= hw && normY >= (cy - hh) && normY <= (cy + hh);
    }

    /** Returns SET_NONE (-1) if no 3D button hit, or 0..SET_TOTAL-1 for a 3D button hit. */
    public int hitTestSettingsDeck(float normX, float normY) {
        if (!settingsOpen) return SET_NONE;
        for (int i = 0; i < SET_TOTAL; i++) {
            if (!isSettingControlVisible(i)) continue;
            float cx = getSettingControlCenterX(i);
            float cy = getSettingControlCenterY(i);
            float hw = getSettingControlHalfW(i);
            float hh = getSettingControlHalfH(i);
            if (Math.abs(normX - cx) <= hw * 1.12f
                    && Math.abs(normY - cy) <= hh * 1.32f) {
                settingsPressedId = i;
                settingsPressAnim = 1.0f;
                settledTimerSec = 0f;
                return i;
            }
        }
        return SET_NONE;
    }

    /** Super bouncy, joyful PS Vita jelly-wobble on shake (wiggles & jiggles playfully without chaotic pinballing!). */
    public void applyShakeImpulse(float dirX, float dirY, float strength) {
        if (sandboxActive || settingsOpen) return;
        float s = clamp(strength * 0.85f, 0.45f, 1.65f);
        float len = (float) Math.hypot(dirX, dirY);
        float nx = (len > 1e-4f) ? (dirX / len) : 0.75f;
        float ny = (len > 1e-4f) ? (dirY / len) : 0.45f;
        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            float vary = 0.82f + ((i * 29) % 7) * 0.065f;
            float alt = ((i & 1) == 0) ? 1.0f : -1.0f;
            slotVelX[i] = clamp(slotVelX[i] + nx * 0.36f * s * vary, -0.58f, 0.58f);
            slotVelY[i] = clamp(slotVelY[i] - ny * 0.28f * s * vary, -0.48f, 0.48f);
            slotVelZ[i] = clamp(slotVelZ[i] + (0.65f + (i % 3) * 0.25f) * s * alt, -1.35f, 1.35f);
            slotRotVelY[i] = clamp(slotRotVelY[i] + nx * 5.8f * s * vary, -9.5f, 9.5f);
            slotRotVelX[i] = clamp(slotRotVelX[i] + ny * 5.4f * s * vary, -9.5f, 9.5f);
            slotScaleVel[i] = clamp(slotScaleVel[i] + 2.2f * s * alt, -5.0f, 5.0f);
        }
        settledTimerSec = 0f;
    }

    /** Juicy elastic finger-proximity wobble wave so brushing across Home makes every icon jiggle & tilt! */
    public void nudgeOrbsNear(float normX, float normY, float dx, float dy) {
        if (orbitOpen || settingsOpen || sandboxActive) return;
        int n = Math.min(visibleOrbCount, ORBS_PER_PAGE);
        for (int i = 0; i < n; i++) {
            float ox = orbNormX[i] - normX;
            float oy = (orbNormY[i] - normY) / Math.max(0.35f, aspect);
            float d = (float) Math.sqrt(ox * ox + oy * oy);
            if (d < 0.38f) {
                float w = (1.0f - d / 0.38f);
                slotVelX[i] = clamp(slotVelX[i] + dx * 3.4f * w + (d > 0.005f ? (ox / d) * 0.09f * w : 0f), -0.52f, 0.52f);
                slotVelY[i] = clamp(slotVelY[i] + dy * 3.4f * w + (d > 0.005f ? (oy / d) * 0.09f * w * aspect : 0f), -0.45f, 0.45f);
                slotVelZ[i] = clamp(slotVelZ[i] - 0.55f * w, -1.10f, 1.10f);
                slotRotVelY[i] = clamp(slotRotVelY[i] + dx * 30.0f * w, -9.0f, 9.0f);
                slotRotVelX[i] = clamp(slotRotVelX[i] - dy * 30.0f * w, -9.0f, 9.0f);
                slotScaleVel[i] = clamp(slotScaleVel[i] - (Math.abs(dx) + Math.abs(dy)) * 12.0f * w, -4.0f, 4.0f);
                settledTimerSec = 0f;
            }
        }
    }

    private void popVisibleOrbsCascade() {
        // Silky velvety stagger instead of abrupt pop-in!
        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            slotOffZ[i] = -0.16f - (i % 3) * 0.045f;
            slotVelZ[i] = 1.35f + (i % 3) * 0.25f;
            slotScale[i] = 0.90f;
            slotScaleVel[i] = 1.40f;
        }
    }

    public void onHorizontalDrag(float deltaNormX) {
        if (orbitOpen || scrubberActive || sandboxActive || privateSpaceOpen) return;
        horizDragging = true;
        categoryWrapSwipe = true;
        horizDragAccum += deltaNormX;
        float shift = -deltaNormX * 1.15f;
        categoryVisualPos += shift;
        waveParallaxX += shift * 0.45f;
        categoryMergeStrength = Math.min(1.0f, Math.abs(categoryVisualPos - Math.round(categoryVisualPos)) * 2.4f);
        settledTimerSec = 0f;
    }

    public void onHorizontalRelease(float velocityNormX) {
        if (!horizDragging) return;
        horizDragging = false;
        int step = 0;
        if (horizDragAccum < -0.18f || velocityNormX < -0.65f) {
            step = 1;
        } else if (horizDragAccum > 0.18f || velocityNormX > 0.65f) {
            step = -1;
        }
        horizDragAccum = 0f;
        if (step != 0) {
            outgoingCategoryIdx = categoryIndex;
            outgoingCategoryPage = pageIndex;
            categoryWrapSwipe = true;
            tubeFilterActive = false;
            tubeFilterLetterIdx = 0;
            categoryIndex = ((categoryIndex + step) % CATEGORY_COUNT + CATEGORY_COUNT) % CATEGORY_COUNT;
            float diff = categoryVisualPos - categoryIndex;
            if (diff > CATEGORY_COUNT * 0.5f) categoryVisualPos -= CATEGORY_COUNT;
            else if (diff < -CATEGORY_COUNT * 0.5f) categoryVisualPos += CATEGORY_COUNT;
            pageIndex = 0;
            pageVisualPos = 0f;
            pageVel = 0f;
            rebuildFilteredCategory();
            rebuildVisibleOrbs();
        }
        settledTimerSec = 0f;
    }

    /** Continuous clamped category offset in [-1..+1] so 3D pills & grids NEVER flip or tweak on Tools/Misc -> Home! */
    public float getClampedCategoryDelta() {
        float raw = categoryWrapSwipe
                ? wrappedDistance(categoryIndex, categoryVisualPos, CATEGORY_COUNT)
                : (categoryIndex - categoryVisualPos);
        return clamp(raw, -1.0f, 1.0f);
    }

    /** Smooth 0..1 active highlight weight for category pill idx (consistent across width, color, depth, and labels). */
    public float getCategoryActiveWeight(int idx) {
        if (allAppsDrawerOpen || privateSpaceOpen) return 0f;
        float d = categoryWrapSwipe
                ? wrappedDistance(categoryVisualPos, idx, CATEGORY_COUNT)
                : (categoryVisualPos - idx);
        return clamp(1.0f - Math.abs(d), 0f, 1f);
    }

    private float getPageStrideY() {
        return Math.max(0.88f, (gridBotNorm - gridTopNorm) + baseOrbNormR * aspect * 2.8f);
    }

    private static int floorMod(int a, int m) {
        int r = a % m;
        return (r < 0) ? (r + m) : r;
    }

    public void onVerticalDrag(float deltaNormY) {
        if (orbitOpen || scrubberActive || sandboxActive) return;
        vertDragging = true;
        if (pageIndex == 0 && pageVisualPos <= 0.02f && deltaNormY > 0f) {
            // Pulling down past Page 1: closes 3D All-Apps Drawer if open, else pulls down Search
            pullSearchProgress = clamp(pullSearchProgress + deltaNormY * 1.8f, 0f, 1.5f);
            swipeUpDrawerProgress = 0f;
        } else if (!allAppsDrawerOpen && !privateSpaceOpen && pageCount <= 1 && deltaNormY < 0f) {
            // Swiping UP from single-page/empty Home smoothly lifts the 100% 3D All-Apps Drawer!
            swipeUpDrawerProgress = clamp(swipeUpDrawerProgress - deltaNormY * 1.9f, 0f, 1.5f);
            pullSearchProgress = 0f;
        } else {
            pullSearchProgress = 0f;
            swipeUpDrawerProgress = 0f;
            // True 1:1 vertical tracking so icons slide all the way off screen before disappearing!
            pageVisualPos -= deltaNormY / getPageStrideY();
            if (pageCount > 1) {
                if (pageVisualPos < -0.35f) pageVisualPos = -0.35f;
                if (pageVisualPos > pageCount + 0.35f) pageVisualPos -= pageCount;
            }
        }
        settledTimerSec = 0f;
    }

    /** Returns true if Pull-Down Search threshold was crossed. */
    public boolean onVerticalRelease(float velocityNormY) {
        if (!vertDragging) return false;
        vertDragging = false;
        settledTimerSec = 0f;

        // Swiping UP from Home opens the 100% 3D All-Apps Drawer directly inside OpenGL!
        if (!allAppsDrawerOpen && !privateSpaceOpen && (swipeUpDrawerProgress >= 0.24f || (pageCount <= 1 && swipeUpDrawerProgress > 0.06f && velocityNormY < -0.75f))) {
            swipeUpDrawerProgress = 0f;
            openAllAppsDrawer();
            return false;
        }
        swipeUpDrawerProgress = 0f;

        // Pulling DOWN at Page 0 of Private Space or 3D All-Apps Drawer glides cleanly back to Home!
        if (privateSpaceOpen && (pullSearchProgress >= 0.22f || (pageIndex == 0 && pullSearchProgress > 0.06f && velocityNormY > 0.75f))) {
            pullSearchProgress = 0f;
            closePrivateSpace();
            return false;
        }
        if (allAppsDrawerOpen && (pullSearchProgress >= 0.22f || (pageIndex == 0 && pullSearchProgress > 0.06f && velocityNormY > 0.75f))) {
            pullSearchProgress = 0f;
            closeAllAppsDrawer();
            return false;
        }

        if (pullSearchProgress >= 0.30f || (pageIndex == 0 && pullSearchProgress > 0.08f && velocityNormY > 0.9f)) {
            pullSearchProgress = 0f;
            return true;
        }
        pullSearchProgress = 0f;

        if (pageCount > 1) {
            float delta = pageVisualPos - pageIndex;
            if (delta > 0.20f || velocityNormY < -0.60f) {
                int nextPage = (pageIndex + 1) % pageCount;
                if (nextPage == 0 && pageIndex == pageCount - 1) {
                    // Seamless wrap: keep pageVisualPos continuous so last page finishes gliding off top!
                    pageVisualPos -= pageCount;
                }
                pageIndex = nextPage;
            } else if (delta < -0.20f || velocityNormY > 0.60f) {
                pageIndex = (pageIndex > 0) ? (pageIndex - 1) : 0;
            }
            rebuildVisibleOrbs();
        }
        return false;
    }

    public void pressOrbRipple(int appIdx) {
        int slot = findVisibleSlotForApp(appIdx);
        if (slot < 0 || slot >= ORBS_PER_PAGE) return;
        slotScaleVel[slot] -= 4.4f;
        slotVelZ[slot] -= 2.6f;
        float cx = orbNormX[slot];
        float cy = orbNormY[slot];
        for (int i = 0; i < Math.min(visibleOrbCount, ORBS_PER_PAGE); i++) {
            if (i == slot) continue;
            float dx = orbNormX[i] - cx;
            float dy = (orbNormY[i] - cy) / Math.max(0.35f, aspect);
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > 0.01f && d < 0.52f) {
                float w = 1.0f - d / 0.52f;
                float push = w * 0.52f;
                slotVelX[i] += (dx / d) * push;
                slotVelY[i] += (dy / d) * push * aspect;
                slotRotVelY[i] += (dx / d) * 6.5f * w;
                slotRotVelX[i] -= (dy / d) * 6.5f * w;
                slotScaleVel[i] += 1.6f * w;
            }
        }
        settledTimerSec = 0f;
    }

    // --- 3D LiveArea Orbit ("sub thingies") ---

    public void openOrbit(int appIdx, boolean systemMode, int subCount) {
        if (isPrivateAppIdx(appIdx)) {
            int p = toPrivateSlotIdx(appIdx);
            if (p < 0 || p >= privateAppCount) return;
        } else if (appIdx < 0 || appIdx >= totalApps) {
            return;
        }
        closeScrubber();
        int slot = findVisibleSlotForApp(appIdx);
        orbitOriginNormX = (slot >= 0) ? orbNormX[slot] : 0.48f;
        orbitOriginNormY = (slot >= 0) ? orbNormY[slot] : 0.48f;
        orbitParentAppIdx = appIdx;
        orbitParentAtlasSlot = getAppAtlasSlot(appIdx);
        orbitIsSystemMode = systemMode;
        orbitSubCount = Math.max(0, Math.min(MAX_ORBIT_SUBS, subCount));
        orbitOpen = true;
        orbitElapsedSec = 0f;
        for (int i = 0; i < MAX_ORBIT_SUBS; i++) {
            orbitSubProgress[i] = 0f;
            orbitSubVel[i] = 0f;
            orbitSubBridge[i] = 0f;
            orbitSubNormX[i] = orbitOriginNormX;
            orbitSubNormY[i] = orbitOriginNormY;
            orbitSubColorArgb[i] = ORBIT_SUB_COLORS[i % ORBIT_SUB_COLORS.length];
        }
        computeOrbitTargets();
        settledTimerSec = 0f;
    }

    public void closeOrbit() {
        if (!orbitOpen && orbitProgress <= 0.001f) return;
        orbitOpen = false;
        settledTimerSec = 0f;
    }

    /**
     * Computes a clean, symmetrical 360° layout for the held icon + up to 4 action sub-orbs inside
     * a single translucent PS Vita blue circle (no START launch button; tapping center icon launches!).
     */
    private void computeOrbitTargets() {
        boolean landscape = aspect >= 1.0f;
        float minX = 0.045f;
        float maxX = azRailLeftNorm - 0.032f;
        float minY = gridTopNorm + 0.015f;
        float maxY = gridBotNorm + 0.035f;

        orbitCenterNormR = baseOrbNormR * 1.12f;
        float subR = baseOrbNormR * 0.54f;
        float subRy = subR * aspect;

        // Clean symmetrical orbital radius leaving plenty of breathing room inside the translucent blue circle
        float maxAvailR = (maxX - minX) * 0.5f - subR - 0.022f;
        float distNormX = Math.min(maxAvailR, baseOrbNormR * (landscape ? 2.10f : 2.38f));
        float distNormY = distNormX * aspect;
        orbitRingNormR = distNormX;

        // No START pill (center icon tap launches directly!)
        orbitStartNormHalfW = 0f;
        orbitStartNormHalfH = 0f;

        // Pull lifted icon smoothly into a roomy central safe zone so all 4 diagonal corners + labels stay inside screen!
        float safeCxMin = minX + distNormX + subR + 0.018f;
        float safeCxMax = maxX - distNormX - subR - 0.018f;
        if (safeCxMin > safeCxMax) {
            float midX = 0.5f * (minX + maxX);
            safeCxMin = midX;
            safeCxMax = midX;
        }
        float safeCyMin = minY + distNormY + subRy + 0.032f;
        float safeCyMax = maxY - distNormY - subRy - 0.036f;
        if (safeCyMin > safeCyMax) {
            float midY = 0.5f * (minY + maxY);
            safeCyMin = midY;
            safeCyMax = midY;
        }

        orbitCenterNormX = clamp(orbitOriginNormX, safeCxMin, safeCxMax);
        orbitCenterNormY = clamp(orbitOriginNormY, safeCyMin, safeCyMax);
        orbitStartNormX = orbitCenterNormX;
        orbitStartNormY = orbitCenterNormY;

        if (orbitSubCount == 0) return;

        // Symmetrical 360° diagonal diamond layout (zero crowding, zero label overlap!)
        float[] anglesDeg;
        if (orbitSubCount == 1) {
            anglesDeg = new float[]{-90f};
        } else if (orbitSubCount == 2) {
            anglesDeg = new float[]{-180f, 0f};
        } else if (orbitSubCount == 3) {
            anglesDeg = new float[]{-90f, 150f, 30f};
        } else {
            anglesDeg = new float[]{-135f, -45f, 135f, 45f};
        }

        for (int i = 0; i < orbitSubCount; i++) {
            double rad = Math.toRadians(anglesDeg[i]);
            float sx = orbitCenterNormX + (float) Math.cos(rad) * distNormX;
            float sy = orbitCenterNormY + (float) Math.sin(rad) * distNormY;
            orbitSubTargetX[i] = clamp(sx, minX + subR, maxX - subR);
            orbitSubTargetY[i] = clamp(sy, minY + subRy, maxY - subRy);
            orbitSubNormR[i] = subR;
        }
    }

    /** Returns -2=outside, -1=center orb, 0..3=sub-orb index. */
    public int hitTestOrbit(float normX, float normY) {
        if (!orbitOpen) return -2;
        for (int i = 0; i < orbitSubCount; i++) {
            float dx = normX - orbitSubNormX[i];
            float dy = (normY - orbitSubNormY[i]) / Math.max(0.35f, aspect);
            float hitR = orbitSubNormR[i] * 1.32f;
            if (dx * dx + dy * dy <= hitR * hitR) {
                return i;
            }
        }
        // Center orb (tap directly to open app)
        float cx = normX - orbitCenterNormX;
        float cy = (normY - orbitCenterNormY) / Math.max(0.35f, aspect);
        float cR = orbitCenterNormR * 1.15f;
        if (cx * cx + cy * cy <= cR * cR) return -1;
        return -2;
    }

    // --- Right-Edge Niagara A-Z Rail (Two-Zone + Lift-to-Keep-Open) ---

    public boolean isInsideAzRail(float normX, float normY) {
        // Generous Niagara-style touch corridor along right edge so thumb sliding is effortless
        return normX >= (azRailLeftNorm - 0.036f)
                && normY >= (azRailTopNorm - 0.030f)
                && normY <= (azRailBotNorm + 0.030f);
    }

    /** Maps active sidebar index [0..activeAzCount-1] smoothly along the Glass Tube height. */
    public float getAzTickNormY(int activeIdx) {
        if (activeAzCount <= 1) {
            return 0.5f * (azRailTopNorm + azRailBotNorm);
        }
        float t = (float) clampInt(activeIdx, 0, activeAzCount - 1) / (float) (activeAzCount - 1);
        return azRailTopNorm + t * (azRailBotNorm - azRailTopNorm);
    }

    public char getActiveAzChar(int activeIdx) {
        if (activeIdx >= 0 && activeIdx < activeAzCount) return activeAzChars[activeIdx];
        return 'A';
    }

    public int getActiveAzOrigIdx(int activeIdx) {
        if (activeIdx >= 0 && activeIdx < activeAzCount) return activeAzOrigIdx[activeIdx];
        return 0;
    }

    /** Returns the active sidebar index for char c, or -1 if no installed app starts with c! */
    public int findActiveAzIndexForChar(char c) {
        for (int i = 0; i < activeAzCount; i++) {
            if (activeAzChars[i] == c) return i;
        }
        return -1;
    }

    public static char getAzTickChar(int tickIdx) {
        if (tickIdx >= 0 && tickIdx < 26) return (char) ('A' + tickIdx);
        return '#';
    }

    public void onAzTouchMove(float normX, float normY) {
        if (orbitOpen) closeOrbit();
        if (settingsOpen) closeSettings();
        if (privateSpaceOpen) privateSpaceOpen = false;
        boolean wasActive = scrubberActive;
        scrubberActive = true;
        scrubberKeepOpen = false;
        settledTimerSec = 0f;

        // Wider Niagara-style sliding band so small horizontal thumb wobble stays smoothly sliding along A-Z!
        float lockThresholdX = azRailLeftNorm - 0.135f;
        float dySlide = wasActive ? (normY - lastAzTouchY) : 0f;
        if (wasActive) {
            // Sliding downwards (+dy) pitches 3D app logos DOWN; sliding upwards (-dy) pitches them UP!
            if (Math.abs(dySlide) > 0.0005f) {
                if (dySlide * scrollPitchDrive < 0f) {
                    scrollPitchDrive = 0f;
                }
                scrollPitchDrive = clamp(scrollPitchDrive + dySlide * 11.5f, -0.58f, 0.58f);
                int visSlots = Math.min(Math.max(1, filteredCount), ORBS_PER_PAGE);
                for (int i = 0; i < ORBS_PER_PAGE; i++) {
                    if (i < visSlots) {
                        if (dySlide * slotRotVelX[i] < 0f) {
                            slotRotVelX[i] *= 0.15f;
                        }
                        slotRotVelX[i] = clamp(slotRotVelX[i] + clamp(dySlide * 24.0f, -3.2f, 3.2f), -5.0f, 5.0f);
                    } else {
                        slotRotX[i] = 0f;
                        slotRotVelX[i] = 0f;
                    }
                }
            }
        }
        lastAzTouchY = normY;

        if (!wasActive || (!scrubberLetterLocked && normX >= lockThresholdX)) {
            // Zone 1 (sliding the 3D ball inside the right-edge Glass Tube): filters the REAL 3D honeycomb grid live!
            scrubberFingerY = clamp(normY, azRailTopNorm, azRailBotNorm);
            float t = clamp((normY - azRailTopNorm) / Math.max(0.05f, azRailBotNorm - azRailTopNorm), 0f, 1f);
            float fIdx = t * Math.max(0, activeAzCount - 1);
            int idx = clampInt(Math.round(fIdx), 0, Math.max(0, activeAzCount - 1));
            scrubberDropletTargetY = getAzTickNormY(idx);
            if (!wasActive) scrubberDropletY = scrubberDropletTargetY;

            if (idx != scrubberLetterIdx || !wasActive) {
                int prevIdx = scrubberLetterIdx;
                boolean hadPrevLetter = wasActive && tubeFilterActive && idx != prevIdx && filteredCount > 0;
                if (hadPrevLetter) {
                    int start = clampInt(pageIndex, 0, Math.max(0, pageCount - 1)) * ORBS_PER_PAGE;
                    int snapN = Math.min(ORBS_PER_PAGE, Math.max(0, filteredCount - start));
                    for (int i = 0; i < snapN; i++) {
                        prevLetterApps[i] = filteredApps[start + i];
                    }
                    prevLetterCount = snapN;
                    letterGlideDir = (idx > prevIdx) ? 1.0f : -1.0f;
                    // Exact off-screen exit distance: outgoing icons ALWAYS glide 100% past the screen edge (zero mid-screen pop/vanish!)
                    boolean isLand = aspect >= 1.0f;
                    int[] rIdxs = isLand ? SLOT_ROW_IDX_LAND : SLOT_ROW_IDX;
                    int maxRow = 0;
                    for (int i = 0; i < snapN; i++) {
                        if (rIdxs[i] > maxRow) maxRow = rIdxs[i];
                    }
                    float rPadY = baseOrbNormR * aspect;
                    float topCY = gridTopNorm + rPadY + (isLand ? 0.028f : 0.020f);
                    float botCY = gridBotNorm - rPadY - (isLand ? 0.048f : 0.030f);
                    float rowStep = isLand ? Math.max(0.08f, botCY - topCY) : ((botCY - topCY) / 3.0f);
                    if (letterGlideDir > 0f) {
                        float outBottomY = topCY + maxRow * rowStep;
                        letterGlideSpan = clamp(outBottomY + 0.17f, 0.42f, 1.06f);
                    } else {
                        letterGlideSpan = clamp(1.17f - topCY, 0.72f, 1.02f);
                    }
                    letterGlideOffset = letterGlideDir;
                    letterGlideVel = 0f;
                } else if (!wasActive) {
                    prevLetterCount = 0;
                    letterGlideOffset = 0f;
                    letterGlideVel = 0f;
                }

                scrubberLetterIdx = idx;
                scrubberFanScrollOffset = 0;
                rebuildLetterApps(idx);
                if (scrubberLetterTotalApps > 0) {
                    tubeFilterActive = true;
                    tubeFilterLetterIdx = idx;
                } else {
                    tubeFilterActive = false;
                    tubeFilterLetterIdx = idx;
                }
                pageIndex = 0;
                rebuildFilteredCategory();

                // Initial tap or sliding DOWN into a letter starts at Page 0; sliding UP into a multi-page letter starts at its last page (ZERO snap-then-reverse!)
                int initialSubPage = (hadPrevLetter && idx < prevIdx && tubeFilterActive && pageCount > 1)
                        ? (pageCount - 1)
                        : 0;
                pageIndex = initialSubPage;
                pageVisualPos = initialSubPage;
                pageVel = 0f;

                // Clear stale hidden-slot spring energy cleanly so newly revealed icons glide smoothly with zero bounce glitch!
                for (int i = 0; i < ORBS_PER_PAGE; i++) {
                    slotOffX[i] = 0f; slotVelX[i] = 0f;
                    slotOffY[i] = 0f; slotVelY[i] = 0f;
                    slotOffZ[i] = 0f; slotVelZ[i] = 0f;
                    slotScale[i] = 1.0f; slotScaleVel[i] = 0f;
                    slotRotY[i] = 0f; slotRotVelY[i] = 0f;
                    if (i >= filteredCount) {
                        slotRotX[i] = 0f;
                        slotRotVelX[i] = 0f;
                    }
                }
                rebuildVisibleOrbs();
            } else if (tubeFilterActive && pageCount > 1) {
                // Multi-page letter (e.g. 'M' with 2+ pages): sliding down/up inside its slot smoothly scrolls sub-pages in drag direction!
                float subFrac = (activeAzCount <= 1) ? t : clamp(fIdx - (idx - 0.5f), 0f, 0.999f);
                int targetSubPage = clampInt((int) Math.floor(subFrac * pageCount), 0, pageCount - 1);
                if ((dySlide > 0.0005f && targetSubPage > pageIndex)
                        || (dySlide < -0.0005f && targetSubPage < pageIndex)) {
                    pageIndex = targetSubPage;
                    rebuildVisibleOrbs();
                }
            }
            scrubberFocusedSlot = -1;
        } else if (normX < lockThresholdX) {
            // Zone 2 (slid left into fan): lock active letter & scroll dense lists (#1..N)!
            if (!scrubberLetterLocked) {
                scrubberLetterLocked = true;
                scrubberLockAnchorY = normY;
                scrubberLockBaseOffset = scrubberFanScrollOffset;
            }
            int maxOffset = Math.max(0, scrubberLetterTotalApps - MAX_SCRUBBER_FAN);
            if (maxOffset > 0) {
                float dragDeltaY = normY - scrubberLockAnchorY;
                float availDown = Math.max(0.14f, gridBotNorm - scrubberLockAnchorY);
                float stepPerApp = Math.min(0.034f, Math.max(0.014f, availDown / (float) maxOffset));
                int stepOffset = Math.round(dragDeltaY / stepPerApp);
                int newOff = clampInt(scrubberLockBaseOffset + stepOffset, 0, maxOffset);
                if (newOff != scrubberFanScrollOffset) {
                    scrubberFanScrollOffset = newOff;
                    refreshScrubberFanSlice();
                    // Sync real 3D honeycomb grid page to match dense scroll position!
                    int syncedPage = clampInt(newOff / ORBS_PER_PAGE, 0, Math.max(0, pageCount - 1));
                    if (syncedPage != pageIndex) {
                        pageIndex = syncedPage;
                        rebuildVisibleOrbs();
                    }
                }
            }
            scrubberFocusedSlot = findNearestScrubberFanSlot(normX, normY);
        } else {
            scrubberLetterLocked = false;
            scrubberFocusedSlot = -1;
        }
    }

    /** Returns launched app index (0..totalApps-1) or -1 if kept open / dismissed. */
    public int onAzTouchUp(float normX, float normY) {
        if (!scrubberActive) return -1;
        settledTimerSec = 0f;

        if (scrubberLetterLocked && scrubberFanCount > 0) {
            int slot = findNearestScrubberFanSlot(normX, normY);
            if (slot < 0) slot = scrubberFocusedSlot;
            if (slot >= 0 && slot < scrubberFanCount) {
                int appIdx = scrubberFanAppIdx[slot];
                closeScrubber();
                return appIdx;
            }
        }

        // Lift on rail: close thumb scrub cleanly while keeping tubeFilterActive on the 3D honeycomb grid
        // so multi-page letters (e.g. 'M' with 2 pages) scroll directly & smoothly in the 3D grid!
        closeScrubber();
        return -1;
    }

    public int hitTestScrubberKeepOpenTap(float normX, float normY) {
        if (!scrubberActive || !scrubberKeepOpen) return -2;
        for (int i = 0; i < scrubberFanCount; i++) {
            float dx = normX - scrubberFanNormX[i];
            float dy = (normY - scrubberFanNormY[i]) / Math.max(0.35f, aspect);
            float r = scrubberFanNormR[i] * 1.45f;
            if (dx * dx + dy * dy <= r * r) {
                int appIdx = scrubberFanAppIdx[i];
                closeScrubber();
                return appIdx;
            }
        }
        if (isInsideAzRail(normX, normY)) return -1;
        closeScrubber();
        return -2;
    }

    private float scrubberKeepOpenAccumY = 0f;

    /** Scrolls a kept-open dense A-Z fan cleanly when dragging vertically on the fan. */
    public void onScrubberKeepOpenDrag(float deltaNormY) {
        if (!scrubberActive || !scrubberKeepOpen) return;
        int maxOffset = Math.max(0, scrubberLetterTotalApps - MAX_SCRUBBER_FAN);
        if (maxOffset <= 0) return;
        scrubberKeepOpenAccumY -= deltaNormY;
        float step = 0.042f;
        int deltaSteps = (int) (scrubberKeepOpenAccumY / step);
        if (deltaSteps != 0) {
            scrubberKeepOpenAccumY -= deltaSteps * step;
            int newOff = clampInt(scrubberFanScrollOffset + deltaSteps, 0, maxOffset);
            if (newOff != scrubberFanScrollOffset) {
                scrubberFanScrollOffset = newOff;
                refreshScrubberFanSlice();
                settledTimerSec = 0f;
            }
        }
    }

    public void closeScrubber() {
        scrubberActive = false;
        scrubberKeepOpen = false;
        scrubberLetterLocked = false;
        scrubberFocusedSlot = -1;
        scrubberFanCount = 0;
        scrubberFanScrollOffset = 0;
        settledTimerSec = 0f;
    }

    private void rebuildLetterApps(int activeIdx) {
        scrubberLetterTotalApps = 0;
        char target = getActiveAzChar(activeIdx);
        for (int i = 0; i < totalApps; i++) {
            if (appSortLetter[i] == target) {
                letterApps[scrubberLetterTotalApps++] = i;
            }
        }
        scrubberFanScrollOffset = clampInt(scrubberFanScrollOffset, 0, Math.max(0, scrubberLetterTotalApps - MAX_SCRUBBER_FAN));
        refreshScrubberFanSlice();
    }

    private void refreshScrubberFanSlice() {
        int count = Math.min(MAX_SCRUBBER_FAN, Math.max(0, scrubberLetterTotalApps - scrubberFanScrollOffset));
        scrubberFanCount = count;
        if (count == 0) return;

        float fanR = baseOrbNormR * 0.78f;
        float spanY = Math.min(0.54f, (count - 1) * 0.102f);
        float centerY = clamp(scrubberDropletTargetY, gridTopNorm + spanY * 0.5f + 0.06f, gridBotNorm - spanY * 0.5f - 0.06f);
        float topY = centerY - spanY * 0.5f;

        for (int i = 0; i < count; i++) {
            int appIdx = letterApps[scrubberFanScrollOffset + i];
            scrubberFanAppIdx[i] = appIdx;
            scrubberFanAtlasSlot[i] = appAtlasSlot[appIdx];
            float u = (count > 1) ? ((float) i / (count - 1) * 2f - 1f) : 0f; // -1..+1
            // Gentle curved ergonomic thumb arc bowing left away from the right rail
            scrubberFanNormX[i] = (azRailLeftNorm - 0.19f) - (1.0f - u * u) * 0.08f;
            scrubberFanNormY[i] = topY + (count > 1 ? ((float) i / (count - 1)) * spanY : 0f);
            scrubberFanNormR[i] = fanR;
        }
    }

    private int findNearestScrubberFanSlot(float normX, float normY) {
        int best = -1;
        float bestDistSq = Float.MAX_VALUE;
        for (int i = 0; i < scrubberFanCount; i++) {
            float dx = normX - scrubberFanNormX[i];
            float dy = (normY - scrubberFanNormY[i]) / Math.max(0.35f, aspect);
            float dSq = dx * dx + dy * dy;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = i;
            }
        }
        return best;
    }

    // --- Pinch-to-Physics Sandbox ---

    public void onPinchProgress(float progress) {
        if (orbitOpen || scrubberActive) return;
        pinchTarget = clamp(progress, 0f, 1f);
        pinchProgress = pinchTarget;
        settledTimerSec = 0f;
    }

    /** Returns true if pinch crossed threshold and entered 3D Physics Sandbox mode. */
    public boolean onPinchRelease() {
        settledTimerSec = 0f;
        if (pinchProgress >= PINCH_ENTER_THRESHOLD) {
            privateSpaceOpen = false;
            sandboxActive = true;
            pinchTarget = 1f;
            return true;
        }
        pinchTarget = 0f;
        return false;
    }

    public void exitSandboxMode() {
        sandboxActive = false;
        pinchTarget = 0f;
        settledTimerSec = 0f;
    }

    // --- Hit Testing ---

    public boolean isInsideTopBar(float normX, float normY) {
        return Math.abs(normY - catBarNormY) <= catBarHalfH * 1.65f;
    }

    public int hitTestCategoryBar(float normX, float normY) {
        if (Math.abs(normY - catBarNormY) > catBarHalfH * 1.65f) return -1;
        if (normX < 0.02f || normX > 0.98f) return -1;
        // Evaluate exact pill centers matching VitaLauncherRenderer
        float[] centers = getCategoryPillCentersX();
        float[] halfWs = getCategoryPillHalfWidths();
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            if (Math.abs(normX - centers[i]) <= halfWs[i] + 0.012f) {
                return i;
            }
        }
        return -1;
    }

    /** Top-right Settings orb removed; Settings now opens via hold-down on empty Home or top bar. */
    public boolean hitTestCornerOrb(float normX, float normY) {
        return false;
    }

    public int hitTestOrb(float normX, float normY) {
        if (orbitOpen || scrubberActive || sandboxActive) return -1;
        int best = -1;
        float bestDSq = Float.MAX_VALUE;
        for (int i = 0; i < visibleOrbCount; i++) {
            float dx = normX - orbNormX[i];
            float dy = (normY - orbNormY[i]) / Math.max(0.35f, aspect);
            float r = orbNormR[i] * 1.18f;
            float dSq = dx * dx + dy * dy;
            if (dSq <= r * r && dSq < bestDSq) {
                bestDSq = dSq;
                best = orbAppIdx[i];
            }
        }
        return best;
    }

    private final float[] catCentersTmp = new float[CATEGORY_COUNT];
    private final float[] catHalfWsTmp = new float[CATEGORY_COUNT];

    public float[] getCategoryPillCentersX() {
        computeCategoryPillLayout();
        return catCentersTmp;
    }

    public float[] getCategoryPillHalfWidths() {
        computeCategoryPillLayout();
        return catHalfWsTmp;
    }

    private void computeCategoryPillLayout() {
        // 6 Play-Store categories span symmetrically across the full PS Vita Top Bar!
        float totalW = 0f;
        float gap = (aspect >= 1.0f) ? 0.016f : 0.010f;
        float baseHw = (aspect >= 1.0f) ? 0.064f : 0.062f;
        float activeBoost = (aspect >= 1.0f) ? 0.024f : 0.022f;
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            float d = categoryWrapSwipe
                    ? wrappedDistance(categoryVisualPos, i, CATEGORY_COUNT)
                    : (categoryVisualPos - i);
            float activeW = clamp(1.0f - Math.abs(d), 0f, 1f);
            catHalfWsTmp[i] = baseHw + activeW * activeBoost;
            totalW += catHalfWsTmp[i] * 2f;
        }
        totalW += gap * (CATEGORY_COUNT - 1);
        float cursor = 0.500f - totalW * 0.5f;
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            catCentersTmp[i] = cursor + catHalfWsTmp[i];
            cursor += catHalfWsTmp[i] * 2f + gap;
        }
    }

    // --- Main Simulation Step ---

    public void step(float rawDt, float gx, float gy, float gz, float inertX, float inertY) {
        float dt = clamp(rawDt, 0.001f, 0.033f);
        waveTimePulse += dt;

        // 1. Lively, playful 3D tilt parallax sway
        float targetSwayX = clamp(gx * 0.042f + inertX * 0.0028f, -0.056f, 0.056f);
        float targetSwayY = clamp((gy + 1.0f) * 0.032f + inertY * 0.0022f, -0.044f, 0.044f);
        float swayAlpha = Math.min(1f, dt * 10.5f);
        swayX += (targetSwayX - swayX) * swayAlpha;
        swayY += (targetSwayY - swayY) * swayAlpha;

        // 2. Category horizontal glide (critically damped: k=215, c=31.0 -> silky smooth, ZERO bounce/overshoot!)
        if (!horizDragging) {
            float diff = categoryWrapSwipe
                    ? wrappedDistance(categoryIndex, categoryVisualPos, CATEGORY_COUNT)
                    : (categoryIndex - categoryVisualPos);
            float acc = diff * 215.0f - categoryVel * 31.0f;
            categoryVel += acc * dt;
            float prevPos = categoryVisualPos;
            categoryVisualPos += categoryVel * dt;
            waveParallaxX += (categoryVisualPos - prevPos) * 0.45f;
            if (Math.abs(diff) < 0.0015f && Math.abs(categoryVel) < 0.005f) {
                categoryVisualPos = categoryIndex;
                categoryVel = 0f;
                categoryWrapSwipe = false;
                outgoingCategoryIdx = -1;
            }
        }
        if (categoryWrapSwipe) {
            // Only wrap modulo CATEGORY_COUNT during continuous swipe wrap (never snaps waveParallaxX!)
            while (categoryVisualPos < -0.5f) categoryVisualPos += CATEGORY_COUNT;
            while (categoryVisualPos >= CATEGORY_COUNT - 0.5f) categoryVisualPos -= CATEGORY_COUNT;
        } else {
            categoryVisualPos = clamp(categoryVisualPos, -0.35f, CATEGORY_COUNT - 0.65f);
        }
        float catFrac = Math.abs(categoryVisualPos - Math.round(categoryVisualPos));
        categoryMergeStrength = clamp(catFrac * 2.4f, 0f, 1f);

        // 3. Vertical page glide & 3D All-Apps Drawer (critically damped: ZERO bounce/overshoot!)
        if (!vertDragging) {
            float pDiff = pageIndex - pageVisualPos;
            float pAcc = pDiff * 225.0f - pageVel * 31.6f;
            pageVel += pAcc * dt;
            pageVisualPos += pageVel * dt;
            if (Math.abs(pDiff) < 0.0015f && Math.abs(pageVel) < 0.005f) {
                pageVisualPos = pageIndex;
                pageVel = 0f;
            }
            if (pullSearchProgress > 0f) {
                pullSearchProgress = Math.max(0f, pullSearchProgress - dt * 5.0f);
            }
            if (swipeUpDrawerProgress > 0f) {
                swipeUpDrawerProgress = Math.max(0f, swipeUpDrawerProgress - dt * 5.5f);
            }
        }
        float targetDrawer = allAppsDrawerOpen ? 1.0f : 0.0f;
        float drAcc = (targetDrawer - drawerAnimProgress) * 215f - drawerAnimVel * 31.0f;
        drawerAnimVel += drAcc * dt;
        drawerAnimProgress = clamp(drawerAnimProgress + drawerAnimVel * dt, 0f, 1.0f);
        if (Math.abs(targetDrawer - drawerAnimProgress) < 0.002f && Math.abs(drawerAnimVel) < 0.006f) {
            drawerAnimProgress = targetDrawer;
            drawerAnimVel = 0f;
        }
        float targetPriv = privateSpaceOpen ? 1.0f : 0.0f;
        float prAcc = (targetPriv - privateSpaceAnimProgress) * 215f - privateSpaceAnimVel * 31.0f;
        privateSpaceAnimVel += prAcc * dt;
        privateSpaceAnimProgress = clamp(privateSpaceAnimProgress + privateSpaceAnimVel * dt, 0f, 1.0f);
        if (Math.abs(targetPriv - privateSpaceAnimProgress) < 0.002f && Math.abs(privateSpaceAnimVel) < 0.006f) {
            privateSpaceAnimProgress = targetPriv;
            privateSpaceAnimVel = 0f;
        }
        if (toastTimerSec > 0f) {
            toastTimerSec = Math.max(0f, toastTimerSec - dt);
        }

        // 3B. Critically damped A-Z letter-switch vertical glide (ZERO bounce/overshoot, full off-screen exit!)
        if (Math.abs(letterGlideOffset) > 0.001f || Math.abs(letterGlideVel) > 0.004f) {
            float lgAcc = -letterGlideOffset * 260.0f - letterGlideVel * 34.0f;
            letterGlideVel += lgAcc * dt;
            float nextOff = letterGlideOffset + letterGlideVel * dt;
            if (letterGlideOffset * nextOff < 0f) {
                letterGlideOffset = 0f;
                letterGlideVel = 0f;
                prevLetterCount = 0;
            } else {
                letterGlideOffset = nextOff;
            }
            if (Math.abs(letterGlideOffset) < 0.002f && Math.abs(letterGlideVel) < 0.006f) {
                letterGlideOffset = 0f;
                letterGlideVel = 0f;
                prevLetterCount = 0;
            }
        }

        // 4. Fun, super wobbly under-damped PS Vita jelly-orb 3D springs + bouncy squash-pop!
        boolean anySlotMoving = false;
        scrollPitchDrive *= (float) Math.exp(-dt * (scrubberActive ? 4.4f : 7.5f));
        if (Math.abs(scrollPitchDrive) < 0.002f) scrollPitchDrive = 0f;
        float scrollDirPitch = clamp(scrollPitchDrive + tubeBallVelY * 0.28f, -0.58f, 0.58f);

        float gravForceX = clamp(gx, -1.2f, 1.2f) * 3.8f + clamp(inertX, -8f, 8f) * 0.24f;
        float gravForceY = clamp(gy + 1.0f, -1.2f, 1.2f) * 2.8f + clamp(inertY, -8f, 8f) * 0.18f;
        boolean hasExternalAccel = Math.abs(gx) > 0.10f || Math.abs(gy + 1.0f) > 0.10f
                || Math.abs(inertX) > 0.65f || Math.abs(inertY) > 0.65f;

        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            // Under-damped jelly spring constants -> juicy 3-4 playful wobbles that still converge cleanly!
            float k = 138.0f + (i % 4) * 18.0f;
            float c = 6.8f + (i % 3) * 0.7f;
            float massScale = 0.82f + (i % 5) * 0.09f;

            float fx = hasExternalAccel ? (gravForceX * massScale) : 0f;
            float fy = hasExternalAccel ? (gravForceY * massScale * aspect) : 0f;
            float ax = (fx - slotOffX[i] * k) - slotVelX[i] * c;
            float ay = (fy - slotOffY[i] * k) - slotVelY[i] * c;
            float az = -slotOffZ[i] * 175f - slotVelZ[i] * 7.8f;

            slotVelX[i] += ax * dt;
            slotOffX[i] = clamp(slotOffX[i] + slotVelX[i] * dt, -0.056f, 0.056f);
            slotVelY[i] += ay * dt;
            slotOffY[i] = clamp(slotOffY[i] + slotVelY[i] * dt, -0.044f, 0.044f);
            slotVelZ[i] += az * dt;
            slotOffZ[i] = clamp(slotOffZ[i] + slotVelZ[i] * dt, -0.45f, 0.45f);

            float slotPitch = (i < filteredCount) ? scrollDirPitch : 0f;
            float targetRotY = clamp(gx * 0.44f + slotVelX[i] * 2.4f, -0.62f, 0.62f);
            float targetRotX = clamp(-(gy + 1.0f) * 0.24f + slotVelY[i] * 2.4f + slotPitch, -0.68f, 0.68f);
            float rAccY = (targetRotY - slotRotY[i]) * 165f - slotRotVelY[i] * 6.4f;
            float rAccX = (targetRotX - slotRotX[i]) * 175f - slotRotVelX[i] * 6.6f;
            slotRotVelY[i] += rAccY * dt;
            slotRotY[i] = clamp(slotRotY[i] + slotRotVelY[i] * dt, -0.74f, 0.74f);
            slotRotVelX[i] += rAccX * dt;
            slotRotX[i] = clamp(slotRotX[i] + slotRotVelX[i] * dt, -0.74f, 0.74f);

            // Bouncy jelly squash-and-stretch scale wobble!
            float sAcc = (1.0f - slotScale[i]) * 310f - slotScaleVel[i] * 9.5f;
            slotScaleVel[i] += sAcc * dt;
            slotScale[i] = clamp(slotScale[i] + slotScaleVel[i] * dt, 0.78f, 1.24f);

            if (!hasExternalAccel && Math.abs(slotOffX[i]) < 0.0006f && Math.abs(slotVelX[i]) < 0.004f) { slotOffX[i] = 0f; slotVelX[i] = 0f; }
            if (!hasExternalAccel && Math.abs(slotOffY[i]) < 0.0006f && Math.abs(slotVelY[i]) < 0.004f) { slotOffY[i] = 0f; slotVelY[i] = 0f; }
            if (Math.abs(slotOffZ[i]) < 0.0008f && Math.abs(slotVelZ[i]) < 0.005f) { slotOffZ[i] = 0f; slotVelZ[i] = 0f; }
            if (Math.abs(1f - slotScale[i]) < 0.0012f && Math.abs(slotScaleVel[i]) < 0.006f) { slotScale[i] = 1f; slotScaleVel[i] = 0f; }

            if (Math.abs(slotVelX[i]) > 0.005f || Math.abs(slotVelY[i]) > 0.005f
                    || Math.abs(slotOffZ[i]) > 0.003f || Math.abs(1f - slotScale[i]) > 0.004f
                    || Math.abs(slotRotVelX[i]) > 0.03f || Math.abs(slotRotVelY[i]) > 0.03f) {
                anySlotMoving = true;
            }
        }

        // 5. 3D LiveArea Orbit & 32ms-staggered fluid budding springs
        float targetOrbit = orbitOpen ? 1.0f : 0.0f;
        float oAcc = (targetOrbit - orbitProgress) * 260f - orbitVel * 25.5f;
        orbitVel += oAcc * dt;
        orbitProgress = clamp(orbitProgress + orbitVel * dt, 0f, 1.08f);
        if (Math.abs(targetOrbit - orbitProgress) < 0.002f && Math.abs(orbitVel) < 0.008f) {
            orbitProgress = targetOrbit;
            orbitVel = 0f;
        }
        if (orbitOpen) {
            orbitElapsedSec += dt;
            for (int i = 0; i < orbitSubCount; i++) {
                float delay = i * 0.032f; // 32ms fluid M3E stagger
                if (orbitElapsedSec >= delay) {
                    // Plush M3E expressive spring bloom: k=320, c=22.5
                    float sAcc = (1.0f - orbitSubProgress[i]) * 320f - orbitSubVel[i] * 22.5f;
                    orbitSubVel[i] += sAcc * dt;
                    orbitSubProgress[i] = clamp(orbitSubProgress[i] + orbitSubVel[i] * dt, 0f, 1.12f);
                }
                float p = orbitSubProgress[i];
                orbitSubNormX[i] = orbitCenterNormX + (orbitSubTargetX[i] - orbitCenterNormX) * p;
                orbitSubNormY[i] = orbitCenterNormY + (orbitSubTargetY[i] - orbitCenterNormY) * p;
                // Gooey bridge stays plump & vibrant while budding (strongest at p=0.35..0.95)
                orbitSubBridge[i] = clamp(p * 1.4f, 0f, 1f) * (1.0f - clamp((p - 0.96f) * 1.5f, 0f, 0.35f));
            }
        } else if (orbitProgress > 0.001f) {
            for (int i = 0; i < orbitSubCount; i++) {
                orbitSubProgress[i] = Math.max(0f, orbitSubProgress[i] - dt * 6.5f);
                float p = orbitSubProgress[i];
                orbitSubNormX[i] = orbitCenterNormX + (orbitSubTargetX[i] - orbitCenterNormX) * p;
                orbitSubNormY[i] = orbitCenterNormY + (orbitSubTargetY[i] - orbitCenterNormY) * p;
                orbitSubBridge[i] = p;
            }
        }

        // 6. 3D Glass Tube marble spring + physical rolling spin + droplet badge swell
        float targetSwell = scrubberActive ? 1.0f : 0.0f;
        float dAcc = (targetSwell - scrubberDropletSwell) * 440f - scrubberDropletVel * 32f;
        scrubberDropletVel += dAcc * dt;
        scrubberDropletSwell = clamp(scrubberDropletSwell + scrubberDropletVel * dt, 0f, 1.05f);
        if (Math.abs(targetSwell - scrubberDropletSwell) < 0.002f && Math.abs(scrubberDropletVel) < 0.008f) {
            scrubberDropletSwell = targetSwell;
            scrubberDropletVel = 0f;
        }
        scrubberDropletY += (scrubberDropletTargetY - scrubberDropletY) * Math.min(1f, dt * 24f);

        // Critically damped Glass Tube marble (tracks continuous thumb smoothly while dragging, settles cleanly on tick with ZERO bounce!)
        float ballTargetY;
        if (scrubberActive && !scrubberLetterLocked) {
            ballTargetY = scrubberFingerY;
        } else if (scrubberActive || tubeFilterActive) {
            ballTargetY = getAzTickNormY(tubeFilterActive ? tubeFilterLetterIdx : scrubberLetterIdx);
        } else {
            ballTargetY = getAzTickNormY(0);
        }
        float bAcc = (ballTargetY - tubeBallNormY) * 320f - tubeBallVelY * 36f;
        tubeBallVelY += bAcc * dt;
        tubeBallNormY = clamp(tubeBallNormY + tubeBallVelY * dt, azRailTopNorm, azRailBotNorm);
        if (Math.abs(ballTargetY - tubeBallNormY) < 0.0008f && Math.abs(tubeBallVelY) < 0.005f) {
            tubeBallNormY = ballTargetY;
            tubeBallVelY = 0f;
        }
        tubeBallSpinRad += tubeBallVelY * dt * 28.0f;
        float targetGlow = (scrubberActive || tubeFilterActive) ? 1.0f : 0.35f;
        tubeGlow += (targetGlow - tubeGlow) * Math.min(1f, dt * 10f);

        // 6B. 3D Floating Settings Hub fluid spring
        float targetSet = settingsOpen ? 1.0f : 0.0f;
        float setAcc = (targetSet - settingsProgress) * 240f - settingsVel * 26.5f;
        settingsVel += setAcc * dt;
        settingsProgress = clamp(settingsProgress + settingsVel * dt, 0f, 1.06f);
        if (Math.abs(targetSet - settingsProgress) < 0.002f && Math.abs(settingsVel) < 0.008f) {
            settingsProgress = targetSet;
            settingsVel = 0f;
        }
        if (settingsPressAnim > 0f) {
            settingsPressAnim = Math.max(0f, settingsPressAnim - dt * 6.5f);
            if (settingsPressAnim <= 0.001f) settingsPressedId = SET_NONE;
        }

        // 7. Pinch smooth recovery
        if (Math.abs(pinchTarget - pinchProgress) > 0.002f) {
            pinchProgress += (pinchTarget - pinchProgress) * Math.min(1f, dt * 14f);
        } else {
            pinchProgress = pinchTarget;
        }

        // 8. Refresh final orb coordinates for renderer
        rebuildVisibleOrbs();

        // 9. Idle settled check
        boolean activeMotion = horizDragging || vertDragging || anySlotMoving
                || Math.abs(categoryVel) > 0.005f || Math.abs(getClampedCategoryDelta()) > 0.002f
                || Math.abs(pageVel) > 0.005f || Math.abs(pageVisualPos - pageIndex) > 0.002f
                || Math.abs(letterGlideOffset) > 0.002f || Math.abs(letterGlideVel) > 0.005f
                || Math.abs(orbitVel) > 0.008f
                || (orbitOpen && orbitElapsedSec < 0.55f)
                || Math.abs(settingsVel) > 0.008f || settingsPressAnim > 0.01f
                || Math.abs(scrubberDropletVel) > 0.008f || Math.abs(tubeBallVelY) > 0.008f
                || Math.abs(scrollPitchDrive) > 0.008f
                || Math.abs(drawerAnimVel) > 0.008f
                || Math.abs(privateSpaceAnimVel) > 0.008f
                || toastTimerSec > 0.001f
                || (scrubberActive && !scrubberKeepOpen)
                || pullSearchProgress > 0.002f
                || swipeUpDrawerProgress > 0.002f
                || (pinchProgress > 0.002f && pinchProgress < 0.998f);

        if (activeMotion) {
            settledTimerSec = 0f;
        } else {
            settledTimerSec += dt;
        }
    }

    public boolean isIdleSettled() {
        return settledTimerSec >= 0.85f && !sandboxActive;
    }

    public boolean hasActiveGooeyMerge() {
        return categoryMergeStrength > 0.02f
                || scrubberDropletSwell > 0.02f
                || orbitProgress > 0.02f;
    }

    public int getTotalAppCount() {
        return totalApps;
    }

    public int getAppAtlasSlot(int appIdx) {
        if (isPrivateAppIdx(appIdx)) {
            int p = toPrivateSlotIdx(appIdx);
            if (p < 0 || p >= privateAppCount) return 0;
            return privateAppAtlasSlot[p];
        }
        if (appIdx < 0 || appIdx >= totalApps) return 0;
        return appAtlasSlot[appIdx];
    }

    private void rebuildFilteredCategory() {
        filteredCount = 0;
        if (privateSpaceOpen) {
            // Isolated 3D Private Space Bubbles: strictly separate from normal apps & A-Z rail!
            for (int i = 0; i < privateAppCount; i++) {
                filteredApps[filteredCount++] = PRIVATE_APP_IDX_BASE + i;
            }
        } else if (tubeFilterActive) {
            char target = getActiveAzChar(tubeFilterLetterIdx);
            for (int i = 0; i < totalApps; i++) {
                if (appSortLetter[i] == target) {
                    filteredApps[filteredCount++] = i;
                }
            }
        } else if (allAppsDrawerOpen) {
            // 100% 3D Swipe-Up All-Apps Drawer: all installed apps in 3D Vita honeycomb!
            for (int i = 0; i < totalApps; i++) {
                filteredApps[filteredCount++] = i;
            }
        } else if (categoryIndex >= 0 && categoryIndex < CATEGORY_COUNT) {
            int n = catCounts[categoryIndex];
            System.arraycopy(catApps[categoryIndex], 0, filteredApps, 0, n);
            filteredCount = n;
        }
        pageCount = Math.max(1, (filteredCount + ORBS_PER_PAGE - 1) / ORBS_PER_PAGE);
        if (pageIndex >= pageCount) {
            pageIndex = pageCount - 1;
            pageVisualPos = pageIndex;
        }
    }

    private void rebuildVisibleOrbs() {
        visibleOrbCount = 0;

        boolean landscape = aspect >= 1.0f;
        float gridW = (azRailLeftNorm - 0.030f) - gridLeftNorm;
        float rPadY = baseOrbNormR * aspect;
        float topCenterY = gridTopNorm + rPadY + (landscape ? 0.028f : 0.020f);
        float botCenterY = gridBotNorm - rPadY - (landscape ? 0.048f : 0.030f);
        float rowStepY = landscape ? Math.max(0.08f, (botCenterY - topCenterY)) : ((botCenterY - topCenterY) / 3.0f);

        float strideY = getPageStrideY();
        float strideX = 1.04f;
        float pullOffsetY = pullSearchProgress * 0.14f - swipeUpDrawerProgress * 0.12f;
        float dimFactor = Math.max(orbitProgress * 0.68f, settingsProgress * 0.76f);

        float[] colFracs = landscape ? SLOT_COL_FRAC_LAND : SLOT_COL_FRAC;
        int[] rowIdxs = landscape ? SLOT_ROW_IDX_LAND : SLOT_ROW_IDX;

        // TRUE DUAL-CATEGORY HORIZONTAL GLIDE: never vanishes when crossing intermediate integer category positions!
        if (!allAppsDrawerOpen && !privateSpaceOpen && !tubeFilterActive) {
            boolean catMoving = horizDragging
                    || Math.abs(categoryVisualPos - categoryIndex) > 0.004f
                    || Math.abs(categoryVel) > 0.01f;
            if (catMoving) {
                int cBase = (int) Math.floor(categoryVisualPos);
                float cFrac = categoryVisualPos - cBase;
                int cat0 = categoryWrapSwipe ? floorMod(cBase, CATEGORY_COUNT) : clampInt(cBase, 0, CATEGORY_COUNT - 1);
                int cat1 = categoryWrapSwipe ? floorMod(cBase + 1, CATEGORY_COUNT) : clampInt(cBase + 1, 0, CATEGORY_COUNT - 1);
                float dx0 = -cFrac * strideX;
                float dx1 = (1.0f - cFrac) * strideX;
                int page0 = (cat0 == categoryIndex) ? pageIndex : ((cat0 == outgoingCategoryIdx) ? outgoingCategoryPage : 0);
                int page1 = (cat1 == categoryIndex) ? pageIndex : ((cat1 == outgoingCategoryIdx) ? outgoingCategoryPage : 0);
                emitFromList(catApps[cat0], catCounts[cat0], page0, cat0 == categoryIndex, pullOffsetY, dx0, dimFactor,
                        gridW, topCenterY, rowStepY, colFracs, rowIdxs);
                if (cFrac > 0.001f && cat1 != cat0) {
                    emitFromList(catApps[cat1], catCounts[cat1], page1, cat1 == categoryIndex, pullOffsetY, dx1, dimFactor,
                            gridW, topCenterY, rowStepY, colFracs, rowIdxs);
                }
                return;
            }
        }

        float catShiftX = getClampedCategoryDelta() * strideX;
        if (tubeFilterActive && Math.abs(letterGlideOffset) > 0.004f) {
            float inShiftY = letterGlideOffset * letterGlideSpan + pullOffsetY;
            emitFromList(filteredApps, filteredCount, pageIndex, true, inShiftY, catShiftX, dimFactor,
                    gridW, topCenterY, rowStepY, colFracs, rowIdxs);
            if (prevLetterCount > 0) {
                float outShiftY = (letterGlideOffset - letterGlideDir) * letterGlideSpan + pullOffsetY;
                emitFromList(prevLetterApps, prevLetterCount, 0, false, outShiftY, catShiftX, dimFactor,
                        gridW, topCenterY, rowStepY, colFracs, rowIdxs);
            }
            return;
        }

        int baseRaw = (int) Math.floor(pageVisualPos);
        float frac = pageVisualPos - baseRaw;
        boolean dualPage = (pageCount > 1)
                && (vertDragging || Math.abs(pageVisualPos - pageIndex) > 0.004f || Math.abs(pageVel) > 0.01f);

        if (!dualPage) {
            float pageShiftY = (pageIndex - pageVisualPos) * strideY + pullOffsetY;
            emitFromList(filteredApps, filteredCount, pageIndex, true, pageShiftY, catShiftX, dimFactor,
                    gridW, topCenterY, rowStepY, colFracs, rowIdxs);
        } else {
            int p0 = floorMod(baseRaw, pageCount);
            int p1 = floorMod(baseRaw + 1, pageCount);
            float dy0 = -frac * strideY + pullOffsetY;
            float dy1 = (1.0f - frac) * strideY + pullOffsetY;
            emitFromList(filteredApps, filteredCount, p0, p0 == pageIndex, dy0, catShiftX, dimFactor,
                    gridW, topCenterY, rowStepY, colFracs, rowIdxs);
            if (frac > 0.001f && p1 != p0) {
                emitFromList(filteredApps, filteredCount, p1, p1 == pageIndex, dy1, catShiftX, dimFactor,
                        gridW, topCenterY, rowStepY, colFracs, rowIdxs);
            }
        }
    }

    private void emitFromList(
            int[] appList, int listCount,
            int targetPage, boolean isPrimaryPage, float pageShiftY, float catShiftX, float dimFactor,
            float gridW, float topCenterY, float rowStepY, float[] colFracs, int[] rowIdxs
    ) {
        int start = targetPage * ORBS_PER_PAGE;
        int count = Math.min(ORBS_PER_PAGE, Math.max(0, listCount - start));
        float swipeArcDepth = -0.42f * Math.min(1f, Math.abs(catShiftX) * 0.95f + Math.abs(pageShiftY) * 0.35f);

        for (int i = 0; i < count && visibleOrbCount < MAX_VISIBLE_ORBS; i++) {
            int appIdx = appList[start + i];
            float baseX = gridLeftNorm + colFracs[i] * gridW;
            float baseY = topCenterY + rowIdxs[i] * rowStepY;

            // Playful, lively zero-G PS Vita bubble float & continuous 3D wobble!
            float phase = waveTimePulse * 1.95f + i * 1.05f;
            float floatX = (float) Math.sin(phase) * 0.0058f * (1f - dimFactor);
            float floatY = (float) Math.cos(phase * 0.86f) * 0.0042f * (1f - dimFactor);
            float floatZ = (float) Math.sin(phase * 1.15f + 1.1f) * 0.095f * (1f - dimFactor);

            // Pinch-in pulls orbs gently toward upper rack cluster
            float rackX = 0.5f + (baseX - 0.5f) * 0.52f;
            float rackY = 0.36f + (baseY - 0.5f) * 0.42f;
            float px = baseX + (rackX - baseX) * pinchProgress;
            float py = baseY + (rackY - baseY) * pinchProgress;

            float offX = isPrimaryPage ? slotOffX[i] : 0f;
            float offY = isPrimaryPage ? slotOffY[i] : 0f;
            float offZ = isPrimaryPage ? slotOffZ[i] : 0f;
            float sScale = isPrimaryPage ? slotScale[i] : 1.0f;

            float nx = px + offX + swayX * 0.55f + floatX + catShiftX;
            float ny = py + offY + swayY * 0.55f + floatY + pageShiftY;

            boolean isOrbitParent = (orbitProgress > 0.01f && appIdx == orbitParentAppIdx);
            // Only cull individual orbs once completely past the screen edges (NEVER vanish mid-swipe!)
            if (!isOrbitParent && (ny < -0.16f || ny > 1.16f || nx < -0.18f || nx > 1.18f)) {
                continue;
            }

            // Smooth top-bar clearance & outer-edge fade: scrolling orbs glide cleanly BEHIND the PS Vita Top Bar!
            float edgeAlpha = 1.0f;
            float topBarRecess = 0.0f;
            if (!isOrbitParent) {
                float topClipStart = gridTopNorm + 0.055f;
                if (ny < topClipStart) {
                    float tTop = clamp((topClipStart - ny) / 0.14f, 0f, 1f);
                    topBarRecess = tTop * tTop * 0.82f;
                }
                float topFadeHi = catBarNormY + catBarHalfH + 0.014f;
                float topFadeLo = catBarNormY - 0.085f;
                if (ny < topFadeHi) {
                    edgeAlpha = clamp((ny - topFadeLo) / Math.max(0.05f, topFadeHi - topFadeLo), 0f, 1f);
                } else if (ny > 0.96f) {
                    edgeAlpha = clamp((1.14f - ny) / 0.18f, 0f, 1f);
                }
                if (nx < 0.02f) {
                    edgeAlpha *= clamp((nx + 0.16f) / 0.18f, 0f, 1f);
                } else if (nx > 0.96f) {
                    edgeAlpha *= clamp((1.14f - nx) / 0.18f, 0f, 1f);
                }
            }

            int outIdx = visibleOrbCount++;
            orbAppIdx[outIdx] = appIdx;
            orbAtlasSlot[outIdx] = getAppAtlasSlot(appIdx);
            orbNormX[outIdx] = nx;
            orbNormY[outIdx] = ny;

            float rxRad, ryRad;
            if (isOrbitParent) {
                orbNormX[outIdx] = orbNormX[outIdx] + (orbitCenterNormX - orbNormX[outIdx]) * orbitProgress;
                orbNormY[outIdx] = orbNormY[outIdx] + (orbitCenterNormY - orbNormY[outIdx]) * orbitProgress;
                orbDepthZ[outIdx] = 1.15f * orbitProgress;
                orbScale[outIdx] = 1.0f + 0.26f * orbitProgress;
                orbAlpha[outIdx] = 1.0f;
                rxRad = (float) Math.sin(waveTimePulse * 1.4f) * 0.07f;
                ryRad = (float) Math.cos(waveTimePulse * 1.1f) * 0.10f;
            } else {
                orbDepthZ[outIdx] = 0.14f + offZ + floatZ + swipeArcDepth - topBarRecess - 1.45f * dimFactor;
                float pinchScale = 1.0f - 0.48f * pinchProgress;
                orbScale[outIdx] = sScale * pinchScale * (1.0f - 0.08f * dimFactor);
                orbAlpha[outIdx] = (1.0f - dimFactor) * edgeAlpha;
                rxRad = (isPrimaryPage ? slotRotX[i] : scrollPitchDrive) + (float) Math.sin(phase * 1.05f) * 0.095f;
                ryRad = (isPrimaryPage ? slotRotY[i] : 0f) + (float) Math.cos(phase * 0.92f) * 0.115f - clamp(catShiftX * 0.58f, -0.55f, 0.55f);
            }
            orbNormR[outIdx] = baseOrbNormR * orbScale[outIdx];
            orbTiltX[outIdx] = swayX * 14f;
            orbTiltY[outIdx] = swayY * 14f;
            writeEulerToQuat(rxRad, ryRad, orbQuat, outIdx * 4);
        }
    }

    private static void writeEulerToQuat(float rx, float ry, float[] out, int off) {
        float cx = (float) Math.cos(rx * 0.5f), sx = (float) Math.sin(rx * 0.5f);
        float cy = (float) Math.cos(ry * 0.5f), sy = (float) Math.sin(ry * 0.5f);
        out[off]     = cy * sx;
        out[off + 1] = sy * cx;
        out[off + 2] = -sy * sx;
        out[off + 3] = cy * cx;
    }

    private int findVisibleSlotForApp(int appIdx) {
        for (int i = 0; i < visibleOrbCount; i++) {
            if (orbAppIdx[i] == appIdx) return i;
        }
        return -1;
    }

    private static float wrappedDistance(float target, float current, int modulo) {
        float d = target - current;
        float half = modulo * 0.5f;
        while (d > half) d -= modulo;
        while (d < -half) d += modulo;
        return d;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
