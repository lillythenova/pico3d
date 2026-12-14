package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Random;

/**
 * Unified Pure-Java OpenGL ES 2.0 Renderer for the PlayStation Vita × Material 3 Expressive Launcher:
 * - Sparkling PS3/PS Vita silk wave + 24 twinkling bokeh motes
 * - Batched 3D PS Vita jewel app orbs (up to 16/call via AppIconAtlas, Early-Z)
 * - FP16 analytical SDF gooey M3E chrome (Category Bar, Niagara A-Z rail + droplet, 3D Orbit bridges, ▶ START)
 * - Pulsing top-right Vita corner status jewel + smoked-sapphire header strip + left Vita page dots
 * - Single-draw-call 0-frame-locked GL label & glyph batch (GlLabelAtlas)
 */
public final class VitaLauncherRenderer {

    private static final int SPARKLE_COUNT = 24;
    private static final int MAX_QUADS = 96;
    private static final int QUAD_FLOATS_PER_VERT = 8; // ndcX, ndcY, u, v, r, g, b, a

    // Category pill colors when inactive: Home=Electric Vita Sapphire, All=Cobalt, Talk=Indigo, Media=Violet, Play=Emerald
    private static final float[] CAT_R = new float[]{0.12f, 0.16f, 0.25f, 0.49f, 0.12f};
    private static final float[] CAT_G = new float[]{0.44f, 0.36f, 0.30f, 0.24f, 0.62f};
    private static final float[] CAT_B = new float[]{0.88f, 0.80f, 0.82f, 0.80f, 0.36f};

    private ShaderProgram sparkleShader;
    private ShaderProgram orbShader;
    private ShaderProgram gooeyShader;
    private ShaderProgram quadShader;

    // Sparkle locations & VBO
    private int uSpTime, uSpParallax, uSpAspect, uSpCol;
    private int aSpCorner, aSpSeed;
    private int sparkleVbo = 0, sparkleIbo = 0;

    // Vita Orb locations
    private int uOrbVp, uOrbCam, uOrbAtlas, uOrbTilt, uOrbUseQuat, uOrbThemeGlow;
    private int uOrbPosR, uOrbUvRect, uOrbAccentAlpha, uOrbQuat;
    private int aOrbNormal, aOrbUv, aOrbInst;

    // Gooey SDF Chrome locations & unit quad VBO
    private int uGooeyBounds, uGooeyAspectScale, uGooeyCount, uGooeyBox, uGooeyParams, uGooeyCol;
    private int aGooeyPos;
    private int unitQuadVbo = 0;

    // Batched 2D GL Quad locations & client buffers (zero-GC)
    private int uQuadTex, aQuadPos, aQuadUv, aQuadCol;
    private final FloatBuffer quadVertBuf;
    private final ShortBuffer quadIdxBuf;
    private final float[] quadVerts = new float[MAX_QUADS * 4 * QUAD_FLOATS_PER_VERT];
    private int quadCount = 0;

    // Pre-allocated uniform packing scratch arrays (0 GC!)
    private final float[] orbPosR = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] orbUvRect = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] orbAccentAlpha = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] orbQuat = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];

    private final float[] gooeyBox = new float[ShaderProgram.GOOEY_PRIM_MAX * 4];
    private final float[] gooeyParams = new float[ShaderProgram.GOOEY_PRIM_MAX * 4];
    private final float[] gooeyCol = new float[ShaderProgram.GOOEY_PRIM_MAX * 4];

    private final float[] uvTmp = new float[4];
    private final float[] aspectTmp = new float[1];

    private int viewportW = 1080;
    private int viewportH = 2400;
    private float cameraZ = 8.2f;
    private float worldHalfHAtZ0 = 2.6f;
    private float worldHalfWAtZ0 = 1.2f;
    private final float[] vpMatrix = new float[16];

    private BatchedSphereMesh orbBatch;
    private AppIconAtlas iconAtlas;
    private GlLabelAtlas labelAtlas;

    // Catalog labels for GL-side label lookup
    private volatile String[] appLabels = new String[0];
    private volatile String[] orbitSubLabels = new String[LauncherWorld.MAX_ORBIT_SUBS];
    private volatile boolean showHomeLabels = true;
    private int customWallpaperTexId = 0;
    private float customWallpaperAspect = 0.5f;
    private int customWallpaperBytes = 0;

    public VitaLauncherRenderer() {
        quadVertBuf = ByteBuffer.allocateDirect(MAX_QUADS * 4 * QUAD_FLOATS_PER_VERT * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        short[] indices = new short[MAX_QUADS * 6];
        for (int i = 0; i < MAX_QUADS; i++) {
            short b = (short) (i * 4);
            int p = i * 6;
            indices[p]     = b;
            indices[p + 1] = (short) (b + 1);
            indices[p + 2] = (short) (b + 2);
            indices[p + 3] = b;
            indices[p + 4] = (short) (b + 2);
            indices[p + 5] = (short) (b + 3);
        }
        quadIdxBuf = ByteBuffer.allocateDirect(indices.length * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer();
        quadIdxBuf.put(indices).position(0);
    }

    public void setAppLabels(String[] labels) {
        this.appLabels = (labels != null) ? labels : new String[0];
    }

    public void setOrbitSubLabels(String[] labels) {
        String[] copy = new String[LauncherWorld.MAX_ORBIT_SUBS];
        if (labels != null) {
            System.arraycopy(labels, 0, copy, 0, Math.min(copy.length, labels.length));
        }
        this.orbitSubLabels = copy;
    }

    public void setShowHomeLabels(boolean show) {
        this.showHomeLabels = show;
    }

    public void onSurfaceCreated(
            Context context,
            BatchedSphereMesh orbBatch,
            AppIconAtlas iconAtlas,
            GlLabelAtlas labelAtlas
    ) {
        this.orbBatch = orbBatch;
        this.iconAtlas = iconAtlas;
        this.labelAtlas = labelAtlas;

        sparkleShader = ShaderProgram.compile(
                ShaderProgram.VITA_SPARKLE_VERTEX_SHADER,
                ShaderProgram.VITA_SPARKLE_FRAGMENT_SHADER
        );
        orbShader = ShaderProgram.compile(
                ShaderProgram.VITA_ORB_VERTEX_SHADER,
                ShaderProgram.VITA_ORB_FRAGMENT_SHADER
        );
        gooeyShader = ShaderProgram.compile(
                ShaderProgram.GOOEY_CHROME_VERTEX_SHADER,
                ShaderProgram.GOOEY_CHROME_FRAGMENT_SHADER
        );
        quadShader = ShaderProgram.compile(
                ShaderProgram.GL_QUAD_VERTEX_SHADER,
                ShaderProgram.GL_QUAD_FRAGMENT_SHADER
        );

        uSpTime = sparkleShader.getUniform("uTime");
        uSpParallax = sparkleShader.getUniform("uParallaxX");
        uSpAspect = sparkleShader.getUniform("uAspect");
        uSpCol = sparkleShader.getUniform("uSparkleCol");
        aSpCorner = sparkleShader.getAttrib("aCorner");
        aSpSeed = sparkleShader.getAttrib("aSeed");

        uOrbVp = orbShader.getUniform("uVpMatrix");
        uOrbCam = orbShader.getUniform("uCameraPos");
        uOrbAtlas = orbShader.getUniform("uAtlasTex");
        uOrbTilt = orbShader.getUniform("uTilt");
        uOrbUseQuat = orbShader.getUniform("uUseQuatUv");
        uOrbThemeGlow = orbShader.getUniform("uThemeGlow");
        uOrbPosR = orbShader.getUniformArray("uOrbPosR");
        uOrbUvRect = orbShader.getUniformArray("uOrbUvRect");
        uOrbAccentAlpha = orbShader.getUniformArray("uOrbAccentAlpha");
        uOrbQuat = orbShader.getUniformArray("uOrbQuat");
        aOrbNormal = orbShader.getAttrib("aNormal");
        aOrbUv = orbShader.getAttrib("aTexCoord");
        aOrbInst = orbShader.getAttrib("aInstanceId");

        uGooeyBounds = gooeyShader.getUniform("uBoundsNdc");
        uGooeyAspectScale = gooeyShader.getUniform("uAspectScale");
        uGooeyCount = gooeyShader.getUniform("uPrimCount");
        uGooeyBox = gooeyShader.getUniformArray("uPrimBox");
        uGooeyParams = gooeyShader.getUniformArray("uPrimParams");
        uGooeyCol = gooeyShader.getUniformArray("uPrimCol");
        aGooeyPos = gooeyShader.getAttrib("aPos");

        uQuadTex = quadShader.getUniform("uTex");
        aQuadPos = quadShader.getAttrib("aPos");
        aQuadUv = quadShader.getAttrib("aUv");
        aQuadCol = quadShader.getAttrib("aColor");

        buildSparkleVbo();
        buildUnitQuadVbo();
        customWallpaperTexId = 0;
        customWallpaperBytes = 0;

        orbShader.use();
        GLES20.glUniform1i(uOrbAtlas, 0);
        quadShader.use();
        GLES20.glUniform1i(uQuadTex, 0);
    }

    public void onSurfaceChanged(int w, int h, float[] vp, float camZ, float halfWAtZ0, float halfHAtZ0) {
        viewportW = Math.max(1, w);
        viewportH = Math.max(1, h);
        cameraZ = camZ;
        worldHalfWAtZ0 = halfWAtZ0;
        worldHalfHAtZ0 = halfHAtZ0;
        System.arraycopy(vp, 0, vpMatrix, 0, 16);
    }

    public int getGpuBytes() {
        return SPARKLE_COUNT * 4 * 6 * 4 + SPARKLE_COUNT * 6 * 2 + 4 * 2 * 4 + customWallpaperBytes;
    }

    public boolean hasCustomWallpaper() {
        return customWallpaperTexId != 0;
    }

    public void uploadCustomWallpaperBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        if (customWallpaperTexId == 0) {
            int[] ids = new int[1];
            GLES20.glGenTextures(1, ids, 0);
            customWallpaperTexId = ids[0];
        }
        customWallpaperAspect = (float) bmp.getWidth() / Math.max(1f, (float) bmp.getHeight());
        customWallpaperBytes = bmp.getWidth() * bmp.getHeight() * 4;
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, customWallpaperTexId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    /** Renders user's custom photo wallpaper center-cropped with gentle 3D tilt parallax. */
    public void drawCustomWallpaperBackdrop(float tiltX, float tiltY) {
        if (customWallpaperTexId == 0 || quadShader == null) return;
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        float viewAspect = (float) viewportW / Math.max(1f, (float) viewportH);
        float uSpan = 1f, vSpan = 1f;
        if (customWallpaperAspect > viewAspect) {
            uSpan = viewAspect / customWallpaperAspect;
        } else {
            vSpan = customWallpaperAspect / viewAspect;
        }
        uSpan *= 0.94f;
        vSpan *= 0.94f;
        float panX = Math.max(-0.025f, Math.min(0.025f, tiltX * 0.022f));
        float panY = Math.max(-0.025f, Math.min(0.025f, tiltY * 0.022f));
        float u0 = Math.max(0f, Math.min(1f - uSpan, 0.5f - uSpan * 0.5f + panX));
        float v0 = Math.max(0f, Math.min(1f - vSpan, 0.5f - vSpan * 0.5f + panY));

        quadCount = 0;
        uvTmp[0] = u0; uvTmp[1] = v0; uvTmp[2] = uSpan; uvTmp[3] = vSpan;
        emitQuad(0.5f, 0.5f, 1.0f, 1.0f, uvTmp, 0.92f, 0.93f, 0.96f, 1.0f);
        flushQuadBatchWithTexture(customWallpaperTexId);
    }

    public void drawSparkles(float waveTimeSec, float parallaxX, float[] curTheme) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE);

        sparkleShader.use();
        GLES20.glUniform1f(uSpTime, waveTimeSec);
        GLES20.glUniform1f(uSpParallax, parallaxX);
        GLES20.glUniform1f(uSpAspect, (float) viewportW / (float) viewportH);
        GLES20.glUniform3f(uSpCol,
                0.55f + curTheme[18] * 0.45f,
                0.70f + curTheme[19] * 0.30f,
                0.85f + curTheme[20] * 0.15f
        );

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sparkleVbo);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, sparkleIbo);
        GLES20.glEnableVertexAttribArray(aSpCorner);
        GLES20.glVertexAttribPointer(aSpCorner, 2, GLES20.GL_FLOAT, false, 6 * 4, 0);
        GLES20.glEnableVertexAttribArray(aSpSeed);
        GLES20.glVertexAttribPointer(aSpSeed, 4, GLES20.GL_FLOAT, false, 6 * 4, 2 * 4);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, SPARKLE_COUNT * 6, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(aSpCorner);
        GLES20.glDisableVertexAttribArray(aSpSeed);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);

        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    /**
     * Draws batched 3D PS Vita jewel orbs (either upright Home/Orbit/Scrubber orbs or rolling Pool balls).
     */
    public int drawVitaOrbBatch(
            int count,
            float[] posR,
            float[] uvRect,
            float[] accentAlpha,
            float[] quat,
            float tiltX,
            float tiltY,
            boolean useQuatUv,
            float[] curTheme
    ) {
        if (count <= 0 || orbBatch == null || iconAtlas == null) return 0;
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        orbShader.use();
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, iconAtlas.getTextureId());
        GLES20.glUniformMatrix4fv(uOrbVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uOrbCam, 0f, 0f, cameraZ);
        GLES20.glUniform2f(uOrbTilt, tiltX, tiltY);
        GLES20.glUniform1f(uOrbUseQuat, useQuatUv ? 1.0f : 0.0f);
        GLES20.glUniform3f(uOrbThemeGlow,
                curTheme[15] * 0.48f + curTheme[18] * 0.52f,
                curTheme[16] * 0.48f + curTheme[19] * 0.52f,
                curTheme[17] * 0.48f + curTheme[20] * 0.52f
        );

        int drawCalls = 0;
        orbBatch.bind(aOrbNormal, aOrbUv, aOrbInst);
        int offset = 0;
        while (offset < count) {
            int batch = Math.min(ShaderProgram.VITA_ORB_BATCH_MAX, count - offset);
            GLES20.glUniform4fv(uOrbPosR, batch, posR, offset * 4);
            GLES20.glUniform4fv(uOrbUvRect, batch, uvRect, offset * 4);
            GLES20.glUniform4fv(uOrbAccentAlpha, batch, accentAlpha, offset * 4);
            GLES20.glUniform4fv(uOrbQuat, batch, quat, offset * 4);
            orbBatch.drawBatch(batch);
            drawCalls++;
            offset += batch;
        }
        orbBatch.unbind(aOrbNormal, aOrbUv, aOrbInst);
        return drawCalls;
    }

    /**
     * Renders the complete PS Vita × M3E Launcher overlay:
     * 1. Opaque Early-Z 3D Vita orbs (Home honeycomb, A-Z fanned orbs, Orbit sub-orbs)
     * 2. Smoked-sapphire header + pulsing cyan Vita corner orb + Gooey Category Bar + A-Z rail + Orbit bridges
     * 3. Single batched 0-frame-locked GL label & glyph pass!
     */
    public int drawLauncherOrbsPass(LauncherWorld world, float tiltX, float tiltY, float[] curTheme) {
        int batchCount = 0;
        // Pack Home honeycomb orbs (front-to-back: Orbit parent first if open!)
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < world.visibleOrbCount && batchCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
                boolean isParent = (world.orbitProgress > 0.01f && world.orbAppIdx[i] == world.orbitParentAppIdx);
                if ((pass == 0) != isParent) continue;
                packNormOrb(
                        batchCount++,
                        world.orbNormX[i], world.orbNormY[i], world.orbDepthZ[i],
                        world.orbNormR[i],
                        world.orbAtlasSlot[i],
                        iconAtlas.getDominantColorArgb(world.orbAtlasSlot[i]),
                        isParent ? 2.0f : world.orbAlpha[i]
                );
            }
        }

        // Pack 3D Orbit color-coded jewel sub-orbs (solid glossy Vita jewels!)
        if (world.orbitProgress > 0.02f) {
            for (int s = 0; s < world.orbitSubCount && batchCount < ShaderProgram.VITA_ORB_BATCH_MAX; s++) {
                float p = world.orbitSubProgress[s];
                if (p < 0.04f) continue;
                packNormOrb(
                        batchCount++,
                        world.orbitSubNormX[s], world.orbitSubNormY[s], 0.55f,
                        world.orbitSubNormR[s] * Math.min(1.05f, p),
                        -1, // solid jewel orb!
                        world.orbitSubColorArgb[s],
                        1.0f
                );
            }
        }

        int calls = drawVitaOrbBatch(batchCount, orbPosR, orbUvRect, orbAccentAlpha, orbQuat, tiltX, tiltY, false, curTheme);

        // If Niagara A-Z fan is open, render the fanned 3D Vita app orbs on top in a second small batch
        if (world.scrubberDropletSwell > 0.05f && world.scrubberFanCount > 0) {
            int fCount = 0;
            for (int i = 0; i < world.scrubberFanCount && fCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
                boolean focused = (i == world.scrubberFocusedSlot);
                float scale = world.scrubberDropletSwell * (focused ? 1.16f : 1.0f);
                packNormOrb(
                        fCount++,
                        world.scrubberFanNormX[i], world.scrubberFanNormY[i], focused ? 0.52f : 0.35f,
                        world.scrubberFanNormR[i] * scale,
                        world.scrubberFanAtlasSlot[i],
                        iconAtlas.getDominantColorArgb(world.scrubberFanAtlasSlot[i]),
                        focused ? 2.0f : 1.0f
                );
            }
            calls += drawVitaOrbBatch(fCount, orbPosR, orbUvRect, orbAccentAlpha, orbQuat, tiltX, tiltY, false, curTheme);
        }
        return calls;
    }

    public int drawLauncherChromeAndLabels(LauncherWorld world, float waveTimeSec) {
        int calls = 0;
        float uiFade = 1.0f - Math.min(1.0f, world.pinchProgress * 1.4f);
        if (uiFade <= 0.01f) return 0;

        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );

        // 1. Top smoked-sapphire Vita bar + pulsing cyan corner status orb + Gooey Category Bar
        calls += drawTopHeaderAndCategoryBarGooey(world, waveTimeSec, uiFade);

        // 2. Right-edge Niagara A-Z sapphire rail + gooey-merging cyan-white letter droplet
        calls += drawAzRailGooey(world, uiFade);

        // 3. 3D LiveArea Orbit gooey bridges + ▶ START gate pill
        if (world.orbitProgress > 0.02f) {
            calls += drawOrbitGooeyAndStartGate(world);
        }

        // 4. Single batched 0-frame-locked GL text & glyph quad pass (labels, category names, A-Z ticks, START, page dots)
        calls += drawAllLabelsAndGlyphsBatch(world, uiFade);

        return calls;
    }

    private int drawTopHeaderAndCategoryBarGooey(LauncherWorld world, float timeSec, float fade) {
        float[] centersX = world.getCategoryPillCentersX();
        float[] halfWs = world.getCategoryPillHalfWidths();
        int p = 0;

        // Smoked-sapphire top status strip backdrop
        packGooeyPrim(p++, 0.5f, world.topInsetNorm * 0.50f, 0.50f, world.topInsetNorm * 0.50f,
                0.008f, 0f, 0.35f, 0.62f * fade, 0.05f, 0.14f, 0.36f, 0.25f);

        // Pulsing cyan Vita corner status/settings jewel orb (tucked cleanly to the right of Category Bar, clear of battery!)
        float pulse = 0.5f + 0.5f * (float) Math.sin(timeSec * 2.4f);
        packGooeyPrim(p++, world.cornerOrbNormX, world.cornerOrbNormY, 0f, 0f,
                world.cornerOrbNormR * (0.94f + 0.08f * pulse), 0f, 1.0f, 0.96f * fade,
                0.18f + 0.22f * pulse, 0.78f + 0.14f * pulse, 0.96f, 0.90f);

        // 5 sculpted M3E Category pills (active pill bright cyan-white, bridges smoothly with neighbors during swipe!)
        float mergeK = (world.categoryMergeStrength > 0.01f) ? (0.044f * world.categoryMergeStrength) : 0.0f;
        for (int i = 0; i < LauncherWorld.CATEGORY_COUNT && p < ShaderProgram.GOOEY_PRIM_MAX; i++) {
            float d = Math.abs(world.categoryVisualPos - i);
            if (d > LauncherWorld.CATEGORY_COUNT * 0.5f) d = LauncherWorld.CATEGORY_COUNT - d;
            float active = Math.max(0f, Math.min(1f, 1.0f - d));
            float r = CAT_R[i] * (1f - active) + 0.86f * active;
            float g = CAT_G[i] * (1f - active) + 0.96f * active;
            float b = CAT_B[i] * (1f - active) + 1.00f * active;
            float pillRadius = world.catBarHalfH * (viewportH / (float) viewportW) * 0.95f;
            float boxHalfW = Math.max(0.002f, halfWs[i] - pillRadius);
            packGooeyPrim(p++, centersX[i], world.catBarNormY, boxHalfW, 0.001f,
                    pillRadius, (i == 0 ? 0f : mergeK), 0.85f, 0.95f * fade,
                    r, g, b, 0.45f + 0.45f * active);
        }

        // Draw tightly bounded over top band only (saves >80% fragment fill!)
        float bandBotNdc = 1.0f - 2.0f * (world.catBarNormY + world.catBarHalfH * 2.4f);
        drawGooeyPass(p, -1.0f, bandBotNdc, 1.0f, 1.0f);
        return 1;
    }

    private int drawAzRailGooey(LauncherWorld world, float fade) {
        int p = 0;
        float railCenterY = 0.5f * (world.azRailTopNorm + world.azRailBotNorm);
        float railHalfH = 0.5f * (world.azRailBotNorm - world.azRailTopNorm) + 0.015f;
        float railR = 0.022f;

        // Beveled sapphire vertical Niagara A-Z rail
        packGooeyPrim(p++, world.azRailCenterNormX, railCenterY, 0.001f, Math.max(0.01f, railHalfH - railR * world.aspect),
                railR, 0f, 0.65f, 0.72f * fade, 0.11f, 0.24f, 0.54f, 0.45f);

        // Gooey-merging cyan-white letter droplet swelling out to the left of the rail!
        if (world.scrubberDropletSwell > 0.01f) {
            float sw = world.scrubberDropletSwell;
            float dropX = world.azRailCenterNormX - 0.072f * sw;
            float dropR = 0.044f * sw;
            packGooeyPrim(p++, dropX, world.scrubberDropletY, 0f, 0f,
                    dropR, 0.036f * sw, 1.0f, 0.98f * fade,
                    0.82f, 0.95f, 1.00f, 0.95f);
        }

        // Left-edge Vita vertical page dots (when category has >1 page; sliding window for >6 pages)
        if (world.pageCount > 1 && world.orbitProgress < 0.2f) {
            int dots = Math.min(world.pageCount, 6);
            int activeDot = (world.pageCount <= dots)
                    ? world.pageIndex
                    : Math.round((float) world.pageIndex / Math.max(1, world.pageCount - 1) * (dots - 1));
            float span = (dots - 1) * 0.022f;
            float topY = 0.50f - span * 0.5f;
            for (int d = 0; d < dots && p < ShaderProgram.GOOEY_PRIM_MAX; d++) {
                boolean active = (d == activeDot);
                packGooeyPrim(p++, 0.030f, topY + d * 0.022f, 0f, active ? 0.008f : 0f,
                        active ? 0.009f : 0.006f, 0f, 0.6f, (active ? 0.95f : 0.45f) * fade,
                        active ? 0.90f : 0.65f, active ? 0.97f : 0.80f, 1.0f, active ? 0.8f : 0.2f);
            }
        }

        float leftNdc = (world.pageCount > 1) ? -1.0f : (world.azRailLeftNorm - 0.18f) * 2.0f - 1.0f;
        drawGooeyPass(p, leftNdc, -1.0f, 1.0f, 1.0f - 2.0f * (world.azRailTopNorm - 0.04f));
        return 1;
    }

    private int drawOrbitGooeyAndStartGate(LauncherWorld world) {
        int p = 0;
        float op = world.orbitProgress;
        // Anchor parent orb blob (bridges color-blended gooey necks into each budding sub-orb!)
        packGooeyPrim(p++, world.orbitCenterNormX, world.orbitCenterNormY, 0f, 0f,
                world.orbitCenterNormR * 0.92f * op, 0f, 0.9f, 0.88f * op,
                0.35f, 0.80f, 0.98f, 0.85f);

        for (int s = 0; s < world.orbitSubCount && p < ShaderProgram.GOOEY_PRIM_MAX - 1; s++) {
            float sp = world.orbitSubProgress[s];
            if (sp < 0.03f) continue;
            int argb = world.orbitSubColorArgb[s];
            float r = ((argb >> 16) & 0xFF) / 255f;
            float g = ((argb >> 8) & 0xFF) / 255f;
            float b = (argb & 0xFF) / 255f;
            float k = 0.044f * world.orbitSubBridge[s];
            packGooeyPrim(p++, world.orbitSubNormX[s], world.orbitSubNormY[s], 0f, 0f,
                    world.orbitSubNormR[s] * 0.88f * Math.min(1f, sp), k, 0.95f, 0.92f * op,
                    r, g, b, 0.75f);
        }

        // Signature PS Vita ▶ START glossy M3E pill below lifted orb
        float startR = world.orbitStartNormHalfH * (viewportH / (float) viewportW);
        packGooeyPrim(p++, world.orbitStartNormX, world.orbitStartNormY,
                Math.max(0.01f, world.orbitStartNormHalfW - startR) * op, 0.001f,
                startR * op, 0f, 1.0f, 0.96f * op,
                0.86f, 0.96f, 1.00f, 0.90f);

        drawGooeyPass(p, -1.0f, -1.0f, 1.0f, 1.0f);
        return 1;
    }

    /** Public helper also reused by 3D Pool Table for the M3E vertical power slider & SHOTS pill! */
    public void drawPoolHudGooeyAndLabels(
            float powerPull01,
            boolean ballsMoving,
            int shots,
            boolean cleared,
            float topInsetNorm
    ) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );

        float hudY = Math.max(0.068f, topInsetNorm + 0.026f);
        int p = 0;
        // Top-left M3E Home exit pill
        packGooeyPrim(p++, 0.17f, hudY, 0.072f, 0.002f, 0.032f, 0f, 0.8f, 0.90f,
                0.14f, 0.30f, 0.58f, 0.65f);
        // Top-right M3E SHOTS pill
        packGooeyPrim(p++, 0.80f, hudY, 0.095f, 0.002f, 0.032f, 0f, 0.7f, 0.90f,
                0.24f, 0.14f, 0.09f, 0.55f);

        // Right-edge glowing cyan-to-amber vertical M3E power slider
        float sliderX = 0.89f;
        float sliderY = 0.73f;
        float sliderHalfH = 0.105f;
        float alpha = ballsMoving ? 0.45f : 0.94f;
        packGooeyPrim(p++, sliderX, sliderY, 0.002f, sliderHalfH, 0.026f, 0f, 0.5f, 0.72f * alpha,
                0.08f, 0.16f, 0.24f, 0.45f);
        if (powerPull01 > 0.01f) {
            float fillH = sliderHalfH * 2f * powerPull01;
            float fillCy = (sliderY - sliderHalfH) + fillH * 0.5f;
            float rr = 0.25f + 0.75f * powerPull01;
            float gg = 0.88f - 0.36f * powerPull01;
            float bb = 0.98f - 0.75f * powerPull01;
            packGooeyPrim(p++, sliderX, fillCy, 0.001f, Math.max(0.002f, fillH * 0.5f), 0.020f, 0f, 0.95f, alpha,
                    rr, gg, bb, 0.85f);
        }
        // Tactile glowing thumb knob
        float knobY = (sliderY - sliderHalfH) + powerPull01 * sliderHalfH * 2f;
        packGooeyPrim(p++, sliderX, knobY, 0f, 0f, 0.032f, 0.018f, 1.0f, alpha,
                0.84f, 0.96f, 1.00f, 0.95f);

        if (cleared) {
            packGooeyPrim(p++, 0.50f, 0.48f, 0.22f, 0.020f, 0.042f, 0f, 1.0f, 0.96f,
                    0.85f, 0.96f, 1.00f, 0.90f);
        }
        drawGooeyPass(p, -1.0f, -1.0f, 1.0f, 1.0f);

        // Draw Home + SHOTS + digits (and Cleared! banner) via GlLabelAtlas
        quadCount = 0;
        emitFixedLabel(GlLabelAtlas.FIXED_CAT_BASE, 0.17f, hudY, 0.024f, 0.92f, 0.98f, 1.0f, 0.96f);
        emitFixedLabel(GlLabelAtlas.FIXED_SHOTS, 0.765f, hudY, 0.024f, 0.98f, 0.94f, 0.86f, 0.95f);
        int tens = (shots / 10) % 10;
        int ones = shots % 10;
        if (shots >= 10) {
            emitFixedLabel(GlLabelAtlas.FIXED_DIGIT_BASE + tens, 0.842f, hudY, 0.026f, 1f, 0.92f, 0.65f, 1f);
            emitFixedLabel(GlLabelAtlas.FIXED_DIGIT_BASE + ones, 0.866f, hudY, 0.026f, 1f, 0.92f, 0.65f, 1f);
        } else {
            emitFixedLabel(GlLabelAtlas.FIXED_DIGIT_BASE + ones, 0.852f, hudY, 0.026f, 1f, 0.92f, 0.65f, 1f);
        }
        if (cleared) {
            emitFixedLabel(GlLabelAtlas.FIXED_CLEARED, 0.50f, 0.48f, 0.036f, 0.07f, 0.15f, 0.36f, 1f);
        }
        flushQuadBatch();
    }

    private int drawAllLabelsAndGlyphsBatch(LauncherWorld world, float fade) {
        if (labelAtlas == null || labelAtlas.getTextureId() == 0) return 0;
        quadCount = 0;
        String[] labels = this.appLabels;

        // 1. Category Bar titles (dark navy on active cyan-white pill, crisp white on colored pills)
        float[] centersX = world.getCategoryPillCentersX();
        for (int i = 0; i < LauncherWorld.CATEGORY_COUNT; i++) {
            float d = Math.abs(world.categoryVisualPos - i);
            if (d > LauncherWorld.CATEGORY_COUNT * 0.5f) d = LauncherWorld.CATEGORY_COUNT - d;
            float active = Math.max(0f, Math.min(1f, 1.0f - d));
            float tr = 1.0f * (1f - active) + 0.06f * active;
            float tg = 1.0f * (1f - active) + 0.14f * active;
            float tb = 1.0f * (1f - active) + 0.34f * active;
            emitFixedLabel(GlLabelAtlas.FIXED_CAT_BASE + i, centersX[i], world.catBarNormY, 0.022f, tr, tg, tb, fade);
        }

        // 2. Single-line PS Vita app labels tucked neatly underneath each Home orb (0-frame locked!)
        if (showHomeLabels && world.pinchProgress < 0.25f) {
            for (int i = 0; i < world.visibleOrbCount; i++) {
                int appIdx = world.orbAppIdx[i];
                if (appIdx < 0 || appIdx >= labels.length) continue;
                float a = world.orbAlpha[i] * fade;
                if (a < 0.05f) continue;
                float labelY = world.orbNormY[i] + world.orbNormR[i] * world.aspect + 0.017f;
                emitDynamicLabel(labels[appIdx], world.orbNormX[i], labelY, 0.022f, 1f, 1f, 1f, a);
            }
        }

        // 3. Right-edge A-Z ticks + bold dark letter inside the cyan-white swollen droplet!
        float tickH = Math.min(0.022f, (world.azRailBotNorm - world.azRailTopNorm) / (LauncherWorld.AZ_TICK_COUNT * 0.92f));
        for (int t = 0; t < LauncherWorld.AZ_TICK_COUNT; t++) {
            boolean isActiveTick = world.scrubberActive && t == world.scrubberLetterIdx;
            float ty = world.getAzTickNormY(t);
            emitFixedLabel(
                    GlLabelAtlas.FIXED_AZ_BASE + t,
                    world.azRailCenterNormX, ty, tickH,
                    isActiveTick ? 0.55f : 0.80f,
                    isActiveTick ? 0.95f : 0.88f,
                    1.0f,
                    (isActiveTick ? 1.0f : 0.72f) * fade
            );
        }
        if (world.scrubberDropletSwell > 0.15f) {
            float dropX = world.azRailCenterNormX - 0.072f * world.scrubberDropletSwell;
            emitFixedLabel(
                    GlLabelAtlas.FIXED_AZ_BASE + world.scrubberLetterIdx,
                    dropX, world.scrubberDropletY, 0.036f * world.scrubberDropletSwell,
                    0.06f, 0.14f, 0.34f, world.scrubberDropletSwell * fade
            );
            // Fanned A-Z app names beside each fanned orb
            for (int i = 0; i < world.scrubberFanCount; i++) {
                int appIdx = world.scrubberFanAppIdx[i];
                if (appIdx >= 0 && appIdx < labels.length) {
                    boolean foc = (i == world.scrubberFocusedSlot);
                    float ly = world.scrubberFanNormY[i] + world.scrubberFanNormR[i] * world.aspect + 0.015f;
                    emitDynamicLabel(labels[appIdx], world.scrubberFanNormX[i], ly, foc ? 0.024f : 0.020f,
                            foc ? 0.75f : 1f, foc ? 0.97f : 1f, 1f, world.scrubberDropletSwell);
                }
            }
        }

        // 4. 3D LiveArea Orbit sub-orb labels + ▶ START text
        if (world.orbitProgress > 0.15f) {
            float op = world.orbitProgress;
            emitFixedLabel(GlLabelAtlas.FIXED_START, world.orbitStartNormX, world.orbitStartNormY,
                    0.025f * op, 0.06f, 0.14f, 0.34f, op);

            String[] subLabels = this.orbitSubLabels;
            for (int s = 0; s < world.orbitSubCount; s++) {
                float sp = world.orbitSubProgress[s];
                if (sp < 0.25f) continue;
                float ly = world.orbitSubNormY[s] + world.orbitSubNormR[s] * world.aspect + 0.015f;
                String txt = (subLabels != null && s < subLabels.length) ? subLabels[s] : null;
                if (txt != null && !txt.isEmpty()) {
                    emitDynamicLabel(txt, world.orbitSubNormX[s], ly, 0.020f, 1f, 1f, 1f, op * Math.min(1f, sp));
                }
            }
        }

        return flushQuadBatch();
    }

    private void emitFixedLabel(int fixedId, float cx, float cy, float heightNorm, float r, float g, float b, float a) {
        if (quadCount >= MAX_QUADS) return;
        labelAtlas.getFixedUv(fixedId, uvTmp, aspectTmp);
        emitQuad(cx, cy, heightNorm * aspectTmp[0] * ((float) viewportH / (float) viewportW), heightNorm, uvTmp, r, g, b, a);
    }

    private void emitDynamicLabel(String text, float cx, float cy, float heightNorm, float r, float g, float b, float a) {
        if (quadCount >= MAX_QUADS) return;
        labelAtlas.getDynamicLabelUv(text, uvTmp, aspectTmp);
        emitQuad(cx, cy, heightNorm * aspectTmp[0] * ((float) viewportH / (float) viewportW), heightNorm, uvTmp, r, g, b, a);
    }

    private void emitQuad(float cx, float cy, float wNorm, float hNorm, float[] uv, float r, float g, float b, float a) {
        if (quadCount >= MAX_QUADS) return;
        float x0 = (cx - wNorm * 0.5f) * 2.0f - 1.0f;
        float x1 = (cx + wNorm * 0.5f) * 2.0f - 1.0f;
        float yTop = 1.0f - (cy - hNorm * 0.5f) * 2.0f;
        float yBot = 1.0f - (cy + hNorm * 0.5f) * 2.0f;

        float u0 = uv[0], v0 = uv[1], u1 = uv[0] + uv[2], v1 = uv[1] + uv[3];
        int p = quadCount * 4 * QUAD_FLOATS_PER_VERT;
        // Top-left
        quadVerts[p++] = x0; quadVerts[p++] = yTop; quadVerts[p++] = u0; quadVerts[p++] = v0;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        // Bottom-left
        quadVerts[p++] = x0; quadVerts[p++] = yBot; quadVerts[p++] = u0; quadVerts[p++] = v1;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        // Bottom-right
        quadVerts[p++] = x1; quadVerts[p++] = yBot; quadVerts[p++] = u1; quadVerts[p++] = v1;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        // Top-right
        quadVerts[p++] = x1; quadVerts[p++] = yTop; quadVerts[p++] = u1; quadVerts[p++] = v0;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        quadCount++;
    }

    private int flushQuadBatch() {
        return flushQuadBatchWithTexture(labelAtlas.getTextureId());
    }

    private int flushQuadBatchWithTexture(int texId) {
        if (quadCount == 0 || texId == 0) return 0;
        quadShader.use();
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);

        int floatCount = quadCount * 4 * QUAD_FLOATS_PER_VERT;
        quadVertBuf.position(0);
        quadVertBuf.put(quadVerts, 0, floatCount);
        quadVertBuf.position(0);

        int stride = QUAD_FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);

        GLES20.glEnableVertexAttribArray(aQuadPos);
        quadVertBuf.position(0);
        GLES20.glVertexAttribPointer(aQuadPos, 2, GLES20.GL_FLOAT, false, stride, quadVertBuf);

        GLES20.glEnableVertexAttribArray(aQuadUv);
        quadVertBuf.position(2);
        GLES20.glVertexAttribPointer(aQuadUv, 2, GLES20.GL_FLOAT, false, stride, quadVertBuf);

        GLES20.glEnableVertexAttribArray(aQuadCol);
        quadVertBuf.position(4);
        GLES20.glVertexAttribPointer(aQuadCol, 4, GLES20.GL_FLOAT, false, stride, quadVertBuf);

        quadIdxBuf.position(0);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, quadCount * 6, GLES20.GL_UNSIGNED_SHORT, quadIdxBuf);

        GLES20.glDisableVertexAttribArray(aQuadPos);
        GLES20.glDisableVertexAttribArray(aQuadUv);
        GLES20.glDisableVertexAttribArray(aQuadCol);
        quadCount = 0;
        return 1;
    }

    private void packNormOrb(
            int idx, float normX, float normY, float z, float normR,
            int atlasSlot, int argb, float alphaFlag
    ) {
        // Project normalized screen coords onto world plane z with perspective scale correction
        float zScale = (cameraZ - z) / Math.max(1.0f, cameraZ);
        float wx = (normX * 2.0f - 1.0f) * worldHalfWAtZ0 * zScale;
        float wy = (1.0f - normY * 2.0f) * worldHalfHAtZ0 * zScale;
        float wr = normR * 2.0f * worldHalfWAtZ0 * zScale;

        int p = idx * 4;
        orbPosR[p] = wx; orbPosR[p + 1] = wy; orbPosR[p + 2] = z; orbPosR[p + 3] = wr;
        if (atlasSlot >= 0) {
            AppIconAtlas.getTileUvRect(atlasSlot, uvTmp);
            orbUvRect[p] = uvTmp[0]; orbUvRect[p + 1] = uvTmp[1];
            orbUvRect[p + 2] = uvTmp[2]; orbUvRect[p + 3] = uvTmp[3];
        } else {
            orbUvRect[p] = 0f; orbUvRect[p + 1] = 0f; orbUvRect[p + 2] = -1f; orbUvRect[p + 3] = -1f;
        }
        orbAccentAlpha[p]     = ((argb >> 16) & 0xFF) / 255f;
        orbAccentAlpha[p + 1] = ((argb >> 8) & 0xFF) / 255f;
        orbAccentAlpha[p + 2] = (argb & 0xFF) / 255f;
        orbAccentAlpha[p + 3] = alphaFlag;
        // Identity quaternion (upright front-facing PS Vita dome)
        orbQuat[p] = 0f; orbQuat[p + 1] = 0f; orbQuat[p + 2] = 0f; orbQuat[p + 3] = 1f;
    }

    private void packGooeyPrim(
            int idx, float cx, float cy, float halfW, float halfH,
            float radius, float mergeK, float gloss, float alpha,
            float r, float g, float b, float bevelBoost
    ) {
        int p = idx * 4;
        gooeyBox[p] = cx; gooeyBox[p + 1] = cy; gooeyBox[p + 2] = halfW; gooeyBox[p + 3] = halfH;
        gooeyParams[p] = radius; gooeyParams[p + 1] = mergeK; gooeyParams[p + 2] = gloss; gooeyParams[p + 3] = alpha;
        gooeyCol[p] = r; gooeyCol[p + 1] = g; gooeyCol[p + 2] = b; gooeyCol[p + 3] = bevelBoost;
    }

    private void drawGooeyPass(int primCount, float x0Ndc, float y0Ndc, float x1Ndc, float y1Ndc) {
        if (primCount <= 0) return;
        gooeyShader.use();
        GLES20.glUniform4f(uGooeyBounds, x0Ndc, y0Ndc, x1Ndc, y1Ndc);
        GLES20.glUniform2f(uGooeyAspectScale, 1.0f, (float) viewportH / (float) viewportW);
        GLES20.glUniform1i(uGooeyCount, primCount);
        GLES20.glUniform4fv(uGooeyBox, primCount, gooeyBox, 0);
        GLES20.glUniform4fv(uGooeyParams, primCount, gooeyParams, 0);
        GLES20.glUniform4fv(uGooeyCol, primCount, gooeyCol, 0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, unitQuadVbo);
        GLES20.glEnableVertexAttribArray(aGooeyPos);
        GLES20.glVertexAttribPointer(aGooeyPos, 2, GLES20.GL_FLOAT, false, 2 * 4, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aGooeyPos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    private void buildSparkleVbo() {
        Random rng = new Random(2011L); // PS Vita launch year seed!
        float[] verts = new float[SPARKLE_COUNT * 4 * 6];
        short[] idx = new short[SPARKLE_COUNT * 6];
        float[] corners = new float[]{-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f};
        int v = 0, ix = 0;
        for (int i = 0; i < SPARKLE_COUNT; i++) {
            float sx = rng.nextFloat();
            // Cluster gently along the upper and lower silk wave ribbons
            float sy = (rng.nextFloat() < 0.55f)
                    ? (0.15f + rng.nextFloat() * 0.70f)
                    : (-0.85f + rng.nextFloat() * 0.55f);
            float sz = 0.012f + rng.nextFloat() * 0.026f;
            float ph = rng.nextFloat() * 6.283f;
            short base = (short) (i * 4);
            for (int c = 0; c < 4; c++) {
                verts[v++] = corners[c * 2];
                verts[v++] = corners[c * 2 + 1];
                verts[v++] = sx;
                verts[v++] = sy;
                verts[v++] = sz;
                verts[v++] = ph;
            }
            idx[ix++] = base; idx[ix++] = (short) (base + 1); idx[ix++] = (short) (base + 2);
            idx[ix++] = base; idx[ix++] = (short) (base + 2); idx[ix++] = (short) (base + 3);
        }
        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        sparkleVbo = bufs[0];
        sparkleIbo = bufs[1];
        FloatBuffer vb = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        vb.put(verts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, sparkleVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.length * 4, vb, GLES20.GL_STATIC_DRAW);
        ShortBuffer ib = ByteBuffer.allocateDirect(idx.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        ib.put(idx).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, sparkleIbo);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, idx.length * 2, ib, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private void buildUnitQuadVbo() {
        float[] q = new float[]{0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};
        int[] b = new int[1];
        GLES20.glGenBuffers(1, b, 0);
        unitQuadVbo = b[0];
        FloatBuffer fb = ByteBuffer.allocateDirect(q.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(q).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, unitQuadVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, q.length * 4, fb, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }
}
