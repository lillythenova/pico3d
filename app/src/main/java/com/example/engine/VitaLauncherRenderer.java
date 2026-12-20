package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Random;

/**
 * 100% Pure-3D OpenGL ES 2.0 Launcher Renderer for PlayStation Vita × Material 3 Expressive:
 * - Zero full-screen SDF overdraw on Home/Orbit/Settings (butter-smooth & lightweight on Pixel 9 Pro!)
 * - Real 3D beveled capsules (Category Bar & 3D Settings Deck)
 * - Real 3D crystal glass cylinder tube on right edge with a rolling 3D marble inside (A-Z in-grid filter)
 * - Real 3D LiveArea Orbit with translucent sapphire crystal bubble + 4 embossed 3D jewel sub-orbs
 * - GPU-resident VBO/IBO quad batching & perspective-projected 3D-locked labels via GlLabelAtlas
 */
public final class VitaLauncherRenderer {

    private static final int SPARKLE_COUNT = 24;
    private static final int MAX_QUADS = 256;
    private static final int QUAD_FLOATS_PER_VERT = 8; // ndcX, ndcY, u, v, r, g, b, a
    private static final int MAX_RENDER_ORBS = 32; // Holds up to 2 full pages during seamless scroll + Orbit!

    // Six Play-Store category Vita sapphire hues (Home, Games, Social, Media, Tools, Misc)
    private static final float[] CAT_R = new float[]{0.08f, 0.08f, 0.14f, 0.28f, 0.10f, 0.16f};
    private static final float[] CAT_G = new float[]{0.28f, 0.40f, 0.20f, 0.16f, 0.26f, 0.22f};
    private static final float[] CAT_B = new float[]{0.64f, 0.28f, 0.58f, 0.56f, 0.56f, 0.34f};

    private static final String[] SETTINGS_LABELS = new String[]{
            "Physics Box", "Private",
            "Vita Wave", "Phone Wall", "Photo",
            "Auto Wave", "Wave Color",
            "Sparkles", "Labels", "Tilt",
            "Haptics", "Gloss 65%",
            "Set Home", "Home Apps",
            ""
    };

    private ShaderProgram sparkleShader;
    private ShaderProgram orbShader;
    private ShaderProgram quadShader;
    public final Vita3DChromeMesh chromeMesh = new Vita3DChromeMesh();

    // Sparkle locations & VBO
    private int uSpTime, uSpParallax, uSpAspect, uSpCol;
    private int aSpCorner, aSpSeed;
    private int sparkleVbo = 0, sparkleIbo = 0;

    // Vita Orb locations
    private int uOrbVp, uOrbCam, uOrbAtlas, uOrbWallTex, uOrbVitaLightMap, uOrbHasWallTex, uOrbIconSpecular, uOrbTilt, uOrbUseQuat, uOrbThemeGlow;
    private int uOrbEnvTop, uOrbEnvMid, uOrbEnvBot;
    private int uOrbPosR, uOrbUvRect, uOrbAccentAlpha, uOrbQuat;
    private int aOrbNormal, aOrbUv, aOrbInst;
    private int vitaLightMapTexId = 0;
    private static final int VITA_LUT_SIZE = 128;

    // Live 3-band background environment reflection colors (Top RGB, Mid RGB, Bot RGB)
    private final float[] env9 = new float[]{
            0.16f, 0.36f, 0.78f,
            0.24f, 0.56f, 0.92f,
            0.08f, 0.16f, 0.42f
    };

    // Batched 2D/3D-projected GL Quad locations & 4-slot ring VBO + dedicated static wallpaper VBO (zero GPU pipeline hazards!)
    private static final int QUAD_VBO_RING = 4;
    private int uQuadTex, aQuadPos, aQuadUv, aQuadCol;
    private final int[] quadVbos = new int[QUAD_VBO_RING];
    private int quadVboCursor = 0;
    private int quadIbo = 0;
    private int wallpaperVbo = 0;
    private final FloatBuffer quadVertBuf;
    private final ShortBuffer quadIdxBuf;
    private final float[] quadVerts = new float[MAX_QUADS * 4 * QUAD_FLOATS_PER_VERT];
    private int quadCount = 0;

    // Pre-allocated uniform packing scratch arrays (0 GC, auto-chunked into <=16-orb GPU batches!)
    private final float[] orbPosR = new float[MAX_RENDER_ORBS * 4];
    private final float[] orbUvRect = new float[MAX_RENDER_ORBS * 4];
    private final float[] orbAccentAlpha = new float[MAX_RENDER_ORBS * 4];
    private final float[] orbQuat = new float[MAX_RENDER_ORBS * 4];

    private final float[] uvTmp = new float[4];
    private final float[] aspectTmp = new float[1];
    private final float[] worldTmp = new float[3];
    private final float[] clipInTmp = new float[4];
    private final float[] clipOutTmp = new float[4];
    private final float[] projNormTmp = new float[2];
    private final float[] projDepthTmp = new float[3];
    private final float[] orthoVp = new float[16];

    private int viewportW = 1080;
    private int viewportH = 2400;
    private float camX = 0f, camY = 0f, cameraZ = 8.2f;
    private float worldHalfHAtZ0 = 2.6f;
    private float worldHalfWAtZ0 = 1.2f;
    private final float[] vpMatrix = new float[16];

    private BatchedSphereMesh orbBatch;
    private AppIconAtlas iconAtlas;
    private GlLabelAtlas labelAtlas;

    // Live UI settings mirror for 3D Settings Deck visual states
    private volatile String[] appLabels = new String[0];
    private volatile String[] privateAppLabels = new String[0];
    private volatile String[] orbitSubLabels = new String[LauncherWorld.MAX_ORBIT_SUBS];
    private volatile boolean showHomeLabels = true;
    private volatile int wallpaperMode = 0;
    private volatile int waveThemeLock = -1;
    private volatile int customWaveColorArgb = 0xFF288CFF;
    private volatile boolean showSparkles = true;
    private volatile boolean tiltEnabled = true;
    private volatile boolean hapticsEnabled = true;
    private volatile float iconSpecular = 0.65f;
    private volatile boolean isDefaultHome = false;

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

    public void setPrivateAppLabels(String[] labels) {
        this.privateAppLabels = (labels != null) ? labels : new String[0];
    }

    public void setOrbitSubLabels(String[] labels) {
        String[] copy = new String[LauncherWorld.MAX_ORBIT_SUBS];
        if (labels != null) {
            System.arraycopy(labels, 0, copy, 0, Math.min(copy.length, labels.length));
        }
        this.orbitSubLabels = copy;
    }

    public void setShowHomeLabels(boolean show) { this.showHomeLabels = show; }

    public void setIconSpecular(float specular) {
        this.iconSpecular = Math.max(0f, Math.min(1f, specular));
    }

    public void setEnvironmentColors(float[] src9) {
        if (src9 != null && src9.length >= 9) {
            System.arraycopy(src9, 0, this.env9, 0, 9);
        }
    }

    public void syncSettingsVisuals(
            int wallpaperMode,
            int waveThemeLock,
            int customWaveColorArgb,
            boolean showSparkles,
            boolean showHomeLabels,
            boolean tiltEnabled,
            boolean hapticsEnabled,
            float iconSpecular,
            boolean isDefaultHome
    ) {
        this.wallpaperMode = wallpaperMode;
        this.waveThemeLock = waveThemeLock;
        this.customWaveColorArgb = customWaveColorArgb;
        this.showSparkles = showSparkles;
        this.showHomeLabels = showHomeLabels;
        this.tiltEnabled = tiltEnabled;
        this.hapticsEnabled = hapticsEnabled;
        this.iconSpecular = Math.max(0f, Math.min(1f, iconSpecular));
        this.isDefaultHome = isDefaultHome;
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

        // Lazy-compile sparkles only when Vita Wave sparkles are actually drawn
        sparkleShader = null;
        sparkleVbo = 0;
        sparkleIbo = 0;
        for (int i = 0; i < QUAD_VBO_RING; i++) quadVbos[i] = 0;
        quadVboCursor = 0;
        quadIbo = 0;
        wallpaperVbo = 0;

        orbShader = ShaderProgram.compile(
                ShaderProgram.VITA_ORB_VERTEX_SHADER,
                ShaderProgram.VITA_ORB_FRAGMENT_SHADER
        );
        quadShader = ShaderProgram.compile(
                ShaderProgram.GL_QUAD_VERTEX_SHADER,
                ShaderProgram.GL_QUAD_FRAGMENT_SHADER
        );
        chromeMesh.onSurfaceCreated();

        uOrbVp = orbShader.getUniform("uVpMatrix");
        uOrbCam = orbShader.getUniform("uCameraPos");
        uOrbAtlas = orbShader.getUniform("uAtlasTex");
        uOrbWallTex = orbShader.getUniform("uWallTex");
        uOrbVitaLightMap = orbShader.getUniform("uVitaLightMap");
        uOrbHasWallTex = orbShader.getUniform("uHasWallTex");
        uOrbIconSpecular = orbShader.getUniform("uIconSpecular");
        uOrbTilt = orbShader.getUniform("uTilt");
        uOrbUseQuat = orbShader.getUniform("uUseQuatUv");
        uOrbThemeGlow = orbShader.getUniform("uThemeGlow");
        uOrbEnvTop = orbShader.getUniform("uEnvTop");
        uOrbEnvMid = orbShader.getUniform("uEnvMid");
        uOrbEnvBot = orbShader.getUniform("uEnvBot");
        uOrbPosR = orbShader.getUniformArray("uOrbPosR");
        uOrbUvRect = orbShader.getUniformArray("uOrbUvRect");
        uOrbAccentAlpha = orbShader.getUniformArray("uOrbAccentAlpha");
        uOrbQuat = orbShader.getUniformArray("uOrbQuat");
        aOrbNormal = orbShader.getAttrib("aNormal");
        aOrbUv = orbShader.getAttrib("aTexCoord");
        aOrbInst = orbShader.getAttrib("aInstanceId");

        uQuadTex = quadShader.getUniform("uTex");
        aQuadPos = quadShader.getAttrib("aPos");
        aQuadUv = quadShader.getAttrib("aUv");
        aQuadCol = quadShader.getAttrib("aColor");

        buildQuadBuffers();
        buildVitaSphericalLightMap();
        customWallpaperTexId = 0;
        customWallpaperBytes = 0;

        orbShader.use();
        GLES20.glUniform1i(uOrbAtlas, 0);
        GLES20.glUniform1i(uOrbWallTex, 1);
        GLES20.glUniform1i(uOrbVitaLightMap, 2);
        quadShader.use();
        GLES20.glUniform1i(uQuadTex, 0);
    }

    /**
     * Generates the authentic PS Vita (PowerVR SGX543MP4+ LiveArea) 128x128 RGBA8888 Spherical
     * Lighting LUT (64KB VRAM, L1-cached):
     * - R: OLED Half-Lambert studio wrap diffuse + inner acrylic lens depth ring
     * - G: Curved upper-dome polycarbonate window reflection + overhead catchlight
     * - B: Lower-crescent internal refractive caustic bounce glow
     * - A: Crisp outer Fresnel glass bevel rim
     */
    private void buildVitaSphericalLightMap() {
        int size = VITA_LUT_SIZE;
        ByteBuffer buf = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder());

        // Authentic PS Vita overhead-front-left LiveArea studio key light
        float lx = -0.18f, ly = 0.66f, lz = 0.73f;
        float lLen = (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
        lx /= lLen; ly /= lLen; lz /= lLen;

        // Blinn-Phong half-vector with view = (0, 0, 1)
        float hx = lx, hy = ly, hz = lz + 1.0f;
        float hLen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        hx /= hLen; hy /= hLen; hz /= hLen;

        for (int py = 0; py < size; py++) {
            float rawNy = 1.0f - ((py + 0.5f) / size) * 2.0f;
            for (int px = 0; px < size; px++) {
                float rawNx = ((px + 0.5f) / size) * 2.0f - 1.0f;
                float r2 = rawNx * rawNx + rawNy * rawNy;
                float r = (float) Math.sqrt(r2);
                float nx = rawNx;
                float ny = rawNy;
                if (r > 1.0f) {
                    nx /= r;
                    ny /= r;
                    r = 1.0f;
                    r2 = 1.0f;
                }
                float nz = (float) Math.sqrt(Math.max(0.0f, 1.0f - r2));

                // R: Luminous PS Vita OLED wrap Half-Lambert + subtle inner glass refraction ring
                float ndl = Math.max(0.0f, nx * lx + ny * ly + nz * lz);
                float halfL = ndl * 0.5f + 0.5f;
                float wrapDiff = 0.74f + 0.28f * (halfL * halfL);
                float innerRing = smoothStep(0.74f, 0.93f, r) * (1.0f - smoothStep(0.94f, 1.0f, r));
                float rCh = clamp01(wrapDiff * (1.0f - 0.13f * innerRing));

                // G: Signature PS Vita curved upper-dome glass reflection + crisp overhead glint
                float archLine = 0.10f + 0.32f * nx * nx;
                float archMask = smoothStep(archLine - 0.10f, archLine + 0.24f, ny);
                float domeInset = 1.0f - smoothStep(0.76f, 0.94f, r);
                float curvedCap = archMask * domeInset * (0.36f + 0.44f * smoothStep(0.18f, 0.86f, ny));
                float nh = Math.max(0.0f, nx * hx + ny * hy + nz * hz);
                float nh2 = nh * nh;
                float nh4 = nh2 * nh2;
                float nh8 = nh4 * nh4;
                float nh28 = nh8 * nh8 * nh8 * nh4;
                float glint = nh28 * 0.82f + nh8 * 0.14f;
                float gCh = clamp01(curvedCap * 0.56f + glint * 0.70f);

                // B: Signature PS Vita lower-crescent internal refractive caustic bounce
                float botBand = smoothStep(-0.12f, -0.78f, ny);
                float botRing = smoothStep(0.54f, 0.82f, r) * (1.0f - smoothStep(0.93f, 1.0f, r));
                float bCh = clamp01(botBand * botRing * 0.92f
                        + smoothStep(-0.34f, -0.90f, ny) * smoothStep(0.35f, 0.85f, r) * 0.24f);

                // A: Crisp Fresnel glass bevel rim
                float invV = 1.0f - nz;
                float fresnel = (float) Math.pow(invV, 2.55);
                float aCh = clamp01(fresnel * (0.78f + 0.22f * clamp01(ny * 0.5f + 0.5f)));

                buf.put((byte) Math.round(rCh * 255.0f));
                buf.put((byte) Math.round(gCh * 255.0f));
                buf.put((byte) Math.round(bCh * 255.0f));
                buf.put((byte) Math.round(aCh * 255.0f));
            }
        }
        buf.position(0);

        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        vitaLightMapTexId = ids[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vitaLightMapTexId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                size, size, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
        );
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    private static float smoothStep(float edge0, float edge1, float x) {
        float t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0f - 2.0f * t);
    }

    private void ensureSparkleResources() {
        if (sparkleShader != null && sparkleVbo != 0) return;
        sparkleShader = ShaderProgram.compile(
                ShaderProgram.VITA_SPARKLE_VERTEX_SHADER,
                ShaderProgram.VITA_SPARKLE_FRAGMENT_SHADER
        );
        uSpTime = sparkleShader.getUniform("uTime");
        uSpParallax = sparkleShader.getUniform("uParallaxX");
        uSpAspect = sparkleShader.getUniform("uAspect");
        uSpCol = sparkleShader.getUniform("uSparkleCol");
        aSpCorner = sparkleShader.getAttrib("aCorner");
        aSpSeed = sparkleShader.getAttrib("aSeed");
        buildSparkleVbo();
    }

    private void buildQuadBuffers() {
        int[] bufs = new int[QUAD_VBO_RING + 2];
        GLES20.glGenBuffers(bufs.length, bufs, 0);
        for (int i = 0; i < QUAD_VBO_RING; i++) {
            quadVbos[i] = bufs[i];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbos[i]);
            GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER,
                    MAX_QUADS * 4 * QUAD_FLOATS_PER_VERT * 4,
                    null,
                    GLES20.GL_STREAM_DRAW
            );
        }
        quadIbo = bufs[QUAD_VBO_RING];
        quadIdxBuf.position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, quadIbo);
        GLES20.glBufferData(
                GLES20.GL_ELEMENT_ARRAY_BUFFER,
                MAX_QUADS * 6 * 2,
                quadIdxBuf,
                GLES20.GL_STATIC_DRAW
        );
        // Dedicated immutable fullscreen quad VBO for Custom Photo wallpaper (never overwritten by labels!)
        wallpaperVbo = bufs[QUAD_VBO_RING + 1];
        float[] wpVerts = new float[]{
                -1f,  1f, 0f, 0f, 1f, 1f, 1f, 1f,
                -1f, -1f, 0f, 1f, 1f, 1f, 1f, 1f,
                 1f, -1f, 1f, 1f, 1f, 1f, 1f, 1f,
                 1f,  1f, 1f, 0f, 1f, 1f, 1f, 1f
        };
        FloatBuffer wpBuf = ByteBuffer.allocateDirect(wpVerts.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        wpBuf.put(wpVerts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, wallpaperVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, wpVerts.length * 4, wpBuf, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void onSurfaceChanged(int w, int h, float[] vp, float camZ, float halfWAtZ0, float halfHAtZ0) {
        viewportW = Math.max(1, w);
        viewportH = Math.max(1, h);
        cameraZ = camZ;
        worldHalfWAtZ0 = halfWAtZ0;
        worldHalfHAtZ0 = halfHAtZ0;
        System.arraycopy(vp, 0, vpMatrix, 0, 16);
    }

    /** Updates live 3D gyro-orbiting camera matrix every frame so every 3D element shifts in real perspective! */
    public void updateLiveCamera(float[] liveVp, float eyeX, float eyeY, float eyeZ) {
        System.arraycopy(liveVp, 0, vpMatrix, 0, 16);
        camX = eyeX;
        camY = eyeY;
        cameraZ = eyeZ;
    }

    public int getGpuBytes() {
        int sparkleBytes = (sparkleVbo != 0) ? (SPARKLE_COUNT * 4 * 6 * 4 + SPARKLE_COUNT * 6 * 2) : 0;
        int quadBytes = (quadIbo != 0) ? (QUAD_VBO_RING * MAX_QUADS * 4 * QUAD_FLOATS_PER_VERT * 4 + MAX_QUADS * 6 * 2 + 128) : 0;
        int lutBytes = (vitaLightMapTexId != 0) ? (VITA_LUT_SIZE * VITA_LUT_SIZE * 4) : 0;
        return sparkleBytes + quadBytes + lutBytes + chromeMesh.getGpuBytes() + customWallpaperBytes;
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

    public void drawCustomWallpaperBackdrop(float tiltX, float tiltY) {
        if (customWallpaperTexId == 0 || quadShader == null || wallpaperVbo == 0 || quadIbo == 0) return;
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        // Zero-zoom full-screen stretched fill via immutable static VBO (never collides with label quad ring!)
        quadShader.use();
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, customWallpaperTexId);
        int stride = QUAD_FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, wallpaperVbo);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, quadIbo);
        GLES20.glEnableVertexAttribArray(aQuadPos);
        GLES20.glVertexAttribPointer(aQuadPos, 2, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aQuadUv);
        GLES20.glVertexAttribPointer(aQuadUv, 2, GLES20.GL_FLOAT, false, stride, 2 * 4);
        GLES20.glEnableVertexAttribArray(aQuadCol);
        GLES20.glVertexAttribPointer(aQuadCol, 4, GLES20.GL_FLOAT, false, stride, 4 * 4);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 6, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(aQuadPos);
        GLES20.glDisableVertexAttribArray(aQuadUv);
        GLES20.glDisableVertexAttribArray(aQuadCol);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void drawSparkles(float waveTimeSec, float parallaxX, float[] curTheme) {
        ensureSparkleResources();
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
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glDisable(GLES20.GL_BLEND);

        orbShader.use();
        boolean useWallTex = (!useQuatUv && wallpaperMode == 2 && customWallpaperTexId != 0);
        if (useWallTex) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, customWallpaperTexId);
        }
        if (vitaLightMapTexId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vitaLightMapTexId);
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, iconAtlas.getTextureId());
        GLES20.glUniformMatrix4fv(uOrbVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uOrbCam, camX, camY, cameraZ);
        GLES20.glUniform1f(uOrbHasWallTex, useWallTex ? 1.0f : 0.0f);
        GLES20.glUniform1f(uOrbIconSpecular, iconSpecular);
        GLES20.glUniform2f(uOrbTilt, tiltX, tiltY);
        GLES20.glUniform1f(uOrbUseQuat, useQuatUv ? 1.0f : 0.0f);
        if (wallpaperMode == 0) {
            GLES20.glUniform3f(uOrbThemeGlow,
                    curTheme[15] * 0.48f + curTheme[18] * 0.52f,
                    curTheme[16] * 0.48f + curTheme[19] * 0.52f,
                    curTheme[17] * 0.48f + curTheme[20] * 0.52f
            );
        } else {
            GLES20.glUniform3f(uOrbThemeGlow, env9[3], env9[4], env9[5]);
        }
        GLES20.glUniform3f(uOrbEnvTop, env9[0], env9[1], env9[2]);
        GLES20.glUniform3f(uOrbEnvMid, env9[3], env9[4], env9[5]);
        GLES20.glUniform3f(uOrbEnvBot, env9[6], env9[7], env9[8]);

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
     * PASS 1 (Opaque Early-Z): Batched 3D Vita app orbs (with live 3D roll/pitch quaternions!),
     * 3D Orbit jewel sub-orbs, 3D pulsing cyan Settings orb, 3D Glass Tube inner rolling marble,
     * AND 3D Settings Deck theme color jewel spheres!
     */
    public int drawLauncherOrbsPass(LauncherWorld world, float tiltX, float tiltY, float[] curTheme, float waveTimeSec) {
        int batchCount = 0;
        // 1. Visible 3D honeycomb app orbs (supports 2 simultaneous pages during smooth vertical scroll; Orbit parent first for Early-Z!)
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < world.visibleOrbCount && batchCount < MAX_RENDER_ORBS; i++) {
                boolean isParent = (world.orbitProgress > 0.01f && world.orbAppIdx[i] == world.orbitParentAppIdx);
                if ((pass == 0) != isParent) continue;
                int qOff = i * 4;
                int orbColor = iconAtlas.getDominantColorArgb(world.orbAtlasSlot[i]);
                if (LauncherWorld.isPrivateAppIdx(world.orbAppIdx[i])) {
                    // Subtle royal-violet crystal rim tint for Private Space bubbles while keeping icons crisp
                    int cr = Math.min(255, (((orbColor >> 16) & 0xFF) * 3 + 150) / 4);
                    int cg = Math.min(255, (((orbColor >> 8) & 0xFF) * 3 + 92) / 4);
                    int cb = Math.min(255, ((orbColor & 0xFF) * 3 + 255) / 4);
                    orbColor = (0xFF << 24) | (cr << 16) | (cg << 8) | cb;
                }
                packNormOrbQuat(
                        batchCount++,
                        world.orbNormX[i], world.orbNormY[i], world.orbDepthZ[i],
                        world.orbNormR[i],
                        world.orbAtlasSlot[i],
                        orbColor,
                        isParent ? 2.0f : world.orbAlpha[i],
                        world.orbQuat[qOff], world.orbQuat[qOff + 1], world.orbQuat[qOff + 2], world.orbQuat[qOff + 3]
                );
            }
        }

        // 2. Top-right Settings orb removed (Settings opens via hold-down on empty Home or PS Vita Top Bar!)
        float uiFade = 1.0f - Math.min(1.0f, world.pinchProgress * 1.4f);

        // 3. 3D LiveArea Orbit glossy jewel sub-orbs (solid 3D spheres at z = +1.18f, cleanly in front of ring & level with parent!)
        if (world.orbitProgress > 0.02f) {
            for (int s = 0; s < world.orbitSubCount && batchCount < MAX_RENDER_ORBS; s++) {
                float p = world.orbitSubProgress[s];
                if (p < 0.04f) continue;
                float bob = (float) Math.sin(waveTimeSec * 2.6f + s * 1.4f) * 0.045f;
                packNormOrbQuat(
                        batchCount++,
                        world.orbitSubNormX[s], world.orbitSubNormY[s], 1.18f + bob,
                        world.orbitSubNormR[s] * Math.min(1.06f, p),
                        -1, world.orbitSubColorArgb[s], 1.65f,
                        0f, 0f, 0f, 1f
                );
            }
        }

        int calls = drawVitaOrbBatch(batchCount, orbPosR, orbUvRect, orbAccentAlpha, orbQuat, tiltX, tiltY, false, curTheme);

        // 4. TRUE ZERO-WARP 100% SPHERICAL 3D Rolling Marble inside the Glass Sidebar (ortho-projected -> zero corner ovaling!)
        if (uiFade > 0.05f && world.settingsProgress < 0.5f) {
            float halfSpin = world.tubeBallSpinRad * 0.5f;
            float ballR = (viewportW > viewportH ? 0.015f : 0.022f) * (1.0f + 0.12f * world.tubeGlow);
            calls += drawOrthoMarble(
                    world.azRailCenterNormX, world.tubeBallNormY, 0.28f,
                    ballR * uiFade,
                    world.tubeFilterActive ? 0xFF88F4FF : 0xFF52D8FF, 1.85f,
                    (float) Math.sin(halfSpin), 0f, 0f, (float) Math.cos(halfSpin),
                    tiltX, tiltY, curTheme
            );
        }

        return calls;
    }

    /**
     * Renders a single 3D rolling sphere locked to the perspective screen position of (normX, normY, z),
     * projected via an aspect-correct orthographic camera so it stays a 100.00% true circle at EVERY
     * position along the glass tube (top 'A', middle 'M', bottom '#') with zero perspective warping!
     */
    private int drawOrthoMarble(
            float normX, float normY, float z, float ballNormR,
            int argb, float alphaFlag,
            float qx, float qy, float qz, float qw,
            float tiltX, float tiltY, float[] curTheme
    ) {
        if (orbBatch == null || iconAtlas == null || orbShader == null) return 0;
        projectNormPointWithDepth(normX, normY, z, projDepthTmp);
        float asp = (float) viewportW / Math.max(1f, (float) viewportH);
        Matrix.orthoM(orthoVp, 0, -asp, asp, -1.0f, 1.0f, -20.0f, 20.0f);

        float wx = (projDepthTmp[0] * 2.0f - 1.0f) * asp;
        float wy = 1.0f - projDepthTmp[1] * 2.0f;
        float wz = -projDepthTmp[2] * 20.0f;
        float wr = ballNormR * 2.0f * asp;

        orbPosR[0] = wx; orbPosR[1] = wy; orbPosR[2] = wz; orbPosR[3] = wr;
        orbUvRect[0] = 0f; orbUvRect[1] = 0f; orbUvRect[2] = -1f; orbUvRect[3] = -1f;
        orbAccentAlpha[0] = ((argb >> 16) & 0xFF) / 255f;
        orbAccentAlpha[1] = ((argb >> 8) & 0xFF) / 255f;
        orbAccentAlpha[2] = (argb & 0xFF) / 255f;
        orbAccentAlpha[3] = alphaFlag;
        orbQuat[0] = qx; orbQuat[1] = qy; orbQuat[2] = qz; orbQuat[3] = qw;

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glDisable(GLES20.GL_BLEND);

        orbShader.use();
        boolean useWallTex = (wallpaperMode == 2 && customWallpaperTexId != 0);
        if (useWallTex) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, customWallpaperTexId);
        }
        if (vitaLightMapTexId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vitaLightMapTexId);
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, iconAtlas.getTextureId());
        GLES20.glUniformMatrix4fv(uOrbVp, 1, false, orthoVp, 0);
        GLES20.glUniform3f(uOrbCam, wx, wy, wz + 4.0f);
        GLES20.glUniform1f(uOrbHasWallTex, useWallTex ? 1.0f : 0.0f);
        GLES20.glUniform1f(uOrbIconSpecular, Math.max(0.75f, iconSpecular));
        GLES20.glUniform2f(uOrbTilt, tiltX, tiltY);
        GLES20.glUniform1f(uOrbUseQuat, 1.0f);
        if (wallpaperMode == 0) {
            GLES20.glUniform3f(uOrbThemeGlow,
                    curTheme[15] * 0.48f + curTheme[18] * 0.52f,
                    curTheme[16] * 0.48f + curTheme[19] * 0.52f,
                    curTheme[17] * 0.48f + curTheme[20] * 0.52f
            );
        } else {
            GLES20.glUniform3f(uOrbThemeGlow, env9[3], env9[4], env9[5]);
        }
        GLES20.glUniform3f(uOrbEnvTop, env9[0], env9[1], env9[2]);
        GLES20.glUniform3f(uOrbEnvMid, env9[3], env9[4], env9[5]);
        GLES20.glUniform3f(uOrbEnvBot, env9[6], env9[7], env9[8]);

        orbBatch.bind(aOrbNormal, aOrbUv, aOrbInst);
        GLES20.glUniform4fv(uOrbPosR, 1, orbPosR, 0);
        GLES20.glUniform4fv(uOrbUvRect, 1, orbUvRect, 0);
        GLES20.glUniform4fv(uOrbAccentAlpha, 1, orbAccentAlpha, 0);
        GLES20.glUniform4fv(uOrbQuat, 1, orbQuat, 0);
        orbBatch.drawBatch(1);
        orbBatch.unbind(aOrbNormal, aOrbUv, aOrbInst);
        return 1;
    }

    /**
     * PASS 3 (True 3D Chrome + Glass Tube + Orbit Rings + 3D Settings Deck + Perspective-Locked Labels!):
     * Replaces slow full-screen 2D SDF shaders with fast, true-perspective 3D geometry!
     */
    public int drawLauncherChromeAndLabels(LauncherWorld world, float waveTimeSec, float[] curTheme) {
        int calls = 0;
        float uiFade = 1.0f - Math.min(1.0f, world.pinchProgress * 1.4f);
        if (uiFade <= 0.01f) return 0;

        chromeMesh.beginFrame(vpMatrix, camX, camY, cameraZ, curTheme, env9, wallpaperMode != 0, vitaLightMapTexId);

        // A. Floating 3D Soft Circular Drop Shadows behind Home icons
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        for (int i = 0; i < world.visibleOrbCount; i++) {
            float a = world.orbAlpha[i] * uiFade;
            if (a < 0.08f) continue;
            normToWorld(world.orbNormX[i], world.orbNormY[i], -0.35f, worldTmp);
            float wr = normRadiusToWorld(world.orbNormR[i] * 1.22f, -0.35f);
            chromeMesh.drawDropShadow(worldTmp[0] + 0.025f, worldTmp[1] - 0.045f, -0.35f, wr, wr, 0.30f * a);
        }
        calls++;

        // B. Sleek single-row PS Vita Crystal Lozenge Category Strip (symmetric edge-to-edge; hold-down opens Settings!)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );

        float[] centersX = world.getCategoryPillCentersX();
        float[] halfWs = world.getCategoryPillHalfWidths();
        float catTilt = -world.getClampedCategoryDelta() * 5.0f;
        for (int i = 0; i < LauncherWorld.CATEGORY_COUNT; i++) {
            float active = world.getCategoryActiveWeight(i);
            float r = 0.06f * (1f - active) + 0.92f * active;
            float g = 0.16f * (1f - active) + 0.97f * active;
            float b = 0.36f * (1f - active) + 1.00f * active;
            float a = (0.64f * (1f - active) + 0.94f * active) * uiFade;
            float z = 0.48f + 0.08f * active;
            normToWorld(centersX[i], world.catBarNormY, z, worldTmp);
            float hw = normRadiusToWorld(halfWs[i] * 0.95f, z);
            float hh = normRadiusToWorld(world.catBarHalfH * (viewportH / (float) viewportW) * 0.90f, z);
            float hd = hh * (0.20f + 0.08f * active);
            float rotY = (centersX[i] - 0.50f) * -4f + catTilt;
            chromeMesh.draw3DCapsule(
                    worldTmp[0], worldTmp[1], z,
                    hw, hh, hd,
                    0f, rotY,
                    r, g, b, a,
                    0.85f, 0.45f + 0.55f * active
            );
            calls++;
        }
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);

        // C. Real 3D Left-Edge Floating Page Beads
        if (world.pageCount > 1 && world.orbitProgress < 0.2f && world.settingsProgress < 0.2f) {
            int dots = Math.min(world.pageCount, 6);
            int activeDot = (world.pageCount <= dots)
                    ? world.pageIndex
                    : Math.round((float) world.pageIndex / Math.max(1, world.pageCount - 1) * (dots - 1));
            float span = (dots - 1) * 0.024f;
            float topY = 0.50f - span * 0.5f;
            for (int d = 0; d < dots; d++) {
                boolean active = (d == activeDot);
                float z = active ? 0.36f : 0.14f;
                normToWorld(0.030f, topY + d * 0.024f, z, worldTmp);
                float rW = normRadiusToWorld(active ? 0.011f : 0.007f, z);
                float rH = active ? rW * 2.1f : rW;
                chromeMesh.draw3DCapsule(
                        worldTmp[0], worldTmp[1], z,
                        rW, rH, rW, 0f, 12f,
                        active ? 0.88f : 0.42f, active ? 0.97f : 0.66f, 1.0f, 1.0f,
                        1.0f, active ? 1.0f : 0.35f
                );
                calls++;
            }
        }

        // D. Hold-Down Translucent Blue PS Vita Crystal Circle enveloping the lifted icon & 4 clean symmetrical actions (no START button!)
        if (world.orbitProgress > 0.02f) {
            float op = world.orbitProgress;
            float subR = (world.orbitSubCount > 0) ? world.orbitSubNormR[0] : (world.baseOrbNormR * 0.54f);
            float bubbleNormR = (world.orbitRingNormR + subR * 1.48f) * op;

            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(false);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glCullFace(GLES20.GL_BACK);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFuncSeparate(
                    GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                    GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
            );

            // 1. Rich translucent PS Vita sapphire-blue crystal circle backing behind center icon & 4 action jewels
            float backZ = 0.96f * op;
            normToWorld(world.orbitCenterNormX, world.orbitCenterNormY, backZ, worldTmp);
            float backR = normRadiusToWorld(bubbleNormR, backZ);
            chromeMesh.draw3DRoundedBox(
                    worldTmp[0], worldTmp[1], backZ,
                    backR, backR, backR * 0.08f,
                    backR,
                    0f, 0f,
                    0.06f, 0.34f, 0.86f, 0.58f * op,
                    0.92f, 0.96f
            );

            // 2. Subtle translucent blue glass lens glaze OVER top of the icon & circle to unify it cleanly!
            float frontZ = 1.28f * op;
            normToWorld(world.orbitCenterNormX, world.orbitCenterNormY, frontZ, worldTmp);
            float frontR = normRadiusToWorld(bubbleNormR, frontZ);
            chromeMesh.draw3DRoundedBox(
                    worldTmp[0], worldTmp[1], frontZ,
                    frontR, frontR, frontR * 0.06f,
                    frontR,
                    0f, 0f,
                    0.12f, 0.56f, 0.98f, 0.16f * op,
                    0.95f, 0.85f
            );
            calls += 2;
        }

        // E. Real 3D Floating Settings Deck (Zero 2D Compose bottom sheet!)
        if (world.settingsProgress > 0.02f) {
            calls += draw3DSettingsDeckMeshes(world, waveTimeSec, curTheme);
        }

        // F. Hardware-Engineered Sidebar: TWO solid brushed-chrome cylinders (top & bottom) + ONE straight clear glass tube!
        if (world.settingsProgress < 0.5f) {
            boolean landscape = viewportW > viewportH;
            float tubeCenterY = 0.5f * (world.azRailTopNorm + world.azRailBotNorm);
            float tubeHalfHNorm = 0.5f * (world.azRailBotNorm - world.azRailTopNorm) + (landscape ? 0.014f : 0.012f);
            float tubeZ = 0.28f;
            normToWorld(world.azRailCenterNormX, tubeCenterY, tubeZ, worldTmp);
            float tubeRadW = normRadiusToWorld(landscape ? 0.019f : 0.028f, tubeZ);
            float tubeHalfHWorld = tubeHalfHNorm * 2.0f * worldHalfHAtZ0 * ((cameraZ - tubeZ) / Math.max(1f, cameraZ));

            // 1. Two machined solid brushed-silver Sony Vita cylindrical end-caps seated cleanly at top & bottom!
            float capR = tubeRadW * 1.16f;
            float capHalfH = tubeRadW * 0.62f;
            chromeMesh.drawCylinderCap(
                    worldTmp[0], worldTmp[1] + tubeHalfHWorld + capHalfH * 0.80f, tubeZ,
                    capR, capHalfH, capR,
                    0.70f, 0.78f, 0.88f, 1.0f, 0.95f, 0.85f
            );
            chromeMesh.drawCylinderCap(
                    worldTmp[0], worldTmp[1] - tubeHalfHWorld - capHalfH * 0.80f, tubeZ,
                    capR, capHalfH, capR,
                    0.70f, 0.78f, 0.88f, 1.0f, 0.95f, 0.85f
            );

            // 2. Straight crystal-clear optical glass cylinder tube connecting the two caps!
            chromeMesh.drawGlassTubePass(
                    worldTmp[0], worldTmp[1], tubeZ,
                    tubeRadW, tubeHalfHWorld, tubeRadW,
                    false, 0.05f, 0.14f, 0.28f, 0.26f * uiFade
            );
            chromeMesh.drawGlassTubePass(
                    worldTmp[0], worldTmp[1], tubeZ,
                    tubeRadW, tubeHalfHWorld, tubeRadW,
                    true, 0.28f, 0.68f, 0.96f, 0.58f * uiFade
            );
            calls += 4;
        }

        // F2. 3D Floating Private Space Bar (Lock / Manage / Done), Favorite Toast, or 3D All-Apps Drawer badge
        if (world.privateSpaceAnimProgress > 0.05f && world.settingsProgress < 0.2f && world.toastTimerSec <= 0.01f) {
            float pa = world.privateSpaceAnimProgress * uiFade;
            float pz = 0.72f * pa;
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glCullFace(GLES20.GL_BACK);
            for (int act = 0; act < LauncherWorld.PRIV_ACT_COUNT; act++) {
                float cx = LauncherWorld.PRIV_BAR_CX[act];
                normToWorld(cx, LauncherWorld.PRIV_BAR_Y, pz, worldTmp);
                float hw = normRadiusToWorld(LauncherWorld.PRIV_BAR_HW * 0.94f * pa, pz);
                float hh = normRadiusToWorld(LauncherWorld.PRIV_BAR_HH * (viewportH / (float) viewportW) * 0.88f * pa, pz);
                float r, g, b;
                if (act == LauncherWorld.PRIV_ACT_LOCK) {
                    r = 0.30f; g = 0.14f; b = 0.62f;
                } else if (act == LauncherWorld.PRIV_ACT_MANAGE) {
                    r = 0.08f; g = 0.22f; b = 0.46f;
                } else {
                    r = 0.88f; g = 0.95f; b = 1.00f;
                }
                chromeMesh.draw3DRoundedBox(
                        worldTmp[0], worldTmp[1], pz,
                        hw, hh, hh * 0.22f,
                        Math.min(hw, hh) * 0.62f,
                        0f, (cx - 0.47f) * -3.5f,
                        r, g, b, 1.0f, 0.75f, act == LauncherWorld.PRIV_ACT_EXIT ? 0.92f : 0.65f
                );
                calls++;
            }
        } else if (world.toastTimerSec > 0.01f || world.drawerAnimProgress > 0.05f) {
            float ta = world.toastTimerSec > 0.01f
                    ? Math.min(1f, world.toastTimerSec * 2.5f)
                    : world.drawerAnimProgress;
            float tz = 0.72f * ta;
            normToWorld(0.47f, 0.915f, tz, worldTmp);
            float tw = normRadiusToWorld(0.20f * ta, tz);
            float th = normRadiusToWorld(0.022f * (viewportH / (float) viewportW) * ta, tz);
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(false);
            GLES20.glEnable(GLES20.GL_BLEND);
            chromeMesh.draw3DCapsule(
                    worldTmp[0], worldTmp[1], tz,
                    tw, th, th * 0.28f,
                    0f, 0f,
                    0.06f, 0.12f, 0.24f, 0.82f * ta, 0.65f, 0.75f
            );
            calls++;
        }

        // G. Single-draw-call perspective-projected 3D-locked labels & glyphs!
        calls += drawAll3DProjectedLabels(world, uiFade, curTheme);
        return calls;
    }

    private int draw3DSettingsDeckMeshes(LauncherWorld world, float waveTimeSec, float[] curTheme) {
        int calls = 0;
        float sp = world.settingsProgress;

        // Precision CAD smoked-crystal 3D rounded-rectangle glass backplate (straight edges + clean circular corners!)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        float panelZ = 0.66f * sp;
        normToWorld(0.50f, world.getSettingsPanelCenterY(), panelZ, worldTmp);
        float bw = normRadiusToWorld(world.getSettingsPanelHalfW() * sp, panelZ);
        float bh = world.getSettingsPanelHalfH() * 2f * worldHalfHAtZ0 * ((cameraZ - panelZ) / Math.max(1f, cameraZ)) * sp;
        chromeMesh.draw3DRoundedBox(
                worldTmp[0], worldTmp[1], panelZ,
                bw, bh, 0.028f,
                Math.min(bw, bh) * 0.14f,
                0f, 0f,
                0.04f, 0.09f, 0.21f, 0.92f * sp, 0.30f, 0.80f
        );
        calls++;

        // Precision machined 3D rounded-rectangle hardware keys (flat crystal face + razor chamfer rim!)
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);

        for (int id = 0; id < LauncherWorld.SET_TOTAL; id++) {
            if (!world.isSettingControlVisible(id)) continue;
            boolean active = isSettingControlActive(id);
            float r, g, b;
            if (id == LauncherWorld.SET_CLOSE) {
                r = 0.14f; g = 0.24f; b = 0.44f;
            } else if (id == LauncherWorld.SET_SANDBOX) {
                r = 0.10f; g = 0.36f; b = 0.78f;
            } else if (id == LauncherWorld.SET_PRIVATE_SPACE) {
                r = 0.18f; g = 0.14f; b = 0.46f;
            } else if (id == LauncherWorld.SET_PICK_HOME) {
                r = 0.10f; g = 0.36f; b = 0.74f;
            } else if (id == LauncherWorld.SET_DEFAULT_HOME && isDefaultHome) {
                r = 0.08f; g = 0.50f; b = 0.32f;
            } else if (id == LauncherWorld.SET_COLOR_PICKER) {
                int swatch = resolveWavePickerSwatchArgb(curTheme);
                r = ((swatch >> 16) & 0xFF) / 255f;
                g = ((swatch >> 8) & 0xFF) / 255f;
                b = (swatch & 0xFF) / 255f;
            } else if (active) {
                r = 0.90f; g = 0.97f; b = 1.00f;
            } else {
                // Authentic Sony PS Vita glossy sapphire UI button
                r = 0.08f; g = 0.20f; b = 0.44f;
            }

            float pressOff = (world.settingsPressedId == id) ? (-0.18f * world.settingsPressAnim) : 0f;
            float z = (active ? 0.92f : 0.84f) * sp + pressOff;
            float cx = world.getSettingControlCenterX(id);
            float cy = world.getSettingControlCenterY(id);
            float hwNorm = world.getSettingControlHalfW(id);
            float hhNorm = world.getSettingControlHalfH(id);
            normToWorld(cx, cy, z, worldTmp);
            float hw = normRadiusToWorld(hwNorm * 0.95f * sp, z);
            float hh = normRadiusToWorld(hhNorm * (viewportH / (float) viewportW) * 0.86f * sp, z);
            float rotY = (cx - 0.5f) * -3.5f;
            float cr = (id == LauncherWorld.SET_CLOSE) ? (Math.min(hw, hh) * 0.58f) : (Math.min(hw, hh) * 0.62f);
            chromeMesh.draw3DRoundedBox(
                    worldTmp[0], worldTmp[1], z,
                    hw, hh, hh * 0.22f,
                    cr,
                    0f, rotY,
                    r, g, b, 1.0f, 0.75f, active ? 0.95f : 0.60f
            );
            calls++;
        }
        return calls;
    }

    private int resolveWavePickerSwatchArgb(float[] curTheme) {
        if (waveThemeLock == -2) {
            return customWaveColorArgb;
        }
        if (waveThemeLock >= 0 && waveThemeLock < VitaWaveTheme.PRESETS.length) {
            return VitaWaveTheme.byId(waveThemeLock).swatchArgb;
        }
        int r = Math.min(255, Math.max(0, (int) ((curTheme[15] * 0.65f + curTheme[3] * 0.35f) * 255f)));
        int g = Math.min(255, Math.max(0, (int) ((curTheme[16] * 0.65f + curTheme[4] * 0.35f) * 255f)));
        int b = Math.min(255, Math.max(0, (int) ((curTheme[17] * 0.65f + curTheme[5] * 0.35f) * 255f)));
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }

    private boolean isSettingControlActive(int id) {
        switch (id) {
            case LauncherWorld.SET_WP_VITA: return wallpaperMode == 0;
            case LauncherWorld.SET_WP_PHONE: return wallpaperMode == 1;
            case LauncherWorld.SET_WP_PHOTO: return wallpaperMode == 2;
            case LauncherWorld.SET_THEME_AUTO: return waveThemeLock == -1;
            case LauncherWorld.SET_COLOR_PICKER: return waveThemeLock != -1;
            case LauncherWorld.SET_TOGGLE_SPARKLES: return showSparkles;
            case LauncherWorld.SET_TOGGLE_LABELS: return showHomeLabels;
            case LauncherWorld.SET_TOGGLE_TILT: return tiltEnabled;
            case LauncherWorld.SET_TOGGLE_HAPTICS: return hapticsEnabled;
            case LauncherWorld.SET_ICON_GLOSS: return iconSpecular > 0.05f;
            case LauncherWorld.SET_DEFAULT_HOME: return isDefaultHome;
            default: return false;
        }
    }

    private String formatGlossLabel() {
        if (iconSpecular <= 0.05f) return "Gloss Off";
        if (iconSpecular <= 0.45f) return "Gloss 35%";
        if (iconSpecular <= 0.80f) return "Gloss 65%";
        return "Gloss Max";
    }

    private int drawAll3DProjectedLabels(LauncherWorld world, float fade, float[] curTheme) {
        if (labelAtlas == null || labelAtlas.getTextureId() == 0) return 0;
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );
        quadCount = 0;
        String[] labels = this.appLabels;

        // 1. True 3D Extruded Category Bar titles floating cleanly on each low-profile slab (strictly in front of scrolling orbs!)
        float[] centersX = world.getCategoryPillCentersX();
        float[] halfWs = world.getCategoryPillHalfWidths();
        for (int i = 0; i < LauncherWorld.CATEGORY_COUNT; i++) {
            float active = world.getCategoryActiveWeight(i);
            float z = 0.56f + 0.08f * active;
            float tr = 0.94f * (1f - active) + 0.06f * active;
            float tg = 0.97f * (1f - active) + 0.14f * active;
            float tb = 1.00f * (1f - active) + 0.30f * active;
            emit3DExtrudedFixedLabel(GlLabelAtlas.FIXED_CAT_BASE + i, centersX[i], world.catBarNormY, z, 0.0185f, tr, tg, tb, fade, halfWs[i] * 1.62f);
        }

        // 2. True 3D Extruded PS Vita app labels beneath each circular 3D app icon (fade cleanly before top Category Bar!)
        if (showHomeLabels && world.pinchProgress < 0.25f && world.settingsProgress < 0.4f) {
            String[] privLabels = this.privateAppLabels;
            float barBottomClear = world.catBarNormY + world.catBarHalfH + 0.012f;
            for (int i = 0; i < world.visibleOrbCount; i++) {
                int appIdx = world.orbAppIdx[i];
                String lbl;
                if (LauncherWorld.isPrivateAppIdx(appIdx)) {
                    int pIdx = LauncherWorld.toPrivateSlotIdx(appIdx);
                    if (pIdx < 0 || pIdx >= privLabels.length) continue;
                    lbl = privLabels[pIdx];
                } else {
                    if (appIdx < 0 || appIdx >= labels.length) continue;
                    lbl = labels[appIdx];
                }
                boolean isOrbitParent = (world.orbitProgress > 0.02f && appIdx == world.orbitParentAppIdx);
                float orbitFade = isOrbitParent ? 1.0f : (1.0f - Math.min(1.0f, world.orbitProgress * 1.6f));
                float labelY = world.orbNormY[i] + world.orbNormR[i] * world.aspect + 0.017f;
                float topLabelFade = isOrbitParent ? 1.0f : Math.max(0f, Math.min(1f, (labelY - barBottomClear) / 0.045f));
                float a = world.orbAlpha[i] * fade * orbitFade * topLabelFade;
                if (a < 0.08f) continue;
                emit3DExtrudedDynamicLabel(lbl, world.orbNormX[i], labelY, world.orbDepthZ[i] + 0.14f, 0.0205f, 1f, 1f, 1f, a, world.orbNormR[i] * 2.55f);
            }
        }

        // 3. Dynamic Active-Only A-Z graduations inside the Niagara Glass Tube (empty letters removed!)
        if (world.settingsProgress < 0.5f && world.activeAzCount > 0) {
            float tickH = Math.min(0.0215f, (world.azRailBotNorm - world.azRailTopNorm) / Math.max(8f, world.activeAzCount * 0.92f));
            for (int t = 0; t < world.activeAzCount; t++) {
                boolean isActiveTick = (world.scrubberActive && t == world.scrubberLetterIdx)
                        || (world.tubeFilterActive && t == world.tubeFilterLetterIdx);
                float ty = world.getAzTickNormY(t);
                int glyphId = GlLabelAtlas.FIXED_AZ_BASE + world.getActiveAzOrigIdx(t);
                if (isActiveTick) {
                    emit3DExtrudedFixedLabel(glyphId, world.azRailCenterNormX, ty, 0.42f, tickH * 1.24f, 0.05f, 0.14f, 0.34f, fade);
                } else {
                    projectNormPoint(world.azRailCenterNormX, ty + 0.0012f, 0.33f, projNormTmp);
                    emitFixedLabel(glyphId, projNormTmp[0], projNormTmp[1], tickH, 0.02f, 0.05f, 0.12f, 0.54f * fade);
                    projectNormPoint(world.azRailCenterNormX, ty, 0.36f, projNormTmp);
                    emitFixedLabel(glyphId, projNormTmp[0], projNormTmp[1], tickH, 0.96f, 0.98f, 1.0f, 0.88f * fade);
                }
            }
        }

        // 3B. 3D Floating Private Space Bar text, Favorite Toast text, or 3D All-Apps Drawer pill text
        if (world.toastTimerSec > 0.01f && world.toastMessage != null && !world.toastMessage.isEmpty()) {
            float ta = Math.min(1f, world.toastTimerSec * 2.5f);
            emit3DExtrudedDynamicLabel(world.toastMessage, 0.47f, 0.915f, 0.80f * ta, 0.019f, 0.84f, 0.97f, 1.0f, ta);
        } else if (world.privateSpaceAnimProgress > 0.15f && world.settingsProgress < 0.2f) {
            float pa = world.privateSpaceAnimProgress * fade;
            String[] privBarLabels = new String[]{"Lock", "Manage", "Done"};
            for (int act = 0; act < LauncherWorld.PRIV_ACT_COUNT; act++) {
                boolean dark = (act == LauncherWorld.PRIV_ACT_EXIT);
                emit3DExtrudedDynamicLabel(
                        privBarLabels[act],
                        LauncherWorld.PRIV_BAR_CX[act], LauncherWorld.PRIV_BAR_Y, 0.80f * pa,
                        0.0185f * pa,
                        dark ? 0.05f : 0.96f,
                        dark ? 0.13f : 0.98f,
                        dark ? 0.30f : 1.00f,
                        pa, LauncherWorld.PRIV_BAR_HW * 1.60f
                );
            }
            if (world.getPrivateAppCount() == 0 && world.orbitProgress < 0.1f) {
                emit3DExtrudedDynamicLabel("Private Space Empty", 0.47f, 0.46f, 0.65f * pa, 0.024f * pa, 0.88f, 0.82f, 1.0f, pa, 0.72f);
                emit3DExtrudedDynamicLabel("Tap Manage to add apps", 0.47f, 0.515f, 0.60f * pa, 0.018f * pa, 0.78f, 0.86f, 0.98f, pa * 0.88f, 0.72f);
            }
        } else if (world.drawerAnimProgress > 0.15f && world.settingsProgress < 0.2f) {
            float da = world.drawerAnimProgress;
            emit3DExtrudedDynamicLabel("All Apps (3D)", 0.47f, 0.915f, 0.80f * da, 0.0185f, 0.82f, 0.95f, 1.0f, da);
        }

        // 4. Hold-Down Translucent Blue Circle Actions: crisp icon glyphs + zero-overlap symmetrical labels (no START button!)
        if (world.orbitProgress > 0.15f) {
            float op = world.orbitProgress;
            int[] sysSyms = new int[]{
                    GlLabelAtlas.FIXED_SYM_STAR,
                    GlLabelAtlas.FIXED_SYM_CAT,
                    GlLabelAtlas.FIXED_SYM_INFO,
                    GlLabelAtlas.FIXED_SYM_DEL
            };
            String[] subLabels = this.orbitSubLabels;
            for (int s = 0; s < world.orbitSubCount; s++) {
                float sp = world.orbitSubProgress[s];
                if (sp < 0.25f) continue;
                int sym = world.orbitIsSystemMode ? sysSyms[s % sysSyms.length] : GlLabelAtlas.FIXED_SYM_STAR;
                emit3DExtrudedFixedLabel(sym, world.orbitSubNormX[s], world.orbitSubNormY[s], 1.34f, 0.024f * Math.min(1f, sp), 1f, 1f, 1f, op * Math.min(1f, sp));

                String txt = (subLabels != null && s < subLabels.length) ? subLabels[s] : null;
                if (txt != null && !txt.isEmpty()) {
                    // Top-half actions place label cleanly ABOVE; bottom-half actions place label cleanly BELOW!
                    boolean labelAbove = (world.orbitSubNormY[s] < world.orbitCenterNormY);
                    float ly = labelAbove
                            ? (world.orbitSubNormY[s] - world.orbitSubNormR[s] * world.aspect - 0.015f)
                            : (world.orbitSubNormY[s] + world.orbitSubNormR[s] * world.aspect + 0.016f);
                    emit3DExtrudedDynamicLabel(txt, world.orbitSubNormX[s], ly, 1.34f, 0.0175f, 1f, 1f, 1f, op * Math.min(1f, sp));
                }
            }
        }

        // 5. Redesigned 3D Settings Hub Extruded Labels + Close Icon (landscape-adaptive & auto-fit inside every pill!)
        if (world.settingsProgress > 0.20f) {
            float sp = world.settingsProgress;
            float headerY = world.getSettingsHeaderY();
            emit3DExtrudedDynamicLabel("SETTINGS", 0.50f, headerY, 0.90f * sp, 0.025f * sp, 0.88f, 0.98f, 1.0f, sp, 0.42f);

            // Top-right 3D Close button glyph
            float closePress = (world.settingsPressedId == LauncherWorld.SET_CLOSE) ? (-0.20f * world.settingsPressAnim) : 0f;
            emit3DExtrudedFixedLabel(
                    GlLabelAtlas.FIXED_SYM_DEL,
                    world.getSettingControlCenterX(LauncherWorld.SET_CLOSE),
                    world.getSettingControlCenterY(LauncherWorld.SET_CLOSE),
                    0.94f * sp + closePress, 0.021f * sp, 0.94f, 0.98f, 1.0f, sp
            );

            for (int id = 0; id < LauncherWorld.SET_TOTAL; id++) {
                if (!world.isSettingControlVisible(id)) continue;
                String txt = (id == LauncherWorld.SET_ICON_GLOSS) ? formatGlossLabel() : SETTINGS_LABELS[id];
                if (txt == null || txt.isEmpty()) continue;
                boolean active = isSettingControlActive(id);
                boolean darkInk = active && id != LauncherWorld.SET_SANDBOX
                        && id != LauncherWorld.SET_PRIVATE_SPACE
                        && id != LauncherWorld.SET_PICK_HOME
                        && id != LauncherWorld.SET_DEFAULT_HOME
                        && id != LauncherWorld.SET_COLOR_PICKER;
                if (id == LauncherWorld.SET_COLOR_PICKER) {
                    int sw = resolveWavePickerSwatchArgb(curTheme);
                    float lum = 0.299f * ((sw >> 16) & 0xFF) + 0.587f * ((sw >> 8) & 0xFF) + 0.114f * (sw & 0xFF);
                    darkInk = lum > 165f;
                }
                if (id == LauncherWorld.SET_DEFAULT_HOME && isDefaultHome) {
                    txt = "Default Home";
                }
                float pressOff = (world.settingsPressedId == id) ? (-0.20f * world.settingsPressAnim) : 0f;
                float z = (active ? 1.00f : 0.92f) * sp + pressOff;
                float cx = world.getSettingControlCenterX(id);
                float cy = world.getSettingControlCenterY(id);
                float maxW = world.getSettingControlHalfW(id) * 1.66f;
                emit3DExtrudedDynamicLabel(
                        txt, cx, cy, z, 0.019f * sp,
                        darkInk ? 0.05f : 0.96f,
                        darkInk ? 0.13f : 0.98f,
                        darkInk ? 0.30f : 1.00f,
                        sp, maxW
                );
            }
        }

        return flushQuadBatch();
    }

    /** True 3D extruded perspective-projected fixed label: auto-scales cleanly for portrait & landscape! */
    private void emit3DExtrudedFixedLabel(
            int fixedId, float normX, float normY, float wz,
            float heightNorm, float r, float g, float b, float a
    ) {
        emit3DExtrudedFixedLabel(fixedId, normX, normY, wz, heightNorm, r, g, b, a, 1.0f);
    }

    private void emit3DExtrudedFixedLabel(
            int fixedId, float normX, float normY, float wz,
            float heightNorm, float r, float g, float b, float a, float maxWidthNorm
    ) {
        if (quadCount + 2 > MAX_QUADS) return;
        float hScaled = heightNorm * ((viewportW > viewportH) ? 1.34f : 1.0f);
        labelAtlas.getFixedUv(fixedId, uvTmp, aspectTmp);
        float wNorm = hScaled * aspectTmp[0] * ((float) viewportH / (float) viewportW);
        if (maxWidthNorm > 0.01f && wNorm > maxWidthNorm) {
            float fit = maxWidthNorm / wNorm;
            wNorm *= fit;
            hScaled *= fit;
        }
        boolean darkInk = (r + g + b) < 1.1f;
        // 2-pass crisp 3D depth shadow + bright front face (33% less overdraw & sharper!)
        projectNormPoint(normX, normY + 0.0014f, wz - 0.060f, projNormTmp);
        if (darkInk) {
            emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, 0.62f, 0.84f, 0.98f, a * 0.28f);
        } else {
            emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, 0.02f, 0.05f, 0.14f, a * 0.84f);
        }
        projectNormPoint(normX, normY, wz, projNormTmp);
        emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, r, g, b, a);
    }

    /** True 3D extruded perspective-projected dynamic label: auto-scales cleanly & fits inside every pill! */
    private void emit3DExtrudedDynamicLabel(
            String text, float normX, float normY, float wz,
            float heightNorm, float r, float g, float b, float a
    ) {
        emit3DExtrudedDynamicLabel(text, normX, normY, wz, heightNorm, r, g, b, a, 1.0f);
    }

    private void emit3DExtrudedDynamicLabel(
            String text, float normX, float normY, float wz,
            float heightNorm, float r, float g, float b, float a, float maxWidthNorm
    ) {
        if (quadCount + 2 > MAX_QUADS) return;
        float hScaled = heightNorm * ((viewportW > viewportH) ? 1.34f : 1.0f);
        labelAtlas.getDynamicLabelUv(text, uvTmp, aspectTmp);
        float wNorm = hScaled * aspectTmp[0] * ((float) viewportH / (float) viewportW);
        if (maxWidthNorm > 0.01f && wNorm > maxWidthNorm) {
            float fit = maxWidthNorm / wNorm;
            wNorm *= fit;
            hScaled *= fit;
        }
        boolean darkInk = (r + g + b) < 1.1f;
        projectNormPoint(normX, normY + 0.0014f, wz - 0.060f, projNormTmp);
        if (darkInk) {
            emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, 0.62f, 0.84f, 0.98f, a * 0.28f);
        } else {
            emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, 0.02f, 0.05f, 0.14f, a * 0.84f);
        }
        projectNormPoint(normX, normY, wz, projNormTmp);
        emitQuad(projNormTmp[0], projNormTmp[1], wNorm, hScaled, uvTmp, r, g, b, a);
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
        quadVerts[p++] = x0; quadVerts[p++] = yTop; quadVerts[p++] = u0; quadVerts[p++] = v0;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        quadVerts[p++] = x0; quadVerts[p++] = yBot; quadVerts[p++] = u0; quadVerts[p++] = v1;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        quadVerts[p++] = x1; quadVerts[p++] = yBot; quadVerts[p++] = u1; quadVerts[p++] = v1;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        quadVerts[p++] = x1; quadVerts[p++] = yTop; quadVerts[p++] = u1; quadVerts[p++] = v0;
        quadVerts[p++] = r;  quadVerts[p++] = g;    quadVerts[p++] = b;  quadVerts[p++] = a;
        quadCount++;
    }

    private int flushQuadBatch() {
        return flushQuadBatchWithTexture(labelAtlas.getTextureId());
    }

    private int flushQuadBatchWithTexture(int texId) {
        if (quadCount == 0 || texId == 0 || quadIbo == 0) return 0;
        int vbo = quadVbos[quadVboCursor];
        if (vbo == 0) return 0;
        quadVboCursor = (quadVboCursor + 1) % QUAD_VBO_RING;

        quadShader.use();
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);

        int floatCount = quadCount * 4 * QUAD_FLOATS_PER_VERT;
        quadVertBuf.position(0);
        quadVertBuf.put(quadVerts, 0, floatCount);
        quadVertBuf.position(0);

        int stride = QUAD_FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        // Orphan-upload into a 4-frame rotating VBO ring so ANGLE/Mali never races with in-flight frames!
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, floatCount * 4, quadVertBuf, GLES20.GL_STREAM_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, quadIbo);

        GLES20.glEnableVertexAttribArray(aQuadPos);
        GLES20.glVertexAttribPointer(aQuadPos, 2, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aQuadUv);
        GLES20.glVertexAttribPointer(aQuadUv, 2, GLES20.GL_FLOAT, false, stride, 2 * 4);
        GLES20.glEnableVertexAttribArray(aQuadCol);
        GLES20.glVertexAttribPointer(aQuadCol, 4, GLES20.GL_FLOAT, false, stride, 4 * 4);

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, quadCount * 6, GLES20.GL_UNSIGNED_SHORT, 0);

        GLES20.glDisableVertexAttribArray(aQuadPos);
        GLES20.glDisableVertexAttribArray(aQuadUv);
        GLES20.glDisableVertexAttribArray(aQuadCol);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        quadCount = 0;
        return 1;
    }

    private void normToWorld(float normX, float normY, float z, float[] out3) {
        float zScale = (cameraZ - z) / Math.max(1.0f, cameraZ);
        out3[0] = (normX * 2.0f - 1.0f) * worldHalfWAtZ0 * zScale;
        out3[1] = (1.0f - normY * 2.0f) * worldHalfHAtZ0 * zScale;
        out3[2] = z;
    }

    private float normRadiusToWorld(float normR, float z) {
        float zScale = (cameraZ - z) / Math.max(1.0f, cameraZ);
        return normR * 2.0f * worldHalfWAtZ0 * zScale;
    }

    private void projectNormPoint(float normX, float normY, float z, float[] outScreenNorm2) {
        projectNormPointWithDepth(normX, normY, z, projDepthTmp);
        outScreenNorm2[0] = projDepthTmp[0];
        outScreenNorm2[1] = projDepthTmp[1];
    }

    private void projectNormPointWithDepth(float normX, float normY, float z, float[] outScreenNormAndNdcZ) {
        normToWorld(normX, normY, z, worldTmp);
        clipInTmp[0] = worldTmp[0];
        clipInTmp[1] = worldTmp[1];
        clipInTmp[2] = worldTmp[2];
        clipInTmp[3] = 1.0f;
        Matrix.multiplyMV(clipOutTmp, 0, vpMatrix, 0, clipInTmp, 0);
        float w = Math.abs(clipOutTmp[3]) > 1e-4f ? clipOutTmp[3] : 1.0f;
        outScreenNormAndNdcZ[0] = (clipOutTmp[0] / w) * 0.5f + 0.5f;
        outScreenNormAndNdcZ[1] = 0.5f - (clipOutTmp[1] / w) * 0.5f;
        outScreenNormAndNdcZ[2] = clipOutTmp[2] / w;
    }

    private void packNormOrbQuat(
            int idx, float normX, float normY, float z, float normR,
            int atlasSlot, int argb, float alphaFlag,
            float qx, float qy, float qz, float qw
    ) {
        normToWorld(normX, normY, z, worldTmp);
        float wr = normRadiusToWorld(normR, z);
        int p = idx * 4;
        orbPosR[p] = worldTmp[0]; orbPosR[p + 1] = worldTmp[1]; orbPosR[p + 2] = z; orbPosR[p + 3] = wr;
        if (atlasSlot >= 0 && iconAtlas != null && iconAtlas.isSlotUploaded(atlasSlot)) {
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
        orbQuat[p] = qx; orbQuat[p + 1] = qy; orbQuat[p + 2] = qz; orbQuat[p + 3] = qw;
    }

    private void buildSparkleVbo() {
        Random rng = new Random(2011L);
        float[] verts = new float[SPARKLE_COUNT * 4 * 6];
        short[] idx = new short[SPARKLE_COUNT * 6];
        float[] corners = new float[]{-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f};
        int v = 0, ix = 0;
        for (int i = 0; i < SPARKLE_COUNT; i++) {
            float sx = rng.nextFloat();
            float sy = (rng.nextFloat() < 0.55f)
                    ? (0.15f + rng.nextFloat() * 0.70f)
                    : (-0.85f + rng.nextFloat() * 0.55f);
            float sz = 0.012f + rng.nextFloat() * 0.026f;
            float ph = rng.nextFloat() * 6.283f;
            short base = (short) (i * 4);
            for (int c = 0; c < 4; c++) {
                verts[v++] = corners[c * 2];
                verts[v++] = corners[c * 2 + 1];
                verts[v++] = sx; verts[v++] = sy; verts[v++] = sz; verts[v++] = ph;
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
}
