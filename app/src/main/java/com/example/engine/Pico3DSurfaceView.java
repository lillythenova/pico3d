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
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.SurfaceHolder;

/**
 * Lightweight, native-resolution OpenGL ES 2.0 GLSurfaceView for Vita3D Launcher,
 * 3D PS Vita Pool Table, and the preserved 3D Physics Chamber sandbox.
 *
 * Uses zero-MSAA opaque RGB888 + 16-bit depth for direct HWC scanout and 3-tier LTPO pacing:
 * - 30 Hz idle (Launcher settled + 15 Hz batched sensors)
 * - 60 Hz active UI/springs/aiming
 * - 120 Hz active Pool shots & Sandbox benchmark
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
        void onModeChanged(int mode);
        void onIdleStateChanged(boolean idle);
        void onSurfaceRecreated();
    }

    private final PhysicsWorld world;
    private final LauncherWorld launcherWorld;
    private final PoolPhysics3D poolPhysics;
    private final AppIconAtlas iconAtlas;
    private final PoolSoundEngine poolSoundEngine;
    private final TactileHapticsEngine haptics;
    private final LauncherGestureController gestureController;
    private final Tiny3DRenderer renderer;
    private final ScaleGestureDetector scaleDetector;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final long IDLE_WAVE_FRAME_MS = 33L; // 30 FPS smooth launcher idle wave
    private static final float FPS_IDLE = 30.0f;
    private static final float FPS_ACTIVE = 60.0f;
    private static final float FPS_BENCHMARK = 120.0f;

    private SandboxCallback callback;
    private LauncherCallback launcherCallback;
    private volatile boolean isResumed = false;
    private volatile boolean continuousActive = false;
    private volatile boolean idleWaveLoopActive = false;
    private float currentSurfaceFps = 0.0f;

    private boolean isPinchingUi = false;
    private float cumulativePinchScale = 1.0f;

    private final Runnable idleWavePulse = new Runnable() {
        @Override
        public void run() {
            if (!isResumed || !idleWaveLoopActive || continuousActive) return;
            requestRender();
            mainHandler.postDelayed(this, IDLE_WAVE_FRAME_MS);
        }
    };

    public Pico3DSurfaceView(Context context) {
        super(context);
        setEGLContextClientVersion(2);
        // Zero-MSAA RGBA8888 + 16-bit depth + TRANSLUCENT format so System Wallpaper shines through
        // cleanly when selected, while PS Vita Wave & Custom Photo render 100% opaque!
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setPreserveEGLContextOnPause(true);

        this.world = new PhysicsWorld();
        this.launcherWorld = new LauncherWorld();
        this.poolPhysics = new PoolPhysics3D();
        this.iconAtlas = new AppIconAtlas();
        this.poolSoundEngine = new PoolSoundEngine();
        this.haptics = new TactileHapticsEngine(context);

        this.gestureController = new LauncherGestureController(
                launcherWorld,
                poolPhysics,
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
                            if (launcherCallback != null) launcherCallback.onOpenSettings();
                        });
                    }

                    @Override
                    public void onEnterPool() {
                        renderer.setEngineMode(Tiny3DRenderer.MODE_POOL);
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) {
                                launcherCallback.onModeChanged(Tiny3DRenderer.MODE_POOL);
                            }
                        });
                    }

                    @Override
                    public void onExitPool() {
                        renderer.setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
                        mainHandler.post(() -> {
                            wakeEngine(false);
                            if (launcherCallback != null) {
                                launcherCallback.onModeChanged(Tiny3DRenderer.MODE_LAUNCHER);
                            }
                        });
                    }

                    @Override
                    public void onCueStrike(float power01) {
                        mainHandler.post(() -> wakeEngine(true));
                    }

                    @Override
                    public void onPoolRerack() {
                        renderer.rackPoolFromCurrentPage();
                        mainHandler.post(() -> wakeEngine(false));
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
                poolPhysics,
                iconAtlas,
                gestureController,
                poolSoundEngine,
                haptics,
                new Tiny3DRenderer.FrameListener() {
                    @Override
                    public void onFrameRendered(boolean physicsActive, boolean benchmarkMode, EngineStats maybeStats) {
                        if (!physicsActive && !benchmarkMode && continuousActive) {
                            // Settled: drop immediately to ultra-cool 30 FPS launcher idle + 15Hz sensors!
                            continuousActive = false;
                            setRenderMode(RENDERMODE_WHEN_DIRTY);
                            mainHandler.post(() -> {
                                applySurfaceFrameRate(FPS_IDLE);
                                startIdleWaveLoop();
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
    public void surfaceCreated(SurfaceHolder holder) {
        super.surfaceCreated(holder);
        applySurfaceFrameRate(continuousActive ? FPS_ACTIVE : FPS_IDLE);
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
        if (!isResumed || continuousActive) return;
        if (!idleWaveLoopActive) {
            idleWaveLoopActive = true;
            mainHandler.removeCallbacks(idleWavePulse);
            mainHandler.postDelayed(idleWavePulse, IDLE_WAVE_FRAME_MS);
        }
    }

    private void stopIdleWaveLoop() {
        idleWaveLoopActive = false;
        mainHandler.removeCallbacks(idleWavePulse);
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
        queueEvent(() -> renderer.setEngineMode(mode));
        wakeEngine(false);
        if (launcherCallback != null) {
            launcherCallback.onModeChanged(mode);
        }
    }

    public void setSystemInsetsPx(float topPx, float bottomPx) {
        queueEvent(() -> renderer.setSystemInsetsPx(topPx, bottomPx));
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

    public void setWallpaperMode(int mode) {
        renderer.setWallpaperMode(mode);
        wakeEngine(false);
    }

    public void setShowSparkles(boolean show) {
        renderer.setShowSparkles(show);
        renderSingleFrame();
    }

    public void setCustomWallpaperBitmap(Bitmap bmp) {
        renderer.setCustomWallpaperBitmap(bmp);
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

    /** Returns true if an internal engine state (Orbit, Scrubber, Pool, or Sandbox) was dismissed. */
    public boolean handleBackPressed() {
        int mode = renderer.getEngineMode();
        if (mode == Tiny3DRenderer.MODE_POOL || mode == Tiny3DRenderer.MODE_SANDBOX) {
            setEngineMode(Tiny3DRenderer.MODE_LAUNCHER);
            return true;
        }
        if (launcherWorld.orbitOpen || launcherWorld.scrubberActive) {
            closeOverlaysOnEngine();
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

    public void setWaveThemeLock(int themeMode) {
        renderer.setWaveThemeLock(themeMode);
        wakeEngine(false);
    }

    public void setShowHomeLabels(boolean show) {
        renderer.vitaLauncherRenderer.setShowHomeLabels(show);
        renderSingleFrame();
    }

    public void setPoolSoundsEnabled(boolean enabled) {
        poolSoundEngine.setEnabled(enabled);
    }

    public void rerackPool() {
        queueEvent(renderer::rackPoolFromCurrentPage);
        wakeEngine(false);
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
        poolSoundEngine.release();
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
            applySurfaceFrameRate(benchmarkMode ? FPS_BENCHMARK : FPS_ACTIVE);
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
        renderer.postGravityLockFree(gx, gy, gz, virtualTilt, sensorHz);
        // Only wake 60Hz continuously for Sandbox marble rolling; Launcher silk wave & gentle orb sway
        // smoothly consume gravity at 30Hz idle without waking full-rate rendering!
        if (renderer.getEngineMode() == Tiny3DRenderer.MODE_SANDBOX && isResumed && !continuousActive) {
            wakeEngine();
        }
    }

    public void setInertialAccel(float ax, float ay, float az) {
        renderer.postInertialAccelLockFree(ax, ay, az);
        if (renderer.getEngineMode() == Tiny3DRenderer.MODE_SANDBOX && isResumed && !continuousActive) {
            wakeEngine();
        }
    }

    public void triggerDirectionalShakeImpulse(float dirX, float dirY, float dirZ, float strength) {
        if (renderer.getEngineMode() != Tiny3DRenderer.MODE_SANDBOX) return;
        haptics.playShakeBurst(strength);
        queueEvent(() -> {
            world.applyDirectionalShakeImpulse(dirX, dirY, dirZ, strength);
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        wakeEngine(false);
    }

    public void triggerShakeImpulse(float strength) {
        if (renderer.getEngineMode() != Tiny3DRenderer.MODE_SANDBOX) return;
        haptics.playShakeBurst(strength);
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
        int vw = Math.max(1, getWidth());
        int vh = Math.max(1, getHeight());
        final float normX = event.getX() / vw;
        final float normY = event.getY() / vh;
        final int mode = renderer.getEngineMode();

        if (mode == Tiny3DRenderer.MODE_SANDBOX) {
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

        // MODE_LAUNCHER & MODE_POOL: multi-touch pinch + unified LauncherGestureController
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
