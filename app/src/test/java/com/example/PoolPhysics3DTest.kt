package com.example

import com.example.engine.PoolPhysics3D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.hypot

class PoolPhysics3DTest {

    @Test
    fun cueShot_slidesThenTransitionsToFiveSeventhsNoSlipRoll() {
        val pool = PoolPhysics3D()
        pool.rackFromApps(intArrayOf(), 0, 1.0f, 1.85f)
        // Shoot straight up (+Y) with 0 initial spin
        pool.setCueAngle((Math.PI * 0.5).toFloat())
        pool.setPowerPull(0.60f)
        assertTrue("Expected shoot() to fire", pool.shoot())

        val v0 = pool.cueBall.vy
        assertTrue("Cue ball should launch upward fast (v0=$v0)", v0 > 4.0f)

        var sawNoSlipRoll = false
        var speedAtNoSlip = 0f
        // Step up to 4 seconds at 60Hz
        for (frame in 0 until 240) {
            pool.step(1f / 60f)
            val b = pool.cueBall
            val v = hypot(b.vx.toDouble(), b.vy.toDouble()).toFloat()
            // Rolling along +Y around world X axis: wx = -vy / r (right-hand rule: v_contact = v + w x (0,0,-r) = v + (-wy*r, wx*r, 0))
            // So contact slip along Y = vy + wx * r == 0 -> wx * r == -vy!
            val slip = Math.abs(b.vy + b.wx * b.radius)
            if (!sawNoSlipRoll && frame > 2 && v > 0.5f && slip < 0.08f) {
                sawNoSlipRoll = true
                speedAtNoSlip = v
            }
        }

        assertTrue("Cue ball should transition from sliding to pure no-slip rolling", sawNoSlipRoll)
        // Exact analytical slide-to-roll transition speed for solid sphere with 0 initial spin is (5/7) * v0!
        val expectedFiveSevenths = (5.0f / 7.0f) * v0
        assertTrue(
            "Transition speed $speedAtNoSlip should be near 5/7*v0 ($expectedFiveSevenths)",
            Math.abs(speedAtNoSlip - expectedFiveSevenths) < v0 * 0.14f
        )
        assertTrue("Ball should eventually come to a clean stop", pool.areAllBallsStopped())
    }

    @Test
    fun fastShotIntoCornerPocketJaw_potsBallCleanlyWithoutTunneling() {
        val pool = PoolPhysics3D()
        pool.rackFromApps(intArrayOf(7), 1, 1.0f, 1.85f)
        // Place object ball directly in front of top-left corner pocket, cue ball aimed straight through it at full power
        val obj = pool.getObjectBall(0)
        obj.x = -0.68f
        obj.y = 1.38f
        pool.cueBall.x = -0.20f
        pool.cueBall.y = 0.60f

        val angle = atan2((obj.y - pool.cueBall.y).toDouble(), (obj.x - pool.cueBall.x).toDouble()).toFloat()
        pool.setCueAngle(angle)
        pool.setPowerPull(1.0f)
        assertTrue(pool.shoot())

        for (f in 0 until 240) {
            pool.step(1f / 60f)
            // Cue ball (if active) and any active object balls must NEVER tunnel outside play area + pocket margin
            val maxBoundX = pool.playHalfW + pool.ballRadius * 2.5f
            val maxBoundY = pool.playHalfH + pool.ballRadius * 2.5f
            if (!pool.isCueBallScratched) {
                assertTrue("Cue ball tunneled X=${pool.cueBall.x}", Math.abs(pool.cueBall.x) <= maxBoundX)
                assertTrue("Cue ball tunneled Y=${pool.cueBall.y}", Math.abs(pool.cueBall.y) <= maxBoundY)
            }
            if (!pool.isObjectBallPotted(0)) {
                assertTrue("Object ball tunneled X=${obj.x}", Math.abs(obj.x) <= maxBoundX)
                assertTrue("Object ball tunneled Y=${obj.y}", Math.abs(obj.y) <= maxBoundY)
            }
        }

        assertEquals("Object ball should pot cleanly into top-left pocket", 1, pool.pottedCount)
        assertEquals("Potted atlas slot should match object ball", 7, pool.getPottedAtlasSlot(0))
        assertTrue("Single-ball rack should report cleared", pool.isCleared)
    }

    @Test
    fun cueBallScratch_respawnsAtClearSpotWhenHeadSpotOccupied() {
        val pool = PoolPhysics3D()
        pool.rackFromApps(intArrayOf(3), 1, 1.0f, 1.85f)
        // Park object ball dead-center on the head spot!
        val headX = pool.headSpotX
        val headY = pool.headSpotY
        val obj = pool.getObjectBall(0)
        obj.x = headX
        obj.y = headY
        obj.vx = 0f; obj.vy = 0f

        // Aim cue ball straight into bottom-right pocket to force a scratch
        pool.cueBall.x = 0.72f
        pool.cueBall.y = -1.55f
        val pocketX = pool.playHalfW
        val pocketY = -pool.playHalfH
        pool.setCueAngle(atan2((pocketY - pool.cueBall.y).toDouble(), (pocketX - pool.cueBall.x).toDouble()).toFloat())
        pool.setPowerPull(0.70f)
        assertTrue(pool.shoot())

        var sawScratch = false
        for (f in 0 until 240) {
            pool.step(1f / 60f)
            if (pool.isCueBallScratched) sawScratch = true
        }
        assertTrue("Cue ball should have scratched into pocket", sawScratch)
        assertFalse("Cue ball should respawn once all balls stop", pool.isCueBallScratched)

        // Verify respawned cue ball is strictly inside play area and non-overlapping with the parked object ball!
        assertTrue(Math.abs(pool.cueBall.x) <= pool.playHalfW - pool.ballRadius)
        assertTrue(Math.abs(pool.cueBall.y) <= pool.playHalfH - pool.ballRadius)
        val dist = hypot((pool.cueBall.x - obj.x).toDouble(), (pool.cueBall.y - obj.y).toDouble()).toFloat()
        assertTrue("Respawned cue ball must clear parked ball (dist=$dist, min=${2f * pool.ballRadius})", dist >= 2.0f * pool.ballRadius - 0.002f)
    }

    @Test
    fun aimGuide_predictsObjectBallHitAndDeflectionDirection() {
        val pool = PoolPhysics3D()
        pool.rackFromApps(intArrayOf(12), 1, 1.0f, 1.85f)
        pool.cueBall.x = 0.0f
        pool.cueBall.y = -0.80f
        val obj = pool.getObjectBall(0)
        obj.x = 0.0f
        obj.y = 0.40f

        pool.setCueAngle((Math.PI * 0.5).toFloat())
        val out = FloatArray(7)
        pool.computeAimGuide(out)
        val hitType = out[2]
        val objDirX = out[3]
        val objDirY = out[4]
        val ghostX = out[5]
        val ghostY = out[6]

        assertEquals("Should predict object ball hit (hitType=1)", 1.0f, hitType, 0.01f)
        assertEquals("Object ball deflection X should be ~0", 0.0f, objDirX, 0.05f)
        assertEquals("Object ball deflection Y should be +1", 1.0f, objDirY, 0.05f)
        assertEquals("Ghost ball X should align at 0", 0.0f, ghostX, 0.02f)
        assertEquals("Ghost ball Y should be 2*r below object ball", obj.y - 2f * pool.ballRadius, ghostY, 0.03f)
    }

    @Test
    fun eightBallRack_has15BallsWith8BallCenterAndSolidStripeCorners() {
        val pool = PoolPhysics3D()
        pool.rackEightBall(intArrayOf(0, 1, 2, 3, 4), 5, 1.0f, 2.0f)
        assertEquals("8-Ball must rack all 15 regulation balls", 15, pool.objectBallCount)
        assertTrue("8-Ball game flag must be enabled", pool.isEightBallGame)
        assertEquals("Ball #8 must sit dead-center in row 3 (index 4)", 8, pool.getObjectBallNumber(4))
        assertTrue("Back-left corner (index 10) must be a Solid (1..7)", pool.getObjectBallNumber(10) in 1..7)
        assertTrue("Back-right corner (index 14) must be a Stripe (9..15)", pool.getObjectBallNumber(14) in 9..15)
        assertEquals(7, pool.getRemainingInGroup(PoolPhysics3D.GROUP_SOLIDS))
        assertEquals(7, pool.getRemainingInGroup(PoolPhysics3D.GROUP_STRIPES))
        assertEquals(PoolPhysics3D.GROUP_OPEN, pool.playerGroup)
        assertEquals(PoolPhysics3D.GAME_PLAYING, pool.gameState)
    }

    @Test
    fun eightBallRules_assignsSolidsOnLegalPot_andTriggersBallInHandOnScratch() {
        val pool = PoolPhysics3D()
        pool.rackEightBall(intArrayOf(0, 1, 2), 3, 1.0f, 2.0f)
        // Shot 1 (soft legal break in center of table, nothing potted -> table remains OPEN)
        pool.setCueAngle((Math.PI * 0.5).toFloat())
        pool.setPowerPull(0.30f)
        assertTrue(pool.shoot())
        repeat(240) { pool.step(1f / 60f) }
        assertEquals("Table remains OPEN right after break", PoolPhysics3D.GROUP_OPEN, pool.playerGroup)

        // Park Ball 0 (Solid #1) directly in front of top-left pocket and move others safely away
        for (i in 1 until pool.objectBallCount) {
            pool.getObjectBall(i).x = 0.65f
            pool.getObjectBall(i).y = -0.2f + (i % 4) * 0.25f
        }
        val solid1 = pool.getObjectBall(0)
        solid1.x = -0.76f; solid1.y = 1.72f
        pool.cueBall.x = -0.38f; pool.cueBall.y = 1.25f
        pool.setCueAngle(atan2((solid1.y - pool.cueBall.y).toDouble(), (solid1.x - pool.cueBall.x).toDouble()).toFloat())
        pool.setPowerPull(0.65f)
        assertTrue(pool.shoot())
        repeat(260) { pool.step(1f / 60f) }

        assertTrue("Solid #1 should be potted", pool.isObjectBallPotted(0))
        assertEquals("Potting a Solid on open table assigns GROUP_SOLIDS", PoolPhysics3D.GROUP_SOLIDS, pool.playerGroup)
        assertEquals(6, pool.getRemainingInGroup(PoolPhysics3D.GROUP_SOLIDS))

        // Next shot: airball foul -> activates Ball-In-Hand!
        pool.cueBall.x = -0.55f; pool.cueBall.y = -1.35f
        pool.setCueAngle((-Math.PI * 0.5).toFloat())
        pool.setPowerPull(0.25f)
        assertTrue(pool.shoot())
        repeat(240) { pool.step(1f / 60f) }
        assertTrue("Missing all balls must trigger Ball-In-Hand foul", pool.ballInHand)

        pool.placeCueBall(0.0f, -0.95f)
        assertEquals(0.0f, pool.cueBall.x, 0.05f)
        assertEquals(-0.95f, pool.cueBall.y, 0.05f)
    }

    @Test
    fun eightBallRules_dualLineAimComputesCutTangentVector() {
        val pool = PoolPhysics3D()
        pool.rackFromApps(intArrayOf(12), 1, 1.0f, 1.85f)
        pool.cueBall.x = 0.0f
        pool.cueBall.y = -0.80f
        val obj = pool.getObjectBall(0)
        // Offset object ball slightly to the right -> 30-deg cut shot!
        obj.x = pool.ballRadius * 1.0f
        obj.y = 0.20f
        pool.setCueAngle((Math.PI * 0.5).toFloat())
        val out9 = FloatArray(9)
        pool.computeAimGuide(out9)
        assertEquals(1.0f, out9[2], 0.01f)
        // Cue tangent deflection must be non-zero & perpendicular to object ball direction!
        val tMag = hypot(out9[7].toDouble(), out9[8].toDouble()).toFloat()
        val dot = out9[3] * out9[7] + out9[4] * out9[8]
        assertTrue("Cut shot must produce visible cue-ball tangent deflection (tMag=$tMag)", tMag > 0.25f)
        assertEquals("Cue tangent must be perpendicular to object-ball trajectory", 0f, dot, 0.02f)
    }
}
