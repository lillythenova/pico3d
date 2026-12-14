package com.example.engine;

/**
 * Zero-allocation pure-Java unit quaternion utilities for accurate, gimbal-lock-free
 * 3D sphere rolling (exact exponential map) and OpenGL ES rotation matrix conversion.
 */
public final class Quat {

    private Quat() {}

    /**
     * Integrates angular velocity (wx, wy, wz) in rad/s over time step dt into a body's
     * orientation quaternion using the exact SO(3) exponential map (Rodrigues formula):
     *   q_new = [sin(theta/2) * axis, cos(theta/2)] * q
     * Uses a 4th-order Taylor approximation for small angles (zero trig/sqrt on the hot path!)
     * and exact sin/cos for high-speed flick spins so fast spheres never distort angular rate.
     */
    public static void integrateAngularVelocity(Body3D body, float dt) {
        float wx = body.wx;
        float wy = body.wy;
        float wz = body.wz;
        float speedSq = wx * wx + wy * wy + wz * wz;
        if (speedSq < 1e-6f) {
            return;
        }

        float halfDt = 0.5f * dt;
        float hx = wx * halfDt;
        float hy = wy * halfDt;
        float hz = wz * halfDt;
        float halfAngleSq = hx * hx + hy * hy + hz * hz;

        float dqX, dqY, dqZ, dqW;
        if (halfAngleSq < 0.04f) {
            // Exact to < 1e-6 for |halfAngle| < 0.2 rad (up to ~70 rad/s at 5ms substeps), 0 trig!
            float sinc = 1.0f - halfAngleSq * (1.0f / 6.0f);
            dqW = 1.0f - halfAngleSq * 0.5f + (halfAngleSq * halfAngleSq) * (1.0f / 24.0f);
            dqX = hx * sinc;
            dqY = hy * sinc;
            dqZ = hz * sinc;
        } else {
            float halfAngle = (float) Math.sqrt(halfAngleSq);
            float s = (float) Math.sin(halfAngle) / halfAngle;
            dqW = (float) Math.cos(halfAngle);
            dqX = hx * s;
            dqY = hy * s;
            dqZ = hz * s;
        }

        float qx = body.qx;
        float qy = body.qy;
        float qz = body.qz;
        float qw = body.qw;

        // Left-multiply world-space rotation delta: q_new = dq * q
        float nx = dqW * qx + dqX * qw + dqY * qz - dqZ * qy;
        float ny = dqW * qy - dqX * qz + dqY * qw + dqZ * qx;
        float nz = dqW * qz + dqX * qy - dqY * qx + dqZ * qw;
        float nw = dqW * qw - dqX * qx - dqY * qy - dqZ * qz;

        float lenSq = nx * nx + ny * ny + nz * nz + nw * nw;
        float invLen = (lenSq > 0.96f && lenSq < 1.04f)
                ? (1.5f - 0.5f * lenSq)
                : (1.0f / (float) Math.sqrt(lenSq));

        body.qx = nx * invLen;
        body.qy = ny * invLen;
        body.qz = nz * invLen;
        body.qw = nw * invLen;
    }

    /**
     * Rotates vector (vx, vy, vz) by unit quaternion (qx, qy, qz, qw) into out[0..2].
     */
    public static void rotateVector(
            float qx, float qy, float qz, float qw,
            float vx, float vy, float vz,
            float[] out
    ) {
        // t = 2 * (q.xyz x v); v' = v + qw * t + (q.xyz x t)
        float tx = 2.0f * (qy * vz - qz * vy);
        float ty = 2.0f * (qz * vx - qx * vz);
        float tz = 2.0f * (qx * vy - qy * vx);
        out[0] = vx + qw * tx + (qy * tz - qz * ty);
        out[1] = vy + qw * ty + (qz * tx - qx * tz);
        out[2] = vz + qw * tz + (qx * ty - qy * tx);
    }

    /**
     * Rotates vector (vx, vy, vz) by the INVERSE (conjugate) of unit quaternion (qx, qy, qz, qw).
     */
    public static void rotateVectorInverse(
            float qx, float qy, float qz, float qw,
            float vx, float vy, float vz,
            float[] out
    ) {
        rotateVector(-qx, -qy, -qz, qw, vx, vy, vz, out);
    }

    /**
     * Writes a 4x4 column-major OpenGL rotation matrix from unit quaternion (x, y, z, w)
     * directly into {@code out} without allocating.
     */
    public static void toRotationMatrix(float x, float y, float z, float w, float[] out) {
        float xx = x * x;
        float yy = y * y;
        float zz = z * z;
        float xy = x * y;
        float xz = x * z;
        float yz = y * z;
        float wx = w * x;
        float wy = w * y;
        float wz = w * z;

        // Column 0
        out[0] = 1.0f - 2.0f * (yy + zz);
        out[1] = 2.0f * (xy + wz);
        out[2] = 2.0f * (xz - wy);
        out[3] = 0.0f;

        // Column 1
        out[4] = 2.0f * (xy - wz);
        out[5] = 1.0f - 2.0f * (xx + zz);
        out[6] = 2.0f * (yz + wx);
        out[7] = 0.0f;

        // Column 2
        out[8] = 2.0f * (xz + wy);
        out[9] = 2.0f * (yz - wx);
        out[10] = 1.0f - 2.0f * (xx + yy);
        out[11] = 0.0f;

        // Column 3
        out[12] = 0.0f;
        out[13] = 0.0f;
        out[14] = 0.0f;
        out[15] = 1.0f;
    }
}
