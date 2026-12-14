package com.example.engine;

import android.annotation.SuppressLint;
import android.content.Context;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;

/**
 * Lightweight, crisp-resolution OpenGL ES 2.0 GLSurfaceView for Pico3D.
 *
 * Caps ultra-high-DPI displays cleanly at 1080p short edge (resetting via setSizeFromLayout
 * when below 1080p) with zero MSAA resolve overhead so both portrait and landscape stay sharp
 * and cool at 120Hz.
 */
public final class Pico3DSurfaceView extends GLSurfaceView {

    public interface SandboxCallback {
        void onStatsUpdated(EngineStats stats);
        void onSleepStateChanged(boolean sleeping);
        void onSphereGrabbed();
    }

    private final PhysicsWorld world;
    private final TactileHapticsEngine haptics;
    private final Tiny3DRenderer renderer;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final long IDLE_WAVE_FRAME_MS = 33L; // 30 FPS smooth launcher idle wave
    private static final float FPS_IDLE = 30.0f;
    private static final float FPS_ACTIVE = 60.0f;
    private static final float FPS_BENCHMARK = 120.0f;

    private SandboxCallback callback;
    private volatile boolean isResumed = false;
    private volatile boolean continuousActive = false;
    private volatile boolean idleWaveLoopActive = false;
    private float currentSurfaceFps = 0.0f;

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
        // Zero-MSAA opaque RGB888 + 16-bit depth: direct zero-copy HWC scanout
        setEGLConfigChooser(8, 8, 8, 0, 16, 0);
        setPreserveEGLContextOnPause(true);

        this.world = new PhysicsWorld();
        this.haptics = new TactileHapticsEngine(context);
        this.renderer = new Tiny3DRenderer(context, world, haptics, new Tiny3DRenderer.FrameListener() {
            @Override
            public void onFrameRendered(boolean physicsActive, boolean benchmarkMode, EngineStats maybeStats) {
                if (!physicsActive && !benchmarkMode && continuousActive) {
                    // Spheres settled: drop immediately to ultra-cool 30 FPS launcher idle + 15Hz sensors!
                    continuousActive = false;
                    setRenderMode(RENDERMODE_WHEN_DIRTY);
                    mainHandler.post(() -> {
                        applySurfaceFrameRate(FPS_IDLE);
                        startIdleWaveLoop();
                        if (callback != null) {
                            callback.onSleepStateChanged(true);
                        }
                    });
                } else if (benchmarkMode && currentSurfaceFps < FPS_BENCHMARK - 1.0f) {
                    mainHandler.post(() -> applySurfaceFrameRate(FPS_BENCHMARK));
                }

                if (maybeStats != null) {
                    mainHandler.post(() -> {
                        if (callback != null) {
                            callback.onStatsUpdated(maybeStats);
                        }
                    });
                }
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

    /** Immediately wakes physics and switches GL thread to smooth active rendering (60Hz normal, 120Hz bench). */
    public void wakeEngine() {
        wakeEngine(false);
    }

    private void wakeEngine(boolean benchmarkMode) {
        queueEvent(() -> {
            world.wake();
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
                    if (callback != null) {
                        callback.onSleepStateChanged(false);
                    }
                });
            }
        }
    }

    /** Renders a single frame without waking settled spheres (e.g. wireframe toggle while asleep). */
    public void renderSingleFrame() {
        queueEvent(renderer::forceStatsRefresh);
        if (isResumed) {
            requestRender();
        }
    }

    // --- Thread-safe engine controls ---

    public void setGravityVector(float gx, float gy, float gz, boolean virtualTilt, int sensorHz) {
        renderer.postGravityLockFree(gx, gy, gz, virtualTilt, sensorHz);
        if (isResumed && !continuousActive) {
            wakeEngine();
        }
    }

    public void setInertialAccel(float ax, float ay, float az) {
        renderer.postInertialAccelLockFree(ax, ay, az);
        if (isResumed && !continuousActive) {
            wakeEngine();
        }
    }

    public void triggerDirectionalShakeImpulse(float dirX, float dirY, float dirZ, float strength) {
        haptics.playShakeBurst(strength);
        queueEvent(() -> {
            world.applyDirectionalShakeImpulse(dirX, dirY, dirZ, strength);
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        if (isResumed) {
            stopIdleWaveLoop();
            applySurfaceFrameRate(FPS_ACTIVE);
            if (!continuousActive) {
                continuousActive = true;
                setRenderMode(RENDERMODE_CONTINUOUSLY);
                mainHandler.post(() -> {
                    if (callback != null) {
                        callback.onSleepStateChanged(false);
                    }
                });
            }
        }
    }

    public void triggerShakeImpulse(float strength) {
        haptics.playShakeBurst(strength);
        queueEvent(() -> {
            world.applyShakeImpulse(strength);
            renderer.resetFrameClock();
            renderer.forceStatsRefresh();
        });
        if (isResumed) {
            stopIdleWaveLoop();
            applySurfaceFrameRate(FPS_ACTIVE);
            if (!continuousActive) {
                continuousActive = true;
                setRenderMode(RENDERMODE_CONTINUOUSLY);
                mainHandler.post(() -> {
                    if (callback != null) {
                        callback.onSleepStateChanged(false);
                    }
                });
            }
        }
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
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int vw = Math.max(1, getWidth());
        int vh = Math.max(1, getHeight());
        final float normX = event.getX() / vw;
        final float normY = event.getY() / vh;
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
}
