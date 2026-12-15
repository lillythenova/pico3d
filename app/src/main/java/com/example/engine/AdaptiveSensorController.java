package com.example.engine;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

/**
 * Battery-conscious pure-Java accelerometer controller.
 * - Remaps gravity axes accurately to current display rotation (0/90/180/270 deg).
 * - Separates smooth 3D gravity (low-pass) from energetic shake spikes (high-pass).
 * - Automatically steps down sensor rate from ~50Hz (GAME) to ~15Hz batched (UI + FIFO)
 *   during Idle Sleep, with a noise deadzone so desk vibration never causes false GPU wakeups.
 */
public final class AdaptiveSensorController implements SensorEventListener {

    public interface Listener {
        void onGravityChanged(float gx, float gy, float gz, int activeRateHz);
        void onShakeDetected(float intensity);
        default void onInertialAccel(float ax, float ay, float az) {}
        default void onDirectionalShake(float dirX, float dirY, float dirZ, float strength) {
            onShakeDetected(strength);
        }
    }

    private static final float LOW_PASS_ALPHA = 0.18f;
    private static final float IDLE_WAKE_DELTA = 0.70f;       // m/s^2 intentional tilt required to wake launcher idle
    private static final float ACTIVE_EMIT_DELTA = 0.14f;     // responsive wobble while awake, suppresses micro-jitter
    private static final float INERTIAL_ACTIVE_DEADZONE = 0.85f; // m/s^2 phone nudge threshold when awake
    private static final float INERTIAL_IDLE_DEADZONE = 2.45f;   // m/s^2 intentional jolt required to wake idle sleep
    private static final float INERTIAL_WORLD_SCALE = 1.65f;     // maps m/s^2 to PhysicsWorld units/s^2
    private static final float SHAKE_THRESHOLD = 11.4f;       // playful shake jiggle spike (m/s^2)
    private static final long SHAKE_COOLDOWN_MS = 380L;
    private static final int IDLE_BATCH_LATENCY_US = 400_000; // 400ms hardware FIFO batching -> ultra-low idle CPU wakeups!

    private final Context context;
    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    private final Listener listener;

    private boolean started = false;
    private boolean idleMode = false;
    private boolean initialized = false;

    private float filteredX = 0f;
    private float filteredY = 9.81f;
    private float filteredZ = 0f;

    private float lastEmittedX = 0f;
    private float lastEmittedY = 9.81f;
    private float lastEmittedZ = 0f;

    private long lastShakeMs = 0L;

    public AdaptiveSensorController(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.sensorManager = (SensorManager) this.context.getSystemService(Context.SENSOR_SERVICE);
        this.accelerometer = (sensorManager != null)
                ? sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                : null;
    }

    public boolean isHardwareAvailable() {
        return accelerometer != null;
    }

    public void start() {
        if (started || sensorManager == null || accelerometer == null) return;
        started = true;
        registerForCurrentMode();
    }

    public void stop() {
        if (!started || sensorManager == null) return;
        started = false;
        sensorManager.unregisterListener(this);
    }

    /**
     * Switches between active ~50Hz polling and low-power ~15Hz FIFO-batched idle polling.
     */
    public void setIdleMode(boolean idle) {
        if (this.idleMode == idle) return;
        this.idleMode = idle;
        if (started) {
            sensorManager.unregisterListener(this);
            registerForCurrentMode();
        }
    }

    public int getCurrentRateHz() {
        return idleMode ? 5 : 50;
    }

    private void registerForCurrentMode() {
        if (sensorManager == null || accelerometer == null) return;
        if (idleMode) {
            sensorManager.registerListener(
                    this,
                    accelerometer,
                    SensorManager.SENSOR_DELAY_NORMAL,
                    IDLE_BATCH_LATENCY_US
            );
        } else {
            sensorManager.registerListener(
                    this,
                    accelerometer,
                    SensorManager.SENSOR_DELAY_GAME
            );
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;

        float rawX = event.values[0];
        float rawY = event.values[1];
        float rawZ = event.values[2];

        // Remap raw device sensor axes into current screen coordinates
        int rotation = getDisplayRotation();
        float sx, sy;
        switch (rotation) {
            case Surface.ROTATION_90:
                sx = -rawY;
                sy = rawX;
                break;
            case Surface.ROTATION_180:
                sx = -rawX;
                sy = -rawY;
                break;
            case Surface.ROTATION_270:
                sx = rawY;
                sy = -rawX;
                break;
            case Surface.ROTATION_0:
            default:
                sx = rawX;
                sy = rawY;
                break;
        }
        float sz = rawZ;

        if (!initialized) {
            filteredX = sx;
            filteredY = sy;
            filteredZ = sz;
            lastEmittedX = sx;
            lastEmittedY = sy;
            lastEmittedZ = sz;
            initialized = true;
        } else {
            filteredX += LOW_PASS_ALPHA * (sx - filteredX);
            filteredY += LOW_PASS_ALPHA * (sy - filteredY);
            filteredZ += LOW_PASS_ALPHA * (sz - filteredZ);
        }

        // High-pass linear acceleration for directional inertial forces & shake detection
        float linX = sx - filteredX;
        float linY = sy - filteredY;
        float linZ = sz - filteredZ;
        float linMag = (float) Math.sqrt(linX * linX + linY * linY + linZ * linZ);

        long now = SystemClock.uptimeMillis();
        if (linMag > SHAKE_THRESHOLD && (now - lastShakeMs) >= SHAKE_COOLDOWN_MS) {
            lastShakeMs = now;
            if (listener != null) {
                float strength = Math.min(16.5f, 7.5f + (linMag - SHAKE_THRESHOLD) * 0.75f);
                // Spheres experience d'Alembert inertial kick opposite phone acceleration (-lin)
                listener.onDirectionalShake(-linX, -linY, -linZ, strength);
            }
        } else {
            // Smooth soft-deadzoned inertial nudges/drops/jolts (keeps idle battery rock-solid)
            float inertThresh = idleMode ? INERTIAL_IDLE_DEADZONE : INERTIAL_ACTIVE_DEADZONE;
            if (linMag > inertThresh && listener != null) {
                float excess = linMag - inertThresh;
                float scale = (excess / linMag) * INERTIAL_WORLD_SCALE;
                listener.onInertialAccel(-linX * scale, -linY * scale, -linZ * scale);
            }
        }

        // Deadzone filter prevents micro accelerometer noise from waking Idle Sleep
        float ddx = filteredX - lastEmittedX;
        float ddy = filteredY - lastEmittedY;
        float ddz = filteredZ - lastEmittedZ;
        float deltaMag = (float) Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
        float threshold = idleMode ? IDLE_WAKE_DELTA : ACTIVE_EMIT_DELTA;

        if (deltaMag >= threshold) {
            lastEmittedX = filteredX;
            lastEmittedY = filteredY;
            lastEmittedZ = filteredZ;

            // Convert Android accelerometer reading (which measures normal reaction force +up)
            // into physical 3D gravity vector pointing downward into the glass chamber:
            // Upright phone: rawY = +9.81 -> world gravity = (0, -1, 0)
            // Tilted right:  rawX = -9.81 -> world gravity = (+1, 0, 0)
            // Face-up flat:  rawZ = +9.81 -> world gravity = (0, 0, -1) toward back wall
            float gLen = (float) Math.sqrt(
                    filteredX * filteredX + filteredY * filteredY + filteredZ * filteredZ
            );
            if (gLen > 0.5f && listener != null) {
                float gx = -filteredX / gLen;
                float gy = -filteredY / gLen;
                float gz = -filteredZ / gLen;
                listener.onGravityChanged(gx, gy, gz, getCurrentRateHz());
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No action required
    }

    @SuppressWarnings("deprecation")
    private int getDisplayRotation() {
        try {
            // DisplayManager works safely from ApplicationContext on all Android versions (API 24-36)
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display display = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (display != null) {
                    return display.getRotation();
                }
            }
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display display = wm.getDefaultDisplay();
                if (display != null) {
                    return display.getRotation();
                }
            }
        } catch (Throwable ignored) {
            // Fall through to default portrait
        }
        return Surface.ROTATION_0;
    }
}
