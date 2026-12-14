package com.example.engine;

/**
 * Lightweight 3D rigid sphere state using primitive floats for zero-GC simulation.
 * Carries real per-material physical constants (density, moment of inertia I = 2/5 m r^2,
 * static/kinetic Coulomb friction, material restitution factor, and rolling resistance).
 */
public final class Body3D {

    // Per-material physical lookup tables indexed by TextureManager.MATERIAL_*
    // 0 = Carrara Marble, 1 = Walnut Wood, 2 = Solid Copper, 3 = Honed Basalt Stone, 4 = Studio Ceramic
    private static final float[] DENSITY = new float[]{
            2.70f, // Marble: crisp billiard density
            0.85f, // Wood: genuinely light walnut
            5.20f, // Copper: heavy solid metal (~6x wood)
            3.05f, // Basalt stone: dense matte rock
            2.35f  // Ceramic checker: smooth porcelain/resin
    };

    private static final float[] RESTITUTION_FACTOR = new float[]{
            1.08f, // Marble: high elastic clack
            0.74f, // Wood: warm damped bounce
            0.80f, // Copper: solid metallic rebound
            0.56f, // Stone: deadened matte thud
            1.03f  // Ceramic: snappy billiard rebound
    };

    private static final float[] STATIC_FRICTION = new float[]{
            0.26f, // Marble: polished slick stone
            0.44f, // Wood: hand-rubbed satin grip
            0.32f, // Copper: brushed metal
            0.62f, // Stone: high-grip honed basalt
            0.30f  // Ceramic: satin calibration coat
    };

    private static final float[] KINETIC_FRICTION = new float[]{
            0.18f, // Marble
            0.33f, // Wood
            0.23f, // Copper
            0.48f, // Stone
            0.21f  // Ceramic
    };

    private static final float[] ROLLING_RESISTANCE = new float[]{
            0.005f, // Marble: coasts smoothly across glass
            0.013f, // Wood: slightly more rolling damping
            0.007f, // Copper: heavy smooth coast
            0.018f, // Stone: textured matte damping
            0.006f  // Ceramic: smooth coast
    };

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
    public float invRadius;
    public float mass;
    public float invMass;
    public float invInertia;         // Solid sphere: 1 / (2/5 * m * r^2) = 2.5 * invMass / r^2
    public float restitutionFactor;  // Multiplies user restitution slider
    public float staticFriction;
    public float kineticFriction;
    public float rollingResistance;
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
        this.invRadius = 1.0f / Math.max(0.05f, radius);

        int mat = Math.abs(materialIndex) % DENSITY.length;
        this.materialIndex = mat;

        // Real solid-sphere volume mass: m = (4/3) * pi * r^3 * density
        float volume = 4.1887902f * radius * radius * radius;
        this.mass = Math.max(0.04f, volume * DENSITY[mat]);
        this.invMass = 1.0f / this.mass;
        // Exact solid-sphere inverse moment of inertia: I = (2/5) * m * r^2
        this.invInertia = 2.5f * this.invMass * this.invRadius * this.invRadius;

        this.restitutionFactor = RESTITUTION_FACTOR[mat];
        this.staticFriction = STATIC_FRICTION[mat];
        this.kineticFriction = KINETIC_FRICTION[mat];
        this.rollingResistance = ROLLING_RESISTANCE[mat];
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
