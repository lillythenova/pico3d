package com.example.engine;

import java.util.Random;

/**
 * Pure-Java 3D rigid-sphere Newtonian physics engine inside an enclosed 3D glass chamber.
 *
 * Realistic mechanics (zero-allocation, launcher-cool CPU):
 * - Real per-material density, solid-sphere moment of inertia (I = 2/5 m r^2), static/kinetic
 *   Coulomb friction, material-specific restitution, and rolling/spin-twist resistance.
 * - Hero Sandbox (1..24 spheres): 6-iteration Projected Gauss-Seidel Sequential Impulse solver
 *   with accumulated normal & Coulomb friction cone clamping, true contact-point velocity
 *   (v + w x r) giving exact (5/7) g sin(theta) no-slip rolling, backspin/topspin English
 *   wall kicks, gear-meshing spin transfer, and Newton's-cradle momentum chains.
 * - Split-impulse positional projection (zero phantom bounce energy in resting stacks).
 * - Smooth C1 velocity-dependent restitution ramp for realistic accelerating micro-bounces.
 * - Real directional phone inertial forces (d'Alembert acceleration), aerodynamic drag + subtle
 *   Magnus spin curve, and mass-weighted off-center spring-damper touch grab.
 * - Hyper-Swarm (100-200 spheres): L1-hot 3D Uniform Spatial Grid broadphase with the exact same
 *   true contact-point Coulomb friction & material properties at 120 FPS.
 * - Automatic kinetic Idle Sleep for 30Hz LTPO / 15Hz sensor launcher battery life.
 */
public final class PhysicsWorld {

    public static final int DEFAULT_SPHERE_COUNT = 5;
    public static final int MIN_SPHERES = 1;
    public static final int MAX_SANDBOX_SPHERES = 250;
    public static final int BENCHMARK_SPHERE_COUNT = 100;
    public static final int BENCHMARK_200_COUNT = 200;
    public static final int MAX_CAPACITY = 250;

    public static final float BENCHMARK_DURATION_SEC = 10.0f;

    // Physical constants
    private static final float BASE_GRAVITY = 16.2f;
    private static final float GLASS_RESTITUTION_FACTOR = 0.96f;
    private static final float GLASS_STATIC_FRICTION = 0.34f;
    private static final float GLASS_KINETIC_FRICTION = 0.24f;
    private static final float GLASS_ROLLING_MULT = 1.05f;
    private static final float TWIST_FRICTION_RATIO = 0.10f;
    private static final float CONTACT_SKIN = 0.0035f;
    private static final float PENETRATION_SLOP = 0.0015f;
    private static final float AIR_DRAG_COEFF = 0.018f;
    private static final float MAGNUS_COEFF = 0.022f;

    private static final float SLEEP_LINEAR_SQ = 0.0040f;
    private static final float SLEEP_ANGULAR_SQ = 0.016f;
    private static final float SLEEP_DELAY_SEC = 0.45f;

    // Worst-case contacts for the 24-body PGS tier: every sphere pair plus up to three
    // chamber-wall contacts per sphere. Keep headroom so dense piles never drop contacts.
    private static final int MAX_HERO_CONTACTS = (24 * 23 / 2) + (24 * 3);
    private static final int HERO_SOLVER_ITERS = 6;
    private static final int HERO_POS_ITERS = 3;

    private final int[] cIdxA = new int[MAX_HERO_CONTACTS]; // -1 = glass chamber wall
    private final int[] cIdxB = new int[MAX_HERO_CONTACTS];
    private final float[] cNx = new float[MAX_HERO_CONTACTS];
    private final float[] cNy = new float[MAX_HERO_CONTACTS];
    private final float[] cNz = new float[MAX_HERO_CONTACTS];
    private final float[] cBounceBias = new float[MAX_HERO_CONTACTS];
    private final float[] cPairE = new float[MAX_HERO_CONTACTS];
    private final float[] cMuS = new float[MAX_HERO_CONTACTS];
    private final float[] cMuK = new float[MAX_HERO_CONTACTS];
    private final float[] cRollRes = new float[MAX_HERO_CONTACTS];
    private final float[] cEffN = new float[MAX_HERO_CONTACTS];
    private final float[] cEffT = new float[MAX_HERO_CONTACTS];
    private final float[] cAccJn = new float[MAX_HERO_CONTACTS];
    private final float[] cAccJtx = new float[MAX_HERO_CONTACTS];
    private final float[] cAccJty = new float[MAX_HERO_CONTACTS];
    private final float[] cAccJtz = new float[MAX_HERO_CONTACTS];
    private int contactPoolCount = 0;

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

    // Real directional phone inertial acceleration (d'Alembert -a_phone, decays smoothly)
    private float inertialAx = 0.0f;
    private float inertialAy = 0.0f;
    private float inertialAz = 0.0f;

    // Live tunable parameters
    public float gravityScale = 1.0f;
    public float restitution = 0.76f;
    public float airDamping = 0.996f;
    private float sandboxRadiusScale = 1.0f;

    // Physical spring-damper touch grab state (with off-center local grab lever arm)
    private int grabbedIndex = -1;
    private float grabPlaneZ = 0f;
    private float grabTargetX = 0f;
    private float grabTargetY = 0f;
    private float grabLocalRx = 0f;
    private float grabLocalRy = 0f;
    private float grabLocalRz = 0f;
    private final float[] grabScratch = new float[3];

    // Kinetic sleep state (drives 30Hz LTPO / 15Hz sensor launcher idle mode)
    private boolean sleeping = false;
    private float idleAccumSec = 0f;

    // 100/200-Ball Stress Benchmark state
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

    /**
     * Applies real directional inertial acceleration (-a_phone in world units/s^2) from phone
     * nudges, lifts, drops, and wrist flicks. Decays smoothly back to zero between sensor packets.
     */
    public void setInertialAccel(float ax, float ay, float az) {
        float magSq = ax * ax + ay * ay + az * az;
        float maxA = 28.0f;
        if (magSq > maxA * maxA) {
            float scale = maxA / (float) Math.sqrt(magSq);
            ax *= scale;
            ay *= scale;
            az *= scale;
        }
        inertialAx = ax;
        inertialAy = ay;
        inertialAz = az;
        if (magSq > 0.25f) {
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

    public void setSandboxRadiusScale(float scale) {
        this.sandboxRadiusScale = Math.max(0.45f, Math.min(1.2f, scale));
    }

    public void resetSandbox(int count) {
        benchmarkMode = false;
        benchmarkRunning = false;
        benchmarkElapsedSec = 0f;
        inertialAx = 0f;
        inertialAy = 0f;
        inertialAz = 0f;
        int clamped = Math.max(MIN_SPHERES, Math.min(MAX_SANDBOX_SPHERES, count));
        releaseGrab();
        bodyCount = 0;

        for (int i = 0; i < clamped; i++) {
            addSandboxSphereInternal(i);
        }
        wake();
    }

    public void startBenchmark100() {
        startBenchmark(BENCHMARK_SPHERE_COUNT);
    }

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

    public int addSpheres(int count) {
        if (benchmarkMode || count <= 0) return 0;
        int added = 0;
        while (added < count && bodyCount < MAX_SANDBOX_SPHERES) {
            addSandboxSphereInternal(bodyCount);
            added++;
        }
        if (added > 0) wake();
        return added;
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
        float r = radii[slot % radii.length] * sandboxRadiusScale;
        int material = slot % TextureManager.MATERIAL_COUNT;

        float angle = slot * 2.399963f + 0.35f; // Golden-angle spiral spread for clean 250-orb distribution
        float ring = Math.min(boxHalfW, boxHalfH) * (0.28f + 0.56f * ((slot % 7) / 6.0f));
        float sx = (float) Math.cos(angle) * ring * 0.85f;
        float sy = Math.min(boxHalfH - r - 0.12f, 0.25f + (slot % 4) * 0.48f);
        float sz = (((slot % 5) - 2) * 0.42f) * boxHalfD;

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
            float impulse = mag * (0.72f + rng.nextFloat() * 0.52f);
            b.vx += (rx / len) * impulse;
            b.vy += (ry / len) * impulse;
            b.vz += (rz / len) * impulse;

            b.wx += (rng.nextFloat() * 2f - 1f) * 9.0f;
            b.wy += (rng.nextFloat() * 2f - 1f) * 9.0f;
            b.wz += (rng.nextFloat() * 2f - 1f) * 9.0f;
        }
        wake();
    }

    /**
     * Applies a physically directional inertial shake along (dirX, dirY, dirZ) (opposite phone
     * jerk direction) blended with natural 3D tumble scatter so hardware shakes feel anchored to
     * real-world motion instead of random explosions.
     */
    public void applyDirectionalShakeImpulse(float dirX, float dirY, float dirZ, float strength) {
        float dLen = (float) Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (dLen < 0.01f) {
            applyShakeImpulse(strength);
            return;
        }
        float nx = dirX / dLen;
        float ny = dirY / dLen;
        float nz = dirZ / dLen;
        float mag = Math.max(3.5f, Math.min(16.5f, strength));

        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            if (b.isGrabbed) continue;
            // Inertial delta-v is uniform in an ideal frame; slight per-sphere scatter from box bounce
            float sx = nx * 0.78f + (rng.nextFloat() * 2f - 1f) * 0.34f;
            float sy = ny * 0.78f + (rng.nextFloat() * 2f - 0.65f) * 0.34f;
            float sz = nz * 0.78f + (rng.nextFloat() * 2f - 1f) * 0.34f;
            float sLen = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (sLen < 0.001f) sLen = 1f;
            float dv = mag * (0.82f + rng.nextFloat() * 0.34f);
            b.vx += (sx / sLen) * dv;
            b.vy += (sy / sLen) * dv;
            b.vz += (sz / sLen) * dv;

            b.wx += (rng.nextFloat() * 2f - 1f) * 6.5f;
            b.wy += (rng.nextFloat() * 2f - 1f) * 6.5f;
            b.wz += (rng.nextFloat() * 2f - 1f) * 6.5f;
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

            // Compute exact surface grab lever arm so off-center drags twist & spin the sphere naturally
            float hitX = ox + dx * bestT;
            float hitY = oy + dy * bestT;
            float hitZ = oz + dz * bestT;
            float rx = (hitX - b.x) * 0.65f;
            float ry = (hitY - b.y) * 0.65f;
            float rz = (hitZ - b.z) * 0.65f;
            float rLenSq = rx * rx + ry * ry + rz * rz;
            float maxR = b.radius * 0.72f;
            if (rLenSq > maxR * maxR) {
                float s = maxR / (float) Math.sqrt(rLenSq);
                rx *= s; ry *= s; rz *= s;
            }
            Quat.rotateVectorInverse(b.qx, b.qy, b.qz, b.qw, rx, ry, rz, grabScratch);
            grabLocalRx = grabScratch[0];
            grabLocalRy = grabScratch[1];
            grabLocalRz = grabScratch[2];

            grabPlaneZ = b.z + rz;
            grabTargetX = b.x + rx;
            grabTargetY = b.y + ry;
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

        float maxX = Math.max(0.05f, boxHalfW - b.radius * 0.5f);
        float maxY = Math.max(0.05f, boxHalfH - b.radius * 0.5f);
        grabTargetX = Math.max(-maxX, Math.min(maxX, wx));
        grabTargetY = Math.max(-maxY, Math.min(maxY, wy));
        wake();
    }

    public float releaseGrab() {
        float flickSpeed = 0f;
        if (grabbedIndex >= 0 && grabbedIndex < bodyCount) {
            Body3D b = bodies[grabbedIndex];
            b.isGrabbed = false;
            float maxFlick = 15.5f;
            float speedSq = b.linearSpeedSq();
            if (speedSq > maxFlick * maxFlick) {
                float s = maxFlick / (float) Math.sqrt(speedSq);
                b.vx *= s;
                b.vy *= s;
                b.vz *= s;
                flickSpeed = maxFlick;
            } else {
                flickSpeed = (float) Math.sqrt(speedSq);
            }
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
            float dist = (float) Math.sqrt(distSq + 0.14f);
            float falloff = Math.max(0.20f, 1.0f - dist / 4.2f);
            // Real impulse divided by sqrt(mass) so light wood jumps further than heavy copper!
            float massScale = Math.max(0.42f, Math.min(1.55f, 0.85f / (float) Math.sqrt(b.mass)));
            float strength = 6.8f * falloff * massScale;

            b.vx += (rx / dist) * strength;
            b.vy += (ry / dist) * strength;
            b.vz += (rz / dist) * strength * 0.8f;
            b.wx += (rng.nextFloat() - 0.5f) * 4.0f * massScale;
            b.wy += (rng.nextFloat() - 0.5f) * 4.0f * massScale;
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

        // Drive benchmark clock & periodic turbulence pulses so all 100/200 balls stay stressed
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

        // Match the renderer's 12-sphere Hero/Swarm boundary so larger scenes use the
        // spatial-grid broadphase instead of the quadratic all-pairs PGS collector.
        boolean isSwarm = bodyCount > 12;
        int subSteps;
        if (isSwarm) {
            subSteps = (dt <= 0.0185f) ? 1 : 2;
        } else {
            subSteps = (dt <= 0.0105f) ? 2 : 3;
        }
        float subDt = dt / subSteps;
        float invSubDt = 1.0f / subDt;
        float smoothAlpha = Math.min(1.0f, subDt * 24.0f);

        float baseAx = gx * BASE_GRAVITY * gravityScale;
        float baseAy = gy * BASE_GRAVITY * gravityScale;
        float baseAz = gz * BASE_GRAVITY * gravityScale;

        int totalChecks = 0;

        for (int s = 0; s < subSteps; s++) {
            float ax = baseAx + inertialAx;
            float ay = baseAy + inertialAy;
            float az = baseAz + inertialAz;

            // 1. Save pre-step positions & integrate external forces (gravity + inertia + aero + spring grab)
            for (int i = 0; i < bodyCount; i++) {
                Body3D b = bodies[i];
                b.prevX = b.x;
                b.prevY = b.y;
                b.prevZ = b.z;
                b.contactCount = 0;

                if (b.isGrabbed) {
                    applySpringGrabForce(b, subDt);
                    b.highlight = Math.min(1.0f, b.highlight + subDt * 9.0f);
                } else {
                    // Gravity + real phone inertial acceleration
                    b.vx += ax * subDt;
                    b.vy += ay * subDt;
                    b.vz += az * subDt;

                    // Quadratic aerodynamic drag + subtle Magnus spin-curve force (mass-aware!)
                    float vSq = b.linearSpeedSq();
                    if (vSq > 0.04f) {
                        float vMag = (float) Math.sqrt(vSq);
                        float areaFactor = b.radius * b.radius * b.invMass;
                        float dragScale = Math.min(0.25f, AIR_DRAG_COEFF * areaFactor * vMag * subDt);
                        b.vx -= b.vx * dragScale;
                        b.vy -= b.vy * dragScale;
                        b.vz -= b.vz * dragScale;

                        // Magnus lift: F_m ~ r^3 * (w x v), gentle enough to curve spun balls naturally
                        if (!isSwarm && b.angularSpeedSq() > 4.0f) {
                            float mx = b.wy * b.vz - b.wz * b.vy;
                            float my = b.wz * b.vx - b.wx * b.vz;
                            float mz = b.wx * b.vy - b.wy * b.vx;
                            float mK = Math.min(0.06f, MAGNUS_COEFF * b.radius * areaFactor * subDt);
                            b.vx += mx * mK;
                            b.vy += my * mK;
                            b.vz += mz * mK;
                        }
                    }

                    // Gentle aerodynamic rotational drag in free air (slightly higher in dense 100/200-ball swarms)
                    if (isSwarm) {
                        b.vx *= 0.9975f;
                        b.vy *= 0.9975f;
                        b.vz *= 0.9975f;
                    }
                    float angAirDrag = isSwarm
                            ? 0.984f
                            : Math.max(0.96f, 1.0f - (0.28f * b.radius * b.radius * b.invMass + 0.12f) * subDt);
                    b.wx *= angAirDrag;
                    b.wy *= angAirDrag;
                    b.wz *= angAirDrag;

                    if (b.highlight > 0f) {
                        b.highlight = Math.max(0f, b.highlight - subDt * 6.0f);
                    }
                }

                // Semi-implicit Euler position prediction
                b.x += b.vx * subDt;
                b.y += b.vy * subDt;
                b.z += b.vz * subDt;
            }

            // 2. Solve contacts
            if (isSwarm) {
                totalChecks += resolveCollisionsSpatialGrid();
                for (int i = 0; i < bodyCount; i++) {
                    resolveWallCollisionsDirect(bodies[i]);
                }
            } else {
                totalChecks += solveHeroContactsPgs();
            }

            // 3. Update low-pass displacement velocity, static micro-rest lock, & exact SO(3) quaternion integration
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
                    if (isSwarm && b.contactCount >= 2 && smoothLinSq < 0.045f) {
                        // Deep 100/200-ball heap: damp single-pass multi-contact micro-oscillation smoothly
                        b.vx *= 0.85f;
                        b.vy *= 0.85f;
                        b.vz *= 0.85f;
                    }
                    // Only brake spin when genuinely stationary (never brake an active incline takeoff!)
                    float spinBrakeThresh = isSwarm ? 0.0140f : 0.0030f;
                    if (smoothLinSq < spinBrakeThresh && (isSwarm || b.linearSpeedSq() < 0.012f)) {
                        float brake = (b.contactCount >= 2) ? 0.42f : 0.72f;
                        b.wx *= brake;
                        b.wy *= brake;
                        b.wz *= brake;
                        if (b.angularSpeedSq() < 0.055f) {
                            b.wx = 0f;
                            b.wy = 0f;
                            b.wz = 0f;
                        }
                    }
                }
                Quat.integrateAngularVelocity(b, subDt);
            }

            // Exponentially decay transient phone inertial acceleration (~80ms half-life)
            float decay = Math.max(0f, 1.0f - subDt * 12.0f);
            inertialAx *= decay;
            inertialAy *= decay;
            inertialAz *= decay;
            if (inertialAx * inertialAx + inertialAy * inertialAy + inertialAz * inertialAz < 0.002f) {
                inertialAx = 0f;
                inertialAy = 0f;
                inertialAz = 0f;
            }
        }

        lastCollisionChecks = totalChecks;
        lastSubSteps = subSteps;
        lastPhysicsMs = (System.nanoTime() - physStartNs) * 1e-6f;

        // 4. Automatic Zero-Power Idle Sleep (paused during grab or active 10s benchmark)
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

    /**
     * Critically-damped physical spring-damper grab tether with mass-aware feel and real
     * off-center lever arm torque (heavy Copper feels weightier than light Walnut Wood!).
     */
    private void applySpringGrabForce(Body3D b, float subDt) {
        Quat.rotateVector(b.qx, b.qy, b.qz, b.qw, grabLocalRx, grabLocalRy, grabLocalRz, grabScratch);
        float rx = grabScratch[0];
        float ry = grabScratch[1];
        float rz = grabScratch[2];

        float anchorX = b.x + rx;
        float anchorY = b.y + ry;
        float anchorZ = b.z + rz;

        float errX = grabTargetX - anchorX;
        float errY = grabTargetY - anchorY;
        float errZ = grabPlaneZ - anchorZ;

        // Velocity of the surface anchor point: v + w x r
        float vax = b.vx + (b.wy * rz - b.wz * ry);
        float vay = b.vy + (b.wz * rx - b.wx * rz);
        float vaz = b.vz + (b.wx * ry - b.wy * rx);

        // Natural frequency slightly lower for heavier materials so Copper feels palpably dense
        float weightFactor = Math.max(0.76f, Math.min(1.18f, (float) Math.pow(0.75f / b.mass, 0.14)));
        float omega = 27.0f * weightFactor;
        float kp = omega * omega;
        float kd = 2.0f * 0.92f * omega; // near-critically damped

        float accX = kp * errX - kd * vax;
        float accY = kp * errY - kd * vay;
        float accZ = kp * errZ - kd * vaz;

        // Clamp peak tether acceleration for rock-solid corner stability
        float accSq = accX * accX + accY * accY + accZ * accZ;
        float maxAcc = 320.0f;
        if (accSq > maxAcc * maxAcc) {
            float s = maxAcc / (float) Math.sqrt(accSq);
            accX *= s; accY *= s; accZ *= s;
        }

        b.vx += accX * subDt;
        b.vy += accY * subDt;
        b.vz += accZ * subDt;

        // Off-center torque: tau = r x F = m * (r x acc) => dw = (r x acc) * m * invInertia * subDt
        float tx = ry * accZ - rz * accY;
        float ty = rz * accX - rx * accZ;
        float tz = rx * accY - ry * accX;
        float angGain = b.mass * b.invInertia * subDt * 0.45f;
        b.wx = (b.wx + tx * angGain) * 0.94f;
        b.wy = (b.wy + ty * angGain) * 0.94f;
        b.wz = (b.wz + tz * angGain) * 0.94f;
    }

    // =========================================================================
    // HERO SANDBOX: ITERATIVE SEQUENTIAL IMPULSE (PGS) RIGID-BODY SOLVER
    // =========================================================================

    private int solveHeroContactsPgs() {
        contactPoolCount = 0;
        int checks = 0;

        // 1. Collect all sphere-sphere contacts (with tiny CONTACT_SKIN for Newton's cradle chains!)
        for (int i = 0; i < bodyCount; i++) {
            Body3D a = bodies[i];
            for (int j = i + 1; j < bodyCount; j++) {
                checks++;
                Body3D b = bodies[j];
                float dx = b.x - a.x;
                float dy = b.y - a.y;
                float dz = b.z - a.z;
                float minDist = a.radius + b.radius;
                float detectDist = minDist + CONTACT_SKIN;
                float distSq = dx * dx + dy * dy + dz * dz;
                if (distSq >= detectDist * detectDist) continue;

                float dist = (float) Math.sqrt(distSq);
                float nx, ny, nz;
                if (dist < 1e-5f) {
                    nx = 1f; ny = 0f; nz = 0f;
                } else {
                    float invD = 1.0f / dist;
                    nx = dx * invD;
                    ny = dy * invD;
                    nz = dz * invD;
                }

                a.contactCount++;
                b.contactCount++;
                addSphereContactToPool(i, j, a, b, nx, ny, nz);
            }
        }

        // 2. Collect all 6-wall glass chamber contacts
        for (int i = 0; i < bodyCount; i++) {
            Body3D b = bodies[i];
            float limX = Math.max(0.05f, boxHalfW - b.radius);
            float limY = Math.max(0.05f, boxHalfH - b.radius);
            float limZ = Math.max(0.05f, boxHalfD - b.radius);

            if (b.x <= -limX + CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b,  1f,  0f,  0f); }
            else if (b.x >= limX - CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b, -1f,  0f,  0f); }

            if (b.y <= -limY + CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b,  0f,  1f,  0f); }
            else if (b.y >= limY - CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b,  0f, -1f,  0f); }

            if (b.z <= -limZ + CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b,  0f,  0f,  1f); }
            else if (b.z >= limZ - CONTACT_SKIN) { b.contactCount++; addWallContactToPool(i, b,  0f,  0f, -1f); }
        }

        // 3. Projected Gauss-Seidel Sequential Impulse velocity iterations
        for (int iter = 0; iter < HERO_SOLVER_ITERS; iter++) {
            for (int k = 0; k < contactPoolCount; k++) {
                solveContactVelocityPgs(k);
            }
        }

        // 4. Rolling resistance & spin-twist (drilling) friction proportional to real solved normal load
        for (int k = 0; k < contactPoolCount; k++) {
            float jn = cAccJn[k];
            if (jn <= 1e-6f) continue;
            applyRollingAndTwistFriction(k, jn);
        }

        // 5. Split-Impulse Positional Projection (zero velocity bounce injection into resting piles!)
        for (int pIter = 0; pIter < HERO_POS_ITERS; pIter++) {
            for (int i = 0; i < bodyCount; i++) {
                Body3D a = bodies[i];
                for (int j = i + 1; j < bodyCount; j++) {
                    Body3D b = bodies[j];
                    float dx = b.x - a.x;
                    float dy = b.y - a.y;
                    float dz = b.z - a.z;
                    float minDist = a.radius + b.radius;
                    float distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq >= minDist * minDist) continue;

                    float dist = (float) Math.sqrt(distSq);
                    float nx, ny, nz;
                    if (dist < 1e-5f) {
                        nx = 1f; ny = 0f; nz = 0f; dist = 0.001f;
                    } else {
                        float invD = 1.0f / dist;
                        nx = dx * invD; ny = dy * invD; nz = dz * invD;
                    }
                    float pen = minDist - dist;
                    float corr = Math.max(0f, pen - PENETRATION_SLOP) * 0.75f / (a.invMass + b.invMass);
                    a.x -= nx * corr * a.invMass;
                    a.y -= ny * corr * a.invMass;
                    a.z -= nz * corr * a.invMass;
                    b.x += nx * corr * b.invMass;
                    b.y += ny * corr * b.invMass;
                    b.z += nz * corr * b.invMass;
                }
            }
            for (int i = 0; i < bodyCount; i++) {
                clampInsideBox(bodies[i]);
            }
        }

        return checks;
    }

    private void addSphereContactToPool(int idxA, int idxB, Body3D a, Body3D b, float nx, float ny, float nz) {
        if (contactPoolCount >= MAX_HERO_CONTACTS) return;
        int k = contactPoolCount++;
        float invMassSum = a.invMass + b.invMass;
        float effN = 1.0f / invMassSum;
        // Exact solid-sphere combined tangential mass: 1 / ((7/2) * (invMassA + invMassB))
        float effT = (2.0f / 7.0f) * effN;

        float rvx = b.vx - a.vx;
        float rvy = b.vy - a.vy;
        float rvz = b.vz - a.vz;
        float vn0 = rvx * nx + rvy * ny + rvz * nz;

        float pairE = Math.min(0.95f, restitution * (float) Math.sqrt(a.restitutionFactor * b.restitutionFactor));
        float bounceBias = 0f;
        if (vn0 < 0f) {
            float approach = -vn0;
            float e = smoothRestitution(approach, pairE);
            bounceBias = e * vn0; // negative => target rebound speed = -e * vn0

            // Momentum-weighted clack haptic (heavy Copper hits feel weightier than light Wood!)
            if (approach > 0.42f) {
                float impulseNorm = (approach * effN * 2.2f);
                float normImpact = Math.min(1.25f, ((approach - 0.36f) / 7.2f) * (0.65f + impulseNorm * 0.42f));
                if (normImpact > frameSphereImpact) {
                    frameSphereImpact = normImpact;
                    frameSphereMaterial = (a.mass >= b.mass) ? a.materialIndex : b.materialIndex;
                }
            }
        }

        cIdxA[k] = idxA;
        cIdxB[k] = idxB;
        cNx[k] = nx;
        cNy[k] = ny;
        cNz[k] = nz;
        cBounceBias[k] = bounceBias;
        cPairE[k] = pairE;
        cMuS[k] = (float) Math.sqrt(a.staticFriction * b.staticFriction);
        cMuK[k] = (float) Math.sqrt(a.kineticFriction * b.kineticFriction);
        cRollRes[k] = 0.5f * (a.rollingResistance + b.rollingResistance) * GLASS_ROLLING_MULT;
        cEffN[k] = effN;
        cEffT[k] = effT;
        cAccJn[k] = 0f;
        cAccJtx[k] = 0f;
        cAccJty[k] = 0f;
        cAccJtz[k] = 0f;
    }

    private void addWallContactToPool(int idxB, Body3D b, float nx, float ny, float nz) {
        if (contactPoolCount >= MAX_HERO_CONTACTS) return;
        int k = contactPoolCount++;
        float effN = b.mass;
        float effT = (2.0f / 7.0f) * b.mass;

        float vn0 = b.vx * nx + b.vy * ny + b.vz * nz;
        float pairE = Math.min(0.94f, restitution * (float) Math.sqrt(b.restitutionFactor * GLASS_RESTITUTION_FACTOR));
        float bounceBias = 0f;
        if (vn0 < 0f) {
            float approach = -vn0;
            float e = smoothRestitution(approach, pairE);
            bounceBias = e * vn0;

            if (approach > 0.38f) {
                float massWeight = Math.min(1.35f, 0.62f + (float) Math.sqrt(b.mass) * 0.48f);
                float normImpact = ((approach - 0.34f) / 7.8f) * massWeight;
                if (normImpact > frameWallImpact) {
                    frameWallImpact = normImpact;
                    frameWallMaterial = b.materialIndex;
                }
            }
        }

        // Glass rolling texture telemetry for smooth rolling along walls/floor
        float tvx = b.vx - vn0 * nx;
        float tvy = b.vy - vn0 * ny;
        float tvz = b.vz - vn0 * nz;
        float tangSq = tvx * tvx + tvy * tvy + tvz * tvz;
        if (tangSq > 0.30f && Math.abs(vn0) < 0.85f) {
            float roll = (float) Math.sqrt(tangSq) / 6.2f;
            if (roll > frameRollEnergy) {
                frameRollEnergy = roll;
            }
        }

        cIdxA[k] = -1;
        cIdxB[k] = idxB;
        cNx[k] = nx;
        cNy[k] = ny;
        cNz[k] = nz;
        cBounceBias[k] = bounceBias;
        cPairE[k] = pairE;
        cMuS[k] = (float) Math.sqrt(b.staticFriction * GLASS_STATIC_FRICTION);
        cMuK[k] = (float) Math.sqrt(b.kineticFriction * GLASS_KINETIC_FRICTION);
        cRollRes[k] = b.rollingResistance * GLASS_ROLLING_MULT;
        cEffN[k] = effN;
        cEffT[k] = effT;
        cAccJn[k] = 0f;
        cAccJtx[k] = 0f;
        cAccJty[k] = 0f;
        cAccJtz[k] = 0f;
    }

    /**
     * Exact Sequential Impulse normal + Coulomb static/kinetic friction cone update using true
     * solid-sphere contact-point velocity v_c = v + w x r.
     */
    private void solveContactVelocityPgs(int k) {
        int idxA = cIdxA[k];
        Body3D b = bodies[cIdxB[k]];
        float nx = cNx[k];
        float ny = cNy[k];
        float nz = cNz[k];

        if (idxA < 0) {
            // --- GLASS WALL CONTACT ---
            float vn = b.vx * nx + b.vy * ny + b.vz * nz;
            float dJn = -(vn + cBounceBias[k]) * cEffN[k];
            float oldJn = cAccJn[k];
            float newJn = Math.max(0f, oldJn + dJn);
            float applyJn = newJn - oldJn;
            cAccJn[k] = newJn;

            if (applyJn != 0f) {
                float dv = applyJn * b.invMass;
                b.vx += nx * dv;
                b.vy += ny * dv;
                b.vz += nz * dv;
            }

            if (newJn <= 0f) return;

            // True contact-point slip velocity on sphere bottom: v_c = v - r * (w x n)
            float wxnX = b.wy * nz - b.wz * ny;
            float wxnY = b.wz * nx - b.wx * nz;
            float wxnZ = b.wx * ny - b.wy * nx;
            float vcx = b.vx - b.radius * wxnX;
            float vcy = b.vy - b.radius * wxnY;
            float vcz = b.vz - b.radius * wxnZ;

            float vcNorm = vcx * nx + vcy * ny + vcz * nz;
            float vtx = vcx - vcNorm * nx;
            float vty = vcy - vcNorm * ny;
            float vtz = vcz - vcNorm * nz;

            float effT = cEffT[k];
            float candX = cAccJtx[k] - vtx * effT;
            float candY = cAccJty[k] - vty * effT;
            float candZ = cAccJtz[k] - vtz * effT;

            // Static vs. kinetic Coulomb friction cone clamp
            float maxS = cMuS[k] * newJn;
            float candSq = candX * candX + candY * candY + candZ * candZ;
            if (candSq > maxS * maxS) {
                float scale = (cMuK[k] * newJn) / (float) Math.sqrt(candSq);
                candX *= scale;
                candY *= scale;
                candZ *= scale;
            }

            float dJtx = candX - cAccJtx[k];
            float dJty = candY - cAccJty[k];
            float dJtz = candZ - cAccJtz[k];
            cAccJtx[k] = candX;
            cAccJty[k] = candY;
            cAccJtz[k] = candZ;

            b.vx += dJtx * b.invMass;
            b.vy += dJty * b.invMass;
            b.vz += dJtz * b.invMass;

            // Exact solid-sphere angular impulse: dw = -r * invInertia * (n x dJt)
            float nCrossJx = ny * dJtz - nz * dJty;
            float nCrossJy = nz * dJtx - nx * dJtz;
            float nCrossJz = nx * dJty - ny * dJtx;
            float angK = b.radius * b.invInertia;
            b.wx -= nCrossJx * angK;
            b.wy -= nCrossJy * angK;
            b.wz -= nCrossJz * angK;
        } else {
            // --- SPHERE-TO-SPHERE CONTACT ---
            Body3D a = bodies[idxA];

            float vn = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny + (b.vz - a.vz) * nz;
            // Propagate elastic shockwaves through touching billiard/Newton's-cradle chains!
            if (cBounceBias[k] == 0f && vn < -0.50f) {
                cBounceBias[k] = smoothRestitution(-vn, cPairE[k]) * vn;
            }
            float dJn = -(vn + cBounceBias[k]) * cEffN[k];
            float oldJn = cAccJn[k];
            float newJn = Math.max(0f, oldJn + dJn);
            float applyJn = newJn - oldJn;
            cAccJn[k] = newJn;

            if (applyJn != 0f) {
                float ix = applyJn * nx;
                float iy = applyJn * ny;
                float iz = applyJn * nz;
                a.vx -= ix * a.invMass;
                a.vy -= iy * a.invMass;
                a.vz -= iz * a.invMass;
                b.vx += ix * b.invMass;
                b.vy += iy * b.invMass;
                b.vz += iz * b.invMass;
            }

            if (newJn <= 0f) return;

            // True relative contact velocity: (v_b - v_a) - ((r_b * w_b + r_a * w_a) x n)
            float wsx = b.radius * b.wx + a.radius * a.wx;
            float wsy = b.radius * b.wy + a.radius * a.wy;
            float wsz = b.radius * b.wz + a.radius * a.wz;
            float wxnX = wsy * nz - wsz * ny;
            float wxnY = wsz * nx - wsx * nz;
            float wxnZ = wsx * ny - wsy * nx;

            float vcx = (b.vx - a.vx) - wxnX;
            float vcy = (b.vy - a.vy) - wxnY;
            float vcz = (b.vz - a.vz) - wxnZ;

            float vcNorm = vcx * nx + vcy * ny + vcz * nz;
            float vtx = vcx - vcNorm * nx;
            float vty = vcy - vcNorm * ny;
            float vtz = vcz - vcNorm * nz;

            float effT = cEffT[k];
            float candX = cAccJtx[k] - vtx * effT;
            float candY = cAccJty[k] - vty * effT;
            float candZ = cAccJtz[k] - vtz * effT;

            float maxS = cMuS[k] * newJn;
            float candSq = candX * candX + candY * candY + candZ * candZ;
            if (candSq > maxS * maxS) {
                float scale = (cMuK[k] * newJn) / (float) Math.sqrt(candSq);
                candX *= scale;
                candY *= scale;
                candZ *= scale;
            }

            float dJtx = candX - cAccJtx[k];
            float dJty = candY - cAccJty[k];
            float dJtz = candZ - cAccJtz[k];
            cAccJtx[k] = candX;
            cAccJty[k] = candY;
            cAccJtz[k] = candZ;

            a.vx -= dJtx * a.invMass;
            a.vy -= dJty * a.invMass;
            a.vz -= dJtz * a.invMass;
            b.vx += dJtx * b.invMass;
            b.vy += dJty * b.invMass;
            b.vz += dJtz * b.invMass;

            float nCrossJx = ny * dJtz - nz * dJty;
            float nCrossJy = nz * dJtx - nx * dJtz;
            float nCrossJz = nx * dJty - ny * dJtx;

            float angKA = a.radius * a.invInertia;
            a.wx -= nCrossJx * angKA;
            a.wy -= nCrossJy * angKA;
            a.wz -= nCrossJz * angKA;

            float angKB = b.radius * b.invInertia;
            b.wx -= nCrossJx * angKB;
            b.wy -= nCrossJy * angKB;
            b.wz -= nCrossJz * angKB;
        }
    }

    /**
     * Applies physically scaled spin-twist (drilling) friction around contact normal n and
     * micro-deformation rolling resistance opposing tangential roll, bounded by normal load jn.
     */
    private void applyRollingAndTwistFriction(int k, float jn) {
        int idxA = cIdxA[k];
        Body3D b = bodies[cIdxB[k]];
        float nx = cNx[k];
        float ny = cNy[k];
        float nz = cNz[k];

        if (idxA < 0) {
            // 1. Drilling/twist friction around normal n (spinning top damping on glass)
            float wn = b.wx * nx + b.wy * ny + b.wz * nz;
            float maxTwist = cMuS[k] * TWIST_FRICTION_RATIO * b.radius * jn;
            float tauTwist = clamp(-wn / b.invInertia, -maxTwist, maxTwist);
            float dWn = tauTwist * b.invInertia;
            b.wx += nx * dWn;
            b.wy += ny * dWn;
            b.wz += nz * dWn;

            // 2. Rolling resistance opposing tangential angular velocity
            float wnAfter = b.wx * nx + b.wy * ny + b.wz * nz;
            float wtx = b.wx - wnAfter * nx;
            float wty = b.wy - wnAfter * ny;
            float wtz = b.wz - wnAfter * nz;
            float wtSq = wtx * wtx + wty * wty + wtz * wtz;
            if (wtSq > 1e-6f) {
                float wtMag = (float) Math.sqrt(wtSq);
                float maxRollDw = cRollRes[k] * b.radius * jn * b.invInertia;
                float reduce = Math.min(wtMag, maxRollDw) / wtMag;
                b.wx -= wtx * reduce;
                b.wy -= wty * reduce;
                b.wz -= wtz * reduce;
            }
        } else {
            Body3D a = bodies[idxA];
            float invISum = a.invInertia + b.invInertia;
            float effI = 1.0f / invISum;
            float rEff = (a.radius * b.radius) / (a.radius + b.radius);

            // 1. Relative normal twist friction between touching spheres
            float relWx = b.wx - a.wx;
            float relWy = b.wy - a.wy;
            float relWz = b.wz - a.wz;
            float relWn = relWx * nx + relWy * ny + relWz * nz;
            float maxTwist = cMuS[k] * TWIST_FRICTION_RATIO * rEff * jn;
            float tauTwist = clamp(-relWn * effI, -maxTwist, maxTwist);
            a.wx -= nx * (tauTwist * a.invInertia);
            a.wy -= ny * (tauTwist * a.invInertia);
            a.wz -= nz * (tauTwist * a.invInertia);
            b.wx += nx * (tauTwist * b.invInertia);
            b.wy += ny * (tauTwist * b.invInertia);
            b.wz += nz * (tauTwist * b.invInertia);

            // 2. Relative rolling resistance between stacked/touching spheres
            float rtx = relWx - relWn * nx;
            float rty = relWy - relWn * ny;
            float rtz = relWz - relWn * nz;
            float rtSq = rtx * rtx + rty * rty + rtz * rtz;
            if (rtSq > 1e-6f) {
                float rtMag = (float) Math.sqrt(rtSq);
                float maxRollTau = cRollRes[k] * rEff * jn;
                float tauMag = Math.min(rtMag * effI, maxRollTau);
                float invRt = tauMag / rtMag;
                float tx = rtx * invRt;
                float ty = rty * invRt;
                float tz = rtz * invRt;
                a.wx += tx * a.invInertia;
                a.wy += ty * a.invInertia;
                a.wz += tz * a.invInertia;
                b.wx -= tx * b.invInertia;
                b.wy -= ty * b.invInertia;
                b.wz -= tz * b.invInertia;
            }
        }
    }

    // =========================================================================
    // HYPER-SWARM (100-200 BALLS): L1-HOT SPATIAL GRID WITH TRUE COULOMB PHYSICS
    // =========================================================================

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
                        resolveSpherePairDirect(a, b);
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
                            resolveSpherePairDirect(a, b);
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

    private void resolveSpherePairDirect(Body3D a, Body3D b) {
        float dx = b.x - a.x;
        float dy = b.y - a.y;
        float dz = b.z - a.z;
        float minDist = a.radius + b.radius;
        float distSq = dx * dx + dy * dy + dz * dz;
        if (distSq >= minDist * minDist) return;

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

        float invMassSum = a.invMass + b.invMass;
        a.contactCount++;
        b.contactCount++;

        float penetration = minDist - dist;
        float corrMag = Math.max(0f, penetration - 0.002f) * 0.78f / invMassSum;
        a.x -= nx * corrMag * a.invMass;
        a.y -= ny * corrMag * a.invMass;
        a.z -= nz * corrMag * a.invMass;
        b.x += nx * corrMag * b.invMass;
        b.y += ny * corrMag * b.invMass;
        b.z += nz * corrMag * b.invMass;

        float velAlongNormal = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny + (b.vz - a.vz) * nz;
        if (velAlongNormal >= 0f) {
            // Resting micro-contact static grip in dense swarms so heaps settle cleanly
            if (velAlongNormal < 0.25f) {
                float rtx = (b.vx - a.vx) - velAlongNormal * nx;
                float rty = (b.vy - a.vy) - velAlongNormal * ny;
                float rtz = (b.vz - a.vz) - velAlongNormal * nz;
                float grip = 0.22f / invMassSum;
                a.vx += rtx * grip * a.invMass;
                a.vy += rty * grip * a.invMass;
                a.vz += rtz * grip * a.invMass;
                b.vx -= rtx * grip * b.invMass;
                b.vy -= rty * grip * b.invMass;
                b.vz -= rtz * grip * b.invMass;
            }
            return;
        }

        float approach = -velAlongNormal;
        if (approach > 0.45f) {
            float sizeWeight = Math.min(1.25f, (a.radius + b.radius) * 1.35f);
            float normImpact = ((approach - 0.40f) / 7.8f) * sizeWeight;
            if (normImpact > frameSphereImpact) {
                frameSphereImpact = normImpact;
                frameSphereMaterial = (a.mass >= b.mass) ? a.materialIndex : b.materialIndex;
            }
        }

        float pairE = Math.min(0.95f, restitution * (float) Math.sqrt(a.restitutionFactor * b.restitutionFactor));
        float e = smoothRestitution(approach, pairE);
        float jn = -(1.0f + e) * velAlongNormal / invMassSum;

        float ix = jn * nx;
        float iy = jn * ny;
        float iz = jn * nz;
        a.vx -= ix * a.invMass;
        a.vy -= iy * a.invMass;
        a.vz -= iz * a.invMass;
        b.vx += ix * b.invMass;
        b.vy += iy * b.invMass;
        b.vz += iz * b.invMass;

        // True contact-point Coulomb tangential friction for 100/200-ball swarms
        float wsx = b.radius * b.wx + a.radius * a.wx;
        float wsy = b.radius * b.wy + a.radius * a.wy;
        float wsz = b.radius * b.wz + a.radius * a.wz;
        float vcx = (b.vx - a.vx) - (wsy * nz - wsz * ny);
        float vcy = (b.vy - a.vy) - (wsz * nx - wsx * nz);
        float vcz = (b.vz - a.vz) - (wsx * ny - wsy * nx);

        float vcNorm = vcx * nx + vcy * ny + vcz * nz;
        float vtx = vcx - vcNorm * nx;
        float vty = vcy - vcNorm * ny;
        float vtz = vcz - vcNorm * nz;
        float vtSq = vtx * vtx + vty * vty + vtz * vtz;
        if (vtSq < 1e-6f) return;

        float effT = (2.0f / 7.0f) / invMassSum;
        float jtx = -vtx * effT;
        float jty = -vty * effT;
        float jtz = -vtz * effT;
        float muK = (float) Math.sqrt(a.kineticFriction * b.kineticFriction);
        float maxJt = muK * jn;
        float jtSq = jtx * jtx + jty * jty + jtz * jtz;
        if (jtSq > maxJt * maxJt) {
            float s = maxJt / (float) Math.sqrt(jtSq);
            jtx *= s; jty *= s; jtz *= s;
        }

        a.vx -= jtx * a.invMass;
        a.vy -= jty * a.invMass;
        a.vz -= jtz * a.invMass;
        b.vx += jtx * b.invMass;
        b.vy += jty * b.invMass;
        b.vz += jtz * b.invMass;

        // Avoid injecting 1-pass residual gravity torque into tiny spheres trapped in resting 200-ball heaps
        if (approach > 0.58f || a.smoothSpeedSq() > 0.014f || b.smoothSpeedSq() > 0.014f) {
            float nCrossJx = ny * jtz - nz * jty;
            float nCrossJy = nz * jtx - nx * jtz;
            float nCrossJz = nx * jty - ny * jtx;
            float angKA = a.radius * a.invInertia;
            a.wx -= nCrossJx * angKA;
            a.wy -= nCrossJy * angKA;
            a.wz -= nCrossJz * angKA;
            float angKB = b.radius * b.invInertia;
            b.wx -= nCrossJx * angKB;
            b.wy -= nCrossJy * angKB;
            b.wz -= nCrossJz * angKB;
        }
    }

    private void resolveWallCollisionsDirect(Body3D b) {
        float limitX = Math.max(0.05f, boxHalfW - b.radius);
        float limitY = Math.max(0.05f, boxHalfH - b.radius);
        float limitZ = Math.max(0.05f, boxHalfD - b.radius);

        if (b.x < -limitX) { b.x = -limitX; bounceWallDirect(b, 1f, 0f, 0f); }
        else if (b.x > limitX) { b.x = limitX; bounceWallDirect(b, -1f, 0f, 0f); }

        if (b.y < -limitY) { b.y = -limitY; bounceWallDirect(b, 0f, 1f, 0f); }
        else if (b.y > limitY) { b.y = limitY; bounceWallDirect(b, 0f, -1f, 0f); }

        if (b.z < -limitZ) { b.z = -limitZ; bounceWallDirect(b, 0f, 0f, 1f); }
        else if (b.z > limitZ) { b.z = limitZ; bounceWallDirect(b, 0f, 0f, -1f); }
    }

    private void bounceWallDirect(Body3D b, float nx, float ny, float nz) {
        b.contactCount++;
        float vn = b.vx * nx + b.vy * ny + b.vz * nz;
        float jn = 0f;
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
            float pairE = Math.min(0.94f, restitution * (float) Math.sqrt(b.restitutionFactor * GLASS_RESTITUTION_FACTOR));
            float e = smoothRestitution(hitSpeed, pairE);
            float delta = -(1.0f + e) * vn;
            b.vx += nx * delta;
            b.vy += ny * delta;
            b.vz += nz * delta;
            jn = delta * b.mass;
        }
        if (jn <= 0f) return;

        // True contact-point Coulomb friction against glass wall
        float vcx = b.vx - b.radius * (b.wy * nz - b.wz * ny);
        float vcy = b.vy - b.radius * (b.wz * nx - b.wx * nz);
        float vcz = b.vz - b.radius * (b.wx * ny - b.wy * nx);
        float vcNorm = vcx * nx + vcy * ny + vcz * nz;
        float vtx = vcx - vcNorm * nx;
        float vty = vcy - vcNorm * ny;
        float vtz = vcz - vcNorm * nz;
        float vtSq = vtx * vtx + vty * vty + vtz * vtz;
        if (vtSq > 1e-6f) {
            float effT = (2.0f / 7.0f) * b.mass;
            float jtx = -vtx * effT;
            float jty = -vty * effT;
            float jtz = -vtz * effT;
            float maxJt = (float) Math.sqrt(b.kineticFriction * GLASS_KINETIC_FRICTION) * jn;
            float jtSq = jtx * jtx + jty * jty + jtz * jtz;
            if (jtSq > maxJt * maxJt) {
                float s = maxJt / (float) Math.sqrt(jtSq);
                jtx *= s; jty *= s; jtz *= s;
            }
            b.vx += jtx * b.invMass;
            b.vy += jty * b.invMass;
            b.vz += jtz * b.invMass;
            if (-vn > 0.58f || b.smoothSpeedSq() > 0.014f) {
                float nCrossJx = ny * jtz - nz * jty;
                float nCrossJy = nz * jtx - nx * jtz;
                float nCrossJz = nx * jty - ny * jtx;
                float angK = b.radius * b.invInertia;
                b.wx -= nCrossJx * angK;
                b.wy -= nCrossJy * angK;
                b.wz -= nCrossJz * angK;
            }
        }
    }

    /**
     * Smooth C1 velocity-dependent restitution ramp:
     * eliminates artificial bounce cliffs while letting resting stacks settle with 0 micro-bounce.
     */
    private static float smoothRestitution(float approachSpeed, float maxRestitution) {
        if (approachSpeed <= 0.24f) return 0f;
        if (approachSpeed >= 0.88f) return maxRestitution;
        float t = (approachSpeed - 0.24f) / (0.88f - 0.24f);
        return maxRestitution * t * t * (3.0f - 2.0f * t);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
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
