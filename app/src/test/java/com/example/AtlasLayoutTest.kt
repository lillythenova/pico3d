package com.example

import com.example.engine.AppIconAtlas
import com.example.engine.TextureManager
import org.junit.Assert.assertTrue
import org.junit.Test

class AtlasLayoutTest {

    @Test
    fun iconAtlas_uvRects_areInsetInsideBoundsWithZeroBleed() {
        val uvA = FloatArray(4)
        val uvB = FloatArray(4)
        for (slot in 0 until AppIconAtlas.MAX_TILES) {
            AppIconAtlas.getTileUvRect(slot, uvA)
            assertTrue("u0 >= 0 for slot $slot", uvA[0] >= 0f)
            assertTrue("v0 >= 0 for slot $slot", uvA[1] >= 0f)
            assertTrue("uScale > 0 for slot $slot", uvA[2] > 0f)
            assertTrue("vScale > 0 for slot $slot", uvA[3] > 0f)
            assertTrue("u0+uScale <= 1 for slot $slot", uvA[0] + uvA[2] <= 1f)
            assertTrue("v0+vScale <= 1 for slot $slot", uvA[1] + uvA[3] <= 1f)
        }
        // Adjacent tiles must not overlap (half-texel inset)
        AppIconAtlas.getTileUvRect(0, uvA)
        AppIconAtlas.getTileUvRect(1, uvB)
        assertTrue("Adjacent tiles must be separated by bleed guard", uvA[0] + uvA[2] < uvB[0])
    }

    @Test
    fun iconAtlas_slotAllocation_recyclesAndCapsGracefully() {
        val atlas = AppIconAtlas()
        for (i in 0 until AppIconAtlas.MAX_TILES + 20) {
            val slot = atlas.allocateOrGetSlot("pkg.$i/.Main")
            assertTrue("Slot must stay in bounds [0, MAX_TILES): $slot", slot in 0 until AppIconAtlas.MAX_TILES)
        }
        val firstAgain = atlas.allocateOrGetSlot("pkg.0/.Main")
        assertTrue("Re-requesting key returns valid slot", firstAgain in 0 until AppIconAtlas.MAX_TILES)
    }

    @Test
    fun textureManager_waveOnlyVram_staysTiny() {
        assertTrue(
            "Wave-only GPU memory must stay under 128 KB (was ${TextureManager.WAVE_ONLY_GPU_BYTES})",
            TextureManager.WAVE_ONLY_GPU_BYTES in 1 until (128 * 1024)
        )
    }
}
