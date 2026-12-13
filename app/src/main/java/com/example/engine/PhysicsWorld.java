package com.example.engine;

import java.util.Random;

/**
 * Competent pure-Java 3D rigid-sphere physics engine inside an enclosed 3D glass chamber.
 * Features:
 * - Zero-allocation 3D Uniform Spatial Grid broadphase for fast O(N) 100-ball stress physics.
 * - Sub-stepped semi-implicit Euler integration, 6-wall bounce + realistic rolling torque.
 * - 3D elastic sphere-to-sphere collisions + tangential spin transfer.
 * - Analytic 3D raycast touch grab, flick, and radial tap impulse waves.
 * - Built-in 100-Tiny-Ball Stress Benchmark mode with periodic turbulence pulses.
 * - Automatic kinetic Idle Sleep (0 FPS) in normal sandbox mode for 2D-class battery life.
 */
public final class PhysicsWorld {

    public static final int DEFAULT_SPHERE_COUNT = 5;
    public static final int MIN_SPHERES = 1;
    public static final int MAX_SANDBOX_SPHERES = 12;
    public static final int BENCHMARK_SPHERE_COUNT = 100;
    public static final int BENCHMARK_200_COUNT = 200;
    public static final int MAX_CAPACITY = 200;

    public static final float BENCHMARK_DURATION_SEC = 10.0f;

    private static final float BASE_GRAVITY = 14.5f;
    private static final float SLEEP_LINEAR_SQ = 0.0045f;
    private static final float SLEEP_ANGULAR_SQ = 0.018f;
    private static final float SLEEP_DELAY_SEC = 0.45f;

    private final Body3D[] bodies = new Body3D[MAX_CAPACITY];
    private final SpatialGrid3D spatialGrid = new SpatialGrid3D(MAX_CAPACITY);
    private int bodyCount = 0;

    // 3D enclosed glass chamber half-extents
    public float boxHalfW = 1.65f;
    public float boxHalfH = 2.55f;
    public float boxHalfD = 1.45f;

    // Normalized gravity direction
    public float gx = 0.0f;
    public float gy = -1.0f;
    public float gz = 0.0f;

    // Live tunable parameters
    public float gravityScale = 1.0f;
    public float restitution = 0.76f;
    public float airDamping = 0.996f;

    // Touch grab state
    private int grabbedIndex = -1;
    private float grabPlaneZ = 0f;
    private float grabTargetX = 0f;
    private float grabTargetY = 0f;
    private float flickVx = 0f;
    private float flickVy = 0f;

    // Kinetic sleep state (drives 0-FPS idle battery mode)
    private boolean sleeping = false;
    private float idleAccumSec = 0f;

    // 100-Ball Stress Benchmark state
    private boolean benchmarkMode = false;
    private boolean benchmarkRunning = false;
    private float benchmarkElapsedSec = 0f;
    private float nextTurbulenceSec = 2.5f;

    // Engine profiling metrics
    public float lastPhysicsMs = 0f;
    public int lastCollisionChecks = 0;
    public int lastSubSteps = 1;

    // Zero-allocation per-frame tactile haptics impact telemetry
    public float frameWallImpact = 0f;
    public int frameWallMaterial = 0;
    public float frameSphereImpact = 0f;
    public int frameSphereMaterial = 0;
    public float frameRollEnergy = 0f;

    private final Random rng = new Random(1337L);

    public PhysicsWorld() {
        resetSandbox(DEFAULT_SPHERE_COUNT);
    }

    public void setBoxBounds(float halfW, float halfH, float halfD) {
        this.boxHalfW = halfW;
        this.boxHalfH = halfH;
        this.boxHalfD = halfD;
        for (int i = 0; i < bodyCount; i++) {
            clampInsideBox(bodies[i]);
        }
        wake();
    }

    public int getBodyCount() { return bodyCount; }
    public Body3D getBody(int index) { return bodies[index]; }
    public boolean isSleeping() { return sleeping; }
    public boolean isBenchmarkMode() { return benchmarkMode; }
    public boolean isBenchmarkRunning() { return benchmarkRunning; }
    public float getBenchmarkProgress() {
        if (!benchmarkMode) return 0f;
        return Math.min(1f, benchmarkElapsedSec / BENCHMARK_DURATION_SEC);
    }

    public void wake() {
        sleeping = false;
        idleAccumSec = 0f;
    }

    public void setGravityVector(float nx, float ny, float nz) {
        float dx = nx - gx;
        float dy = ny - gy;
        float dz = nz - gz;
        gx = nx;
        gy = ny;
        gz = nz;
        if (dx * dx + dy * dy + dz * dz > 0.0004f) {
            wake();
        }
    }

    public void setGravityScale(float scale) {
        float clamped = Math.max(0.0f, Math.min(2.5f, scale));
        if (Math.abs(clamped - gravityScale) > 0.001f) {
            gravityScale = clamped;
            wake();
        }
    }

    public void setRestitution(float bounce) {
        restitution = Math.max(0.15f, Math.min(0.98f, bounce));
        wake();
    }

    public void resetSandbox(int count) {
        benchmarkMode = false;
        benchmarkRunning = false;
        benchmarkElapsedSec = 0f;
        int clamped = Math.max(MIN_SPHERES, Math.min(MAX_SANDBOX_SPHERES, count));
        releaseGrab();
        bodyCount = 0;

        for (int i = 0; i < clamped; i++) {
            addSandboxSphereInternal(i);
        }
        wake();
    }

    /**
     * Launches the 100-Tiny-Ball Engine Stress Benchmark!
     */
    public void startBenchmark100() {
        startBenchmark(BENCHMARK_SPHERE_COUNT);
    }

    /**
     * Launches the 200-Tiny-Ball Extreme Engine Stress Benchmark!
     */
    public void startBenchmark200() {
        startBenchmark(BENCHMARK_200_COUNT);
    }

    /**
     * Launches a 100-ball (5x5x4) or 200-ball (5x8x5) 3D lattice stress benchmark and keeps
     * all spheres actively colliding across a 10-second telemetry profiling window.
     */
    public void startBenchmark(int requestedCount) {
        releaseGrab();
        boolean is200 = requestedCount >= BENCHMARK_200_COUNT;
        int targetCount = is200 ? BENCHMARK_200_COUNT : BENCHMARK_SPHERE_COUNT;
        benchmarkMode = true;
        benchmarkRunning = true;
        benchmarkElapsedSec = 0f;
        nextTurbulenceSec = 2.5f;
        bodyCount = 0;

        int cols = 5;
        int rows = is200 ? 8 : 5;
        int layers = is200 ? 5 : 4;
        float margin = is200 ? 0.18f : 0.24f;
        float baseR = is200 ? 0.108f : 0.142f;
        float stepR = is200 ? 0.0045f : 0.009f;
        // Co-prime stride mixes materials visually across the 3D volume
        int stride = is200 ? 53 : 37;

        float spanX = Math.max(0.6f, (boxHalfW - margin) * 2.0f);
        float spanY = Math.max(0.8f, (boxHalfH - margin) * 2.0f);
        float spanZ = Math.max(0.6f, (boxHalfD - margin) * 2.0f);

        int idx = 0;
        for (int lz = 0; lz < layers; lz++) {
            for (int ry = 0; ry < rows; ry++) {
                for (int cx = 0; cx < cols; cx++) {
                    int slot = (idx * stride) % targetCount;
                    int sx = slot % cols;
                    int sy = (slot / cols) % rows;
                    int sz = slot / (cols * rows);

                    float fx = (cols > 1) ? ((float) sx / (cols - 1) - 0.5f) : 0f;
                    float fy = (rows > 1) ? ((float) sy / (rows - 1) - 0.5f) : 0f;
                    float fz = (layers > 1) ? ((float) sz / (layers - 1) - 0.5f) : 0f;

                    float r = baseR + (idx % 4) * stepR;
                    float x = fx * spanX * 0.90f + (rng.nextFloat() - 0.5f) * 0.03f;
                    float y = fy * spanY * 0.90f + (rng.nextFloat() - 0.5f) * 0.03f;
                    float z = fz * spanZ * 0.88f + (rng.nextFloat() - 0.5f) * 0.03f;

                    int matBatch = (idx * TextureManager.MATERIAL_COUNT) / targetCount;
                    Body3D b = new Body3D(x, y, z, r, matBatch);
                    b.vx = -z * 3.8f + (rng.nextFloat() - 0.5f) * 4.5f;
                    b.vy = (rng.nextFloat() - 0.4f) * 5.2f;
                    b.vz =  x * 3.8f + (rng.nextFloat() - 0.5f) * 4.5f;
                    b.wx = (rng.nextFloat() - 0.5f) * 10.0f;
                    b.wy = (rng.nextFloat() - 0.5f) * 10.0f;
                    b.wz = (rng.nextFloat() - 0.5f) * 10.0f;
                    randomizeOrientation(b);
                    clampInsideBox(b);
                    bodies[bodyCount++] = b;
                    idx++;
                }
            }
        }
        wake();
    }

    public boolean addSphere() {
        if (benchmarkMode || bodyCount >= MAX_SANDBOX_SPHERES) {
            return false;
        }
        addSandboxSphereInternal(bodyCount);
        wake();
        return true;
    }

    public boolean removeSphere() {
        if (benchmarkMode || bodyCount <= MIN_SPHERES) {
            return false;
        }
        if (grabbedIndex == bodyCount - 1) {
            releaseGrab();
        }
        bodyCount--;
        bodies[bodyCount] = null;
        wake();
        return true;
    }

    private void addSandboxSphereInternal(int slot) {
        float[] radii = new float[]{0.42f, 0.39f, 0.37f, 0.43f, 0.40f};
        float r = radii[slot % radii.length];
        int material = slot % TextureManager.MATERIAL_COUNT;

        float angle = slot * 1.256637f + 0.35f;
        float ring = Math.min(boxHalfW, boxHalfH) * 0.46f;
        float sx = (float) Math.cos(angle) * ring * 0.85f;
        float sy = Math.min(boxHalfH - r - 0.15f, 0.4f + (slot % 3) * 0.55f);
        float sz = ((slot % 3) - 1) * (boxHalfD * 0.38f);

        Body3D b = new Body3D(sx, sy, sz, r, material);
        b.vx = (rng.nextFloat() - 0.5f) * 1.8f;
        b.vy = (rng.nextFloat() - 0.3f) * 1.2f;
        b.vz = (rng.nextFloat() - 0.5f) * 1.6f;
        b.wx = (rng.nextFloat() - 0.5f) * 3.0f;
        b.wy = (rng.nextFloat() - 0.5f) * 3.0f;
        b.wz = (rng.nextFloat() - 0.5f) * 3.0f;
        randomizeOrientation(b);

        clampInsideBox(b);
        bodies[bodyCount++] = b;
    }

    private void randomizeOrientation(Body3D b) {
        float qx = rng.nextFloat() - 0.5f;
        float qy = rng.nextFloat() - 0.5f;
        float qz = rng.nextFloat() - 0.5f;
        float qw = rng.nextFloat() + 0.5f;
        float invQ = 1.0f / (float) Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        b.qx = qx * invQ;
        b.qy = qy * invQ;
        b.qz = qz * invQ;
        b.qw = qw * invQ;
    }

    public void applyShakeImpulse(float strength) {
        float mag = Math.max(3.5f, Math.min(18.0f, strength));
        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            if (b.isGrabbed) continue;
            float rx = (rng.nextFloat() * 2f - 1f);
            float ry = (rng.nextFloat() * 2f - 0.55f);
            float rz = (rng.nextFloat() * 2f - 1f);
            float len = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (len < 0.001f) { ry = 1f; len = 1f; }
            float impulse = mag * (0.70f + rng.nextFloat() * 0.58f);
            b.vx += (rx / len) * impulse;
            b.vy += (ry / len) * impulse;
            b.vz += (rz / len) * impulse;

            b.wx += (rng.nextFloat() * 2f - 1f) * 11.0f;
            b.wy += (rng.nextFloat() * 2f - 1f) * 11.0f;
            b.wz += (rng.nextFloat() * 2f - 1f) * 11.0f;
        }
        wake();
    }

    public boolean onTouchDownRay(float ox, float oy, float oz, float dx, float dy, float dz) {
        wake();
        int bestIdx = -1;
        float bestT = Float.MAX_VALUE;

        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            float pickR = b.radius * (benchmarkMode ? 1.45f : 1.18f);
            float ocx = ox - b.x;
            float ocy = oy - b.y;
            float ocz = oz - b.z;
            float proj = ocx * dx + ocy * dy + ocz * dz;
            float c = ocx * ocx + ocy * ocy + ocz * ocz - pickR * pickR;
            float disc = proj * proj - c;
            if (disc >= 0f) {
                float t = -proj - (float) Math.sqrt(disc);
                if (t > 0f && t < bestT) {
                    bestT = t;
                    bestIdx = i;
                }
            }
        }

        if (bestIdx >= 0) {
            grabbedIndex = bestIdx;
            Body3D b = bodies[bestIdx];
            b.isGrabbed = true;
            grabPlaneZ = b.z;
            grabTargetX = b.x;
            grabTargetY = b.y;
            flickVx = 0f;
            flickVy = 0f;
            return true;
        } else {
            if (Math.abs(dz) > 1e-4f) {
                float t = (0f - oz) / dz;
                float hitX = ox + dx * t;
                float hitY = oy + dy * t;
                applyRadialWave(hitX, hitY, 0.25f);
            }
            return false;
        }
    }

    public void onTouchMoveRay(float ox, float oy, float oz, float dx, float dy, float dz) {
        if (grabbedIndex < 0 || grabbedIndex >= bodyCount) return;
        if (Math.abs(dz) < 1e-4f) return;

        float t = (grabPlaneZ - oz) / dz;
        Body3D b = bodies[grabbedIndex];
        float wx = ox + dx * t;
        float wy = oy + dy * t;

        float maxX = Math.max(0.05f, boxHalfW - b.radius);
        float maxY = Math.max(0.05f, boxHalfH - b.radius);
        grabTargetX = Math.max(-maxX, Math.min(maxX, wx));
        grabTargetY = Math.max(-maxY, Math.min(maxY, wy));
        wake();
    }

    public float releaseGrab() {
        float flickSpeed = 0f;
        if (grabbedIndex >= 0 && grabbedIndex < bodyCount) {
            Body3D b = bodies[grabbedIndex];
            b.isGrabbed = false;
            float maxFlick = 15.0f;
            b.vx = Math.max(-maxFlick, Math.min(maxFlick, flickVx));
            b.vy = Math.max(-maxFlick, Math.min(maxFlick, flickVy));
            flickSpeed = (float) Math.sqrt(b.vx * b.vx + b.vy * b.vy);
            b.vz += (rng.nextFloat() - 0.5f) * 2.2f;
            b.wx = -b.vy / Math.max(0.14f, b.radius);
            b.wy =  b.vx / Math.max(0.14f, b.radius);
        }
        grabbedIndex = -1;
        wake();
        return flickSpeed;
    }

    private void applyRadialWave(float cx, float cy, float cz) {
        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            float rx = b.x - cx;
            float ry = b.y - cy;
            float rz = b.z - cz;
            float distSq = rx * rx + ry * ry + rz * rz;
            float dist = (float) Math.sqrt(distSq + 0.12f);
            float falloff = Math.max(0.25f, 1.0f - dist / 4.2f);
            float strength = 7.5f * falloff;

            b.vx += (rx / dist) * strength;
            b.vy += (ry / dist) * strength;
            b.vz += (rz / dist) * strength * 0.8f;
            b.wx += (rng.nextFloat() - 0.5f) * 5.0f;
            b.wy += (rng.nextFloat() - 0.5f) * 5.0f;
        }
    }

    public void step(float rawDt) {
        frameWallImpact = 0f;
        frameSphereImpact = 0f;
        frameRollEnergy = 0f;

        if (sleeping) {
            lastPhysicsMs = 0f;
            lastCollisionChecks = 0;
            return;
        }

        long physStartNs = System.nanoTime();
        float dt = Math.min(0.033f, Math.max(0.001f, rawDt));

        // Drive benchmark clock & periodic turbulence pulses so all 100 balls stay maximally stressed
        if (benchmarkRunning) {
            benchmarkElapsedSec += dt;
            if (benchmarkElapsedSec >= nextTurbulenceSec && benchmarkElapsedSec < BENCHMARK_DURATION_SEC - 0.5f) {
                applyShakeImpulse(9.2f);
                nextTurbulenceSec += 2.5f;
            }
            if (benchmarkElapsedSec >= BENCHMARK_DURATION_SEC) {
                benchmarkElapsedSec = BENCHMARK_DURATION_SEC;
                benchmarkRunning = false;
            }
        }

        // Adaptive sub-stepping: 1 substep for 100-200 ball swarms at 60-120Hz (dt <= 18.5ms)
        // cuts 60Hz CPU physics in HALF while staying rock-solid; drops to 2 substeps only on slow frames.
        int subSteps;
        float subDamp;
        float angDamp;
        if (bodyCount > 24) {
            if (dt <= 0.0185f) {
                subSteps = 1;
                subDamp = 0.9960f;
                angDamp = 0.9820f;
            } else {
                subSteps = 2;
                subDamp = 0.9980f;
                angDamp = 0.9910f;
            }
        } else {
            subSteps = (dt <= 0.0105f) ? 2 : 3;
            subDamp = (subSteps == 2) ? 0.9980f : 0.99866f;
            angDamp = (subSteps == 2) ? 0.9910f : 0.9940f;
        }
        float subDt = dt / subSteps;

        float ax = gx * BASE_GRAVITY * gravityScale;
        float ay = gy * BASE_GRAVITY * gravityScale;
        float az = gz * BASE_GRAVITY * gravityScale;

        int totalChecks = 0;

        for (int s = 0; s < subSteps; s++) {
            // 1. Save pre-step positions, reset contact counts, & integrate linear motion
            for (int i = 0; i < bodyCount; i++) {
                Body3D b = bodies[i];
                b.prevX = b.x;
                b.prevY = b.y;
                b.prevZ = b.z;
                b.contactCount = 0;
                if (b.isGrabbed) {
                    float blend = 0.52f;
                    b.x += (grabTargetX - b.x) * blend;
                    b.y += (grabTargetY - b.y) * blend;
                    float instVx = (b.x - b.prevX) / subDt;
                    float instVy = (b.y - b.prevY) / subDt;
                    flickVx = flickVx * 0.55f + instVx * 0.45f;
                    flickVy = flickVy * 0.55f + instVy * 0.45f;
                    b.vx = flickVx * 0.45f;
                    b.vy = flickVy * 0.45f;
                    b.vz *= 0.85f;
                    b.wx = -b.vy / Math.max(0.14f, b.radius) * 0.65f;
                    b.wy =  b.vx / Math.max(0.14f, b.radius) * 0.65f;
                    b.highlight = Math.min(1.0f, b.highlight + subDt * 9.0f);
                } else {
                    b.vx = (b.vx + ax * subDt) * subDamp;
                    b.vy = (b.vy + ay * subDt) * subDamp;
                    b.vz = (b.vz + az * subDt) * subDamp;

                    b.x += b.vx * subDt;
                    b.y += b.vy * subDt;
                    b.z += b.vz * subDt;

                    b.wx *= angDamp;
                    b.wy *= angDamp;
                    b.wz *= angDamp;

                    if (b.highlight > 0f) {
                        b.highlight = Math.max(0f, b.highlight - subDt * 6.0f);
                    }
                }
            }

            // 2. Sphere-to-Sphere Collisions (O(N) 3D Spatial Grid broadphase when N > 16)
            if (bodyCount > 16) {
                totalChecks += resolveCollisionsSpatialGrid();
            } else {
                totalChecks += resolveCollisionsBruteForce();
            }

            // 3. 6-Wall Glass Box collisions + rolling friction coupling
            for (int i = 0; i < bodyCount; i++) {
                resolveWallCollisions(bodies[i]);
            }

            // 4. Update low-pass displacement velocity, apply contact spin lock, & integrate orientation:
            // Zero-mean pile jitter cancels out in smoothV (~0.00), while real rolling translation
            // (even at gentle phone tilt speeds!) passes through at 100% so rolling stays silky-smooth.
            float invSubDt = 1.0f / subDt;
            float smoothAlpha = Math.min(1.0f, subDt * 24.0f);
            for (int i = 0; i < bodyCount; i++) {
                Body3D b = bodies[i];
                float stepVx = (b.x - b.prevX) * invSubDt;
                float stepVy = (b.y - b.prevY) * invSubDt;
                float stepVz = (b.z - b.prevZ) * invSubDt;
                b.smoothVx += (stepVx - b.smoothVx) * smoothAlpha;
                b.smoothVy += (stepVy - b.smoothVy) * smoothAlpha;
                b.smoothVz += (stepVz - b.smoothVz) * smoothAlpha;

                if (!b.isGrabbed && b.contactCount > 0) {
                    float smoothLinSq = b.smoothSpeedSq();
                    if (smoothLinSq < 0.0064f) {
                        // Resting in contact (< 0.08 m/s net motion): brake spin smoothly to zero
                        float brake = (b.contactCount >= 2) ? 0.50f : 0.70f;
                        b.wx *= brake;
                        b.wy *= brake;
                        b.wz *= brake;
                        if (b.angularSpeedSq() < 0.08f) {
                            b.wx = 0f;
                            b.wy = 0f;
                            b.wz = 0f;
                        }
                    }
                }
                Quat.integrateAngularVelocity(b, subDt);
            }
        }

        lastCollisionChecks = totalChecks;
        lastSubSteps = subSteps;
        lastPhysicsMs = (System.nanoTime() - physStartNs) * 1e-6f;

        // 4. Automatic Zero-Power Idle Sleep (paused during active 10s benchmark)
        if (grabbedIndex >= 0 || benchmarkRunning) {
            idleAccumSec = 0f;
            return;
        }

        boolean anyMoving = false;
        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            if (b.linearSpeedSq() > SLEEP_LINEAR_SQ
                    || b.angularSpeedSq() > SLEEP_ANGULAR_SQ
                    || b.highlight > 0.01f) {
                anyMoving = true;
                break;
            }
        }

        if (anyMoving) {
            idleAccumSec = 0f;
        } else {
            idleAccumSec += dt;
            if (idleAccumSec >= SLEEP_DELAY_SEC) {
                for (int i = 0; i < bodyCount; i++) {
                    Body3D b = bodies[i];
                    b.vx = 0f; b.vy = 0f; b.vz = 0f;
                    b.smoothVx = 0f; b.smoothVy = 0f; b.smoothVz = 0f;
                    b.wx = 0f; b.wy = 0f; b.wz = 0f;
                    b.highlight = 0f;
                }
                sleeping = true;
            }
        }
    }

    private int resolveCollisionsBruteForce() {
        int checks = 0;
        for (int i = 0; i < bodyCount; i++) {
            Body3D a = bodies[i];
            for (int j = i + 1; j < bodyCount; j++) {
                checks++;
                resolveSpherePair(a, bodies[j]);
            }
        }
        return checks;
    }

    /**
     * L1-cache-hot symmetric forward-half active-cell spatial grid broadphase:
     * - Visits ONLY non-empty cells and 13 forward neighbors (every pair tested ONCE).
     * - Tests squared distance directly against contiguous primitive px/py/pz/pr arrays so 90%+
     *   of non-colliding pairs never chase a Body3D heap pointer or invoke resolveSpherePair!
     */
    private int resolveCollisionsSpatialGrid() {
        spatialGrid.rebuild(bodies, bodyCount, boxHalfW, boxHalfH, boxHalfD);
        int checks = 0;
        final int[] cellHead = spatialGrid.cellHead;
        final int[] nextBody = spatialGrid.nextBody;
        final float[] px = spatialGrid.px;
        final float[] py = spatialGrid.py;
        final float[] pz = spatialGrid.pz;
        final float[] pr = spatialGrid.pr;
        final int activeCount = spatialGrid.activeCellCount;
        final int gx = spatialGrid.gridX;
        final int gy = spatialGrid.gridY;
        final int gz = spatialGrid.gridZ;
        final int strideZ = spatialGrid.strideZ;

        for (int k = 0; k < activeCount; k++) {
            int cellIdx = spatialGrid.activeCellIdx[k];
            int cx = spatialGrid.activeCx[k];
            int cy = spatialGrid.activeCy[k];
            int cz = spatialGrid.activeCz[k];
            int headA = cellHead[cellIdx];

            // 1. Intra-cell pairs
            int i = headA;
            while (i != -1) {
                float ax = px[i];
                float ay = py[i];
                float az = pz[i];
                float ar = pr[i];
                int j = nextBody[i];
                while (j != -1) {
                    checks++;
                    float dx = px[j] - ax;
                    float dy = py[j] - ay;
                    float dz = pz[j] - az;
                    float minD = ar + pr[j];
                    float distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq < minD * minD) {
                        Body3D a = bodies[i];
                        Body3D b = bodies[j];
                        resolveSpherePair(a, b);
                        // Keep L1-hot positions in sync after positional correction
                        px[i] = ax = a.x;
                        py[i] = ay = a.y;
                        pz[i] = az = a.z;
                        px[j] = b.x;
                        py[j] = b.y;
                        pz[j] = b.z;
                    }
                    j = nextBody[j];
                }
                i = nextBody[i];
            }

            // 2. 13 strictly forward neighbor cells (symmetric -> zero duplicate pair checks!)
            for (int n = 0; n < 13; n++) {
                int nx = cx + SpatialGrid3D.FWD_DX[n];
                if (nx < 0 || nx >= gx) continue;
                int ny = cy + SpatialGrid3D.FWD_DY[n];
                if (ny < 0 || ny >= gy) continue;
                int nz = cz + SpatialGrid3D.FWD_DZ[n];
                if (nz >= gz) continue;

                int neighborHead = cellHead[nz * strideZ + ny * gx + nx];
                if (neighborHead == -1) continue;

                int bi = headA;
                while (bi != -1) {
                    float ax = px[bi];
                    float ay = py[bi];
                    float az = pz[bi];
                    float ar = pr[bi];
                    int bj = neighborHead;
                    while (bj != -1) {
                        checks++;
                        float dx = px[bj] - ax;
                        float dy = py[bj] - ay;
                        float dz = pz[bj] - az;
                        float minD = ar + pr[bj];
                        float distSq = dx * dx + dy * dy + dz * dz;
                        if (distSq < minD * minD) {
                            Body3D a = bodies[bi];
                            Body3D b = bodies[bj];
                            resolveSpherePair(a, b);
                            px[bi] = ax = a.x;
                            py[bi] = ay = a.y;
                            pz[bi] = az = a.z;
                            px[bj] = b.x;
                            py[bj] = b.y;
                            pz[bj] = b.z;
                        }
                        bj = nextBody[bj];
                    }
                    bi = nextBody[bi];
                }
            }
        }
        return checks;
    }

    private void resolveSpherePair(Body3D a, Body3D b) {
        float dx = b.x - a.x;
        float dy = b.y - a.y;
        float dz = b.z - a.z;
        float minDist = a.radius + b.radius;
        float distSq = dx * dx + dy * dy + dz * dz;

        if (distSq >= minDist * minDist) {
            return;
        }

        float dist = (float) Math.sqrt(distSq);
        float nx, ny, nz;
        if (dist < 1e-5f) {
            nx = 1f; ny = 0f; nz = 0f;
            dist = 0.001f;
        } else {
            float invD = 1.0f / dist;
            nx = dx * invD;
            ny = dy * invD;
            nz = dz * invD;
        }

        float invMassA = a.isGrabbed ? 0f : a.invMass;
        float invMassB = b.isGrabbed ? 0f : b.invMass;
        float invMassSum = invMassA + invMassB;
        if (invMassSum <= 0f) return;

        a.contactCount++;
        b.contactCount++;

        float penetration = minDist - dist;
        // 0.002f penetration slop eliminates micro-bounce oscillation in deep stacked piles
        float corrMag = Math.max(0f, penetration - 0.002f) * 0.78f / invMassSum;
        a.x -= nx * corrMag * invMassA;
        a.y -= ny * corrMag * invMassA;
        a.z -= nz * corrMag * invMassA;
        b.x += nx * corrMag * invMassB;
        b.y += ny * corrMag * invMassB;
        b.z += nz * corrMag * invMassB;

        float rvx = b.vx - a.vx;
        float rvy = b.vy - a.vy;
        float rvz = b.vz - a.vz;
        float velAlongNormal = rvx * nx + rvy * ny + rvz * nz;

        float jImpulse = 0f;
        if (velAlongNormal < 0f) {
            float clackSpeed = -velAlongNormal;
            if (clackSpeed > 0.45f) {
                float sizeWeight = Math.min(1.25f, (a.radius + b.radius) * 1.35f);
                float normImpact = ((clackSpeed - 0.40f) / 7.8f) * sizeWeight;
                if (normImpact > frameSphereImpact) {
                    frameSphereImpact = normImpact;
                    frameSphereMaterial = (a.mass >= b.mass) ? a.materialIndex : b.materialIndex;
                }
            }

            float e = (clackSpeed < 0.48f) ? 0.0f : restitution;
            jImpulse = -(1.0f + e) * velAlongNormal / invMassSum;

            float ix = jImpulse * nx;
            float iy = jImpulse * ny;
            float iz = jImpulse * nz;

            a.vx -= ix * invMassA;
            a.vy -= iy * invMassA;
            a.vz -= iz * invMassA;
            b.vx += ix * invMassB;
            b.vy += iy * invMassB;
            b.vz += iz * invMassB;
        }

        // Post-normal relative linear tangential velocity (raw for impacts, smoothed for rolling)
        rvx = b.vx - a.vx;
        rvy = b.vy - a.vy;
        rvz = b.vz - a.vz;
        float rvNorm = rvx * nx + rvy * ny + rvz * nz;
        float linTx = rvx - rvNorm * nx;
        float linTy = rvy - rvNorm * ny;
        float linTz = rvz - rvNorm * nz;
        float linTangSq = linTx * linTx + linTy * linTy + linTz * linTz;

        float sRvx = b.smoothVx - a.smoothVx;
        float sRvy = b.smoothVy - a.smoothVy;
        float sRvz = b.smoothVz - a.smoothVz;
        float sRvNorm = sRvx * nx + sRvy * ny + sRvz * nz;
        float sLinTx = sRvx - sRvNorm * nx;
        float sLinTy = sRvy - sRvNorm * ny;
        float sLinTz = sRvz - sRvNorm * nz;
        float sLinTangSq = sLinTx * sLinTx + sLinTy * sLinTy + sLinTz * sLinTz;

        float aSmoothSq = a.smoothSpeedSq();
        float bSmoothSq = b.smoothSpeedSq();

        boolean dynamicGlancingImpact = (jImpulse > 0f) && (-velAlongNormal > 0.45f) && (linTangSq > 0.12f);
        boolean activeRollingOverSphere = (sLinTangSq > 0.010f);

        if (dynamicGlancingImpact) {
            // Dynamic collision: Coulomb friction strictly bounded by real impact impulse jImpulse
            float tLen = (float) Math.sqrt(linTangSq);
            float invTLen = 1.0f / tLen;
            float tnx = linTx * invTLen;
            float tny = linTy * invTLen;
            float tnz = linTz * invTLen;

            float jt = -tLen / (invMassSum * 3.5f);
            float maxFriction = jImpulse * 0.22f;
            if (jt > maxFriction) jt = maxFriction;
            else if (jt < -maxFriction) jt = -maxFriction;

            float fx = jt * tnx;
            float fy = jt * tny;
            float fz = jt * tnz;

            a.vx -= fx * invMassA;
            a.vy -= fy * invMassA;
            a.vz -= fz * invMassA;
            b.vx += fx * invMassB;
            b.vy += fy * invMassB;
            b.vz += fz * invMassB;

            float nCrossFx = ny * fz - nz * fy;
            float nCrossFy = nz * fx - nx * fz;
            float nCrossFz = nx * fy - ny * fx;

            if (!a.isGrabbed) {
                float kA = 2.0f * invMassA / Math.max(0.14f, a.radius);
                a.wx -= nCrossFx * kA;
                a.wy -= nCrossFy * kA;
                a.wz -= nCrossFz * kA;
            }
            if (!b.isGrabbed) {
                float kB = 2.0f * invMassB / Math.max(0.14f, b.radius);
                b.wx -= nCrossFx * kB;
                b.wy -= nCrossFy * kB;
                b.wz -= nCrossFz * kB;
            }
        } else if (activeRollingOverSphere) {
            // Genuine rolling of one sphere over another (even at gentle tilt speeds!):
            // Couple exact no-slip rolling spin (n x sLinT)/r ONLY to spheres that are actually moving.
            float grip = 0.05f;
            float jLinX = -linTx * grip / invMassSum;
            float jLinY = -linTy * grip / invMassSum;
            float jLinZ = -linTz * grip / invMassSum;
            a.vx -= jLinX * invMassA;
            a.vy -= jLinY * invMassA;
            a.vz -= jLinZ * invMassA;
            b.vx += jLinX * invMassB;
            b.vy += jLinY * invMassB;
            b.vz += jLinZ * invMassB;

            float nCrossTx = ny * sLinTz - nz * sLinTy;
            float nCrossTy = nz * sLinTx - nx * sLinTz;
            float nCrossTz = nx * sLinTy - ny * sLinTx;
            float rollBlend = 0.30f;
            if (!b.isGrabbed && bSmoothSq > 0.008f) {
                float invRB = 1.0f / Math.max(0.14f, b.radius);
                b.wx += (nCrossTx * invRB - b.wx) * rollBlend;
                b.wy += (nCrossTy * invRB - b.wy) * rollBlend;
                b.wz += (nCrossTz * invRB - b.wz) * rollBlend;
            }
            if (!a.isGrabbed && aSmoothSq > 0.008f) {
                float invRA = 1.0f / Math.max(0.14f, a.radius);
                a.wx += (nCrossTx * invRA - a.wx) * rollBlend;
                a.wy += (nCrossTy * invRA - a.wy) * rollBlend;
                a.wz += (nCrossTz * invRA - a.wz) * rollBlend;
            }
        } else {
            // Zero relative tangent motion: either resting stacked balls OR two balls rolling together!
            // Apply linear static grip only when resting, and brake spin ONLY on spheres that are
            // genuinely stationary (smoothSpeedSq < 0.01f) so rolling clusters never lose their spin!
            if (linTangSq > 1e-6f && (aSmoothSq < 0.02f || bSmoothSq < 0.02f)) {
                float grip = (linTangSq < 0.12f) ? 0.42f : 0.20f;
                float jLinX = -linTx * grip / invMassSum;
                float jLinY = -linTy * grip / invMassSum;
                float jLinZ = -linTz * grip / invMassSum;
                a.vx -= jLinX * invMassA;
                a.vy -= jLinY * invMassA;
                a.vz -= jLinZ * invMassA;
                b.vx += jLinX * invMassB;
                b.vy += jLinY * invMassB;
                b.vz += jLinZ * invMassB;
            }

            if (!a.isGrabbed && aSmoothSq < 0.01f) {
                a.wx *= 0.62f;
                a.wy *= 0.62f;
                a.wz *= 0.62f;
                if (a.angularSpeedSq() < 0.10f) {
                    a.wx = 0f;
                    a.wy = 0f;
                    a.wz = 0f;
                }
            }
            if (!b.isGrabbed && bSmoothSq < 0.01f) {
                b.wx *= 0.62f;
                b.wy *= 0.62f;
                b.wz *= 0.62f;
                if (b.angularSpeedSq() < 0.10f) {
                    b.wx = 0f;
                    b.wy = 0f;
                    b.wz = 0f;
                }
            }
        }
    }

    private void resolveWallCollisions(Body3D b) {
        float limitX = Math.max(0.05f, boxHalfW - b.radius);
        float limitY = Math.max(0.05f, boxHalfH - b.radius);
        float limitZ = Math.max(0.05f, boxHalfD - b.radius);

        if (b.x < -limitX) { b.x = -limitX; bounceWall(b, 1f, 0f, 0f); }
        else if (b.x > limitX) { b.x = limitX; bounceWall(b, -1f, 0f, 0f); }

        if (b.y < -limitY) { b.y = -limitY; bounceWall(b, 0f, 1f, 0f); }
        else if (b.y > limitY) { b.y = limitY; bounceWall(b, 0f, -1f, 0f); }

        if (b.z < -limitZ) { b.z = -limitZ; bounceWall(b, 0f, 0f, 1f); }
        else if (b.z > limitZ) { b.z = limitZ; bounceWall(b, 0f, 0f, -1f); }
    }

    private void bounceWall(Body3D b, float nx, float ny, float nz) {
        b.contactCount++;
        float vn = b.vx * nx + b.vy * ny + b.vz * nz;
        if (vn < 0f) {
            float hitSpeed = -vn;
            if (hitSpeed > 0.42f) {
                float sizeWeight = Math.min(1.30f, b.radius * 2.75f);
                float normImpact = ((hitSpeed - 0.38f) / 8.2f) * sizeWeight;
                if (normImpact > frameWallImpact) {
                    frameWallImpact = normImpact;
                    frameWallMaterial = b.materialIndex;
                }
            }
            float e = (hitSpeed < 0.35f) ? 0.0f : restitution;
            float delta = -(1.0f + e) * vn;
            b.vx += nx * delta;
            b.vy += ny * delta;
            b.vz += nz * delta;
        }

        float vnAfter = b.vx * nx + b.vy * ny + b.vz * nz;
        float tvx = b.vx - vnAfter * nx;
        float tvy = b.vy - vnAfter * ny;
        float tvz = b.vz - vnAfter * nz;

        // Subtle glass rolling texture energy when sphere rolls smoothly along a wall/floor
        float tangSpeedSq = tvx * tvx + tvy * tvy + tvz * tvz;
        if (tangSpeedSq > 0.36f && Math.abs(vn) < 0.9f) {
            float roll = (float) Math.sqrt(tangSpeedSq) / 6.5f;
            if (roll > frameRollEnergy) {
                frameRollEnergy = roll;
            }
        }

        // Project smoothed displacement velocity onto the wall tangent:
        // Zero-mean pile jitter cancels to 0, while real rolling (even gentle tilt!) rolls 1:1.
        float svn = b.smoothVx * nx + b.smoothVy * ny + b.smoothVz * nz;
        float stvx = b.smoothVx - svn * nx;
        float stvy = b.smoothVy - svn * ny;
        float stvz = b.smoothVz - svn * nz;
        float smoothTangSq = stvx * stvx + stvy * stvy + stvz * stvz;

        if (smoothTangSq < 0.0064f) {
            // Truly stationary against wall/floor: brake micro-jitter slide & spin cleanly
            float staticDamp = (tangSpeedSq < 0.04f) ? 0.78f : 0.96f;
            b.vx = vnAfter * nx + tvx * staticDamp;
            b.vy = vnAfter * ny + tvy * staticDamp;
            b.vz = vnAfter * nz + tvz * staticDamp;
            b.wx *= 0.65f;
            b.wy *= 0.65f;
            b.wz *= 0.65f;
            if (b.angularSpeedSq() < 0.08f) {
                b.wx = 0f;
                b.wy = 0f;
                b.wz = 0f;
            }
        } else {
            float wallFriction = 0.988f;
            b.vx = vnAfter * nx + tvx * wallFriction;
            b.vy = vnAfter * ny + tvy * wallFriction;
            b.vz = vnAfter * nz + tvz * wallFriction;

            float invR = 1.0f / Math.max(0.14f, b.radius);
            float targetWx = (ny * stvz - nz * stvy) * invR;
            float targetWy = (nz * stvx - nx * stvz) * invR;
            float targetWz = (nx * stvy - ny * stvx) * invR;

            float rollCouple = 0.42f;
            b.wx += (targetWx - b.wx) * rollCouple;
            b.wy += (targetWy - b.wy) * rollCouple;
            b.wz += (targetWz - b.wz) * rollCouple;
        }
    }

    private void clampInsideBox(Body3D b) {
        float lx = Math.max(0.05f, boxHalfW - b.radius);
        float ly = Math.max(0.05f, boxHalfH - b.radius);
        float lz = Math.max(0.05f, boxHalfD - b.radius);
        b.x = Math.max(-lx, Math.min(lx, b.x));
        b.y = Math.max(-ly, Math.min(ly, b.y));
        b.z = Math.max(-lz, Math.min(lz, b.z));
    }
}
