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
}
