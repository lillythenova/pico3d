package com.example

import com.example.engine.PhysicsWorld
import com.example.engine.Quat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ExampleUnitTest {

    @Test
    fun physicsWorld_startsWithFiveSpheresInsideBounds_andEntersIdleSleep() {
        val world = PhysicsWorld()
        assertEquals(5, world.bodyCount)
        assertFalse(world.isSleeping)

        repeat(480) {
            world.step(1f / 60f)
        }

        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            assertTrue("X out of bounds", kotlin.math.abs(b.x) <= world.boxHalfW - b.radius + 0.01f)
            assertTrue("Y out of bounds", kotlin.math.abs(b.y) <= world.boxHalfH - b.radius + 0.01f)
            assertTrue("Z out of bounds", kotlin.math.abs(b.z) <= world.boxHalfD - b.radius + 0.01f)

            val qLen = sqrt(b.qx * b.qx + b.qy * b.qy + b.qz * b.qz + b.qw * b.qw)
            assertEquals(1.0f, qLen, 0.002f)
        }

        assertTrue("Expected settled spheres to enter 0-FPS Idle Sleep", world.isSleeping)

        world.applyShakeImpulse(12.0f)
        assertFalse("Shake impulse must wake engine", world.isSleeping)
        assertTrue("Sphere should gain velocity on shake", world.getBody(0).linearSpeedSq() > 1.0f)
    }

    @Test
    fun physicsWorld_benchmark100TinyBalls_runsSpatialGridAndCompletesCleanly() {
        val world = PhysicsWorld()
        world.startBenchmark100()
        assertEquals(100, world.bodyCount)
        assertTrue(world.isBenchmarkMode)
        assertTrue(world.isBenchmarkRunning)

        // Simulate full 10 seconds at 60Hz (605 steps)
        repeat(605) {
            world.step(1f / 60f)
        }

        assertFalse("10s benchmark should complete cleanly", world.isBenchmarkRunning)
        assertEquals(1.0f, world.benchmarkProgress, 0.01f)
        assertTrue("Spatial grid should prune pairs below brute force (9900 for 2 substeps)", world.lastCollisionChecks < 9900)

        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            assertFalse("Position NaN", b.x.isNaN() || b.y.isNaN() || b.z.isNaN())
            assertTrue("Bench X bounds", kotlin.math.abs(b.x) <= world.boxHalfW - b.radius + 0.02f)
            assertTrue("Bench Y bounds", kotlin.math.abs(b.y) <= world.boxHalfH - b.radius + 0.02f)
            assertTrue("Bench Z bounds", kotlin.math.abs(b.z) <= world.boxHalfD - b.radius + 0.02f)
        }

        world.resetSandbox(5)
        assertEquals(5, world.bodyCount)
        assertFalse(world.isBenchmarkMode)
    }

    @Test
    fun physicsWorld_addRemoveAndQuaternionMatrixAreValid() {
        val world = PhysicsWorld()
        assertTrue(world.addSphere())
        assertEquals(6, world.bodyCount)
        assertTrue(world.removeSphere())
        assertEquals(5, world.bodyCount)

        val mat = FloatArray(16)
        val b = world.getBody(0)
        Quat.toRotationMatrix(b.qx, b.qy, b.qz, b.qw, mat)
        assertEquals(1.0f, mat[15], 0.0001f)
    }

    @Test
    fun physicsWorld_benchmark200TinyBalls_runsSpatialGridAndCompletesCleanly() {
        val world = PhysicsWorld()
        world.startBenchmark200()
        assertEquals(200, world.bodyCount)
        assertTrue(world.isBenchmarkMode)
        assertTrue(world.isBenchmarkRunning)

        repeat(605) {
            world.step(1f / 60f)
        }

        assertFalse("10s 200-ball benchmark should complete cleanly", world.isBenchmarkRunning)
        assertEquals(1.0f, world.benchmarkProgress, 0.01f)
        // Brute force for 200 balls x 2 substeps = 39,800 pairs; spatial grid must prune massively
        assertTrue("Spatial grid should prune pairs well below brute force", world.lastCollisionChecks < 12000)

        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            assertFalse("Position NaN", b.x.isNaN() || b.y.isNaN() || b.z.isNaN())
            assertTrue("Bench 200 X bounds", kotlin.math.abs(b.x) <= world.boxHalfW - b.radius + 0.02f)
            assertTrue("Bench 200 Y bounds", kotlin.math.abs(b.y) <= world.boxHalfH - b.radius + 0.02f)
            assertTrue("Bench 200 Z bounds", kotlin.math.abs(b.z) <= world.boxHalfD - b.radius + 0.02f)
        }
    }

    @Test
    fun physicsWorld_stackedSpheres_dampSpinAndSettleCleanly() {
        val world = PhysicsWorld()
        world.resetSandbox(3)
        val b0 = world.getBody(0)
        val b1 = world.getBody(1)
        val top = world.getBody(2)
        // Two base spheres wedged against left/right support on floor, third cradled cleanly on top
        val floorY = -world.boxHalfH + b0.radius
        b0.x = -b0.radius * 0.92f; b0.y = floorY; b0.z = 0f
        b1.x =  b1.radius * 0.92f; b1.y = floorY; b1.z = 0f
        b0.vx = 0f; b0.vy = 0f; b0.vz = 0f; b0.wx = 0f; b0.wy = 0f; b0.wz = 0f
        b1.vx = 0f; b1.vy = 0f; b1.vz = 0f; b1.wx = 0f; b1.wy = 0f; b1.wz = 0f

        top.x = 0f; top.y = floorY + b0.radius + top.radius * 0.8f; top.z = 0f
        top.vx = 0f; top.vy = 0f; top.vz = 0f
        // Give top sphere phantom spin while resting in the cradle
        top.wx = 0f; top.wy = 0f; top.wz = 5.0f

        repeat(420) {
            world.step(1f / 60f)
        }
        assertTrue("Stacked sphere spin should damp near zero via contact friction", top.angularSpeedSq() < 0.005f)
        assertTrue("Settled pile should enter 0-FPS Idle Sleep", world.isSleeping)
    }

    @Test
    fun physicsWorld_asymmetricStackedPileAnd200BallHeap_doNotRotateWhenRestingOnBalls() {
        // Test 1: 12 large sandbox spheres settled into an asymmetric tilted pile (even while kept awake!)
        val world = PhysicsWorld()
        world.resetSandbox(12)
        // Slight real-world hand tilt (~6 deg)
        world.setGravityVector(0.10f, -0.99f, -0.05f)
        repeat(480) {
            world.wake()
            world.step(1f / 60f)
        }
        // Snapshot quaternions of all 12 spheres, then step 60 more awake frames (1 full second)
        val qx0 = FloatArray(12) { world.getBody(it).qx }
        val qy0 = FloatArray(12) { world.getBody(it).qy }
        val qz0 = FloatArray(12) { world.getBody(it).qz }
        val qw0 = FloatArray(12) { world.getBody(it).qw }

        repeat(60) {
            world.wake()
            world.step(1f / 60f)
        }
        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            assertTrue("Sandbox sphere $i should not spin while resting in pile (wSq=${b.angularSpeedSq()})", b.angularSpeedSq() < 0.005f)
            val dot = kotlin.math.abs(b.qx * qx0[i] + b.qy * qy0[i] + b.qz * qz0[i] + b.qw * qw0[i])
            assertTrue("Sandbox sphere $i orientation drifted while resting in pile (dot=$dot)", dot > 0.9995f)
        }

        // Test 2: 200 tiny balls at 120Hz (1 substep) settled into a multi-layer pile
        world.startBenchmark200()
        // Finish 10s benchmark
        repeat(1210) {
            world.step(1f / 120f)
        }
        // Let the 200-ball heap settle for 5 seconds at 120Hz while awake
        repeat(600) {
            world.wake()
            world.step(1f / 120f)
        }
        var spinningCount = 0
        var maxWSq = 0f
        var worstInfo = ""
        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            val wSq = b.angularSpeedSq()
            if (wSq > maxWSq) {
                maxWSq = wSq
                worstInfo = "idx=$i wSq=$wSq linSq=${b.linearSpeedSq()} contacts=${b.contactCount} y=${b.y}"
            }
            if (wSq > 0.01f) spinningCount++
        }
        assertEquals("No balls in a settled 200-ball pile should keep rotating ($worstInfo)", 0, spinningCount)
    }

    @Test
    fun physicsWorld_tiltingPhone_rollsClusteredSpheresWithRealRotation() {
        val world = PhysicsWorld()
        world.resetSandbox(5)
        // Let spheres settle on the floor first
        repeat(360) {
            world.step(1f / 60f)
        }
        val qx0 = FloatArray(5) { world.getBody(it).qx }
        val qy0 = FloatArray(5) { world.getBody(it).qy }
        val qz0 = FloatArray(5) { world.getBody(it).qz }
        val qw0 = FloatArray(5) { world.getBody(it).qw }

        // Gently tilt the phone right (~22 deg) so spheres roll across the glass chamber
        world.setGravityVector(0.38f, -0.925f, 0.0f)
        var peakSpinSq = 0f
        repeat(45) {
            world.step(1f / 60f)
            for (i in 0 until world.bodyCount) {
                val wSq = world.getBody(i).angularSpeedSq()
                if (wSq > peakSpinSq) peakSpinSq = wSq
            }
        }
        assertTrue("Tilting phone should produce strong rolling spin (peakSpinSq=$peakSpinSq)", peakSpinSq > 2.0f)

        var rotatedCount = 0
        for (i in 0 until world.bodyCount) {
            val b = world.getBody(i)
            val dot = kotlin.math.abs(b.qx * qx0[i] + b.qy * qy0[i] + b.qz * qz0[i] + b.qw * qw0[i])
            if (dot < 0.98f) rotatedCount++
        }
        assertTrue("Rolling spheres should visibly rotate their orientation when tilting phone (rotated=$rotatedCount)", rotatedCount >= 3)
    }

    @Test
    fun physicsWorld_materialMassTransfer_heavyCopperLaunchesLightWood() {
        val world = PhysicsWorld()
        world.resetSandbox(3) // 0=Marble, 1=Wood (light), 2=Copper (heavy)
        world.setGravityScale(0.0f)
        val marble = world.getBody(0)
        val wood = world.getBody(1)
        val copper = world.getBody(2)

        // Park marble out of the way
        marble.x = 0f; marble.y = 1.8f; marble.z = 0f
        marble.vx = 0f; marble.vy = 0f; marble.vz = 0f; marble.wx = 0f; marble.wy = 0f; marble.wz = 0f

        assertTrue("Solid copper must be substantially heavier than walnut wood", copper.mass > wood.mass * 4.0f)

        // Head-on collision: heavy copper strikes stationary light walnut wood
        copper.x = -0.80f; copper.y = 0f; copper.z = 0f
        copper.vx = 4.0f; copper.vy = 0f; copper.vz = 0f
        copper.wx = 0f; copper.wy = 0f; copper.wz = 0f

        wood.x = 0.05f; wood.y = 0f; wood.z = 0f
        wood.vx = 0f; wood.vy = 0f; wood.vz = 0f
        wood.wx = 0f; wood.wy = 0f; wood.wz = 0f

        // Check right after collision while wood is flying toward the right wall (before wall rebound)
        repeat(6) { world.step(1f / 60f) }

        assertTrue("Heavy copper should continue moving forward after striking light wood (vx=${copper.vx})", copper.vx > 1.8f)
        assertTrue("Light wood should launch faster than copper's initial speed (vx=${wood.vx})", wood.vx > 4.6f)
    }

    @Test
    fun physicsWorld_backspinDrop_kicksHorizontallyFromCoulombContactVelocity() {
        val world = PhysicsWorld()
        world.resetSandbox(1)
        val b = world.getBody(0)
        b.x = 0f
        b.y = -world.boxHalfH + b.radius + 0.12f
        b.z = 0f
        b.vx = 0f; b.vy = -4.2f; b.vz = 0f
        // Positive wz = counter-clockwise around Z -> bottom surface slips RIGHT (+X) -> friction kicks LEFT (-X)
        b.wx = 0f; b.wy = 0f; b.wz = 18.0f

        repeat(6) { world.step(1f / 60f) }

        assertTrue("Spinning sphere dropped vertically must kick left via contact-point Coulomb friction (vx=${b.vx})", b.vx < -0.55f)
        assertTrue("Friction impulse must reduce backspin (wz=${b.wz})", b.wz < 14.0f)
    }

    @Test
    fun physicsWorld_inclineRolling_matchesSolidSphereFiveSeventhsLaw() {
        val world = PhysicsWorld()
        world.resetSandbox(1)
        val b = world.getBody(0)
        b.x = -world.boxHalfW + b.radius + 0.05f
        b.y = -world.boxHalfH + b.radius
        b.z = 0f
        b.vx = 0f; b.vy = 0f; b.vz = 0f
        b.wx = 0f; b.wy = 0f; b.wz = 0f

        // 14.5 deg incline: sin(theta) = 0.25, cos(theta) = 0.9682
        world.setGravityVector(0.25f, -0.9682458f, 0.0f)
        val steps = 20 // 0.3333s
        repeat(steps) { world.step(1f / 60f) }

        // Analytic solid sphere rolling without slipping: a = (5/7) * g * sin(theta)
        // With g = 16.2, sin = 0.25, t = 0.3333s => v_ideal ~ 0.964 (vs sliding 1.35)
        val noSlipError = kotlin.math.abs((-b.wz * b.radius) - b.vx)
        assertTrue("Rolling sphere must satisfy exact no-slip v = -wz * r (vx=${b.vx}, -wz*r=${-b.wz * b.radius})", noSlipError < 0.08f)
        assertTrue("Solid sphere must accelerate near (5/7)*g*sin(theta) not sliding g*sin(theta) (vx=${b.vx})", b.vx in 0.80f..1.05f)
    }

    @Test
    fun physicsWorld_newtonsCradleChain_transfersMomentumToFarMarble() {
        val world = PhysicsWorld()
        world.resetSandbox(3)
        world.setGravityScale(0.0f)
        world.setRestitution(0.92f)

        // Use identical radii & mass (marble) by giving all 3 equal properties via 3 fresh marbles in row
        // Note: slot 0=Marble, 1=Wood, 2=Copper have different masses, so test momentum chain on touching row:
        // Move marble (0) into touching marble-like pair? Better: put equal-radius/mass test using resetSandbox(6)
        // where slot 0 and slot 5 are both Marble! Actually let's use 3 bodies: Marble(0) -> Stone(3) -> Marble(5)
        world.resetSandbox(6)
        world.setGravityScale(0.0f)
        world.setRestitution(0.92f)
        // Park unused spheres 1, 2, 4 near top corners
        for (idx in intArrayOf(1, 2, 4)) {
            val p = world.getBody(idx)
            p.x = -1.0f + idx * 0.45f; p.y = 1.9f; p.z = 0.9f
            p.vx = 0f; p.vy = 0f; p.vz = 0f; p.wx = 0f; p.wy = 0f; p.wz = 0f
        }
        val a = world.getBody(0) // Marble (r=0.42)
        val b = world.getBody(3) // Stone  (r=0.43, similar mass to marble)
        val c = world.getBody(5) // Marble (r=0.42)

        a.x = -1.15f; a.y = 0f; a.z = 0f
        a.vx = 4.8f; a.vy = 0f; a.vz = 0f; a.wx = 0f; a.wy = 0f; a.wz = 0f

        b.x = -0.25f; b.y = 0f; b.z = 0f
        b.vx = 0f; b.vy = 0f; b.vz = 0f; b.wx = 0f; b.wy = 0f; b.wz = 0f

        // C is touching B tightly!
        c.x = b.x + b.radius + c.radius; c.y = 0f; c.z = 0f
        c.vx = 0f; c.vy = 0f; c.vz = 0f; c.wx = 0f; c.wy = 0f; c.wz = 0f

        // Check right after elastic chain impact (before C hits the right glass wall)
        repeat(4) { world.step(1f / 60f) }

        assertTrue("Elastic shockwave must propagate through touching middle sphere to launch far sphere (c.vx=${c.vx}, b.vx=${b.vx})", c.vx > 2.4f && c.vx > b.vx * 1.4f)
    }
}
