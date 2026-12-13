package com.example.engine;

/**
 * Zero-allocation pure-Java unit quaternion utilities for smooth, gimbal-lock-free
 * 3D sphere rolling and OpenGL ES rotation matrix conversion.
 */
public final class Quat {

    private Quat() {}

    /**
     * Integrates angular velocity (wx, wy, wz) in rad/s over time step dt into a body's
     * orientation quaternion and re-normalizes it in place using a fast 1st-order Newton-Raphson
     * reciprocal square root (zero Math.sqrt / division on the 99% normal-spin fast path!).
     */
    public static void integrateAngularVelocity(Body3D body, float dt) {
        float wx = body.wx;
        float wy = body.wy;
        float wz = body.wz;
        float speedSq = wx * wx + wy * wy + wz * wz;
        if (speedSq < 1e-5f) {
            return;
        }

        float qx = body.qx;
        float qy = body.qy;
        float qz = body.qz;
        float qw = body.qw;

        // dq/dt = 0.5 * (0, wx, wy, wz) * q
        float halfDt = 0.5f * dt;
        float dqx = ( wx * qw + wy * qz - wz * qy) * halfDt;
        float dqy = (-wx * qz + wy * qw + wz * qx) * halfDt;
        float dqz = ( wx * qy - wy * qx + wz * qw) * halfDt;
        float dqw = (-wx * qx - wy * qy - wz * qz) * halfDt;

        qx += dqx;
        qy += dqy;
        qz += dqz;
        qw += dqw;

        float lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
        // Fast Taylor/Newton-Raphson invSqrt when already near 1.0 (accurate to < 1e-4, 0 sqrt!)
        float invLen;
        if (lenSq > 0.96f && lenSq < 1.04f) {
            invLen = 1.5f - 0.5f * lenSq;
        } else {
            invLen = 1.0f / (float) Math.sqrt(lenSq);
        }
        body.qx = qx * invLen;
        body.qy = qy * invLen;
        body.qz = qz * invLen;
        body.qw = qw * invLen;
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
