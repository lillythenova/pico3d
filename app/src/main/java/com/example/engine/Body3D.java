package com.example.engine;

/**
 * Lightweight 3D rigid sphere state using primitive floats for zero-GC simulation.
 */
public final class Body3D {

    public float x, y, z;
    public float prevX, prevY, prevZ;
    public float vx, vy, vz;
    // Low-pass filtered post-constraint displacement velocity (cancels zero-mean pile jitter
    // while preserving 100% of real rolling motion at any tilt angle)
    public float smoothVx, smoothVy, smoothVz;

    // Angular velocity (rad/s) around world X, Y, Z axes
    public float wx, wy, wz;

    // Unit orientation quaternion for smooth, gimbal-lock-free 3D rolling
    public float qx = 0f, qy = 0f, qz = 0f, qw = 1f;

    public float radius;
    public float mass;
    public float invMass;
    public int materialIndex;

    public boolean isGrabbed;
    public float highlight;
    public int contactCount;

    public Body3D(float x, float y, float z, float radius, int materialIndex) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.prevX = x;
        this.prevY = y;
        this.prevZ = z;
        this.radius = radius;
        // Mass proportional to sphere volume (r^3)
        this.mass = Math.max(0.05f, radius * radius * radius * 12.0f);
        this.invMass = 1.0f / this.mass;
        this.materialIndex = materialIndex;
    }

    public float linearSpeedSq() {
        return vx * vx + vy * vy + vz * vz;
    }

    public float smoothSpeedSq() {
        return smoothVx * smoothVx + smoothVy * smoothVy + smoothVz * smoothVz;
    }

    public float angularSpeedSq() {
        return wx * wx + wy * wy + wz * wz;
    }
}
