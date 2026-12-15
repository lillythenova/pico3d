package com.example

import com.example.engine.LauncherGestureController
import com.example.engine.LauncherWorld
import com.example.engine.PoolPhysics3D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LauncherGestureControllerTest {

    private class FakeListener : LauncherGestureController.Listener {
        val orbTaps = ArrayList<Int>()
        val orbLongPresses = ArrayList<Int>()
        val launches = ArrayList<Int>()
        val subActions = ArrayList<Pair<Int, Int>>()
        var searchOpened = 0
        var settingsOpened = 0
        val settingsActions = ArrayList<Int>()
        var poolEntered = 0
        var poolExited = 0
        var cueStrikes = 0
        var reracks = 0

        override fun onOrbTap(appIdx: Int) { orbTaps.add(appIdx) }
        override fun onOrbLongPress(appIdx: Int) { orbLongPresses.add(appIdx) }
        override fun onLaunchApp(appIdx: Int) { launches.add(appIdx) }
        override fun onOrbitSubAction(appIdx: Int, subIdx: Int, systemMode: Boolean) { subActions.add(appIdx to subIdx) }
        override fun onOpenSearch() { searchOpened++ }
        override fun onOpenSettings() { settingsOpened++ }
        override fun onSettingsAction(controlId: Int) { settingsActions.add(controlId) }
        override fun onEnterPool() { poolEntered++ }
        override fun onExitPool() { poolExited++ }
        override fun onCueStrike(power01: Float) { cueStrikes++ }
        override fun onPoolRerack() { reracks++ }
        override fun onHaptic(heavy: Boolean) {}
    }

    private lateinit var world: LauncherWorld
    private lateinit var pool: PoolPhysics3D
    private lateinit var listener: FakeListener
    private lateinit var ctl: LauncherGestureController

    @Before
    fun setUp() {
        world = LauncherWorld()
        world.setViewport(1080f, 2400f, 120f, 60f)
        val n = 12
        val cats = IntArray(n) { 2 + (it % 3) }
        val letters = CharArray(n) { ('A' + it) }
        val pinned = IntArray(10) { it }
        val slots = IntArray(n) { it }
        world.setCatalog(n, cats, letters, pinned, slots)
        repeat(120) { world.step(1f / 60f, 0f, -1f, 0f, 0f, 0f) }

        pool = PoolPhysics3D()
        listener = FakeListener()
        ctl = LauncherGestureController(world, pool, listener)
        ctl.setPoolWorldMapping(1.2f, 2.6f)
    }

    @Test
    fun tapOnOrb_firesOrbTapWithAppIdx() {
        val x = world.orbNormX[0]
        val y = world.orbNormY[0]
        val expected = world.orbAppIdx[0]
        ctl.onDown(x, y, 0L)
        ctl.onFrame(80L)
        ctl.onUp(x, y, 120L)
        assertEquals(listOf(expected), listener.orbTaps)
        assertTrue(listener.launches.isEmpty())
    }

    @Test
    fun longPressOnOrb_opensSystem3DOrbitWithAppActions() {
        val x = world.orbNormX[2]
        val y = world.orbNormY[2]
        val expected = world.orbAppIdx[2]
        ctl.onDown(x, y, 0L)
        ctl.onFrame(200L)
        assertTrue("Long-press must not fire early", listener.orbLongPresses.isEmpty())
        ctl.onFrame(460L)
        ctl.onUp(x, y, 520L)
        assertEquals(listOf(expected), listener.orbLongPresses)
        assertTrue("Hold-down on an icon must bloom the 3D Orbit action menu", world.orbitOpen)
        assertTrue("Hold-down Orbit must be in system app-action mode", world.orbitIsSystemMode)
        assertEquals(LauncherWorld.MAX_ORBIT_SUBS, world.orbitSubCount)
        assertTrue("Long-press release must not also count as a tap", listener.orbTaps.isEmpty())
    }

    @Test
    fun tapOutsideOpenOrbit_closesOrbit_andTapOnCenterIconLaunchesParent() {
        world.openOrbit(world.orbAppIdx[1], true, 4)
        repeat(60) { world.step(1f / 60f, 0f, -1f, 0f, 0f, 0f) }
        val parent = world.orbitParentAppIdx

        ctl.onDown(world.orbitCenterNormX, world.orbitCenterNormY, 0L)
        ctl.onUp(world.orbitCenterNormX, world.orbitCenterNormY, 60L)
        assertEquals(listOf(parent), listener.launches)

        world.openOrbit(parent, true, 4)
        repeat(60) { world.step(1f / 60f, 0f, -1f, 0f, 0f, 0f) }
        ctl.onDown(0.02f, 0.97f, 1000L)
        ctl.onUp(0.02f, 0.97f, 1060L)
        assertFalse(world.orbitOpen)
    }

    @Test
    fun pullDownFromHomePage_opensSearch() {
        ctl.onDown(0.5f, 0.40f, 0L)
        var y = 0.40f
        var t = 0L
        while (y < 0.66f) {
            y += 0.02f
            t += 16L
            ctl.onMove(0.5f, y, t)
        }
        ctl.onUp(0.5f, y, t + 16L)
        assertEquals(1, listener.searchOpened)
        assertTrue(listener.orbTaps.isEmpty())
    }

    @Test
    fun horizontalSwipe_changesCategory() {
        assertEquals(0, world.categoryIndex)
        ctl.onDown(0.75f, 0.55f, 0L)
        var x = 0.75f
        var t = 0L
        while (x > 0.30f) {
            x -= 0.03f
            t += 16L
            ctl.onMove(x, 0.55f, t)
        }
        ctl.onUp(x, 0.55f, t + 16L)
        assertEquals(1, world.categoryIndex)
    }

    @Test
    fun tapCategoryPill_switchesCategory_andHoldDownOpensSettings() {
        val centers = world.getCategoryPillCentersX().clone()
        ctl.onDown(centers[3], world.catBarNormY, 0L)
        ctl.onUp(centers[3], world.catBarNormY, 50L)
        assertEquals(3, world.categoryIndex)

        // Hold down on empty Home space (>= 420ms) -> opens 3D Settings!
        ctl.onDown(0.50f, 0.90f, 200L)
        ctl.onFrame(660L)
        ctl.onUp(0.50f, 0.90f, 700L)
        assertEquals(1, listener.settingsOpened)
        assertTrue("Hold-down on empty space must open 3D Settings", world.settingsOpen)
    }

    @Test
    fun pinchIn_entersPool_andPinchOutExits() {
        ctl.onPinch(0.95f)
        ctl.onPinch(0.50f)
        ctl.onPinchEnd()
        assertEquals(1, listener.poolEntered)
        assertTrue(world.poolActive)

        ctl.onPinch(1.6f)
        ctl.onPinchEnd()
        assertEquals(1, listener.poolExited)
        assertFalse(world.poolActive)
    }

    @Test
    fun poolPowerSliderPullAndRelease_firesShot() {
        world.poolActive = true
        pool.rackFromApps(intArrayOf(1, 2, 3), 3, 0.9f, 1.7f)
        val sx = LauncherGestureController.POOL_SLIDER_X
        val top = LauncherGestureController.POOL_SLIDER_TOP_Y
        val bot = LauncherGestureController.POOL_SLIDER_BOT_Y
        ctl.onDown(sx, top, 0L)
        ctl.onMove(sx, (top + bot) * 0.5f, 30L)
        ctl.onMove(sx, bot, 60L)
        assertTrue("Power should be near full", pool.powerPull > 0.9f)
        ctl.onUp(sx, bot, 90L)
        assertEquals(1, pool.shots)
        assertEquals(1, listener.cueStrikes)
    }

    @Test
    fun poolFeltDrag_aimsCueTowardFinger() {
        world.poolActive = true
        pool.rackFromApps(intArrayOf(1), 1, 0.9f, 1.7f)
        // Finger straight to the right of the cue ball in world space
        val cue = pool.cueBall
        val targetWx = cue.x + 0.6f
        val nx = (targetWx / 1.2f + 1f) * 0.5f
        val ny = (1f - cue.y / 2.6f) * 0.5f
        ctl.onDown(nx, ny, 0L)
        ctl.onMove(nx, ny, 16L)
        ctl.onUp(nx, ny, 32L)
        assertEquals(0f, pool.cueAngle, 0.05f)
    }

    @Test
    fun multiPageLetterFilter_allowsVerticalScrollingOnMain3DGrid() {
        // Populate 14 apps starting with 'S' (2 pages!)
        val n = 14
        val cats = IntArray(n) { 2 }
        val letters = CharArray(n) { 'S' }
        val pinned = IntArray(6) { it }
        val slots = IntArray(n) { it }
        world.setCatalog(n, cats, letters, pinned, slots)

        val sY = world.getAzTickNormY(0) // Only 'S' exists on dynamic bar!
        ctl.onDown(world.azRailCenterNormX, sY, 0L)
        ctl.onUp(world.azRailCenterNormX, sY, 50L)
        assertTrue("Glass tube filter should stay active on 'S'", world.tubeFilterActive)
        assertEquals("14 'S' apps must span 2 pages in the 3D grid", 2, world.pageCount)
        assertEquals(0, world.pageIndex)

        // Swipe up on the main 3D grid -> flips smoothly to Page 2 of 'S'!
        ctl.onDown(0.50f, 0.70f, 100L)
        var y = 0.70f
        var t = 100L
        while (y > 0.32f) {
            y -= 0.04f
            t += 16L
            ctl.onMove(0.50f, y, t)
        }
        ctl.onUp(0.50f, y, t + 16L)
        assertEquals("Vertical swipe on filtered 'S' grid must advance to Page 2", 1, world.pageIndex)
    }

    @Test
    fun settings3DDeck_opensByHoldDown_hits3DCapsuleAndClosesOutside() {
        ctl.onDown(0.50f, 0.90f, 0L)
        ctl.onFrame(460L)
        ctl.onUp(0.50f, 0.90f, 500L)
        assertTrue("3D Settings Deck should open on hold-down", world.settingsOpen)

        val px = LauncherWorld.SET_CX[LauncherWorld.SET_POOL]
        val py = LauncherWorld.SET_CY[LauncherWorld.SET_POOL]
        ctl.onDown(px, py, 600L)
        ctl.onUp(px, py, 640L)
        assertEquals(listOf(LauncherWorld.SET_POOL), listener.settingsActions)

        // Tapping gap INSIDE settings panel must consume touch (not close or click background!)
        ctl.onDown(0.50f, 0.355f, 660L)
        ctl.onUp(0.50f, 0.355f, 680L)
        assertTrue("Tapping inside Settings panel gap must not dismiss or click through", world.settingsOpen)

        ctl.onDown(0.02f, 0.96f, 700L)
        ctl.onUp(0.02f, 0.96f, 740L)
        assertFalse("Tapping outside 3D Settings Deck must close it", world.settingsOpen)
    }

    @Test
    fun poolRerackPill_triggersRerack_andBallInHandDragsCueBall() {
        world.poolActive = true
        pool.rackEightBall(intArrayOf(0, 1, 2), 3, 0.9f, 1.8f)
        // Tap top-right Rack pill
        ctl.onDown(0.86f, 0.07f, 0L)
        ctl.onUp(0.86f, 0.07f, 40L)
        assertEquals(1, listener.reracks)

        // Activate Ball-In-Hand and drag cue ball slightly right
        pool.ballInHand = true
        val cue = pool.cueBall
        val nx0 = (cue.x / 1.2f + 1f) * 0.5f
        val ny0 = (1f - cue.y / 2.6f) * 0.5f
        ctl.onDown(nx0, ny0, 100L)
        ctl.onMove(nx0 + 0.10f, ny0, 140L)
        ctl.onUp(nx0 + 0.10f, ny0, 180L)
        assertTrue("Ball-In-Hand drag must move cue ball horizontally (x=${pool.cueBall.x})", pool.cueBall.x > 0.10f)
    }

    @Test
    fun settings3DDeck_hidesWaveColorRowOnPhotoAndPhoneWallpaper() {
        world.settingsWallpaperMode = 0 // Vita Wave
        assertTrue(world.isSettingControlVisible(LauncherWorld.SET_COLOR_PICKER))
        assertTrue(world.isSettingControlVisible(LauncherWorld.SET_THEME_AUTO))

        world.settingsWallpaperMode = 2 // Photo
        assertFalse("Wave Color picker must hide when Photo wallpaper is active", world.isSettingControlVisible(LauncherWorld.SET_COLOR_PICKER))
        assertFalse("Auto Wave button must hide when Photo wallpaper is active", world.isSettingControlVisible(LauncherWorld.SET_THEME_AUTO))

        world.settingsWallpaperMode = 1 // Phone Wall
        assertFalse("Wave Color picker must hide when Phone Wall is active", world.isSettingControlVisible(LauncherWorld.SET_COLOR_PICKER))
    }
}
