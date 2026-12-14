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
 * - Pinch-in continuous progress (0..1) transitioning visible page orbs into 3D Pool Table mode.
 */
public final class LauncherWorld {

    public static final int CATEGORY_COUNT = 5;
    public static final int ORBS_PER_PAGE = 10;
    public static final int MAX_VISIBLE_ORBS = 16;
    public static final int MAX_ORBIT_SUBS = 4;
    public static final int MAX_SCRUBBER_FAN = 6;
    public static final int AZ_TICK_COUNT = 28; // 0='★', 1..26='A'..'Z', 27='#'
    public static final int MAX_APPS = 256;

    public static final float PINCH_ENTER_THRESHOLD = 0.80f;

    // Color-coded PS Vita LiveArea Orbit sub-orb hues: Gold(Pin), Violet(Category), Teal(Info), Coral(Uninstall)
    public static final int[] ORBIT_SUB_COLORS = new int[]{
            0xFFE6B438, // Gold (Pin / Favorite)
            0xFF8A4CE8, // Violet (Category)
            0xFF28B5B5, // Teal (App Info)
            0xFFE84C6E  // Coral (Uninstall / Settings)
    };

    // Staggered 3-2-3-2 normalized grid pattern (fractions of grid width [0..1] and row [0..3])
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

    // Viewport geometry (normalized screen coords: X in [0..1] L->R, Y in [0..1] T->B)
    public float viewportW = 1080f;
    public float viewportH = 2400f;
    public float aspect = 1080f / 2400f;
    public float topInsetNorm = 0.055f;
    public float bottomInsetNorm = 0.035f;

    public float catBarNormY = 0.105f;
    public float catBarHalfH = 0.022f;
    public float cornerOrbNormX = 0.915f;
    public float cornerOrbNormY = 0.036f;
    public float cornerOrbNormR = 0.034f;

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

    // Current category filtered app list
    private int filteredCount = 0;
    private final int[] filteredApps = new int[MAX_APPS];

    // Category & page spring state
    public int categoryIndex = 0;
    public float categoryVisualPos = 0f; // continuous wrap-aware position
    private float categoryVel = 0f;
    private float horizDragAccum = 0f;
    private boolean horizDragging = false;
    public float categoryMergeStrength = 0f;

    public int pageIndex = 0;
    public int pageCount = 1;
    public float pageVisualPos = 0f;
    private float pageVel = 0f;
    private boolean vertDragging = false;
    public float pullSearchProgress = 0f; // 0..1+ when pulling down from page 0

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

    // Per-slot damped spring offsets (ripple + inertia sway)
    private final float[] slotOffX = new float[ORBS_PER_PAGE];
    private final float[] slotOffY = new float[ORBS_PER_PAGE];
    private final float[] slotOffZ = new float[ORBS_PER_PAGE];
    private final float[] slotVelX = new float[ORBS_PER_PAGE];
    private final float[] slotVelY = new float[ORBS_PER_PAGE];
    private final float[] slotVelZ = new float[ORBS_PER_PAGE];
    private final float[] slotScale = new float[ORBS_PER_PAGE];
    private final float[] slotScaleVel = new float[ORBS_PER_PAGE];

    // Smoothed tilt/inertia sway
    private float swayX = 0f;
    private float swayY = 0f;
    public float waveParallaxX = 0f;
    public float waveTimePulse = 0f;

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

    // Pinch-in to 3D Pool Table state
    public float pinchProgress = 0f;
    private float pinchTarget = 0f;
    public boolean poolActive = false;

    // Idle tracking
    private float settledTimerSec = 0f;

    public LauncherWorld() {
        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            slotScale[i] = 1.0f;
        }
        for (int i = 0; i < MAX_ORBIT_SUBS; i++) {
            orbitSubColorArgb[i] = ORBIT_SUB_COLORS[i];
        }
        setViewport(1080f, 2400f, 120f, 60f);
    }

    public void setViewport(float widthPx, float heightPx, float topInsetPx, float bottomInsetPx) {
        viewportW = Math.max(1f, widthPx);
        viewportH = Math.max(1f, heightPx);
        aspect = viewportW / viewportH;
        topInsetNorm = clamp(topInsetPx / viewportH, 0.02f, 0.12f);
        bottomInsetNorm = clamp(bottomInsetPx / viewportH, 0.015f, 0.10f);

        boolean landscape = aspect >= 1.0f;
        catBarNormY = topInsetNorm + (landscape ? 0.068f : 0.044f);
        catBarHalfH = landscape ? 0.036f : 0.021f;

        // Place pulsing cyan Vita Settings orb cleanly to the right of the Category Bar, clear of status bar battery!
        cornerOrbNormX = landscape ? 0.955f : 0.946f;
        cornerOrbNormY = catBarNormY;
        cornerOrbNormR = landscape ? 0.020f : 0.028f;

        gridTopNorm = catBarNormY + catBarHalfH + (landscape ? 0.040f : 0.028f);
        gridBotNorm = 1.0f - bottomInsetNorm - (landscape ? 0.055f : 0.038f);
        gridLeftNorm = landscape ? 0.08f : 0.068f;
        azRailLeftNorm = landscape ? 0.925f : 0.905f;
        azRailCenterNormX = 0.5f * (azRailLeftNorm + 0.992f);
        azRailTopNorm = gridTopNorm + 0.015f;
        azRailBotNorm = gridBotNorm - 0.015f;

        float availW = (azRailLeftNorm - 0.025f) - gridLeftNorm;
        float availH = gridBotNorm - gridTopNorm;
        float maxRByWidth = availW * 0.125f;
        float maxRByHeight = (availH / 8.8f) / Math.max(0.35f, aspect);
        baseOrbNormR = clamp(Math.min(maxRByWidth, maxRByHeight), landscape ? 0.030f : 0.048f, 0.096f);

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
            appCategory[i] = (categories != null && i < categories.length) ? categories[i] : 4;
            appSortLetter[i] = (sortLetters != null && i < sortLetters.length) ? sortLetters[i] : '#';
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

        // Prune open Orbit or Scrubber safely if an app was uninstalled/shifted mid-session
        if (orbitOpen && (orbitParentAppIdx < 0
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

    public void setCategory(int newIndex) {
        int wrapped = ((newIndex % CATEGORY_COUNT) + CATEGORY_COUNT) % CATEGORY_COUNT;
        if (wrapped == categoryIndex && Math.abs(categoryVisualPos - categoryIndex) < 0.01f) return;
        closeOrbit();
        closeScrubber();
        categoryIndex = wrapped;
        pageIndex = 0;
        pageVisualPos = 0f;
        pageVel = 0f;
        rebuildFilteredCategory();
        rebuildVisibleOrbs();
        settledTimerSec = 0f;
    }

    public void returnToHomeRoot() {
        closeOrbit();
        closeScrubber();
        poolActive = false;
        pinchTarget = 0f;
        pullSearchProgress = 0f;
        setCategory(0);
    }

    public void onHorizontalDrag(float deltaNormX) {
        if (orbitOpen || scrubberActive || poolActive) return;
        horizDragging = true;
        horizDragAccum += deltaNormX;
        categoryVisualPos -= deltaNormX * 1.15f;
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
            categoryIndex = ((categoryIndex + step) % CATEGORY_COUNT + CATEGORY_COUNT) % CATEGORY_COUNT;
            // Wrap visual pos near target so spring travels shortest arc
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

    public void onVerticalDrag(float deltaNormY) {
        if (orbitOpen || scrubberActive || poolActive) return;
        vertDragging = true;
        if (pageIndex == 0 && pageVisualPos <= 0.02f && deltaNormY > 0f) {
            // Pulling down past Page 1 -> Pull-Down Search Island
            pullSearchProgress = clamp(pullSearchProgress + deltaNormY * 1.8f, 0f, 1.5f);
        } else {
            pullSearchProgress = 0f;
            pageVisualPos -= deltaNormY * 1.25f;
        }
        settledTimerSec = 0f;
    }

    /** Returns true if Pull-Down Search threshold was crossed. */
    public boolean onVerticalRelease(float velocityNormY) {
        if (!vertDragging) return false;
        vertDragging = false;
        settledTimerSec = 0f;

        if (pullSearchProgress >= 0.30f || (pageIndex == 0 && pullSearchProgress > 0.08f && velocityNormY > 0.9f)) {
            pullSearchProgress = 0f;
            return true;
        }
        pullSearchProgress = 0f;

        if (pageCount > 1) {
            float delta = pageVisualPos - pageIndex;
            if (delta > 0.22f || velocityNormY < -0.65f) {
                pageIndex = (pageIndex + 1) % pageCount;
                if (pageIndex == 0) pageVisualPos -= pageCount;
            } else if (delta < -0.22f || velocityNormY > 0.65f) {
                pageIndex = (pageIndex > 0) ? (pageIndex - 1) : 0;
            }
            rebuildVisibleOrbs();
        }
        return false;
    }

    public void pressOrbRipple(int appIdx) {
        int slot = findVisibleSlotForApp(appIdx);
        if (slot < 0 || slot >= ORBS_PER_PAGE) return;
        slotScaleVel[slot] -= 3.8f;
        slotVelZ[slot] -= 2.2f;
        float cx = orbNormX[slot];
        float cy = orbNormY[slot];
        for (int i = 0; i < Math.min(visibleOrbCount, ORBS_PER_PAGE); i++) {
            if (i == slot) continue;
            float dx = orbNormX[i] - cx;
            float dy = (orbNormY[i] - cy) / Math.max(0.35f, aspect);
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > 0.01f && d < 0.45f) {
                float push = (1.0f - d / 0.45f) * 0.45f;
                slotVelX[i] += (dx / d) * push;
                slotVelY[i] += (dy / d) * push * aspect;
            }
        }
        settledTimerSec = 0f;
    }

    // --- 3D LiveArea Orbit ("sub thingies") ---

    public void openOrbit(int appIdx, boolean systemMode, int subCount) {
        if (appIdx < 0 || appIdx >= totalApps) return;
        closeScrubber();
        int slot = findVisibleSlotForApp(appIdx);
        orbitOriginNormX = (slot >= 0) ? orbNormX[slot] : 0.48f;
        orbitOriginNormY = (slot >= 0) ? orbNormY[slot] : 0.48f;
        orbitParentAppIdx = appIdx;
        orbitParentAtlasSlot = appAtlasSlot[appIdx];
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
     * Computes guaranteed safe-bounds positions for the lifted Orbit parent orb, up to 4 sub-orbs,
     * and the ▶ START pill underneath — even for orbs in extreme corners adjacent to the A-Z rail!
     */
    private void computeOrbitTargets() {
        float minX = 0.045f;
        float maxX = azRailLeftNorm - 0.030f;
        float minY = gridTopNorm + 0.018f;
        float maxY = 0.945f;

        orbitCenterNormR = baseOrbNormR * 1.18f;
        float subR = baseOrbNormR * 0.62f;
        float subRy = subR * aspect;
        float parentRy = orbitCenterNormR * aspect;

        orbitStartNormHalfW = Math.min(0.135f, (maxX - minX) * 0.24f);
        orbitStartNormHalfH = Math.min(0.024f, 0.052f * aspect);

        // Gently pull extreme corner orbs inward enough so ▶ START + sub-orbs fit comfortably inside safe bounds
        float safeCxMin = minX + Math.max(orbitCenterNormR, orbitStartNormHalfW) + 0.01f;
        float safeCxMax = maxX - Math.max(orbitCenterNormR, orbitStartNormHalfW) - 0.01f;
        float safeCyMin = minY + parentRy + 0.01f;
        float safeCyMax = maxY - parentRy - orbitStartNormHalfH * 2.6f - 0.02f;

        orbitCenterNormX = clamp(orbitOriginNormX, safeCxMin, safeCxMax);
        orbitCenterNormY = clamp(orbitOriginNormY, safeCyMin, safeCyMax);

        orbitStartNormX = clamp(orbitCenterNormX, minX + orbitStartNormHalfW + 0.005f, maxX - orbitStartNormHalfW - 0.005f);
        orbitStartNormY = clamp(
                orbitCenterNormY + parentRy + orbitStartNormHalfH + 0.022f,
                minY + orbitStartNormHalfH,
                maxY - orbitStartNormHalfH - 0.005f
        );

        if (orbitSubCount == 0) return;

        // Try 8 arc center angles (radians, screen coords where +Y is down, -PI/2 is straight up)
        // Pick the arc whose sub-orbs stay 100% inside safe bounds and farthest from edges
        float distNormX = orbitCenterNormR + subR + 0.055f;
        float distNormY = distNormX * aspect;
        float spreadRad = (orbitSubCount <= 2) ? 0.72f : (orbitSubCount == 3 ? 0.62f : 0.56f);

        float[] candidateCenters = new float[]{
                -1.95f, -1.18f, -1.57f, -2.55f, -0.58f, 3.14f, 0.0f, 1.57f
        };

        float bestScore = -1e9f;
        float bestCenterAngle = -1.57f;
        for (float centerAngle : candidateCenters) {
            float score = 0f;
            float startA = centerAngle - spreadRad * (orbitSubCount - 1) * 0.5f;
            for (int i = 0; i < orbitSubCount; i++) {
                float a = startA + i * spreadRad;
                float sx = orbitCenterNormX + (float) Math.cos(a) * distNormX;
                float sy = orbitCenterNormY + (float) Math.sin(a) * distNormY;
                float mL = (sx - subR) - minX;
                float mR = maxX - (sx + subR);
                float mT = (sy - subRy) - minY;
                float mB = maxY - (sy + subRy);
                float minMargin = Math.min(Math.min(mL, mR), Math.min(mT, mB));
                // Penalize clipping heavily, also avoid covering the START pill
                if (minMargin < 0f) score += minMargin * 40.0f;
                else score += Math.min(minMargin, 0.08f);

                float dxS = Math.abs(sx - orbitStartNormX);
                float dyS = Math.abs(sy - orbitStartNormY);
                if (dxS < orbitStartNormHalfW + subR && dyS < orbitStartNormHalfH + subRy) {
                    score -= 5.0f;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestCenterAngle = centerAngle;
            }
        }

        float startA = bestCenterAngle - spreadRad * (orbitSubCount - 1) * 0.5f;
        for (int i = 0; i < orbitSubCount; i++) {
            float a = startA + i * spreadRad;
            float sx = orbitCenterNormX + (float) Math.cos(a) * distNormX;
            float sy = orbitCenterNormY + (float) Math.sin(a) * distNormY;
            orbitSubTargetX[i] = clamp(sx, minX + subR, maxX - subR);
            orbitSubTargetY[i] = clamp(sy, minY + subRy, maxY - subRy);
            orbitSubNormR[i] = subR;
        }
    }

    /** Returns -2=outside, -1=center orb or START pill, 0..3=sub-orb index. */
    public int hitTestOrbit(float normX, float normY) {
        if (!orbitOpen) return -2;
        for (int i = 0; i < orbitSubCount; i++) {
            float dx = normX - orbitSubNormX[i];
            float dy = (normY - orbitSubNormY[i]) / Math.max(0.35f, aspect);
            float hitR = orbitSubNormR[i] * 1.28f;
            if (dx * dx + dy * dy <= hitR * hitR) {
                return i;
            }
        }
        // Center orb
        float cx = normX - orbitCenterNormX;
        float cy = (normY - orbitCenterNormY) / Math.max(0.35f, aspect);
        float cR = orbitCenterNormR * 1.15f;
        if (cx * cx + cy * cy <= cR * cR) return -1;
        // ▶ START gate pill
        if (Math.abs(normX - orbitStartNormX) <= orbitStartNormHalfW * 1.20f
                && Math.abs(normY - orbitStartNormY) <= orbitStartNormHalfH * 1.45f) {
            return -1;
        }
        return -2;
    }

    // --- Right-Edge Niagara A-Z Rail (Two-Zone + Lift-to-Keep-Open) ---

    public boolean isInsideAzRail(float normX, float normY) {
        return normX >= (azRailLeftNorm - 0.015f)
                && normY >= (azRailTopNorm - 0.02f)
                && normY <= (azRailBotNorm + 0.02f);
    }

    public float getAzTickNormY(int tickIdx) {
        float t = (AZ_TICK_COUNT > 1) ? ((float) clampInt(tickIdx, 0, AZ_TICK_COUNT - 1) / (AZ_TICK_COUNT - 1)) : 0f;
        return azRailTopNorm + t * (azRailBotNorm - azRailTopNorm);
    }

    public static char getAzTickChar(int tickIdx) {
        if (tickIdx <= 0) return '\u2605'; // ★
        if (tickIdx <= 26) return (char) ('A' + tickIdx - 1);
        return '#';
    }

    public void onAzTouchMove(float normX, float normY) {
        if (orbitOpen) closeOrbit();
        boolean wasActive = scrubberActive;
        scrubberActive = true;
        scrubberKeepOpen = false;
        settledTimerSec = 0f;

        float lockThresholdX = azRailLeftNorm - 0.075f;
        if (!wasActive || (!scrubberLetterLocked && normX >= lockThresholdX)) {
            // Zone 1 (on rail): vertical drag selects letter
            float t = clamp((normY - azRailTopNorm) / Math.max(0.05f, azRailBotNorm - azRailTopNorm), 0f, 1f);
            int idx = clampInt(Math.round(t * (AZ_TICK_COUNT - 1)), 0, AZ_TICK_COUNT - 1);
            scrubberDropletTargetY = getAzTickNormY(idx);
            if (!wasActive) scrubberDropletY = scrubberDropletTargetY;
            if (idx != scrubberLetterIdx || !wasActive) {
                scrubberLetterIdx = idx;
                scrubberFanScrollOffset = 0;
                rebuildLetterApps(idx);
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
                // Scale step to remaining downward screen travel so lower letters (N-Z) reach the last app cleanly
                float availDown = Math.max(0.14f, gridBotNorm - scrubberLockAnchorY);
                float stepPerApp = Math.min(0.034f, Math.max(0.014f, availDown / (float) maxOffset));
                int stepOffset = Math.round(dragDeltaY / stepPerApp);
                int newOff = clampInt(scrubberLockBaseOffset + stepOffset, 0, maxOffset);
                if (newOff != scrubberFanScrollOffset) {
                    scrubberFanScrollOffset = newOff;
                    refreshScrubberFanSlice();
                }
            }
            // Snap focus to nearest fanned orb
            scrubberFocusedSlot = findNearestScrubberFanSlot(normX, normY);
        } else {
            // Slid back right onto rail -> unlock letter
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

        // Lift directly on rail -> keep scrollable 3D fan open if this letter has apps!
        if (normX >= azRailLeftNorm - 0.06f && scrubberFanCount > 0) {
            scrubberKeepOpen = true;
            scrubberLetterLocked = true;
            return -1;
        }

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

    private void rebuildLetterApps(int tickIdx) {
        scrubberLetterTotalApps = 0;
        if (tickIdx == 0) {
            // ★ Favorites
            for (int i = 0; i < pinnedCount; i++) {
                letterApps[scrubberLetterTotalApps++] = pinnedIndices[i];
            }
        } else {
            char target = getAzTickChar(tickIdx);
            for (int i = 0; i < totalApps; i++) {
                if (appSortLetter[i] == target) {
                    letterApps[scrubberLetterTotalApps++] = i;
                }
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

    // --- Pinch-to-Pool ---

    public void onPinchProgress(float progress) {
        if (orbitOpen || scrubberActive) return;
        pinchTarget = clamp(progress, 0f, 1f);
        pinchProgress = pinchTarget;
        settledTimerSec = 0f;
    }

    /** Returns true if pinch crossed threshold and entered 3D Pool Table mode. */
    public boolean onPinchRelease() {
        settledTimerSec = 0f;
        if (pinchProgress >= PINCH_ENTER_THRESHOLD) {
            poolActive = true;
            pinchTarget = 1f;
            return true;
        }
        pinchTarget = 0f;
        return false;
    }

    public void exitPoolMode() {
        poolActive = false;
        pinchTarget = 0f;
        settledTimerSec = 0f;
    }

    // --- Hit Testing ---

    public int hitTestCategoryBar(float normX, float normY) {
        if (Math.abs(normY - catBarNormY) > catBarHalfH * 1.65f) return -1;
        if (normX < 0.04f || normX > 0.96f) return -1;
        // Evaluate exact pill centers matching VitaLauncherRenderer
        float[] centers = getCategoryPillCentersX();
        float[] halfWs = getCategoryPillHalfWidths();
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            if (Math.abs(normX - centers[i]) <= halfWs[i] + 0.015f) {
                return i;
            }
        }
        return -1;
    }

    public boolean hitTestCornerOrb(float normX, float normY) {
        float dx = normX - cornerOrbNormX;
        float dy = (normY - cornerOrbNormY) / Math.max(0.35f, aspect);
        float r = cornerOrbNormR * 1.55f;
        return dx * dx + dy * dy <= r * r;
    }

    public int hitTestOrb(float normX, float normY) {
        if (orbitOpen || scrubberActive || poolActive) return -1;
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
        // Active pill expands cleanly (~0.115 halfW), inactive pills compact (~0.068 halfW)
        float totalW = 0f;
        float gap = 0.018f;
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            float d = wrappedDistance(categoryVisualPos, i, CATEGORY_COUNT);
            float activeW = clamp(1.0f - Math.abs(d), 0f, 1f);
            catHalfWsTmp[i] = 0.064f + activeW * 0.044f;
            totalW += catHalfWsTmp[i] * 2f;
        }
        totalW += gap * (CATEGORY_COUNT - 1);
        // Center category pills slightly left of the top-right Vita Settings orb so nothing crowds
        float cursor = 0.462f - totalW * 0.5f;
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            catCentersTmp[i] = cursor + catHalfWsTmp[i];
            cursor += catHalfWsTmp[i] * 2f + gap;
        }
    }

    // --- Main Simulation Step ---

    public void step(float rawDt, float gx, float gy, float gz, float inertX, float inertY) {
        float dt = clamp(rawDt, 0.001f, 0.033f);
        waveTimePulse += dt;

        // 1. Smooth tilt/inertia sway for organic 3D Vita feel
        float targetSwayX = clamp(gx * 0.018f + inertX * 0.0018f, -0.035f, 0.035f);
        float targetSwayY = clamp((gy + 1.0f) * 0.012f + inertY * 0.0012f, -0.024f, 0.024f);
        float swayAlpha = Math.min(1f, dt * 8.5f);
        swayX += (targetSwayX - swayX) * swayAlpha;
        swayY += (targetSwayY - swayY) * swayAlpha;

        // 2. Category horizontal spring (M3E spring/firm: damping=0.86, omega=22)
        if (!horizDragging) {
            float diff = wrappedDistance(categoryIndex, categoryVisualPos, CATEGORY_COUNT);
            float acc = diff * 484.0f - categoryVel * 37.8f;
            categoryVel += acc * dt;
            categoryVisualPos += categoryVel * dt;
            if (Math.abs(diff) < 0.0015f && Math.abs(categoryVel) < 0.005f) {
                categoryVisualPos = categoryIndex;
                categoryVel = 0f;
            }
        }
        // Keep categoryVisualPos nicely wrapped near [0..CATEGORY_COUNT)
        while (categoryVisualPos < -0.5f) categoryVisualPos += CATEGORY_COUNT;
        while (categoryVisualPos >= CATEGORY_COUNT - 0.5f) categoryVisualPos -= CATEGORY_COUNT;
        float catFrac = Math.abs(categoryVisualPos - Math.round(categoryVisualPos));
        categoryMergeStrength = clamp(catFrac * 2.5f, 0f, 1f);
        waveParallaxX = categoryVisualPos * 0.55f;

        // 3. Vertical page spring
        if (!vertDragging) {
            float pDiff = pageIndex - pageVisualPos;
            float pAcc = pDiff * 484.0f - pageVel * 37.8f;
            pageVel += pAcc * dt;
            pageVisualPos += pageVel * dt;
            if (Math.abs(pDiff) < 0.0015f && Math.abs(pageVel) < 0.005f) {
                pageVisualPos = pageIndex;
                pageVel = 0f;
            }
            if (pullSearchProgress > 0f) {
                pullSearchProgress = Math.max(0f, pullSearchProgress - dt * 5.0f);
            }
        }

        // 4. Per-slot damped 3D spring tethers (bouncy ripple recovery)
        boolean anySlotMoving = false;
        for (int i = 0; i < ORBS_PER_PAGE; i++) {
            float ax = -slotOffX[i] * 260f - slotVelX[i] * 22f;
            float ay = -slotOffY[i] * 260f - slotVelY[i] * 22f;
            float az = -slotOffZ[i] * 320f - slotVelZ[i] * 26f;
            slotVelX[i] += ax * dt; slotOffX[i] += slotVelX[i] * dt;
            slotVelY[i] += ay * dt; slotOffY[i] += slotVelY[i] * dt;
            slotVelZ[i] += az * dt; slotOffZ[i] += slotVelZ[i] * dt;

            float sAcc = (1.0f - slotScale[i]) * 400f - slotScaleVel[i] * 22f;
            slotScaleVel[i] += sAcc * dt;
            slotScale[i] += slotScaleVel[i] * dt;

            if (Math.abs(slotOffX[i]) < 0.0004f && Math.abs(slotVelX[i]) < 0.002f) { slotOffX[i] = 0f; slotVelX[i] = 0f; }
            if (Math.abs(slotOffY[i]) < 0.0004f && Math.abs(slotVelY[i]) < 0.002f) { slotOffY[i] = 0f; slotVelY[i] = 0f; }
            if (Math.abs(slotOffZ[i]) < 0.0004f && Math.abs(slotVelZ[i]) < 0.002f) { slotOffZ[i] = 0f; slotVelZ[i] = 0f; }
            if (Math.abs(1f - slotScale[i]) < 0.001f && Math.abs(slotScaleVel[i]) < 0.005f) { slotScale[i] = 1f; slotScaleVel[i] = 0f; }

            if (slotOffX[i] != 0f || slotOffY[i] != 0f || slotOffZ[i] != 0f || slotScale[i] != 1f) {
                anySlotMoving = true;
            }
        }

        // 5. 3D LiveArea Orbit & 40ms-staggered gooey budding springs
        float targetOrbit = orbitOpen ? 1.0f : 0.0f;
        float oAcc = (targetOrbit - orbitProgress) * 484f - orbitVel * 37.8f;
        orbitVel += oAcc * dt;
        orbitProgress = clamp(orbitProgress + orbitVel * dt, 0f, 1.08f);
        if (Math.abs(targetOrbit - orbitProgress) < 0.002f && Math.abs(orbitVel) < 0.008f) {
            orbitProgress = targetOrbit;
            orbitVel = 0f;
        }
        if (orbitOpen) {
            orbitElapsedSec += dt;
            for (int i = 0; i < orbitSubCount; i++) {
                float delay = i * 0.040f; // 40ms M3E stagger
                if (orbitElapsedSec >= delay) {
                    // M3E spring/bouncy: damping 0.55, omega 20 => k=400, c=22
                    float sAcc = (1.0f - orbitSubProgress[i]) * 400f - orbitSubVel[i] * 22f;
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

        // 6. A-Z Side Rail droplet swell & melt
        float targetSwell = scrubberActive ? 1.0f : 0.0f;
        float dAcc = (targetSwell - scrubberDropletSwell) * 440f - scrubberDropletVel * 32f;
        scrubberDropletVel += dAcc * dt;
        scrubberDropletSwell = clamp(scrubberDropletSwell + scrubberDropletVel * dt, 0f, 1.05f);
        if (Math.abs(targetSwell - scrubberDropletSwell) < 0.002f && Math.abs(scrubberDropletVel) < 0.008f) {
            scrubberDropletSwell = targetSwell;
            scrubberDropletVel = 0f;
        }
        scrubberDropletY += (scrubberDropletTargetY - scrubberDropletY) * Math.min(1f, dt * 24f);

        // 7. Pinch smooth recovery
        if (Math.abs(pinchTarget - pinchProgress) > 0.002f) {
            pinchProgress += (pinchTarget - pinchProgress) * Math.min(1f, dt * 14f);
        } else {
            pinchProgress = pinchTarget;
        }

        // 8. Refresh final orb coordinates for renderer
        rebuildVisibleOrbs();

        // 9. Idle settled check (drives 30Hz LTPO idle + 15Hz sensors!)
        boolean activeMotion = horizDragging || vertDragging || anySlotMoving
                || Math.abs(categoryVel) > 0.005f || Math.abs(categoryVisualPos - categoryIndex) > 0.002f
                || Math.abs(pageVel) > 0.005f || Math.abs(pageVisualPos - pageIndex) > 0.002f
                || Math.abs(orbitVel) > 0.008f
                || (orbitOpen && orbitElapsedSec < 0.55f)
                || Math.abs(scrubberDropletVel) > 0.008f
                || (scrubberActive && !scrubberKeepOpen)
                || pullSearchProgress > 0.002f
                || (pinchProgress > 0.002f && pinchProgress < 0.998f);

        if (activeMotion) {
            settledTimerSec = 0f;
        } else {
            settledTimerSec += dt;
        }
    }

    public boolean isIdleSettled() {
        return settledTimerSec >= 0.35f && !poolActive;
    }

    public boolean hasActiveGooeyMerge() {
        return categoryMergeStrength > 0.02f
                || scrubberDropletSwell > 0.02f
                || orbitProgress > 0.02f;
    }

    public int getCurrentPageAppsForPool(int[] outAtlasSlots, int maxCount) {
        int n = Math.min(visibleOrbCount, maxCount);
        for (int i = 0; i < n; i++) {
            outAtlasSlots[i] = orbAtlasSlot[i];
        }
        return n;
    }

    private void rebuildFilteredCategory() {
        filteredCount = 0;
        if (categoryIndex == 0) {
            // ★ Home (Pinned favorites)
            for (int i = 0; i < pinnedCount; i++) {
                filteredApps[filteredCount++] = pinnedIndices[i];
            }
            if (filteredCount == 0) {
                int fallback = Math.min(ORBS_PER_PAGE, totalApps);
                for (int i = 0; i < fallback; i++) filteredApps[filteredCount++] = i;
            }
        } else if (categoryIndex == 1) {
            // All apps
            for (int i = 0; i < totalApps; i++) {
                filteredApps[filteredCount++] = i;
            }
        } else {
            // Talk (2), Media (3), Play (4)
            for (int i = 0; i < totalApps; i++) {
                if (appCategory[i] == categoryIndex) {
                    filteredApps[filteredCount++] = i;
                }
            }
        }
        pageCount = Math.max(1, (filteredCount + ORBS_PER_PAGE - 1) / ORBS_PER_PAGE);
        if (pageIndex >= pageCount) {
            pageIndex = pageCount - 1;
            pageVisualPos = pageIndex;
        }
    }

    private void rebuildVisibleOrbs() {
        int start = pageIndex * ORBS_PER_PAGE;
        int count = Math.min(ORBS_PER_PAGE, Math.max(0, filteredCount - start));
        visibleOrbCount = count;

        float gridW = (azRailLeftNorm - 0.025f) - gridLeftNorm;
        float rPadY = baseOrbNormR * aspect;
        float topCenterY = gridTopNorm + rPadY + 0.026f;
        float botCenterY = gridBotNorm - rPadY - 0.030f;
        float rowStepY = (botCenterY - topCenterY) / 3.0f;

        float pageShiftY = (pageIndex - pageVisualPos) * 0.72f + pullSearchProgress * 0.14f;
        float catShiftX = wrappedDistance(categoryIndex, categoryVisualPos, CATEGORY_COUNT) * 0.85f;
        float dimFactor = Math.max(orbitProgress * 0.65f, scrubberDropletSwell * 0.58f);

        for (int i = 0; i < count; i++) {
            int appIdx = filteredApps[start + i];
            orbAppIdx[i] = appIdx;
            orbAtlasSlot[i] = appAtlasSlot[appIdx];

            float baseX = gridLeftNorm + SLOT_COL_FRAC[i] * gridW;
            float baseY = topCenterY + SLOT_ROW_IDX[i] * rowStepY;

            // Pinch-in pulls orbs gently toward upper rack cluster
            float rackX = 0.5f + (baseX - 0.5f) * 0.52f;
            float rackY = 0.36f + (baseY - 0.5f) * 0.42f;
            float px = baseX + (rackX - baseX) * pinchProgress;
            float py = baseY + (rackY - baseY) * pinchProgress;

            orbNormX[i] = px + slotOffX[i] + swayX + catShiftX;
            orbNormY[i] = py + slotOffY[i] + swayY + pageShiftY;

            boolean isOrbitParent = (orbitProgress > 0.01f && appIdx == orbitParentAppIdx);
            if (isOrbitParent) {
                orbNormX[i] = orbNormX[i] + (orbitCenterNormX - orbNormX[i]) * orbitProgress;
                orbNormY[i] = orbNormY[i] + (orbitCenterNormY - orbNormY[i]) * orbitProgress;
                orbDepthZ[i] = 0.45f * orbitProgress;
                orbScale[i] = 1.0f + 0.22f * orbitProgress;
                orbAlpha[i] = 1.0f;
            } else {
                orbDepthZ[i] = slotOffZ[i] - 0.35f * dimFactor;
                float pinchScale = 1.0f - 0.48f * pinchProgress;
                orbScale[i] = slotScale[i] * pinchScale * (1.0f - 0.06f * dimFactor);
                orbAlpha[i] = 1.0f - dimFactor;
            }
            orbNormR[i] = baseOrbNormR * orbScale[i];
            orbTiltX[i] = swayX * 14f;
            orbTiltY[i] = swayY * 14f;
        }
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
