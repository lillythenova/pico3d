package com.example.engine;

/**
 * Pure-Java, zero-GC 3D Billiard / Pool Physics Engine for Vita3D Pool Mode.
 *
 * Features:
 * - Real 5/7 solid-sphere Coulomb cloth sliding-to-rolling physics (reusing Body3D & Quat)
 * - 8 substeps per 60Hz frame (zero tunneling even at full-power break shots)
 * - 6 carved pocket mouths (4 corner + 2 side) with rounded jaw lips & capture funnels
 * - Elastic phenolic ball-on-ball clacks (e = 0.92) & cushion rebounds (e = 0.72)
 * - Safe cue-ball scratch respawn clearing any ball parked on the head spot
 * - Analytic swept-circle ghost-ball aim guide
 */
public final class PoolPhysics3D {

    public static final int MAX_OBJECT_BALLS = 10;
    public static final int POCKET_COUNT = 6;
    private static final int SUBSTEPS = 8;

    // Real pool ball radius (57.15 mm ball). Gravity is scaled into table units so slide/roll
    // distances match a real table regardless of on-screen size.
    private static final float REAL_BALL_RADIUS_M = 0.028575f;
    private static final float SCRATCH_RESPAWN_DELAY = 0.6f;
    private float gravity = 9.81f;
    private float scratchTimer = 0f;
    private static final float MU_SLIDE = 0.22f;
    private static final float MU_ROLL = 0.036f;
    private static final float BALL_RESTITUTION = 0.92f;
    private static final float CUSHION_RESTITUTION = 0.72f;
    private static final float MAX_SHOT_SPEED = 13.5f;
    private static final float STOP_LIN_SQ = 0.0020f;
    private static final float STOP_ANG_SQ = 0.015f;

    public float playHalfW = 1.0f;
    public float playHalfH = 1.85f;
    public float ballRadius = 0.115f;
    public float headSpotX = 0.0f;
    public float headSpotY = -0.96f;

    public final float[] pocketX = new float[POCKET_COUNT];
    public final float[] pocketY = new float[POCKET_COUNT];
    public final float[] pocketRadius = new float[POCKET_COUNT];

    public Body3D cueBall;
    private final Body3D[] objectBalls = new Body3D[MAX_OBJECT_BALLS];
    private final int[] objectAtlasSlot = new int[MAX_OBJECT_BALLS];
    private final int[] objectAppIdx = new int[MAX_OBJECT_BALLS];
    private final boolean[] objectPotted = new boolean[MAX_OBJECT_BALLS];
    private int objectBallCount = 0;

    private final int[] pottedAtlasSlots = new int[MAX_OBJECT_BALLS];
    private int pottedCount = 0;
    private int shots = 0;
    private boolean cueScratched = false;

    // Cue stick aiming & power pull state
    public float cueAngle = (float) (Math.PI * 0.5);
    public float powerPull = 0.0f;
    public float cueStrikeAnim = 0.0f;

    // Per-frame audio & haptic telemetry (reset each step)
    public float frameClackSpeed = 0f;
    public float frameCushionSpeed = 0f;
    public boolean framePocketDrop = false;
    public float frameCueStrike = 0f;

    public PoolPhysics3D() {
        cueBall = new Body3D(0f, headSpotY, ballRadius, ballRadius, 0);
        for (int i = 0; i < MAX_OBJECT_BALLS; i++) {
            objectBalls[i] = new Body3D(0f, 0f, ballRadius, ballRadius, 0);
        }
        configureGeometry(1.0f, 1.85f);
    }

    private void configureGeometry(float halfW, float halfH) {
        playHalfW = Math.max(0.55f, halfW);
        playHalfH = Math.max(0.95f, halfH);
        ballRadius = Math.max(0.065f, Math.min(0.145f, playHalfW * 0.112f));
        headSpotX = 0.0f;
        headSpotY = -playHalfH * 0.52f;
        gravity = 9.81f * (ballRadius / REAL_BALL_RADIUS_M);

        float cornerR = ballRadius * 2.15f;
        float sideR = ballRadius * 1.90f;
        // 0: top-left, 1: top-right, 2: mid-left, 3: mid-right, 4: bot-left, 5: bot-right
        pocketX[0] = -playHalfW; pocketY[0] =  playHalfH; pocketRadius[0] = cornerR;
        pocketX[1] =  playHalfW; pocketY[1] =  playHalfH; pocketRadius[1] = cornerR;
        pocketX[2] = -playHalfW - ballRadius * 0.16f; pocketY[2] = 0f; pocketRadius[2] = sideR;
        pocketX[3] =  playHalfW + ballRadius * 0.16f; pocketY[3] = 0f; pocketRadius[3] = sideR;
        pocketX[4] = -playHalfW; pocketY[4] = -playHalfH; pocketRadius[4] = cornerR;
        pocketX[5] =  playHalfW; pocketY[5] = -playHalfH; pocketRadius[5] = cornerR;
    }

    public void rackFromApps(int[] atlasSlots, int count, float halfW, float halfH) {
        rackFromApps(atlasSlots, null, count, halfW, halfH);
    }

    public void rackFromApps(int[] atlasSlots, int[] appIndices, int count, float halfW, float halfH) {
        configureGeometry(halfW, halfH);
        objectBallCount = Math.max(0, Math.min(MAX_OBJECT_BALLS, count));
        pottedCount = 0;
        shots = 0;
        cueScratched = false;
        powerPull = 0f;
        cueStrikeAnim = 0f;
        cueAngle = (float) (Math.PI * 0.5);

        resetBall(cueBall, headSpotX, headSpotY, ballRadius);

        // Classic 4-row tight triangle rack (1 + 2 + 3 + 4 = 10 balls) centered on foot spot
        float apexY = playHalfH * 0.28f;
        float dx = ballRadius * 2.06f;
        float dy = ballRadius * 1.79f; // sqrt(3) * r * 1.03
        int idx = 0;
        for (int row = 0; row < 4 && idx < objectBallCount; row++) {
            int inRow = Math.min(row + 1, objectBallCount - idx);
            float startX = -(inRow - 1) * 0.5f * dx;
            float rowY = apexY + row * dy;
            for (int c = 0; c < inRow && idx < objectBallCount; c++) {
                float bx = startX + c * dx;
                resetBall(objectBalls[idx], bx, rowY, ballRadius);
                objectAtlasSlot[idx] = (atlasSlots != null && idx < atlasSlots.length) ? atlasSlots[idx] : idx;
                objectAppIdx[idx] = (appIndices != null && idx < appIndices.length) ? appIndices[idx] : idx;
                objectPotted[idx] = false;
                idx++;
            }
        }
    }

    private static void resetBall(Body3D b, float x, float y, float r) {
        b.radius = r;
        b.invRadius = 1.0f / r;
        float vol = 4.1887902f * r * r * r;
        b.mass = Math.max(0.04f, vol * 2.70f);
        b.invMass = 1.0f / b.mass;
        b.invInertia = 2.5f * b.invMass * b.invRadius * b.invRadius;
        b.x = x; b.y = y; b.z = r;
        b.prevX = x; b.prevY = y; b.prevZ = r;
        b.vx = 0f; b.vy = 0f; b.vz = 0f;
        b.wx = 0f; b.wy = 0f; b.wz = 0f;
        b.qx = 0f; b.qy = 0f; b.qz = 0f; b.qw = 1f;
    }

    public Body3D getCueBall() { return cueBall; }
    public int getObjectBallCount() { return objectBallCount; }
    public Body3D getObjectBall(int i) { return objectBalls[i]; }
    public int getObjectAtlasSlot(int i) { return objectAtlasSlot[i]; }
    public int getObjectAppIdx(int i) { return objectAppIdx[i]; }
    public boolean isObjectBallPotted(int i) { return i >= 0 && i < objectBallCount && objectPotted[i]; }
    public boolean isCueBallScratched() { return cueScratched; }
    public int getShots() { return shots; }
    public int getPottedCount() { return pottedCount; }
    public int getPottedAtlasSlot(int i) { return (i >= 0 && i < pottedCount) ? pottedAtlasSlots[i] : 0; }
    public boolean isCleared() { return objectBallCount > 0 && pottedCount >= objectBallCount; }

    public void aimByAngleDelta(float deltaRad) {
        cueAngle += deltaRad;
        while (cueAngle > Math.PI) cueAngle -= (float) (Math.PI * 2.0);
        while (cueAngle < -Math.PI) cueAngle += (float) (Math.PI * 2.0);
    }

    public void setCueAngle(float angleRad) {
        cueAngle = angleRad;
    }

    public void setPowerPull(float norm01) {
        powerPull = Math.max(0f, Math.min(1f, norm01));
    }

    public boolean shoot() {
        if (cueScratched || !areAllBallsStopped() || powerPull < 0.04f) {
            powerPull = 0f;
            return false;
        }
        // Quadratic feel curve so soft touch shots are precise and full pull is a crisp break!
        float strength = 0.14f + 0.86f * powerPull * powerPull;
        float speed = strength * MAX_SHOT_SPEED;
        cueBall.vx = (float) Math.cos(cueAngle) * speed;
        cueBall.vy = (float) Math.sin(cueAngle) * speed;
        cueBall.vz = 0f;
        // Center-ball strike starts with 0 initial spin -> naturally slides then grabs 5/7 pure roll!
        cueBall.wx = 0f;
        cueBall.wy = 0f;
        cueBall.wz = 0f;
        shots++;
        frameCueStrike = powerPull;
        cueStrikeAnim = 1.0f;
        powerPull = 0f;
        return true;
    }

    public boolean areAllBallsStopped() {
        if (!cueScratched && isMoving(cueBall)) return false;
        for (int i = 0; i < objectBallCount; i++) {
            if (!objectPotted[i] && isMoving(objectBalls[i])) return false;
        }
        return true;
    }

    private boolean areAllObjectBallsStopped() {
        for (int i = 0; i < objectBallCount; i++) {
            if (!objectPotted[i] && isMoving(objectBalls[i])) return false;
        }
        return true;
    }

    private static boolean isMoving(Body3D b) {
        return (b.vx * b.vx + b.vy * b.vy) > STOP_LIN_SQ
                || (b.wx * b.wx + b.wy * b.wy) > STOP_ANG_SQ;
    }

    public void step(float rawDt) {
        float dt = Math.max(0.001f, Math.min(0.0333f, rawDt));
        frameClackSpeed = 0f;
        frameCushionSpeed = 0f;
        framePocketDrop = false;
        // Preserve frameCueStrike set just before step, then decay cue strike recoil visual
        if (cueStrikeAnim > 0f) {
            cueStrikeAnim = Math.max(0f, cueStrikeAnim - dt * 5.0f);
        }

        float h = dt / SUBSTEPS;
        for (int s = 0; s < SUBSTEPS; s++) {
            if (!cueScratched) {
                stepSingleBallClothAndIntegrate(cueBall, h);
            }
            for (int i = 0; i < objectBallCount; i++) {
                if (!objectPotted[i]) {
                    stepSingleBallClothAndIntegrate(objectBalls[i], h);
                }
            }

            // 2 iterations of elastic ball-ball collision for crisp rack breaks
            for (int iter = 0; iter < 2; iter++) {
                if (!cueScratched) {
                    for (int i = 0; i < objectBallCount; i++) {
                        if (!objectPotted[i]) {
                            resolveBallBall(cueBall, objectBalls[i]);
                        }
                    }
                }
                for (int i = 0; i < objectBallCount; i++) {
                    if (objectPotted[i]) continue;
                    for (int j = i + 1; j < objectBallCount; j++) {
                        if (!objectPotted[j]) {
                            resolveBallBall(objectBalls[i], objectBalls[j]);
                        }
                    }
                }
            }

            // Pocket capture & cushion rebounds
            if (!cueScratched) {
                if (checkPocketCapture(cueBall)) {
                    cueScratched = true;
                    scratchTimer = SCRATCH_RESPAWN_DELAY;
                    cueBall.vx = 0f; cueBall.vy = 0f;
                    cueBall.wx = 0f; cueBall.wy = 0f; cueBall.wz = 0f;
                    framePocketDrop = true;
                } else {
                    resolveCushions(cueBall);
                }
            }
            for (int i = 0; i < objectBallCount; i++) {
                if (objectPotted[i]) continue;
                Body3D b = objectBalls[i];
                if (checkPocketCapture(b)) {
                    objectPotted[i] = true;
                    b.vx = 0f; b.vy = 0f; b.wx = 0f; b.wy = 0f; b.wz = 0f;
                    if (pottedCount < MAX_OBJECT_BALLS) {
                        pottedAtlasSlots[pottedCount++] = objectAtlasSlot[i];
                    }
                    framePocketDrop = true;
                } else {
                    resolveCushions(b);
                }
            }
        }

        // Respawn scratched cue ball at clear head spot once all active object balls settle
        if (cueScratched) {
            scratchTimer -= dt;
            if (scratchTimer <= 0f && areAllObjectBallsStopped()) {
                respawnCueBallSafely();
            }
        }
    }

    private void stepSingleBallClothAndIntegrate(Body3D b, float h) {
        // Contact point on felt is r_c = (0, 0, -R); v_contact = v + w x r_c = (vx - wy*R, vy + wx*R)
        float r = b.radius;
        float slipX = b.vx - b.wy * r;
        float slipY = b.vy + b.wx * r;
        float slipSpeed = (float) Math.hypot(slipX, slipY);

        if (slipSpeed > 0.008f) {
            // Sliding Coulomb cloth friction -> exact 5/7 solid-sphere transition to pure roll
            float nx = -slipX / slipSpeed;
            float ny = -slipY / slipSpeed;
            // Effective mass at contact point for solid sphere: 1/(1/m + R^2/I) = m / 3.5
            float jStop = slipSpeed * b.mass / 3.5f;
            float jMax = MU_SLIDE * b.mass * gravity * h;
            float j = Math.min(jMax, jStop);

            float dvx = nx * j * b.invMass;
            float dvy = ny * j * b.invMass;
            b.vx += dvx;
            b.vy += dvy;
            // Torque tau = r_c x F = (0,0,-R) x (Fx,Fy,0) = (+R*Fy, -R*Fx, 0)
            b.wx += (+2.5f * b.invRadius) * dvy;
            b.wy += (-2.5f * b.invRadius) * dvx;
        } else {
            // Pure rolling resistance on cloth
            float speed = (float) Math.hypot(b.vx, b.vy);
            if (speed > 0.0001f) {
                float decel = MU_ROLL * gravity * h;
                float newSpeed = Math.max(0f, speed - decel);
                float scale = newSpeed / speed;
                b.vx *= scale;
                b.vy *= scale;
            }
            // Enforce exact no-slip rolling angular velocity
            b.wx = -b.vy * b.invRadius;
            b.wy =  b.vx * b.invRadius;
        }

        // Spin decay around vertical axis
        b.wz *= Math.max(0f, 1.0f - 2.4f * h);

        // Snap near-zero micro-creep to clean stop
        if (!isMoving(b)) {
            b.vx = 0f; b.vy = 0f; b.vz = 0f;
            b.wx = 0f; b.wy = 0f; b.wz = 0f;
        } else {
            b.x += b.vx * h;
            b.y += b.vy * h;
            b.z = r;
            Quat.integrateAngularVelocity(b, h);
        }
    }

    private void resolveBallBall(Body3D a, Body3D b) {
        float dx = b.x - a.x;
        float dy = b.y - a.y;
        float minDist = a.radius + b.radius;
        float distSq = dx * dx + dy * dy;
        if (distSq >= minDist * minDist || distSq < 1e-9f) return;

        float dist = (float) Math.sqrt(distSq);
        float nx = dx / dist;
        float ny = dy / dist;

        // Positional overlap separation
        float pen = minDist - dist;
        float corr = pen * 0.505f;
        a.x -= nx * corr; a.y -= ny * corr;
        b.x += nx * corr; b.y += ny * corr;

        // Relative normal velocity
        float rvx = b.vx - a.vx;
        float rvy = b.vy - a.vy;
        float vn = rvx * nx + rvy * ny;
        if (vn >= 0f) return;

        float closing = -vn;
        if (closing > frameClackSpeed) frameClackSpeed = closing;

        float jn = -(1.0f + BALL_RESTITUTION) * vn * 0.5f;
        a.vx -= nx * jn; a.vy -= ny * jn;
        b.vx += nx * jn; b.vy += ny * jn;

        // Subtle phenolic throw along tangent
        float tx = -ny;
        float ty = nx;
        float vt = rvx * tx + rvy * ty;
        float jt = Math.max(-jn * 0.05f, Math.min(jn * 0.05f, -vt * 0.25f));
        a.vx -= tx * jt; a.vy -= ty * jt;
        b.vx += tx * jt; b.vy += ty * jt;
    }

    private boolean checkPocketCapture(Body3D b) {
        for (int p = 0; p < POCKET_COUNT; p++) {
            float dx = b.x - pocketX[p];
            float dy = b.y - pocketY[p];
            float capR = pocketRadius[p];
            if (dx * dx + dy * dy <= capR * capR) {
                return true;
            }
        }
        return false;
    }

    private void resolveCushions(Body3D b) {
        float r = b.radius;
        float cornerGap = r * 2.15f;
        float sideGap = r * 1.80f;

        boolean nearCornerY = Math.abs(b.y) > (playHalfH - cornerGap);
        boolean nearSideY = Math.abs(b.y) < sideGap;
        boolean nearCornerX = Math.abs(b.x) > (playHalfW - cornerGap);

        // Left & right cushions (outside corner & side pocket openings)
        if (!nearCornerY && !nearSideY) {
            if (b.x < -playHalfW + r) {
                b.x = -playHalfW + r;
                if (b.vx < 0f) {
                    float spd = -b.vx;
                    if (spd > frameCushionSpeed) frameCushionSpeed = spd;
                    b.vx = spd * CUSHION_RESTITUTION;
                }
            } else if (b.x > playHalfW - r) {
                b.x = playHalfW - r;
                if (b.vx > 0f) {
                    float spd = b.vx;
                    if (spd > frameCushionSpeed) frameCushionSpeed = spd;
                    b.vx = -spd * CUSHION_RESTITUTION;
                }
            }
        }

        // Top & bottom cushions (outside corner pocket openings)
        if (!nearCornerX) {
            if (b.y < -playHalfH + r) {
                b.y = -playHalfH + r;
                if (b.vy < 0f) {
                    float spd = -b.vy;
                    if (spd > frameCushionSpeed) frameCushionSpeed = spd;
                    b.vy = spd * CUSHION_RESTITUTION;
                }
            } else if (b.y > playHalfH - r) {
                b.y = playHalfH - r;
                if (b.vy > 0f) {
                    float spd = b.vy;
                    if (spd > frameCushionSpeed) frameCushionSpeed = spd;
                    b.vy = -spd * CUSHION_RESTITUTION;
                }
            }
        }

        // Hard safety backstop around pocket mouths so extreme shots can NEVER escape table bounds
        float hardX = playHalfW + r * 0.45f;
        float hardY = playHalfH + r * 0.45f;
        if (b.x < -hardX) { b.x = -hardX; b.vx = Math.abs(b.vx) * 0.45f; }
        else if (b.x > hardX) { b.x = hardX; b.vx = -Math.abs(b.vx) * 0.45f; }
        if (b.y < -hardY) { b.y = -hardY; b.vy = Math.abs(b.vy) * 0.45f; }
        else if (b.y > hardY) { b.y = hardY; b.vy = -Math.abs(b.vy) * 0.45f; }
    }

    private void respawnCueBallSafely() {
        float minClear = ballRadius * 2.15f;
        float minClearSq = minClear * minClear;
        float marginX = playHalfW - ballRadius * 1.4f;
        float marginY = playHalfH - ballRadius * 1.4f;

        if (isSpotClear(headSpotX, headSpotY, minClearSq)) {
            resetBall(cueBall, headSpotX, headSpotY, ballRadius);
            cueScratched = false;
            return;
        }

        // Spiral grid search inside lower kitchen & play area to guarantee zero overlap
        float step = ballRadius * 0.95f;
        for (int ring = 1; ring <= 14; ring++) {
            for (int dy = -ring; dy <= ring; dy++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.abs(dx) != ring && Math.abs(dy) != ring) continue;
                    float cx = headSpotX + dx * step;
                    float cy = headSpotY + dy * step;
                    if (Math.abs(cx) > marginX || Math.abs(cy) > marginY) continue;
                    if (isSpotClear(cx, cy, minClearSq)) {
                        resetBall(cueBall, cx, cy, ballRadius);
                        cueScratched = false;
                        return;
                    }
                }
            }
        }
        // Absolute fallback
        resetBall(cueBall, 0f, -marginY * 0.7f, ballRadius);
        cueScratched = false;
    }

    private boolean isSpotClear(float cx, float cy, float minClearSq) {
        for (int i = 0; i < objectBallCount; i++) {
            if (objectPotted[i]) continue;
            float dx = objectBalls[i].x - cx;
            float dy = objectBalls[i].y - cy;
            if (dx * dx + dy * dy < minClearSq) return false;
        }
        return true;
    }

    /**
     * Computes analytic swept-circle ghost-ball aim guide.
     * out7 = [hitX, hitY, hitType (0=cushion, 1=ball), objDirX, objDirY, ghostX, ghostY]
     */
    public void computeAimGuide(float[] out7) {
        float dx = (float) Math.cos(cueAngle);
        float dy = (float) Math.sin(cueAngle);
        float ox = cueBall.x;
        float oy = cueBall.y;
        float r = ballRadius;

        // 1. Intersect against inner cushion box
        float minX = -playHalfW + r;
        float maxX =  playHalfW - r;
        float minY = -playHalfH + r;
        float maxY =  playHalfH - r;

        float tBest = 1e6f;
        float reflX = dx;
        float reflY = dy;
        if (dx > 1e-5f) {
            float t = (maxX - ox) / dx;
            if (t >= 0f && t < tBest) { tBest = t; reflX = -dx; reflY = dy; }
        } else if (dx < -1e-5f) {
            float t = (minX - ox) / dx;
            if (t >= 0f && t < tBest) { tBest = t; reflX = -dx; reflY = dy; }
        }
        if (dy > 1e-5f) {
            float t = (maxY - oy) / dy;
            if (t >= 0f && t < tBest) { tBest = t; reflX = dx; reflY = -dy; }
        } else if (dy < -1e-5f) {
            float t = (minY - oy) / dy;
            if (t >= 0f && t < tBest) { tBest = t; reflX = dx; reflY = -dy; }
        }

        // 2. Intersect against every unpotted object ball (radius 2*r)
        float hitType = 0f;
        int hitBallIdx = -1;
        float sumR = 2.0f * r;
        float sumR2 = sumR * sumR;

        for (int i = 0; i < objectBallCount; i++) {
            if (objectPotted[i]) continue;
            float rx = objectBalls[i].x - ox;
            float ry = objectBalls[i].y - oy;
            float proj = rx * dx + ry * dy;
            if (proj <= 0f) continue;
            float perpSq = (rx * rx + ry * ry) - proj * proj;
            if (perpSq >= sumR2) continue;
            float t = proj - (float) Math.sqrt(sumR2 - perpSq);
            if (t >= 0f && t < tBest) {
                tBest = t;
                hitBallIdx = i;
                hitType = 1.0f;
            }
        }

        if (tBest > 100f) tBest = 0f;
        float gx = ox + dx * tBest;
        float gy = oy + dy * tBest;
        out7[0] = gx;
        out7[1] = gy;
        out7[2] = hitType;
        if (hitBallIdx >= 0) {
            float vx = objectBalls[hitBallIdx].x - gx;
            float vy = objectBalls[hitBallIdx].y - gy;
            float len = Math.max(1e-5f, (float) Math.hypot(vx, vy));
            out7[3] = vx / len;
            out7[4] = vy / len;
        } else {
            out7[3] = reflX;
            out7[4] = reflY;
        }
        out7[5] = gx;
        out7[6] = gy;
    }
}
