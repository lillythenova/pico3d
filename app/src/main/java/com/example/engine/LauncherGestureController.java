package com.example.engine;

/**
 * Pure-Java, zero-GC multi-gesture state machine for Vita3D Launcher & 3D Pool Table modes.
 *
 * Isolates all touch routing, 420ms long-press detection, horizontal category swipe,
 * vertical paging / pull-down Search, two-zone Niagara A-Z rail, 3D Orbit hit-testing,
 * pinch-in/out Pool transitions, and Pool felt aiming / power slider firing so everything
 * is deterministically unit-tested on the JVM.
 */
public final class LauncherGestureController {

    public interface Listener {
        void onOrbTap(int appIdx);
        void onOrbLongPress(int appIdx);
        void onLaunchApp(int appIdx);
        void onOrbitSubAction(int appIdx, int subIdx, boolean systemMode);
        void onOpenSearch();
        void onOpenSettings();
        default void onSettingsAction(int controlId) {}
        void onEnterPool();
        void onExitPool();
        void onCueStrike(float power01);
        void onPoolRerack();
        void onHaptic(boolean heavy);
    }

    // Matches VitaLauncherRenderer.drawPoolHudGooeyAndLabels exactly (portrait defaults + landscape helpers!)
    public static final float POOL_SLIDER_X = 0.89f;
    public static final float POOL_SLIDER_CENTER_Y = 0.73f;
    public static final float POOL_SLIDER_HALF_H = 0.105f;
    public static final float POOL_SLIDER_TOP_Y = POOL_SLIDER_CENTER_Y - POOL_SLIDER_HALF_H;
    public static final float POOL_SLIDER_BOT_Y = POOL_SLIDER_CENTER_Y + POOL_SLIDER_HALF_H;

    public static float getPoolSliderX(boolean landscape) { return landscape ? 0.920f : POOL_SLIDER_X; }
    public static float getPoolSliderCenterY(boolean landscape) { return landscape ? 0.580f : POOL_SLIDER_CENTER_Y; }
    public static float getPoolSliderHalfH(boolean landscape) { return landscape ? 0.215f : POOL_SLIDER_HALF_H; }

    private static final long LONG_PRESS_MS = 420L;
    private static final long POOL_RERACK_HOLD_MS = 650L;
    private static final float DRAG_SLOP_NORM = 0.018f;

    private static final int MODE_NONE = 0;
    private static final int MODE_PENDING = 1;
    private static final int MODE_HORIZ = 2;
    private static final int MODE_VERT = 3;
    private static final int MODE_AZ_RAIL = 4;
    private static final int MODE_ORBIT_TAP = 5;
    private static final int MODE_SCRUBBER_KEEP_OPEN = 6;
    private static final int MODE_POOL_SLIDER = 7;
    private static final int MODE_POOL_AIM = 8;
    private static final int MODE_SETTINGS_TAP = 9;
    private static final int MODE_POOL_PLACE_CUE = 10;

    private final LauncherWorld world;
    private final PoolPhysics3D pool;
    private final Listener listener;

    private int gestureMode = MODE_NONE;
    private float downX, downY;
    private float lastX, lastY;
    private long downTimeMs = 0L;
    private long lastMoveTimeMs = 0L;
    private float velX = 0f, velY = 0f;
    private int pressedOrbAppIdx = -1;
    private boolean longPressFired = false;
    private boolean pinchActive = false;
    private boolean poolExitPinchArmed = false;
    private boolean scrubberKeepOpenDragged = false;

    public boolean isPoolAiming() {
        return gestureMode == MODE_POOL_AIM || gestureMode == MODE_POOL_SLIDER || gestureMode == MODE_POOL_PLACE_CUE;
    }

    // World projection half-extents at z = 0 for Pool felt aiming
    private float poolWorldHalfW = 1.2f;
    private float poolWorldHalfH = 2.6f;

    public LauncherGestureController(LauncherWorld world, PoolPhysics3D pool, Listener listener) {
        this.world = world;
        this.pool = pool;
        this.listener = listener;
    }

    public void setPoolWorldMapping(float worldHalfWAtZ0, float worldHalfHAtZ0) {
        this.poolWorldHalfW = Math.max(0.2f, worldHalfWAtZ0);
        this.poolWorldHalfH = Math.max(0.2f, worldHalfHAtZ0);
    }

    public void onDown(float normX, float normY, long timeMs) {
        if (pinchActive) return;
        downX = normX;
        downY = normY;
        lastX = normX;
        lastY = normY;
        downTimeMs = timeMs;
        lastMoveTimeMs = timeMs;
        velX = 0f;
        velY = 0f;
        pressedOrbAppIdx = -1;
        longPressFired = false;
        scrubberKeepOpenDragged = false;

        if (world.poolActive) {
            handlePoolDown(normX, normY);
            return;
        }

        if (world.settingsOpen) {
            gestureMode = MODE_SETTINGS_TAP;
            return;
        }

        if (world.orbitOpen) {
            gestureMode = MODE_ORBIT_TAP;
            return;
        }

        if (world.scrubberActive && world.scrubberKeepOpen) {
            if (world.isInsideAzRail(normX, normY)) {
                gestureMode = MODE_AZ_RAIL;
                int prev = world.scrubberLetterIdx;
                world.onAzTouchMove(normX, normY);
                if (world.scrubberLetterIdx != prev && listener != null) {
                    listener.onHaptic(false);
                }
            } else {
                // Allow tapping/interacting directly with the filtered 3D honeycomb orbs OR top bar!
                if (world.isInsideTopBar(normX, normY)) {
                    world.closeScrubber();
                    gestureMode = MODE_PENDING;
                } else {
                    gestureMode = MODE_SCRUBBER_KEEP_OPEN;
                }
            }
            return;
        }

        if (world.isInsideAzRail(normX, normY)) {
            gestureMode = MODE_AZ_RAIL;
            world.onAzTouchMove(normX, normY);
            if (listener != null) listener.onHaptic(false);
            return;
        }

        gestureMode = MODE_PENDING;
        // Unified PS Vita Top Bar (Music Player + Clock + Category Tabs) takes priority over orbs underneath!
        if (!world.isInsideTopBar(normX, normY)) {
            int hit = world.hitTestOrb(normX, normY);
            if (hit >= 0) {
                pressedOrbAppIdx = hit;
                world.pressOrbRipple(hit);
                if (listener != null) listener.onHaptic(false);
            }
        }
    }

    public void onMove(float normX, float normY, long timeMs) {
        if (pinchActive || gestureMode == MODE_NONE) return;
        float dx = normX - lastX;
        float dy = normY - lastY;
        long dtMs = Math.max(1L, timeMs - lastMoveTimeMs);
        float dtSec = dtMs * 0.001f;
        velX = velX * 0.45f + (dx / dtSec) * 0.55f;
        velY = velY * 0.45f + (dy / dtSec) * 0.55f;
        lastX = normX;
        lastY = normY;
        lastMoveTimeMs = timeMs;

        if (gestureMode == MODE_POOL_SLIDER) {
            updatePoolPowerFromY(normY);
            return;
        }
        if (gestureMode == MODE_POOL_PLACE_CUE) {
            float wx = (normX * 2.0f - 1.0f) * poolWorldHalfW;
            float wy = (1.0f - normY * 2.0f) * poolWorldHalfH;
            pool.placeCueBall(wx, wy);
            return;
        }
        if (gestureMode == MODE_POOL_AIM) {
            float moved = (float) Math.hypot(normX - downX, normY - downY);
            if (moved > DRAG_SLOP_NORM) {
                longPressFired = true; // cancel re-rack hold once user aims
            }
            aimCueTowardNormalized(normX, normY);
            return;
        }

        if (gestureMode == MODE_AZ_RAIL) {
            int prevLetter = world.scrubberLetterIdx;
            int prevFocus = world.scrubberFocusedSlot;
            world.onAzTouchMove(normX, normY);
            if ((world.scrubberLetterIdx != prevLetter || world.scrubberFocusedSlot != prevFocus) && listener != null) {
                listener.onHaptic(false);
            }
            return;
        }

        if (gestureMode == MODE_SCRUBBER_KEEP_OPEN) {
            float totalDy = normY - downY;
            if (!scrubberKeepOpenDragged && Math.abs(totalDy) >= DRAG_SLOP_NORM) {
                scrubberKeepOpenDragged = true;
                world.onScrubberKeepOpenDrag(totalDy);
            } else if (scrubberKeepOpenDragged) {
                world.onScrubberKeepOpenDrag(dy);
            }
            return;
        }

        if (gestureMode == MODE_PENDING && !longPressFired) {
            float totalDx = normX - downX;
            float totalDy = normY - downY;
            if (totalDx * totalDx + totalDy * totalDy >= DRAG_SLOP_NORM * DRAG_SLOP_NORM) {
                if (Math.abs(totalDx) > Math.abs(totalDy) * 1.15f) {
                    gestureMode = MODE_HORIZ;
                    world.onHorizontalDrag(totalDx);
                } else {
                    gestureMode = MODE_VERT;
                    world.onVerticalDrag(totalDy);
                }
            }
            return;
        }

        if (gestureMode == MODE_HORIZ) {
            world.onHorizontalDrag(dx);
            world.nudgeOrbsNear(normX, normY, dx, dy);
        } else if (gestureMode == MODE_VERT) {
            world.onVerticalDrag(dy);
            world.nudgeOrbsNear(normX, normY, dx, dy);
        }
    }

    public void onFrame(long nowMs) {
        if (pinchActive || longPressFired) return;

        if (gestureMode == MODE_PENDING && (nowMs - downTimeMs) >= LONG_PRESS_MS) {
            longPressFired = true;
            if (pressedOrbAppIdx >= 0) {
                // Hold down on an app icon -> bloom the 3D LiveArea / phone2 Orbit showing what you can do with the app!
                world.openOrbit(pressedOrbAppIdx, true, LauncherWorld.MAX_ORBIT_SUBS);
                if (listener != null) {
                    listener.onHaptic(true);
                    listener.onOrbLongPress(pressedOrbAppIdx);
                }
            } else {
                // Hold down on empty Home space OR PS Vita Top Bar -> opens 3D Settings Hub!
                world.openSettings();
                if (listener != null) {
                    listener.onHaptic(true);
                    listener.onOpenSettings();
                }
            }
        } else if (gestureMode == MODE_POOL_AIM && (nowMs - downTimeMs) >= POOL_RERACK_HOLD_MS) {
            longPressFired = true;
            if (listener != null) {
                listener.onHaptic(true);
                listener.onPoolRerack();
            }
        }
    }

    public void onUp(float normX, float normY, long timeMs) {
        int mode = gestureMode;
        gestureMode = MODE_NONE;
        if (pinchActive) return;

        if (mode == MODE_POOL_SLIDER) {
            float pulled = pool.powerPull;
            if (pool.shoot() && listener != null) {
                listener.onHaptic(pulled > 0.45f);
                listener.onCueStrike(pulled);
            }
            return;
        }
        if (mode == MODE_POOL_PLACE_CUE) {
            return;
        }
        if (mode == MODE_POOL_AIM) {
            if (!longPressFired && pool.isCleared()
                    && Math.abs(normX - 0.5f) < 0.28f && Math.abs(normY - 0.48f) < 0.08f) {
                if (listener != null) {
                    listener.onHaptic(false);
                    listener.onPoolRerack();
                }
            }
            return;
        }

        if (mode == MODE_SETTINGS_TAP) {
            int hit = world.hitTestSettingsDeck(normX, normY);
            if (hit == LauncherWorld.SET_NONE) {
                // Consume taps inside the Settings backplate so gaps between buttons don't dismiss or click background!
                if (!world.isInsideSettingsPanel(normX, normY)) {
                    world.closeSettings();
                    if (listener != null) listener.onHaptic(false);
                }
            } else if (listener != null) {
                listener.onHaptic(false);
                listener.onSettingsAction(hit);
            }
            return;
        }

        if (mode == MODE_ORBIT_TAP) {
            int hit = world.hitTestOrbit(normX, normY);
            int parent = world.orbitParentAppIdx;
            boolean sysMode = world.orbitIsSystemMode;
            if (hit == -2) {
                world.closeOrbit();
            } else if (hit == -1) {
                world.closeOrbit();
                if (parent >= 0 && listener != null) {
                    listener.onHaptic(false);
                    listener.onLaunchApp(parent);
                }
            } else {
                world.closeOrbit();
                if (parent >= 0 && listener != null) {
                    listener.onHaptic(false);
                    listener.onOrbitSubAction(parent, hit, sysMode);
                }
            }
            return;
        }

        if (mode == MODE_SCRUBBER_KEEP_OPEN) {
            if (scrubberKeepOpenDragged) {
                scrubberKeepOpenDragged = false;
                return;
            }
            // Check visible main honeycomb orbs first when filtering in-grid via the 3D glass tube!
            if (world.tubeFilterActive) {
                for (int i = 0; i < world.visibleOrbCount; i++) {
                    float ddx = normX - world.orbNormX[i];
                    float ddy = (normY - world.orbNormY[i]) / Math.max(0.35f, world.aspect);
                    float r = world.orbNormR[i] * 1.25f;
                    if (ddx * ddx + ddy * ddy <= r * r) {
                        int appIdx = world.orbAppIdx[i];
                        world.pressOrbRipple(appIdx);
                        if (listener != null) {
                            listener.onHaptic(false);
                            listener.onOrbTap(appIdx);
                        }
                        return;
                    }
                }
            }
            int res = world.hitTestScrubberKeepOpenTap(normX, normY);
            if (res >= 0 && listener != null) {
                listener.onHaptic(false);
                listener.onLaunchApp(res);
            }
            return;
        }

        if (mode == MODE_AZ_RAIL) {
            int launched = world.onAzTouchUp(normX, normY);
            if (launched >= 0 && listener != null) {
                listener.onHaptic(false);
                listener.onLaunchApp(launched);
            }
            return;
        }

        if (mode == MODE_HORIZ) {
            int prevCat = world.categoryIndex;
            world.onHorizontalRelease(velX);
            if (world.categoryIndex != prevCat && listener != null) {
                listener.onHaptic(false);
            }
            return;
        }

        if (mode == MODE_VERT) {
            if (world.onVerticalRelease(velY) && listener != null) {
                listener.onHaptic(false);
                listener.onOpenSearch();
            }
            return;
        }

        if (mode == MODE_PENDING && !longPressFired) {
            int catHit = world.hitTestCategoryBar(normX, normY);
            if (catHit >= 0) {
                world.setCategory(catHit);
                if (listener != null) listener.onHaptic(false);
                return;
            }
            if (pressedOrbAppIdx >= 0 && listener != null) {
                listener.onOrbTap(pressedOrbAppIdx);
            }
        }
    }

    public void onCancel() {
        if (gestureMode == MODE_HORIZ) {
            world.onHorizontalRelease(0f);
        } else if (gestureMode == MODE_VERT) {
            world.onVerticalRelease(0f);
        } else if (gestureMode == MODE_AZ_RAIL) {
            world.closeScrubber();
        } else if (gestureMode == MODE_POOL_SLIDER) {
            pool.setPowerPull(0f);
        }
        gestureMode = MODE_NONE;
        pressedOrbAppIdx = -1;
        longPressFired = false;
        scrubberKeepOpenDragged = false;
    }

    public void onPinch(float cumulativeScale) {
        if (!pinchActive) {
            onCancel();
            pinchActive = true;
            poolExitPinchArmed = false;
        }
        if (world.poolActive) {
            if (cumulativeScale >= 1.32f) {
                poolExitPinchArmed = true;
            }
        } else {
            // Pinching IN (scale < 1.0) progresses from 0..1 cleanly
            float prog = Math.max(0f, Math.min(1f, (1.0f - cumulativeScale) / 0.42f));
            world.onPinchProgress(prog);
        }
    }

    public void onPinchEnd() {
        if (!pinchActive) return;
        pinchActive = false;
        if (world.poolActive) {
            if (poolExitPinchArmed) {
                poolExitPinchArmed = false;
                world.exitPoolMode();
                if (listener != null) {
                    listener.onHaptic(true);
                    listener.onExitPool();
                }
            }
        } else {
            if (world.onPinchRelease() && listener != null) {
                listener.onHaptic(true);
                listener.onEnterPool();
            }
        }
    }

    private void handlePoolDown(float normX, float normY) {
        boolean landscape = world.aspect >= 1.0f;
        // Top-left Home exit pill tap
        if (normX <= (landscape ? 0.22f : 0.28f) && normY <= (landscape ? 0.165f : 0.115f)) {
            gestureMode = MODE_NONE;
            world.exitPoolMode();
            if (listener != null) {
                listener.onHaptic(false);
                listener.onExitPool();
            }
            return;
        }
        // Top-right Rerack pill tap (one-tap fresh 15-ball 8-Ball rack anytime!)
        if (normX >= (landscape ? 0.80f : 0.74f) && normY <= (landscape ? 0.165f : 0.115f)) {
            gestureMode = MODE_NONE;
            if (listener != null) {
                listener.onHaptic(false);
                listener.onPoolRerack();
            }
            return;
        }
        float sx = getPoolSliderX(landscape);
        float sy = getPoolSliderCenterY(landscape);
        float sh = getPoolSliderHalfH(landscape);
        if (normX >= (sx - (landscape ? 0.065f : 0.085f))
                && normY >= (sy - sh - 0.06f)
                && normY <= (sy + sh + 0.06f)) {
            gestureMode = MODE_POOL_SLIDER;
            updatePoolPowerFromY(normY);
            if (listener != null) listener.onHaptic(false);
            return;
        }
        // Ball-In-Hand placement: dragging directly on the cue ball moves it smoothly on the felt!
        if (pool.ballInHand && !pool.isCueBallScratched() && pool.areAllBallsStopped()) {
            float wx = (normX * 2.0f - 1.0f) * poolWorldHalfW;
            float wy = (1.0f - normY * 2.0f) * poolWorldHalfH;
            float dx = wx - pool.cueBall.x;
            float dy = wy - pool.cueBall.y;
            float pickR = pool.ballRadius * 2.75f;
            if (dx * dx + dy * dy <= pickR * pickR) {
                gestureMode = MODE_POOL_PLACE_CUE;
                pool.placeCueBall(wx, wy);
                if (listener != null) listener.onHaptic(false);
                return;
            }
        }
        gestureMode = MODE_POOL_AIM;
        aimCueTowardNormalized(normX, normY);
    }

    private void updatePoolPowerFromY(float normY) {
        boolean landscape = world.aspect >= 1.0f;
        float sy = getPoolSliderCenterY(landscape);
        float sh = getPoolSliderHalfH(landscape);
        float topY = sy - sh;
        float botY = sy + sh;
        float t = (normY - topY) / Math.max(0.01f, botY - topY);
        pool.setPowerPull(Math.max(0f, Math.min(1f, t)));
    }

    private void aimCueTowardNormalized(float normX, float normY) {
        if (pool.isCueBallScratched() || !pool.areAllBallsStopped()) return;
        float wx = (normX * 2.0f - 1.0f) * poolWorldHalfW;
        float wy = (1.0f - normY * 2.0f) * poolWorldHalfH;
        float dx = wx - pool.cueBall.x;
        float dy = wy - pool.cueBall.y;
        if (dx * dx + dy * dy > 0.0004f) {
            pool.setCueAngle((float) Math.atan2(dy, dx));
        }
    }
}
