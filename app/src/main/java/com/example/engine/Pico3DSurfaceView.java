package com.example.engine;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.SurfaceHolder;

/**
 * Lightweight, native-resolution OpenGL ES 2.0 GLSurfaceView for Vita3D Launcher
 * and the primary 3D Physics Sandbox.
 *
 * Uses zero-MSAA RGBA8888 + 16-bit depth for direct HWC scanout and ultra-cool pacing:
 * - 0 FPS LTPO 1Hz sleep (static wallpapers)
 * - 60 Hz active UI/springs/physics
 * - 120 Hz active Sandbox benchmark
 */
public final class Pico3DSurfaceView extends GLSurfaceView {

    public interface SandboxCallback {
        void onStatsUpdated(EngineStats stats);
        void onSleepStateChanged(boolean sleeping);
        void onSphereGrabbed();
    }

    public interface LauncherCallback {
        void onOrbTap(int appIdx);
        void onOrbLongPress(int appIdx);
        void onLaunchApp(int appIdx);
        void onOrbitSubAction(int appIdx, int subIdx, boolean systemMode);
        void onOpenSearch();
        void onOpenSettings();
        void onSettingsAction(int controlId);
        default void onPrivateSpaceAction(int actionId) {}
        void onModeChanged(int mode);
        void onIdleStateChanged(boolean idle);
        void onSurfaceRecreated();
    }

    private final PhysicsWorld world;
    private final LauncherWorld launcherWorld;
    private final AppIconAtlas iconAtlas;
    private final TactileHapticsEngine haptics;
    private final LauncherGestureController gestureController;
    private final Tiny3DRenderer renderer;
    private final ScaleGestureDetector scaleDetector;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // Zero-hitch pacing: keep stable 60Hz vote in Launcher so RENDERMODE_WHEN_DIRTY lets Android LTPO drop to 1Hz seamlessly!
    private static final float FPS_ACTIVE = 60.0f;
    private static final float FPS_BENCHMARK = 120.0f;
    private static final int VITA_MAX_SHORT_EDGE_PX = 800;
    private static final long IDLE_WAVE_ACTIVE_NS = 64_000_000L;  // ~15 FPS calm PS Vita wave
    private static final long IDLE_WAVE_DEEP_NS = 96_000_000L;    // ~10 FPS ultra-cool ambient wave after 8s idle

    private SandboxCallback callback;
    private LauncherCallback launcherCallback;
    private volatile boolean isResumed = false;
    private volatile boolean continuousActive = false;
    private volatile boolean idleWaveLoopActive = false;
    private float currentSurfaceFps = 0.0f;
    private float surfaceRenderScale = 1.0f;
    private int lastFixedW = -1, lastFixedH = -1;
    private float rawTopInsetPx = 0f, rawBottomInsetPx = 0f;
    private float lastWakeGx = 0f, lastWakeGy = -1f;
    private long lastIdleRenderNs = 0L;
    private long idleStartedNs = 0L;

    private boolean isPinchingUi = false;
    private float cumulativePinchScale = 1.0f;
    private volatile boolean blockSurfaceTouches = false;

    // Exact VSync-aligned Choreographer callback for ultra-cool PS Vita idle wave (0 FPS true LTPO sleep on static wallpaper!)
    private final Choreographer.FrameCallback idleChoreographerCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!isResumed || !idleWaveLoopActive || continuousActive) return;
            if (!renderer.needsIdleAnimation()) {
                idleWaveLoopActive = false;
                return;
            }
            long intervalNs = (frameTimeNanos - idleStartedNs > 8_000_000_000L)
                    ? IDLE_WAVE_DEEP_NS : IDLE_WAVE_ACTIVE_NS;
            if (frameTimeNanos - lastIdleRenderNs >= intervalNs) {
                lastIdleRenderNs = frameTimeNanos;
                requestRender();
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    public Pico3DSurfaceView(Context context) {
        super(context);
        setEGLContextClientVersion(2);
        // Zero-MSAA RGBA8888 + 16-bit depth + TRANSLUCENT matching Google AOSP Launcher3
        // so Android's real live/static phone wallpaper composites natively with zero black flash!
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        setZOrderOnTop(false);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setPreserveEGLContextOnPause(true);

        this.world = new PhysicsWorld();
        this.launcherWorld = new LauncherWorld();
        this.iconAtlas = new AppIconAtlas();
        this.iconAtlas.setOnTileReadyListener(() -> {
            if (isResumed) requestRender();
        });
        this.haptics = new TactileHapticsEngine(context);

        this.gestureController = new LauncherGestureController(
                launcherWorld,
                new LauncherGestureController.Listener() {
                    @Override
                    public void onOrbTap(int appIdx) {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) launcherCallback.onOrbTap(appIdx);
                        });
                    }

                    @Override
                    public void onOrbLongPress(int appIdx) {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) launcherCallback.onOrbLongPress(appIdx);
                        });
                    }

                    @Override
                    public void onLaunchApp(int appIdx) {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) launcherCallback.onLaunchApp(appIdx);
                        });
                    }

                    @Override
                    public void onOrbitSubAction(int appIdx, int subIdx, boolean systemMode) {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) {
                                launcherCallback.onOrbitSubAction(appIdx, subIdx, systemMode);
                            }
                        });
                    }

                    @Override
                    public void onOpenSearch() {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) launcherCallback.onOpenSearch();
                        });
                    }

                    @Override
                    public void onOpenSettings() {
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) launcherCallback.onOpenSettings();
                        });
                    }

                    @Override
                    public void onSettingsAction(int controlId) {
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) launcherCallback.onSettingsAction(controlId);
                        });
                    }

                    @Override
                    public void onPrivateSpaceAction(int actionId) {
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) launcherCallback.onPrivateSpaceAction(actionId);
                        });
                    }

                    @Override
                    public void onEnterSandbox() {
                        launcherWorld.closePrivateSpace();
                        renderer.setEngineMode(Tiny3DRenderer.MODE_SANDBOX);
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) {
                                launcherCallback.onModeChanged(Tiny3DRenderer.MODE_SANDBOX);
                            }
                        });
                    }

                    @Override
                    public void onExitSandbox() {
                        renderer.setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) {
                                launcherCallback.onModeChanged(Tiny3DRenderer.MODE_LAUNCHER);
                            }
                        });
                    }

                    @Override
                    public void onHaptic(boolean heavy) {
                        haptics.playUiClick(heavy);
                    }
                }
        );

        this.renderer = new Tiny3DRenderer(
                context,
                world,
                launcherWorld,
                iconAtlas,
                gestureController,
                haptics,
                new Tiny3DRenderer.FrameListener() {
                    @Override
                    public void onFrameRendered(boolean physicsActive, boolean benchmarkMode, EngineStats maybeStats) {
                        if (!physicsActive && !benchmarkMode && continuousActive) {
                            // Settled: stop swapping buffers (0-FPS true LTPO sleep on static wallpapers, or calm Vita Wave!)
                            // Never flap SurfaceFlinger setFrameRate here -> eliminates random 250-450ms display-mode hitches!
                            continuousActive = false;
                            setRenderMode(RENDERMODE_WHEN_DIRTY);
                            mainHandler.post(() -> {
                                if (renderer.needsIdleAnimation()) {
                                    startIdleWaveLoop();
                                } else {
                                    stopIdleWaveLoop();
                                }
                                if (callback != null) callback.onSleepStateChanged(true);
                                if (launcherCallback != null) launcherCallback.onIdleStateChanged(true);
                            });
                        } else if (benchmarkMode && currentSurfaceFps < FPS_BENCHMARK - 1.0f) {
                            mainHandler.post(() -> applySurfaceFrameRate(FPS_BENCHMARK));
                        } else if (!benchmarkMode && physicsActive && currentSurfaceFps > FPS_ACTIVE + 1.0f) {
                            mainHandler.post(() -> applySurfaceFrameRate(FPS_ACTIVE));
                        }

                        if (maybeStats != null) {
                            mainHandler.post(() -> {
                                if (callback != null) {
                                    callback.onStatsUpdated(maybeStats);
                                }
                            });
                        }
                    }

                    @Override
                    public void onSurfaceRecreated() {
                        mainHandler.post(() -> {
                            if (launcherCallback != null) {
                                launcherCallback.onSurfaceRecreated();
                            }
                        });
                    }
                }
        );

        this.scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                isPinchingUi = true;
                cumulativePinchScale = 1.0f;
                wakeEngine(false);
                queueEvent(() -> gestureController.onPinch(1.0f));
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                cumulativePinchScale *= detector.getScaleFactor();
                final float sc = cumulativePinchScale;
                queueEvent(() -> gestureController.onPinch(sc));
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                isPinchingUi = false;
                queueEvent(gestureController::onPinchEnd);
            }
        });

        setRenderer(renderer);
        continuousActive = true;
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        int shortEdge = Math.min(w, h);
        if (shortEdge > VITA_MAX_SHORT_EDGE_PX) {
            // Classic PS Vita handheld HWC scaling: halves QHD+ fragment fillrate while HWC upscales for free!
            float scale = (float) VITA_MAX_SHORT_EDGE_PX / (float) shortEdge;
            surfaceRenderScale = scale;
            int scaledW = Math.max(1, Math.round(w * scale));
            int scaledH = Math.max(1, Math.round(h * scale));
            if (scaledW != lastFixedW || scaledH != lastFixedH) {
                lastFixedW = scaledW;
                lastFixedH = scaledH;
                getHolder().setFixedSize(scaledW, scaledH);
            }
        } else {
            surfaceRenderScale = 1.0f;
            if (lastFixedW != -1 || lastFixedH != -1) {
                lastFixedW = -1;
                lastFixedH = -1;
                getHolder().setSizeFromLayout();
            }
        }
        final float st = rawTopInsetPx * surfaceRenderScale;
        final float sb = rawBottomInsetPx * surfaceRenderScale;
        queueEvent(() -> renderer.setSystemInsetsPx(st, sb));
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        super.surfaceCreated(holder);
        applySurfaceFrameRate(FPS_ACTIVE);
    }

    private void applySurfaceFrameRate(float fps) {
        if (Math.abs(currentSurfaceFps - fps) < 0.5f) return;
        currentSurfaceFps = fps;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Surface surface = getHolder().getSurface();
                if (surface != null && surface.isValid()) {
                    surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
                }
            } catch (Throwable ignored) {
                // Gracefully rely on default display pacing
            }
        }
    }

    private void startIdleWaveLoop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(this::startIdleWaveLoop);
            return;
        }
        if (!isResumed || continuousActive) return;
        if (!idleWaveLoopActive) {
            idleWaveLoopActive = true;
            lastIdleRenderNs = 0L;
            idleStartedNs = System.nanoTime();
            Choreographer.getInstance().removeFrameCallback(idleChoreographerCb);
            Choreographer.getInstance().postFrameCallback(idleChoreographerCb);
        }
    }

    private void stopIdleWaveLoop() {
        idleWaveLoopActive = false;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> Choreographer.getInstance().removeFrameCallback(idleChoreographerCb));
            return;
        }
        Choreographer.getInstance().removeFrameCallback(idleChoreographerCb);
    }

    public void setSandboxCallback(SandboxCallback callback) {
        this.callback = callback;
        if (callback != null) {
            queueEvent(renderer::forceStatsRefresh);
            if (isResumed) {
                requestRender();
            }
        }
    }

    public void setLauncherCallback(LauncherCallback callback) {
        this.launcherCallback = callback;
    }

    public int getEngineMode() {
        return renderer.getEngineMode();
    }

    public void setEngineMode(int mode) {
        queueEvent(() -> {
            if (mode == Tiny3DRenderer.MODE_SANDBOX) {
                launcherWorld.closePrivateSpace();
            }
            renderer.setEngineMode(mode);
        });
        wakeEngine(false);
        if (launcherCallback != null) {
            launcherCallback.onModeChanged(mode);
        }
    }

    public void setSystemInsetsPx(float topPx, float bottomPx) {
        rawTopInsetPx = topPx;
        rawBottomInsetPx = bottomPx;
        final float st = topPx * surfaceRenderScale;
        final float sb = bottomPx * surfaceRenderScale;
        queueEvent(() -> renderer.setSystemInsetsPx(st, sb));
        if (isResumed) requestRender();
    }

    public void setCatalogData(
            int count,
            int[] categories,
            char[] sortLetters,
            int[] pinnedOrder,
            String[] labels,
            String[] keys
    ) {
        int[] atlasSlots = new int[count];
        for (int i = 0; i < count; i++) {
            atlasSlots[i] = iconAtlas.allocateOrGetSlot(keys[i]);
        }
        // Update labels and catalog atomically on the GL thread so indices never desync!
        queueEvent(() -> {
            renderer.vitaLauncherRenderer.setAppLabels(labels);
            launcherWorld.setCatalog(count, categories, sortLetters, pinnedOrder, atlasSlots);
        });
        wakeEngine(false);
    }

    /** Updates isolated Private Space bubble catalog & labels atomically on the GL thread. */
    public void setPrivateCatalogData(int count, String[] labels, String[] keys) {
        int clamped = Math.max(0, Math.min(LauncherWorld.MAX_PRIVATE_APPS, count));
        int[] atlasSlots = new int[clamped];
        for (int i = 0; i < clamped; i++) {
            atlasSlots[i] = iconAtlas.allocateOrGetSlot(keys[i]);
        }
        queueEvent(() -> {
            renderer.vitaLauncherRenderer.setPrivateAppLabels(labels);
            launcherWorld.setPrivateCatalog(clamped, atlasSlots);
        });
        wakeEngine(false);
    }

    /** Immediately clears all Private Space bubbles, labels, and cached icon tiles (on lock/removal). */
    public void clearPrivateCatalogData() {
        iconAtlas.evictKeysWithPrefix("private:");
        queueEvent(() -> {
            launcherWorld.closePrivateSpace();
            renderer.vitaLauncherRenderer.setPrivateAppLabels(new String[0]);
            launcherWorld.setPrivateCatalog(0, null);
        });
        wakeEngine(false);
    }

    public void openPrivateSpaceBubbles() {
        queueEvent(launcherWorld::openPrivateSpace);
        wakeEngine(false);
    }

    public void closePrivateSpaceBubbles() {
        queueEvent(launcherWorld::closePrivateSpace);
        wakeEngine(false);
    }

    public void setWallpaperMode(int mode) {
        // Keep TRANSLUCENT surface format cleanly so switching between Real Phone Wallpaper, Vita Wave & Photo never recreates the EGL surface!
        renderer.setWallpaperMode(mode);
        wakeEngine(false);
    }

    public void syncSettingsVisuals(
            int wallpaperMode,
            int waveThemeLock,
            int customWaveColorArgb,
            boolean showSparkles,
            boolean showHomeLabels,
            boolean tiltEnabled,
            boolean hapticsEnabled,
            float iconSpecular,
            boolean isDefaultHome
    ) {
        launcherWorld.settingsWallpaperMode = wallpaperMode;
        renderer.vitaLauncherRenderer.syncSettingsVisuals(
                wallpaperMode, waveThemeLock, customWaveColorArgb, showSparkles, showHomeLabels,
                tiltEnabled, hapticsEnabled, iconSpecular, isDefaultHome
        );
        if (isResumed) requestRender();
    }

    public void setIconSpecular(float specular) {
        renderer.vitaLauncherRenderer.setIconSpecular(specular);
        renderSingleFrame();
    }

    public void open3DSettings() {
        queueEvent(launcherWorld::openSettings);
        wakeEngine(false);
    }

    public void close3DSettings() {
        queueEvent(launcherWorld::closeSettings);
        wakeEngine(false);
    }

    public void setShowSparkles(boolean show) {
        renderer.setShowSparkles(show);
        wakeEngine(false);
    }

    public void setCustomWallpaperBitmap(Bitmap bmp) {
        renderer.setCustomWallpaperBitmap(bmp);
        wakeEngine(false);
    }

    public void setExternalEnvColors(float[] env9) {
        renderer.setExternalEnvColors(env9);
        if (isResumed) requestRender();
    }

    public void setBlockSurfaceTouches(boolean block) {
        this.blockSurfaceTouches = block;
    }

    public void showFavoriteToast(int appIdx, boolean favorited) {
        queueEvent(() -> launcherWorld.showFavoriteToast(appIdx, favorited));
        wakeEngine(false);
    }

    public void enqueueAppIcon(String key, Drawable icon, boolean highPriority) {
        iconAtlas.enqueueIconRasterize(key, icon, highPriority);
        if (isResumed) {
            wakeEngine(false);
        }
    }

    public void openAppShortcutOrbit(int appIdx, String[] subLabels) {
        renderer.vitaLauncherRenderer.setOrbitSubLabels(subLabels);
        queueEvent(() -> launcherWorld.openOrbit(appIdx, false, subLabels != null ? subLabels.length : 0));
        haptics.playUiClick(false);
        wakeEngine(false);
    }

    public void setOrbitSubLabels(String[] subLabels) {
        renderer.vitaLauncherRenderer.setOrbitSubLabels(subLabels);
        if (isResumed) requestRender();
    }

    public void closeOverlaysOnEngine() {
        queueEvent(() -> {
            launcherWorld.closeOrbit();
            launcherWorld.closeScrubber();
        });
        wakeEngine(false);
    }

    /** Returns true if an internal engine state (3D Settings, Orbit, Scrubber, Tube Filter, or Sandbox) was dismissed. */
    public boolean handleBackPressed() {
        int mode = renderer.getEngineMode();
        if (mode == Tiny3DRenderer.MODE_SANDBOX) {
            setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
            return true;
        }
        if (launcherWorld.settingsOpen) {
            close3DSettings();
            return true;
        }
        if (launcherWorld.orbitOpen || launcherWorld.scrubberActive) {
            closeOverlaysOnEngine();
            return true;
        }
        if (launcherWorld.tubeFilterActive) {
            queueEvent(() -> launcherWorld.setCategory(launcherWorld.categoryIndex));
            wakeEngine(false);
            return true;
        }
        if (launcherWorld.privateSpaceOpen) {
            queueEvent(launcherWorld::closePrivateSpace);
            wakeEngine(false);
            return true;
        }
        if (launcherWorld.allAppsDrawerOpen) {
            queueEvent(launcherWorld::closeAllAppsDrawer);
            wakeEngine(false);
            return true;
        }
        return false;
    }

    public void returnToHomeRoot() {
        boolean modeChanged = renderer.getEngineMode() != Tiny3DRenderer.MODE_LAUNCHER;
        queueEvent(() -> {
            renderer.setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
            launcherWorld.returnToHomeRoot();
        });
        wakeEngine(false);
        if (modeChanged && launcherCallback != null) {
            launcherCallback.onModeChanged(Tiny3DRenderer.MODE_LAUNCHER);
        }
    }

    /** Preserves Private Space bubbles & bottom Lock/Manage/Done bar when returning from a launched app. */
    public void onReturnFromLaunchedApp() {
        boolean modeChanged = renderer.getEngineMode() != Tiny3DRenderer.MODE_LAUNCHER;
        queueEvent(() -> {
            renderer.setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
            launcherWorld.onReturnFromLaunchedApp();
        });
        wakeEngine(false);
        if (modeChanged && launcherCallback != null) {
            launcherCallback.onModeChanged(Tiny3DRenderer.MODE_LAUNCHER);
        }
    }

    public void setWaveThemeLock(int themeMode) {
        renderer.setWaveThemeLock(themeMode);
        wakeEngine(false);
    }

    public void setCustomWaveColor(int argb) {
        renderer.setCustomWaveColor(argb);
        wakeEngine(false);
    }

    public void setShowHomeLabels(boolean show) {
        renderer.vitaLauncherRenderer.setShowHomeLabels(show);
        renderSingleFrame();
    }

    public void resumeEngine() {
        isResumed = true;
        onResume();
        wakeEngine();
    }

    public void pauseEngine() {
        isResumed = false;
        continuousActive = false;
        stopIdleWaveLoop();
        haptics.cancel();
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        onPause();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopIdleWaveLoop();
        haptics.release();
    }

    public void setHapticsEnabled(boolean enabled) {
        haptics.setEnabled(enabled);
        if (enabled) {
            haptics.playUiClick(false);
        }
    }

    public void playUiClick(boolean heavy) {
        haptics.playUiClick(heavy);
    }

    /** Immediately wakes active rendering (60Hz normal, 120Hz Pool shot / Sandbox benchmark). */
    public void wakeEngine() {
        wakeEngine(false);
    }

    private void wakeEngine(boolean benchmarkMode) {
        queueEvent(() -> {
            if (renderer.getEngineMode() == Tiny3DRenderer.MODE_SANDBOX) {
                world.wake();
            }
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        if (isResumed) {
            stopIdleWaveLoop();
            float desiredFps = benchmarkMode ? FPS_BENCHMARK : FPS_ACTIVE;
            if (Math.abs(currentSurfaceFps - desiredFps) > 0.5f) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    applySurfaceFrameRate(desiredFps);
                } else {
                    mainHandler.post(() -> applySurfaceFrameRate(desiredFps));
                }
            }
            if (!continuousActive) {
                continuousActive = true;
                setRenderMode(RENDERMODE_CONTINUOUSLY);
                mainHandler.post(() -> {
                    if (callback != null) callback.onSleepStateChanged(false);
                    if (launcherCallback != null) launcherCallback.onIdleStateChanged(false);
                });
            }
        }
    }

    /** Renders a single frame without waking settled idle state. */
    public void renderSingleFrame() {
        queueEvent(renderer::forceStatsRefresh);
        if (isResumed) {
            requestRender();
        }
    }

    // --- Thread-safe engine controls ---

    public void setGravityVector(float gx, float gy, float gz, boolean virtualTilt, int sensorHz) {
        int mode = renderer.getEngineMode();
        renderer.postGravityLockFree(gx, gy, gz, virtualTilt, sensorHz);
        if (!isResumed) return;
        if (mode == Tiny3DRenderer.MODE_SANDBOX) {
            if (!continuousActive) wakeEngine();
        } else {
            // Wake smoothly on playful phone tilt (>0.10g) so 3D orbs immediately wobble & dance in your hand!
            float delta = Math.abs(gx - lastWakeGx) + Math.abs(gy - lastWakeGy);
            if (delta > 0.10f) {
                lastWakeGx = gx;
                lastWakeGy = gy;
                if (!continuousActive) wakeEngine(false);
            }
        }
    }

    public void setInertialAccel(float ax, float ay, float az) {
        int mode = renderer.getEngineMode();
        renderer.postInertialAccelLockFree(ax, ay, az);
        if (!isResumed) return;
        if (mode == Tiny3DRenderer.MODE_SANDBOX) {
            if (!continuousActive) wakeEngine();
        } else if ((Math.abs(ax) + Math.abs(ay)) > 1.5f && !continuousActive) {
            wakeEngine(false);
        }
    }

    public void triggerDirectionalShakeImpulse(float dirX, float dirY, float dirZ, float strength) {
        haptics.playShakeBurst(strength);
        if (renderer.getEngineMode() == Tiny3DRenderer.MODE_LAUNCHER) {
            queueEvent(() -> launcherWorld.applyShakeImpulse(dirX, dirY, strength));
            wakeEngine(false);
            return;
        }
        if (renderer.getEngineMode() != Tiny3DRenderer.MODE_SANDBOX) return;
        queueEvent(() -> {
            world.applyDirectionalShakeImpulse(dirX, dirY, dirZ, strength);
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        wakeEngine(false);
    }

    public void triggerShakeImpulse(float strength) {
        haptics.playShakeBurst(strength);
        if (renderer.getEngineMode() == Tiny3DRenderer.MODE_LAUNCHER) {
            queueEvent(() -> launcherWorld.applyShakeImpulse(0.75f, 0.55f, strength));
            wakeEngine(false);
            return;
        }
        if (renderer.getEngineMode() != Tiny3DRenderer.MODE_SANDBOX) return;
        queueEvent(() -> {
            world.applyShakeImpulse(strength);
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        wakeEngine(false);
    }

    public void setGravityScale(float scale) {
        queueEvent(() -> {
            world.setGravityScale(scale);
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void setRestitution(float bounce) {
        queueEvent(() -> {
            world.setRestitution(bounce);
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void addSphere() {
        queueEvent(() -> {
            world.addSphere();
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void addSpheres(int count) {
        queueEvent(() -> {
            world.addSpheres(count);
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void removeSphere() {
        queueEvent(() -> {
            world.removeSphere();
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void resetSandbox() {
        queueEvent(() -> {
            renderer.resetBenchmarkMetrics();
            world.resetSandbox(PhysicsWorld.DEFAULT_SPHERE_COUNT);
            renderer.forceStatsRefresh();
        });
        wakeEngine();
    }

    public void startBenchmark100() {
        startBenchmark(PhysicsWorld.BENCHMARK_SPHERE_COUNT);
    }

    public void startBenchmark200() {
        startBenchmark(PhysicsWorld.BENCHMARK_200_COUNT);
    }

    public void startBenchmark(int count) {
        queueEvent(() -> {
            renderer.resetBenchmarkMetrics();
            world.startBenchmark(count);
            renderer.forceStatsRefresh();
        });
        wakeEngine(true);
    }

    public void exitBenchmark() {
        resetSandbox();
    }

    public void setWireframeMode(boolean enabled) {
        queueEvent(() -> {
            renderer.setWireframeMode(enabled);
            renderer.forceStatsRefresh();
        });
        renderSingleFrame();
    }

    public void setWaveTheme(int themeId) {
        renderer.setWaveTheme(themeId);
        wakeEngine(false);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Never allow background 3D clicks when a modal overlay is active!
        if (blockSurfaceTouches) {
            return false;
        }
        int vw = Math.max(1, getWidth());
        int vh = Math.max(1, getHeight());
        final float normX = event.getX() / vw;
        final float normY = event.getY() / vh;
        final int mode = renderer.getEngineMode();

        if (mode == Tiny3DRenderer.MODE_SANDBOX) {
            // Support pinch-out in Physics Sandbox to smoothly return to Home Launcher!
            scaleDetector.onTouchEvent(event);
            if (isPinchingUi || event.getPointerCount() > 1) {
                if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                    queueEvent(renderer::handleTouchUp);
                }
                return true;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    wakeEngine();
                    queueEvent(() -> {
                        boolean grabbed = renderer.handleTouchDownNormalized(normX, normY);
                        if (grabbed && callback != null) {
                            mainHandler.post(() -> callback.onSphereGrabbed());
                        }
                    });
                    return true;
                case MotionEvent.ACTION_MOVE:
                    queueEvent(() -> renderer.handleTouchMoveNormalized(normX, normY));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    queueEvent(renderer::handleTouchUp);
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        // MODE_LAUNCHER: multi-touch pinch + unified LauncherGestureController
        scaleDetector.onTouchEvent(event);
        final long nowMs = SystemClock.uptimeMillis();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                wakeEngine(false);
                queueEvent(() -> gestureController.onDown(normX, normY, nowMs));
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                queueEvent(gestureController::onCancel);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!isPinchingUi && event.getPointerCount() == 1) {
                    queueEvent(() -> gestureController.onMove(normX, normY, nowMs));
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!isPinchingUi) {
                    queueEvent(() -> gestureController.onUp(normX, normY, nowMs));
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                isPinchingUi = false;
                queueEvent(gestureController::onCancel);
                return true;
            default:
                return true;
        }
    }
}
