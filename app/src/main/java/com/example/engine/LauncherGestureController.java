package com.example.engine;

/**
 * Pure-Java, zero-GC multi-gesture state machine for Vita3D Launcher, 3D Physics Sandbox pinch,
 * and OLED Always-On Display (AOD) mode.
 *
 * Isolates all touch routing, 420ms long-press detection, double-tap empty Home -> AOD mode,
 * horizontal category swipe, vertical paging / pull-down Search, two-zone Niagara A-Z rail,
 * 3D Orbit hit-testing, and pinch-in/out 3D Physics Sandbox transitions so everything is
 * deterministically unit-tested on the JVM.
 */
public final class LauncherGestureController {

    public static final int AOD_ACTION_WAKE = 0;
    public static final int AOD_ACTION_PREV = 1;
    public static final int AOD_ACTION_PLAY_PAUSE = 2;
    public static final int AOD_ACTION_NEXT = 3;
    public static final int AOD_ACTION_VOLUME = 4;

    public interface Listener {
        void onOrbTap(int appIdx);
        void onOrbLongPress(int appIdx);
        void onLaunchApp(int appIdx);
        void onOrbitSubAction(int appIdx, int subIdx, boolean systemMode);
        void onOpenSearch();
        void onOpenSettings();
        default void onSettingsAction(int controlId) {}
        void onEnterSandbox();
        void onExitSandbox();
        void onEnterAod();
        void onExitAod();
        default void onAodMediaAction(int action) {}
        void onHaptic(boolean heavy);
    }

    /** Pure-Java hit-test for StandBy AOD media buttons (matches StandByAodRenderer layout exactly!). */
    public static int hitTestAodAction(float normX, float normY, float aspect) {
        boolean landscape = aspect >= 1.0f;
        float prevX = landscape ? 0.658f : 0.240f;
        float playX = landscape ? 0.765f : 0.500f;
        float nextX = landscape ? 0.872f : 0.760f;
        float ctrlY = landscape ? 0.505f : 0.615f;
        float volX = landscape ? 0.592f : 0.165f;
        float volY = landscape ? 0.778f : 0.775f;

        float btnRx = landscape ? 0.052f : 0.115f;
        float btnRy = landscape ? 0.125f : 0.068f;
        if (Math.abs(normY - ctrlY) <= btnRy) {
            if (Math.abs(normX - playX) <= btnRx * 1.12f) return AOD_ACTION_PLAY_PAUSE;
            if (Math.abs(normX - prevX) <= btnRx) return AOD_ACTION_PREV;
            if (Math.abs(normX - nextX) <= btnRx) return AOD_ACTION_NEXT;
        }
        float volRx = landscape ? 0.055f : 0.110f;
        float volRy = landscape ? 0.095f : 0.055f;
        if (Math.abs(normX - volX) <= volRx && Math.abs(normY - volY) <= volRy) {
            return AOD_ACTION_VOLUME;
        }
        return AOD_ACTION_WAKE;
    }

    private static final long LONG_PRESS_MS = 420L;
    private static final long DOUBLE_TAP_MAX_MS = 340L;
    private static final float DOUBLE_TAP_MAX_DIST = 0.085f;
    private static final float DRAG_SLOP_NORM = 0.018f;

    private static final int MODE_NONE = 0;
    private static final int MODE_PENDING = 1;
    private static final int MODE_HORIZ = 2;
    private static final int MODE_VERT = 3;
    private static final int MODE_AZ_RAIL = 4;
    private static final int MODE_ORBIT_TAP = 5;
    private static final int MODE_SCRUBBER_KEEP_OPEN = 6;
    private static final int MODE_SETTINGS_TAP = 7;
    private static final int MODE_AOD_TOUCH = 8;

    private final LauncherWorld world;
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
    private boolean sandboxExitPinchArmed = false;
    private boolean scrubberKeepOpenDragged = false;

    // Empty-space double-tap -> OLED AOD Mode Area tracking
    private long lastEmptyTapTimeMs = 0L;
    private float lastEmptyTapX = -1f;
    private float lastEmptyTapY = -1f;

    public LauncherGestureController(LauncherWorld world, Listener listener) {
        this.world = world;
        this.listener = listener;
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

        if (world.aodActive) {
            gestureMode = MODE_AOD_TOUCH;
            return;
        }

        if (world.sandboxActive) {
            gestureMode = MODE_NONE;
            return;
        }

        if (world.settingsOpen) {
            lastEmptyTapTimeMs = 0L;
            gestureMode = MODE_SETTINGS_TAP;
            return;
        }

        if (world.orbitOpen) {
            lastEmptyTapTimeMs = 0L;
            gestureMode = MODE_ORBIT_TAP;
            return;
        }

        if (world.scrubberActive && world.scrubberKeepOpen) {
            lastEmptyTapTimeMs = 0L;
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
            lastEmptyTapTimeMs = 0L;
            gestureMode = MODE_AZ_RAIL;
            world.onAzTouchMove(normX, normY);
            if (listener != null) listener.onHaptic(false);
            return;
        }

        gestureMode = MODE_PENDING;
        // Single-row PS Vita Category Bar takes priority over orbs underneath!
        if (!world.isInsideTopBar(normX, normY)) {
            int hit = world.hitTestOrb(normX, normY);
            if (hit >= 0) {
                lastEmptyTapTimeMs = 0L;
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

        if (gestureMode == MODE_AOD_TOUCH) {
            if ((downY - normY) >= 0.08f) {
                gestureMode = MODE_NONE;
                lastEmptyTapTimeMs = 0L;
                world.exitAodMode();
                if (listener != null) {
                    listener.onHaptic(false);
                    listener.onExitAod();
                }
            }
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
                lastEmptyTapTimeMs = 0L;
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
        } else if (gestureMode == MODE_VERT) {
            world.onVerticalDrag(dy);
        }
    }

    public void onFrame(long nowMs) {
        if (pinchActive || longPressFired) return;

        if (gestureMode == MODE_PENDING && (nowMs - downTimeMs) >= LONG_PRESS_MS) {
            longPressFired = true;
            lastEmptyTapTimeMs = 0L;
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
        }
    }

    public void onUp(float normX, float normY, long timeMs) {
        int mode = gestureMode;
        gestureMode = MODE_NONE;
        if (pinchActive) return;

        if (mode == MODE_AOD_TOUCH) {
            lastEmptyTapTimeMs = 0L;
            int act = hitTestAodAction(normX, normY, world.aspect);
            if (act == AOD_ACTION_WAKE) {
                world.exitAodMode();
                if (listener != null) {
                    listener.onHaptic(false);
                    listener.onExitAod();
                }
            } else if (listener != null) {
                listener.onHaptic(false);
                listener.onAodMediaAction(act);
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
                lastEmptyTapTimeMs = 0L;
                world.setCategory(catHit);
                if (listener != null) listener.onHaptic(false);
                return;
            }
            if (pressedOrbAppIdx >= 0) {
                lastEmptyTapTimeMs = 0L;
                if (listener != null) {
                    listener.onOrbTap(pressedOrbAppIdx);
                }
                return;
            }
            // Double-tap empty Home space -> enters OLED AOD Mode Area!
            if (!world.isInsideTopBar(normX, normY)) {
                long dt = timeMs - lastEmptyTapTimeMs;
                float dist = (float) Math.hypot(normX - lastEmptyTapX, normY - lastEmptyTapY);
                if (lastEmptyTapTimeMs > 0L && dt > 0L && dt <= DOUBLE_TAP_MAX_MS && dist <= DOUBLE_TAP_MAX_DIST) {
                    lastEmptyTapTimeMs = 0L;
                    world.enterAodMode();
                    if (listener != null) {
                        listener.onHaptic(false);
                        listener.onEnterAod();
                    }
                } else {
                    lastEmptyTapTimeMs = timeMs;
                    lastEmptyTapX = normX;
                    lastEmptyTapY = normY;
                }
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
        }
        gestureMode = MODE_NONE;
        pressedOrbAppIdx = -1;
        longPressFired = false;
        scrubberKeepOpenDragged = false;
    }

    public void onPinch(float cumulativeScale) {
        if (world.aodActive) return;
        if (!pinchActive) {
            onCancel();
            pinchActive = true;
            sandboxExitPinchArmed = false;
        }
        if (world.sandboxActive) {
            if (cumulativeScale >= 1.32f) {
                sandboxExitPinchArmed = true;
            }
        } else {
            // Pinching IN (scale < 1.0) progresses from 0..1 cleanly into 3D Physics Sandbox!
            float prog = Math.max(0f, Math.min(1f, (1.0f - cumulativeScale) / 0.42f));
            world.onPinchProgress(prog);
        }
    }

    public void onPinchEnd() {
        if (!pinchActive) return;
        pinchActive = false;
        if (world.sandboxActive) {
            if (sandboxExitPinchArmed) {
                sandboxExitPinchArmed = false;
                world.exitSandboxMode();
                if (listener != null) {
                    listener.onHaptic(true);
                    listener.onExitSandbox();
                }
            }
        } else {
            if (world.onPinchRelease() && listener != null) {
                listener.onHaptic(true);
                listener.onEnterSandbox();
            }
        }
    }
}
