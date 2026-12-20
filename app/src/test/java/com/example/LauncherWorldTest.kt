package com.example

import com.example.engine.LauncherGestureController
import com.example.engine.LauncherWorld
import com.example.engine.PhysicsWorld
import com.example.engine.VitaWaveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class LauncherWorldTest {

    private fun buildWorldWithApps(count: Int, letters: CharArray? = null): LauncherWorld {
        val world = LauncherWorld()
        world.setViewport(1080f, 2400f, 140f, 80f)
        val cats = IntArray(count) { 4 } // PLAY
        val lts = letters ?: CharArray(count) { ('A'.code + (it % 26)).toChar() }
        val pinned = IntArray(minOf(count, 10)) { it }
        val atlas = IntArray(count) { it }
        world.setCatalog(count, cats, lts, pinned, atlas)
        world.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        return world
    }

    @Test
    fun honeycombLayout_placesTenOrbsIn3232PatternInsideSafeViewport() {
        val w = buildWorldWithApps(10)
        assertEquals(10, w.visibleOrbCount)

        // Check zero overlap and strict safe viewport margins (clear of category bar & A-Z rail)
        val topSafe = w.gridTopNorm
        val rightSafe = w.azRailLeftNorm
        for (i in 0 until w.visibleOrbCount) {
            val x = w.orbNormX[i]
            val y = w.orbNormY[i]
            val r = w.orbNormR[i]
            val ry = r * w.aspect
            assertTrue("Orb $i left edge out of bounds (x=$x, r=$r)", x - r > 0.01f)
            assertTrue("Orb $i overlaps right A-Z rail (x=$x, r=$r, rail=$rightSafe)", x + r < rightSafe)
            assertTrue("Orb $i overlaps top category bar (y=$y, ry=$ry, top=$topSafe)", y - ry >= topSafe)
            assertTrue("Orb $i bottom out of bounds (y=$y, ry=$ry)", y + ry < 0.96f)

            for (j in i + 1 until w.visibleOrbCount) {
                val dx = (w.orbNormX[j] - x) * 1080f
                val dy = (w.orbNormY[j] - y) * 2400f
                val distPx = hypot(dx, dy)
                val minPx = (r + w.orbNormR[j]) * 1080f
                assertTrue("Orbs $i and $j overlap (dist=$distPx, min=$minPx)", distPx > minPx * 1.05f)
            }
        }

        // Row 0 has 3 orbs (same horizontal band within lively float), Row 1 has 2 orbs centered between them
        assertEquals(w.orbNormY[0], w.orbNormY[1], 0.010f)
        assertEquals(w.orbNormY[1], w.orbNormY[2], 0.010f)
        assertEquals(w.orbNormY[3], w.orbNormY[4], 0.010f)
        assertTrue("Row 1 must sit below Row 0", w.orbNormY[3] > w.orbNormY[0] + 0.05f)
        assertTrue("Row 1 left orb must stagger between Row 0 orbs 0 and 1", w.orbNormX[3] > w.orbNormX[0] && w.orbNormX[3] < w.orbNormX[1])
    }

    @Test
    fun orbitLayout_cornerOrbsStayCompletelyInsideSafeBounds() {
        val w = buildWorldWithApps(10)
        // Test top-left (0), top-right adjacent to A-Z rail (2), and bottom-right (9)
        for (cornerIdx in intArrayOf(0, 2, 9)) {
            w.openOrbit(cornerIdx, true, 4)
            repeat(40) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
            assertTrue("Orbit must stay open for corner orb $cornerIdx", w.orbitOpen)
            assertEquals(4, w.orbitSubCount)

            for (s in 0 until w.orbitSubCount) {
                val sx = w.orbitSubNormX[s]
                val sy = w.orbitSubNormY[s]
                val sr = w.orbitSubNormR[s]
                val sry = sr * w.aspect
                assertTrue("Corner $cornerIdx sub $s left clip ($sx-$sr)", sx - sr >= 0.01f)
                assertTrue("Corner $cornerIdx sub $s right clip ($sx+$sr vs rail ${w.azRailLeftNorm})", sx + sr <= w.azRailLeftNorm)
                assertTrue("Corner $cornerIdx sub $s top clip ($sy-$sry vs ${w.gridTopNorm})", sy - sry >= w.gridTopNorm)
                assertTrue("Corner $cornerIdx sub $s bottom clip ($sy+$sry)", sy + sry <= 0.96f)

                // Sub-orb must stay cleanly separated from the lifted center icon (zero swallowing behind center orb!)
                val cDistPx = hypot((sx - w.orbitCenterNormX) * 1080f, (sy - w.orbitCenterNormY) * 2400f)
                val cMinPx = (sr + w.orbitCenterNormR) * 1080f
                assertTrue("Corner $cornerIdx sub $s overlaps center icon (dist=$cDistPx, min=$cMinPx)", cDistPx > cMinPx * 1.15f)

                // Pairwise separation between all 4 orbiting action jewels (zero bunching!)
                for (k in s + 1 until w.orbitSubCount) {
                    val sDistPx = hypot((w.orbitSubNormX[k] - sx) * 1080f, (w.orbitSubNormY[k] - sy) * 2400f)
                    val sMinPx = (sr + w.orbitSubNormR[k]) * 1080f
                    assertTrue("Corner $cornerIdx subs $s & $k overlap (dist=$sDistPx, min=$sMinPx)", sDistPx > sMinPx * 1.15f)
                }
            }
            // Launch START button removed cleanly (center icon tap launches directly)
            assertEquals(0f, w.orbitStartNormHalfW, 0.001f)
            assertEquals(0f, w.orbitStartNormHalfH, 0.001f)
            w.closeOrbit()
            repeat(40) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        }
    }

    @Test
    fun azScrubber_dynamicActiveLettersOmitEmpty_andMultiPageLetterScrollsBothPages() {
        // 15 apps starting with 'S' (2 pages!), 0 apps starting with 'X' -> 'X' MUST be removed from sidebar!
        val letters = CharArray(15) { 'S' }
        val w = buildWorldWithApps(15, letters)

        assertEquals("Only letters with installed apps should appear on sidebar", 1, w.activeAzCount)
        assertEquals('S', w.getActiveAzChar(0))
        assertEquals("Empty letter 'X' must not exist on sidebar", -1, w.findActiveAzIndexForChar('X'))

        val railX = w.azRailCenterNormX
        val topY = w.azRailTopNorm + 0.02f
        val botY = w.azRailBotNorm - 0.02f

        // Touch top of 'S' band -> filters real 3D grid to 'S' (15 apps = 2 pages, Page 0)
        w.onAzTouchMove(railX, topY)
        repeat(10) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue(w.tubeFilterActive)
        assertEquals(0, w.scrubberLetterIdx)
        assertEquals(2, w.pageCount)
        assertEquals(0, w.pageIndex)
        assertEquals(15, w.scrubberLetterTotalApps)

        // Continue sliding downward within multi-page 'S' band -> smoothly flips to Page 1!
        w.onAzTouchMove(railX, botY)
        repeat(10) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertEquals("Sliding down inside a 2-page letter must advance to Page 2", 1, w.pageIndex)

        // Slide left into fan zone to LOCK letter 'S' and scroll vertically down to reach app #14
        w.onAzTouchMove(0.72f, topY)
        assertTrue("Sliding left into fan must lock active letter", w.scrubberLetterLocked)
        w.onAzTouchMove(0.72f, topY + 0.35f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        assertEquals("Letter 'S' must remain locked while scrolling dense fan", 0, w.scrubberLetterIdx)
        assertTrue("Scroll offset must advance past first 6 apps (offset=${w.scrubberFanScrollOffset})", w.scrubberFanScrollOffset >= 6)

        val focusSlot = w.scrubberFocusedSlot.coerceIn(0, w.scrubberFanCount - 1)
        val fx = w.scrubberFanNormX[focusSlot]
        val fy = w.scrubberFanNormY[focusSlot]
        val launched = w.onAzTouchUp(fx, fy)
        assertTrue("Releasing on focused orb must launch app (got $launched)", launched in 0..14)
    }

    @Test
    fun catalogRemoval_prunesOpenOrbitSafely() {
        val w = buildWorldWithApps(10)
        w.openOrbit(3, true, 4)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        assertTrue(w.orbitOpen)

        // Remove apps down to 2 -> app 3 no longer exists!
        val cats = intArrayOf(4, 4)
        val lts = charArrayOf('A', 'B')
        val pinned = intArrayOf(0, 1)
        val atlas = intArrayOf(0, 1)
        w.setCatalog(2, cats, lts, pinned, atlas)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)

        assertFalse("Open Orbit must close cleanly when its app is uninstalled", w.orbitOpen)
        assertEquals(2, w.visibleOrbCount)
    }

    @Test
    fun idleSettled_becomesTrueAfterSpringsConverge() {
        val w = buildWorldWithApps(10)
        w.pressOrbRipple(4)
        w.onHorizontalDrag(-0.35f)
        w.onHorizontalRelease(-1.5f)
        assertFalse("Active spring motion must not report idle", w.isIdleSettled())

        repeat(240) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue("Launcher wobbly springs must still converge to idle sleep within ~3.8s", w.isIdleSettled())
        assertTrue("Horizontal swipe left must advance category", abs(w.categoryIndex - 1) == 0)
    }

    @Test
    fun exitSandboxMode_recoversPinchProgressAndRestoresHome() {
        val w = buildWorldWithApps(10)
        w.onPinchProgress(0.92f)
        assertTrue(w.onPinchRelease())
        assertTrue(w.sandboxActive)
        w.exitSandboxMode()
        assertFalse(w.sandboxActive)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue("pinchProgress must return to 0 after exitSandboxMode (was ${w.pinchProgress})", w.pinchProgress < 0.02f)
    }

    @Test
    fun missingLettersAzTransition_glidesSmoothlyWithZeroBounceAndCorrectMultiPageEntry() {
        // Sparse alphabet with many missing letters: A(2), D(1), M(14 = 2 pages!), S(3), '1'(normalized to '#')
        val lts = charArrayOf(
            'A', 'A',
            'D',
            'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M', 'M',
            'S', 'S', 'S',
            '1'
        )
        val n = lts.size
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        w.setCatalog(n, IntArray(n) { 4 }, lts, IntArray(4) { it }, IntArray(n) { it })

        assertEquals("Only 5 active buckets (A, D, M, S, #) should exist", 5, w.activeAzCount)
        assertEquals(w.getAzTickNormY(0), w.tubeBallNormY, 0.002f)

        val rx = w.azRailCenterNormX
        // Touch 'A' then slide across missing-letter gap directly to 'D'
        w.onAzTouchMove(rx, w.getAzTickNormY(0))
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        assertEquals(2, w.visibleOrbCount)

        w.onAzTouchMove(rx, w.getAzTickNormY(1)) // A -> D (skips B, C)
        assertTrue("Downward letter change must initiate positive glide offset", w.letterGlideOffset > 0.2f)
        for (f in 0 until 60) {
            w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
            assertTrue("Letter glide must NEVER bounce past 0 (offset=${w.letterGlideOffset})", w.letterGlideOffset >= -0.001f)
        }
        assertEquals(0f, w.letterGlideOffset, 0.005f)
        assertEquals(1, w.visibleOrbCount)

        // Jump to '#' (contains normalized '1' app) -> must remain filtered and show 1 orb!
        w.onAzTouchMove(rx, w.getAzTickNormY(4))
        repeat(40) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue("Normalized '#' bucket must keep tubeFilterActive", w.tubeFilterActive)
        assertEquals(1, w.visibleOrbCount)

        // Slide UP from 'S' (idx 3) into the bottom edge of multi-page 'M' (idx 2, 2 pages):
        // must land immediately on Page 2 (index 1) without snapping to Page 1 then reversing!
        w.onAzTouchMove(rx, w.getAzTickNormY(3))
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        val mY = w.getAzTickNormY(2)
        val sY = w.getAzTickNormY(3)
        val bottomEdgeOfM = mY + (sY - mY) * 0.42f
        w.onAzTouchMove(rx, bottomEdgeOfM)
        assertEquals(2, w.scrubberLetterIdx)
        assertEquals(2, w.pageCount)
        assertEquals("Entering 2-page letter 'M' from below must land directly on Page 2", 1, w.pageIndex)
        assertEquals(1f, w.pageVisualPos, 0.01f)
    }

    @Test
    fun catalogShift_closesOpenOrbitWhenEarlierAppRemoved() {
        val w = buildWorldWithApps(10)
        w.openOrbit(3, true, 4)
        assertTrue(w.orbitOpen)
        // Simulate uninstall of app #1 shifting indices 2..9 down by 1 (so index 3 now holds atlasSlot 4)
        val n = 9
        val cats = IntArray(n) { 2 }
        val lts = CharArray(n) { 'A' }
        val pinned = IntArray(n) { it }
        val shiftedSlots = IntArray(n) { if (it < 1) it else it + 1 }
        w.setCatalog(n, cats, lts, pinned, shiftedSlots)
        assertFalse("Orbit must close if parent index now refers to a different app", w.orbitOpen)
    }

    @Test
    fun shakeAndTilt_produceFunBouncyVitaWobble() {
        val w = buildWorldWithApps(10)
        repeat(60) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        val restX = w.orbNormX[0]

        w.applyShakeImpulse(1.0f, 0.5f, 1.5f)
        repeat(8) { w.step(0.016f, 0.65f, -0.75f, 0f, 3.0f, 1.0f) }

        val movedDx = abs(w.orbNormX[0] - restX)
        assertTrue("Orbs should visibly wobble on tilt/shake (dx=$movedDx)", movedDx > 0.022f)
        val rotMag = abs(w.orbQuat[0]) + abs(w.orbQuat[1]) + abs(w.orbQuat[2])
        assertTrue("Orbs should rock playfully in 3D when wobbling (rot=$rotMag)", rotMag > 0.08f)
    }

    @Test
    fun glassTubeDrag_filtersMainHoneycombGridAndSpinsBall() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 120f, 60f)
        val n = 12
        val cats = IntArray(n) { 2 }
        val letters = CharArray(n) { if (it < 4) 'M' else 'A' }
        val pinned = IntArray(10) { it }
        val slots = IntArray(n) { it }
        w.setCatalog(n, cats, letters, pinned, slots)

        assertEquals("Only 'A' and 'M' have installed apps", 2, w.activeAzCount)
        val mIdx = w.findActiveAzIndexForChar('M')
        assertEquals(1, mIdx)
        val mY = w.getAzTickNormY(mIdx)
        w.onAzTouchMove(w.azRailCenterNormX, mY)
        repeat(20) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }

        assertTrue("Glass tube should filter main honeycomb grid in place", w.tubeFilterActive)
        assertEquals("Main grid should show exactly the 4 'M' apps", 4, w.visibleOrbCount)
        assertTrue("3D marble inside tube should physically roll", abs(w.tubeBallSpinRad) > 0.05f)
    }

    @Test
    fun horizontalCategoryScroll_keepsBothCategoriesVisibleUntilOffScreen() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        val n = 12
        // Apps 0..5 pinned on Home (cat 0), apps 6..11 in Games (cat 1)
        val cats = IntArray(n) { if (it < 6) 4 else 1 }
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val pinned = IntArray(6) { it }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, pinned, atlas)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }

        // Drag halfway from Home (0) -> Games (1): BOTH outgoing Home apps & incoming Games apps must be visible!
        w.onHorizontalDrag(-0.36f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        val hasHomeApps = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 0..5 }
        val hasGamesApps = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 6..11 }
        assertTrue("Outgoing Home category icons must stay visible mid-swipe", hasHomeApps)
        assertTrue("Incoming Games category icons must slide in simultaneously", hasGamesApps)

        // Release finger -> categoryIndex becomes 1, and outgoing Home icons MUST keep gliding off left!
        w.onHorizontalRelease(-0.9f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        assertEquals(1, w.categoryIndex)
        val stillHasHomeAfterRelease = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 0..5 }
        assertTrue("Outgoing category must finish gliding off-screen instead of vanishing on release", stillHasHomeAfterRelease)
    }

    @Test
    fun slideTransitions_horizontalAndVerticalHaveZeroBounceOvershoot() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        val n = 20
        val cats = IntArray(n) { 1 } // Games (2 pages of 10 apps!)
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val pinned = IntArray(6) { it }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, pinned, atlas)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }

        // 1. Horizontal category slide 0 -> 1 must converge cleanly with ZERO overshoot/bounce!
        w.onHorizontalDrag(-0.30f)
        w.onHorizontalRelease(-0.8f)
        assertEquals(1, w.categoryIndex)
        for (f in 0 until 90) {
            w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
            assertTrue("Category slide must not bounce past 1.0 (pos=${w.categoryVisualPos})", w.categoryVisualPos <= 1.005f)
        }
        assertEquals(1.0f, w.categoryVisualPos, 0.01f)

        // 2. Vertical page slide 0 -> 1 must converge cleanly with ZERO overshoot/bounce!
        w.onVerticalDrag(-0.30f)
        w.onVerticalRelease(-0.8f)
        assertEquals(1, w.pageIndex)
        for (f in 0 until 90) {
            w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
            assertTrue("Vertical page slide must not bounce past 1.0 (pos=${w.pageVisualPos})", w.pageVisualPos <= 1.005f)
        }
        assertEquals(1.0f, w.pageVisualPos, 0.01f)
    }

    @Test
    fun glassTubeScroll_pitches3DOrbsInScrollDirection_andHasGenerousNiagaraSizeAndBottomPadding() {
        val w = buildWorldWithApps(10)
        // Tall Niagara sidebar + proper Home bottom padding above gesture bar
        assertTrue("Sidebar should be tall and easy to reach (span=${w.azRailBotNorm - w.azRailTopNorm})", (w.azRailBotNorm - w.azRailTopNorm) >= 0.55f)
        assertTrue("Home grid should leave clean bottom padding above nav bar (gridBotNorm=${w.gridBotNorm})", w.gridBotNorm <= 0.89f)

        // Slide DOWN along the right glass bar -> front of 3D orbs pitches DOWN (+qx -> -Y face normal)
        val railX = w.azRailCenterNormX
        w.onAzTouchMove(railX, w.azRailTopNorm + 0.05f)
        w.onAzTouchMove(railX, w.azRailTopNorm + 0.25f)
        repeat(6) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        val qxDown = w.orbQuat[0]
        assertTrue("Sliding down must pitch 3D logos downward (qxDown=$qxDown)", qxDown > 0.06f)

        // Slide UP along the right glass bar -> front of 3D orbs pitches UP (-qx -> +Y face normal)
        w.onAzTouchMove(railX, w.azRailTopNorm + 0.04f)
        repeat(6) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        val qxUp = w.orbQuat[0]
        assertTrue("Sliding up must pitch 3D logos upward (qxUp=$qxUp)", qxUp < -0.04f)
    }

    @Test
    fun emptyHome_staysEmpty_andSwipeUpOpens3DAllAppsDrawer() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        val n = 12
        val cats = IntArray(n) { 1 + (it % 4) }
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, IntArray(0), atlas)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)

        assertEquals("Empty Home must stay empty and never refill automatically", 0, w.visibleOrbCount)

        // Swipe up from empty Home -> opens 100% 3D All-Apps Drawer!
        w.onVerticalDrag(-0.22f)
        val openedSearch = w.onVerticalRelease(-1.1f)
        assertFalse("Swiping up must open 3D drawer, not Search", openedSearch)
        assertTrue("Swiping up on Home must open 3D All-Apps Drawer", w.allAppsDrawerOpen)
        assertEquals("3D All-Apps Drawer should display first 10 installed apps", 10, w.visibleOrbCount)

        // Pull down at page 0 of 3D All-Apps Drawer -> returns cleanly to empty Home!
        w.onVerticalDrag(0.22f)
        w.onVerticalRelease(1.1f)
        assertFalse("Pulling down at top of 3D drawer must return to Home", w.allAppsDrawerOpen)
        assertEquals("Home should still stay empty after closing 3D drawer", 0, w.visibleOrbCount)
    }

    @Test
    fun landscapeHoneycomb_placesTenOrbsInTwoWideStaggeredRowsWithZeroOverlap() {
        val w = LauncherWorld()
        w.setViewport(2400f, 1080f, 60f, 40f)
        val n = 10
        val cats = IntArray(n) { 1 }
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val pinned = IntArray(n) { it }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, pinned, atlas)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)

        assertEquals(10, w.visibleOrbCount)
        // Row 0 has 5 orbs across, Row 1 has 5 orbs below them
        assertEquals(w.orbNormY[0], w.orbNormY[4], 0.015f)
        assertEquals(w.orbNormY[5], w.orbNormY[9], 0.015f)
        assertTrue("Landscape Row 1 must sit cleanly below Row 0", w.orbNormY[5] > w.orbNormY[0] + 0.20f)
        for (i in 0 until w.visibleOrbCount) {
            for (j in i + 1 until w.visibleOrbCount) {
                val dx = (w.orbNormX[j] - w.orbNormX[i]) * 2400f
                val dy = (w.orbNormY[j] - w.orbNormY[i]) * 1080f
                val distPx = hypot(dx, dy)
                val minPx = (w.orbNormR[i] + w.orbNormR[j]) * 2400f
                assertTrue("Landscape orbs $i and $j overlap (dist=$distPx, min=$minPx)", distPx > minPx * 1.04f)
            }
        }
    }

    @Test
    fun toolsOrMiscToHome_glidesLinearlyWithoutWrapTweak() {
        val w = buildWorldWithApps(10)
        // Jump to Tools (4) and settle
        w.setCategory(4)
        repeat(120) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertEquals(4, w.categoryIndex)

        // Tap Home (0) -> must glide smoothly leftward 4 -> 0 with ZERO forward wrap past 5!
        w.setCategory(0)
        var prevPos = w.categoryVisualPos
        var prevParallax = w.waveParallaxX
        for (frame in 0 until 90) {
            w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
            assertTrue("Tools->Home must never wrap past Tools (pos=${w.categoryVisualPos})", w.categoryVisualPos <= 4.05f)
            assertTrue("Clamped delta must stay bounded in [-1, 1]", w.getClampedCategoryDelta() in -1.0f..1.0f)
            assertTrue("Wave parallax must stay continuous with zero snap (jump=${abs(w.waveParallaxX - prevParallax)})", abs(w.waveParallaxX - prevParallax) < 0.20f)
            assertTrue("Position must move continuously without jump (dp=${abs(w.categoryVisualPos - prevPos)})", abs(w.categoryVisualPos - prevPos) < 0.45f)
            prevPos = w.categoryVisualPos
            prevParallax = w.waveParallaxX
        }
        assertEquals(0f, w.categoryVisualPos, 0.02f)
    }

    @Test
    fun customWaveThemeAndExpandedSandboxCap_areValid() {
        val out = FloatArray(24)
        for (argb in intArrayOf(0xFF00E5FF.toInt(), 0xFFD91E48.toInt(), 0xFF1A1E28.toInt(), 0xFFFFFFFF.toInt())) {
            VitaWaveTheme.buildCustomThemeFromArgb(argb, out)
            for (i in 0 until 24) {
                assertTrue("Theme component $i out of [0,1] (${out[i]})", out[i] in 0f..1f && !out[i].isNaN())
            }
        }
        val pw = PhysicsWorld()
        pw.resetSandbox(20)
        assertEquals("Physics Sandbox must support >12 spheres", 20, pw.bodyCount)
        assertTrue("Adding beyond 20 spheres must succeed", pw.addSphere())
        assertEquals(21, pw.bodyCount)
        val added = pw.addSpheres(250)
        assertEquals("Sandbox must support up to MAX_SANDBOX_SPHERES (250)", PhysicsWorld.MAX_SANDBOX_SPHERES, pw.bodyCount)
        assertEquals(PhysicsWorld.MAX_SANDBOX_SPHERES - 21, added)
        repeat(10) { pw.step(1f / 60f) }
        for (i in 0 until pw.bodyCount) {
            val b = pw.getBody(i)
            assertFalse("Sphere $i NaN at max capacity", b.x.isNaN() || b.y.isNaN() || b.z.isNaN())
        }
    }

    @Test
    fun verticalPageScroll_keepsBothPagesVisibleUntilIconsLeaveScreen() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        val n = 20
        val cats = IntArray(n) { 4 } // Tools (2 pages of 10 apps!)
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, IntArray(0), atlas)
        w.setCategory(4)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertEquals(2, w.pageCount)
        assertEquals(10, w.visibleOrbCount)

        // Drag upward ~35% of screen -> BOTH Page 0 and Page 1 must be visible simultaneously (nothing vanishes early!)
        w.onVerticalDrag(-0.35f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        val hasPage0WhileDragging = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 0..9 }
        val hasPage1WhileDragging = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 10..19 }
        assertTrue("Page 0 icons must stay visible until off-screen while dragging", hasPage0WhileDragging)
        assertTrue("Page 1 icons must slide in simultaneously from bottom", hasPage1WhileDragging)

        // Release finger -> pageIndex advances to 1, and Page 0 icons MUST stay visible as they glide off top!
        w.onVerticalRelease(-0.8f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        assertEquals(1, w.pageIndex)
        val hasPage0AfterRelease = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] in 0..9 }
        assertTrue("Page 0 must keep gliding off screen after release instead of disappearing mid-screen", hasPage0AfterRelease)

        // Once spring settles on Page 1 -> exactly Page 1's 10 orbs remain
        repeat(120) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertEquals(10, w.visibleOrbCount)
        assertTrue("Settled Page 1 should show apps 10..19", (0 until w.visibleOrbCount).all { w.orbAppIdx[it] in 10..19 })
    }

    @Test
    fun verticalScrollNearTopBar_recessesOrbsBehindCategoryBarWithoutClipping() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        val n = 20
        val cats = IntArray(n) { 4 }
        val letters = CharArray(n) { ('A'.code + it).toChar() }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats, letters, IntArray(0), atlas)
        w.setCategory(4)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }

        // Scroll upward so Row 0 orbs glide directly behind the top Category Bar (~catBarNormY)
        w.onVerticalDrag(-0.14f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        var checkedBehindBar = 0
        for (i in 0 until w.visibleOrbCount) {
            if (w.orbNormY[i] < w.gridTopNorm) {
                checkedBehindBar++
                assertTrue(
                    "Scrolling orb crossing top bar must recess in depth behind bar (ny=${w.orbNormY[i]}, z=${w.orbDepthZ[i]})",
                    w.orbDepthZ[i] < 0.05f
                )
            }
        }
        assertTrue("Expected at least one scrolling orb passing behind top bar", checkedBehindBar > 0)
    }

    @Test
    fun settings3DDeck_glossTileVisibleAndLandscapeLayoutHasZeroOverlap() {
        for (landscape in booleanArrayOf(false, true)) {
            val w = LauncherWorld()
            if (landscape) {
                w.setViewport(2856f, 1280f, 50f, 40f)
            } else {
                w.setViewport(1280f, 2856f, 140f, 80f)
            }
            w.openSettings()
            for (wpMode in intArrayOf(0, 2)) {
                w.settingsWallpaperMode = wpMode
                assertTrue("Icon Gloss setting must be visible (land=$landscape, wp=$wpMode)",
                    w.isSettingControlVisible(LauncherWorld.SET_ICON_GLOSS))

                val glossX = w.getSettingControlCenterX(LauncherWorld.SET_ICON_GLOSS)
                val glossY = w.getSettingControlCenterY(LauncherWorld.SET_ICON_GLOSS)
                assertEquals("Tapping Gloss tile must hit SET_ICON_GLOSS",
                    LauncherWorld.SET_ICON_GLOSS, w.hitTestSettingsDeck(glossX, glossY))

                val panelHw = w.getSettingsPanelHalfW()
                val panelCy = w.getSettingsPanelCenterY()
                val panelHh = w.getSettingsPanelHalfH()
                for (i in 0 until LauncherWorld.SET_TOTAL) {
                    if (!w.isSettingControlVisible(i)) continue
                    val cx = w.getSettingControlCenterX(i)
                    val cy = w.getSettingControlCenterY(i)
                    val hw = w.getSettingControlHalfW(i)
                    val hh = w.getSettingControlHalfH(i)
                    assertTrue("Control $i exceeds panel X (land=$landscape, wp=$wpMode)",
                        cx - hw >= 0.50f - panelHw - 0.005f && cx + hw <= 0.50f + panelHw + 0.005f)
                    assertTrue("Control $i exceeds panel Y (land=$landscape, wp=$wpMode)",
                        cy - hh >= panelCy - panelHh - 0.005f && cy + hh <= panelCy + panelHh + 0.005f)
                    for (j in i + 1 until LauncherWorld.SET_TOTAL) {
                        if (!w.isSettingControlVisible(j)) continue
                        val dx = abs(cx - w.getSettingControlCenterX(j))
                        val dy = abs(cy - w.getSettingControlCenterY(j))
                        val overlapX = dx < (hw + w.getSettingControlHalfW(j)) * 0.96f
                        val overlapY = dy < (hh + w.getSettingControlHalfH(j)) * 0.96f
                        assertFalse("Settings controls $i and $j overlap (land=$landscape, wp=$wpMode)",
                            overlapX && overlapY)
                    }
                }
            }
        }
    }

    @Test
    fun categoryTabTapAndPage2Swipe_neverDropOrSnapIconsMidTransition() {
        val w = LauncherWorld()
        w.setViewport(1080f, 2400f, 140f, 80f)
        // Populate every category (0..5) with apps, and give category 5 (Misc) 2 full pages (16 apps)
        val cats = ArrayList<Int>()
        val letters = ArrayList<Char>()
        for (c in 1..4) {
            repeat(6) { k -> cats.add(c); letters.add(('A'.code + k).toChar()) }
        }
        val miscStart = cats.size
        repeat(16) { k -> cats.add(5); letters.add(('A'.code + k).toChar()) }
        val n = cats.size
        val pinned = IntArray(6) { it }
        val atlas = IntArray(n) { it }
        w.setCatalog(n, cats.toIntArray(), letters.toCharArray(), pinned, atlas)
        w.setCategory(5)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }

        // Flip Misc to Page 2 (apps miscStart+10 .. miscStart+15)
        w.onVerticalDrag(-0.35f)
        w.onVerticalRelease(-0.9f)
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertEquals(1, w.pageIndex)

        // Swipe horizontally from Misc Page 2 -> Tools: outgoing Page 2 icons must NOT snap to Page 1!
        w.onHorizontalDrag(0.28f)
        w.onHorizontalRelease(0.85f)
        w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
        val hasMiscPage2 = (0 until w.visibleOrbCount).any { w.orbAppIdx[it] >= miscStart + 10 }
        assertTrue("Outgoing Misc Page 2 icons must remain visible while gliding off-screen", hasMiscPage2)

        // Tap Home (0) from Tools (4): crossing intermediate categories 3, 2, 1 must NEVER produce a 0-orb flash frame!
        repeat(90) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        w.setCategory(0)
        for (f in 0 until 60) {
            w.step(0.016f, 0f, -1f, 0f, 0f, 0f)
            assertTrue("Frame $f (pos=${w.categoryVisualPos}) flashed empty during Misc/Tools->Home glide!", w.visibleOrbCount > 0)
        }
    }

    @Test
    fun holdEmptySpaceFromIdle_staysTouchActiveAndOpensSettings() {
        val w = buildWorldWithApps(5)
        repeat(120) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue("World should be settled in 0-FPS idle", w.isIdleSettled)

        var opened = false
        val gc = LauncherGestureController(w, object : LauncherGestureController.Listener {
            override fun onOrbTap(appIdx: Int) {}
            override fun onOrbLongPress(appIdx: Int) {}
            override fun onLaunchApp(appIdx: Int) {}
            override fun onOrbitSubAction(appIdx: Int, subIdx: Int, systemMode: Boolean) {}
            override fun onOpenSearch() {}
            override fun onOpenSettings() { opened = true }
            override fun onEnterSandbox() {}
            override fun onExitSandbox() {}
            override fun onHaptic(heavy: Boolean) {}
        })

        gc.onDown(0.50f, 0.88f, 1000L)
        assertTrue("Holding finger on empty space must keep render loop active from 0-FPS sleep", gc.isTouchActive)
        gc.onFrame(1500L)
        assertTrue("420ms hold on empty space must open 3D Settings", w.settingsOpen && opened)
        gc.onUp(0.50f, 0.88f, 1520L)
        assertFalse("Releasing finger clears active touch flag", gc.isTouchActive)
    }

    @Test
    fun privateSpaceBubbles_stayIsolatedSupportOrbitAndHitTestActionBar() {
        val w = buildWorldWithApps(8)
        w.setPrivateCatalog(4, intArrayOf(200, 201, 202, 203))
        assertFalse(w.privateSpaceOpen)
        // Public grid must NOT contain any private app indices
        for (i in 0 until w.visibleOrbCount) {
            assertFalse(LauncherWorld.isPrivateAppIdx(w.orbAppIdx[i]))
        }

        // Open 3D Private Space Bubbles -> shows ONLY the 4 private orbs with exact atlas slots
        w.openPrivateSpace()
        repeat(60) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue(w.privateSpaceOpen)
        assertEquals(4, w.visibleOrbCount)
        for (i in 0 until w.visibleOrbCount) {
            assertTrue(LauncherWorld.isPrivateAppIdx(w.orbAppIdx[i]))
            assertEquals(200 + i, w.orbAtlasSlot[i])
        }
        assertEquals(0f, w.getCategoryActiveWeight(0), 0.001f)

        // Long-press 3D Orbit works cleanly on a Private Space bubble!
        val firstPrivIdx = w.orbAppIdx[0]
        w.openOrbit(firstPrivIdx, true, 4)
        assertTrue(w.orbitOpen)
        assertEquals(firstPrivIdx, w.orbitParentAppIdx)
        w.closeOrbit()

        // Bottom 3D Lock / Manage / Done bar hit-tests accurately
        assertEquals(LauncherWorld.PRIV_ACT_LOCK, w.hitTestPrivateBar(LauncherWorld.PRIV_BAR_CX[0], LauncherWorld.PRIV_BAR_Y))
        assertEquals(LauncherWorld.PRIV_ACT_MANAGE, w.hitTestPrivateBar(LauncherWorld.PRIV_BAR_CX[1], LauncherWorld.PRIV_BAR_Y))
        assertEquals(LauncherWorld.PRIV_ACT_EXIT, w.hitTestPrivateBar(LauncherWorld.PRIV_BAR_CX[2], LauncherWorld.PRIV_BAR_Y))

        // Returning from a launched app preserves Private Space bubbles & bottom Lock bar!
        w.onReturnFromLaunchedApp()
        repeat(15) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertTrue("Returning from an app must keep Private Space open", w.privateSpaceOpen)
        assertTrue("Bottom Lock/Manage/Done bar must stay visible", w.privateSpaceAnimProgress > 0.9f)
        assertEquals(4, w.visibleOrbCount)

        // Pressing Home while already on launcher (returnToHomeRoot) cleanly exits Private Space AND rebuilds Home bubbles
        w.returnToHomeRoot()
        repeat(30) { w.step(0.016f, 0f, -1f, 0f, 0f, 0f) }
        assertFalse(w.privateSpaceOpen)
        for (i in 0 until w.visibleOrbCount) {
            assertFalse("returnToHomeRoot must never leave stranded private bubbles", LauncherWorld.isPrivateAppIdx(w.orbAppIdx[i]))
        }

        // Locking/closing Private Space restores normal public orbs with zero leakage
        w.openPrivateSpace()
        w.closePrivateSpace()
        w.setPrivateCatalog(0, null)
        assertFalse(w.privateSpaceOpen)
        for (i in 0 until w.visibleOrbCount) {
            assertFalse(LauncherWorld.isPrivateAppIdx(w.orbAppIdx[i]))
        }
    }
}
