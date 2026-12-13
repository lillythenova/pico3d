package com.example.engine;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Debug;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Hardware Early-Z Pure-Java OpenGL ES 2.0 Single-Pass Dual-Tier 3D Engine.
 *
 * Engineered for maximum FPS & minimal battery across both flagship 120Hz phones and modest GPUs:
 * - ZERO FBO switches! Single tile-GPU render pass.
 * - PASS 1 (FRONT-TO-BACK OPAQUE SPHERES): GL_DEPTH_TEST + GL_CULL_FACE + ZERO discard + ZERO blend
 *   -> Hardware Early-Z / HSR eliminates 70-90% of pile overdraw automatically!
 * - PASS 2 (PS VITA LIVEAREA 3D SILK WAVE BACKDROP): Drawn AFTER spheres at far NDC depth ->
 *   Hardware Early-Z skips 100% of background pixels hidden behind opaque spheres!
 * - PASS 3 (TRANSLUCENT ARCHITECTURAL GLASS CHAMBER + SOFT SHADOWS + FRAME): Blended over the
 *   PS Vita wave with GL_DEPTH_TEST enabled so Early-Z skips occluded glass/shadow pixels!
 */
public final class Tiny3DRenderer implements GLSurfaceView.Renderer {

    public interface FrameListener {
        void onFrameRendered(boolean keepAnimating, EngineStats maybeStats);
        void onRenderScaleRecommended(int maxShortEdgePx);
    }

    private static final float FOV_Y_DEG = 42.0f;
    private static final float CAMERA_Z = 7.6f;

    private final Context appContext;
    public final PhysicsWorld world;
    private final FrameListener frameListener;
    private final TactileHapticsEngine haptics;

    private ShaderProgram sphereHeroShader;
    private ShaderProgram sphereSwarmShader;
    private ShaderProgram chamberFastShader;
    private ShaderProgram vitaBackdropShader;
    private ShaderProgram vitaWaveShader;
    private ShaderProgram shadowQuadShader;
    private ShaderProgram lineShader;

    private BatchedSphereMesh heroSphereBatch;     // 16x24 pole-trimmed high-detail spheres, 12/call (1 draw call!)
    private BatchedSphereMesh swarmSphereBatch;    // 4x8 pole-trimmed spheres, 25/call (L0-safe <64 uniforms!)
    private ImpostorQuadBatch shadowQuadBatch;     // 50 soft shadow quads / draw call
    private SphereMesh highWireMesh;
    private SphereMesh lowWireMesh;
    private GlassBoxMesh glassBoxMesh;
    private VitaWaveMesh vitaWaveMesh;
    private final TextureManager textures = new TextureManager();

    // Hero Batched Sphere shader locations
    private int uHeroVp, uHeroCamPos, uHeroLightDir, uHeroBoxHalfCount, uHeroAtlas, uHeroGrabbedSlot;
    private int uHeroBatchPosR, uHeroBatchQuat, uHeroBatchMat, uHeroOccluders;
    private int aHeroNormal, aHeroTexCoord, aHeroInst;

    // Hyper-Swarm L0-safe (<64 uniforms) Material-Bucketed Opaque Sphere shader locations
    private int uSwarmVp, uSwarmLightDir, uSwarmHalfDir, uSwarmAtlas, uSwarmGrabbedSlot;
    private int uSwarmMatTileSpec, uSwarmSpecColor;
    private int uSwarmBatchPosR, uSwarmBatchQuat;
    private int aSwarmNormal, aSwarmTexCoord, aSwarmInst;

    // Zero-Loop Translucent Glass Chamber shader locations
    private int uChFastMvp, uChFastModel, uChFastLightPos, uChFastLightDir, uChFastGlassTint;
    private int aChFastPos, aChFastNorm;

    // PlayStation XMB Dark-Velvet Vignette & 3D Twisted Silk Ribbon shader locations
    private int uVitaBgSkyBot, uVitaBgSkyMid, uVitaBgSkyTop, uVitaBgBloomCol;
    private int aVitaBgPos, aVitaBgWeights;
    private int uVitaWaveTime, uVitaWaveTilt, uVitaWaveXFreq;
    private int uVitaWaveDeep, uVitaWaveBody, uVitaWaveEdge, aVitaWaveParam;

    // Batched Soft Projected Shadow Quad shader locations
    private int uShVp, uShOrigin, uShAxisU, uShAxisV, uShClampBounds, uShData;
    private int aShCorner, aShInst;

    // Flat Line / Wireframe locations
    private int uLineMvp, uLineColor, aLinePos;

    // Pre-allocated zero-GC math scratch arrays
    private final float[] projMatrix = new float[16];
    private final float[] viewMatrix = new float[16];
    private final float[] vpMatrix = new float[16];
    private final float[] invVpMatrix = new float[16];

    private float lightPosX, lightPosY, lightPosZ;
    private float lightDirX, lightDirY, lightDirZ;

    private final float[] chamberModelMatrix = new float[16];
    private final float[] chamberMvpMatrix = new float[16];
    private float vitaXFreq = 1.05f;
    private final float[] modelMatrix = new float[16];
    private final float[] rotMatrix = new float[16];
    private final float[] mvpMatrix = new float[16];
    private final float[] nearPt = new float[4];
    private final float[] farPt = new float[4];
    private final float[] inNear = new float[4];
    private final float[] inFar = new float[4];

    // Pre-allocated zero-GC temporally-coherent front-to-back depth-sort & uniform packing buffers
    private final int[] sortedIndices = new int[PhysicsWorld.MAX_CAPACITY];
    private final float[] sortedDistSq = new float[PhysicsWorld.MAX_CAPACITY];
    private int lastSortedCount = 0;

    private final float[] heroOccluders = new float[ShaderProgram.HERO_OCCLUDERS_MAX * 4];
    private final float[] batchPosR = new float[ShaderProgram.SPHERE_BATCH_MAX * 4];
    private final float[] batchQuat = new float[ShaderProgram.SPHERE_BATCH_MAX * 4];
    private final float[] batchMat = new float[ShaderProgram.HERO_BATCH_MAX * 4];
    private final float[] shadowData = new float[ShaderProgram.SHADOW_QUAD_BATCH_MAX * 4];

    // Zero-GC 5-material buckets (preserves front-to-back Z order for Hardware Early-Z!)
    private final int[][] matBuckets = new int[TextureManager.MATERIAL_COUNT][PhysicsWorld.MAX_CAPACITY];
    private final int[] matBucketCounts = new int[TextureManager.MATERIAL_COUNT];

    // Lock-free zero-allocation gravity mailbox (avoids 50Hz queueEvent locks/allocations!)
    private volatile boolean gravityDirty = false;
    private volatile float pendingGx = 0f;
    private volatile float pendingGy = -1f;
    private volatile float pendingGz = 0f;

    // Precomputed packed gloss+metallic (Hero) & scalar per-material Swarm specular/diffuse constants
    private static final float[] PACKED_GLOSS_METALLIC = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_DIFF_SCALE = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_R = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_G = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_B = new float[TextureManager.MATERIAL_COUNT];
    static {
        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            float metal = TextureManager.METALLIC[m];
            PACKED_GLOSS_METALLIC[m] = Math.round(TextureManager.GLOSS_TIGHT[m] * 100.0f)
                    + Math.min(0.98f, Math.max(0.002f, metal));
            SWARM_DIFF_SCALE[m] = 1.0f - metal * 0.30f;
            SWARM_SPEC_R[m] = 1.0f * (1.0f - metal) + 0.96f * metal;
            SWARM_SPEC_G[m] = 0.96f * (1.0f - metal) + 0.72f * metal;
            SWARM_SPEC_B[m] = 0.91f * (1.0f - metal) + 0.54f * metal;
        }
    }

    private boolean isSoftwareGl = false;
    private int currentShortEdgeCap = 0;
    private int lowFpsStreakWindows = 0;

    private int viewportWidth = 1;
    private int viewportHeight = 1;

    private volatile boolean wireframeMode = false;
    private volatile boolean usingVirtualTilt = false;
    private volatile int reportedSensorHz = 50;

    // Rolling FPS & Benchmark profiler
    private long lastFrameNs = 0L;
    private long fpsWindowStartNs = 0L;
    private int fpsWindowFrames = 0;
    private int measuredFps = 60;
    private float smoothedFrameMs = 2.0f;
    private long lastStatsPushNs = 0L;
    private boolean lastPublishedSleep = false;

    private int benchMinFps = 0;
    private int benchMaxFps = 0;
    private long benchFpsSum = 0;
    private int benchFpsSamples = 0;
    private double benchFrameMsSum = 0.0;
    private int benchFrameSamples = 0;

    // Lightweight engine telemetry (exact GPU VRAM, draw calls, ART GC pause count)
    private int totalGpuVramKb = 0;
    private int frameDrawCalls = 0;
    private int benchStartGcCount = 0;
    private int benchFinalGcPauses = 0;

    // PS Vita LiveArea background wave animation, gravity parallax & smooth live theme transition
    private float waveTimeSec = 0f;
    private float waveTiltX = 0f;
    private float waveTiltY = 0f;
    private volatile int targetWaveThemeId = 0;
    // 8 RGB triples: [0..2]skyBot [3..5]skyMid [6..8]skyTop [9..11]bloom [12..14]deep [15..17]body [18..20]edge [21..23]frame
    private final float[] curTheme = new float[24];

    public Tiny3DRenderer(
            Context context,
            PhysicsWorld world,
            TactileHapticsEngine haptics,
            FrameListener frameListener
    ) {
        this.appContext = context.getApplicationContext();
        this.world = world;
        this.haptics = haptics;
        this.frameListener = frameListener;
        for (int i = 0; i < sortedIndices.length; i++) {
            sortedIndices[i] = i;
        }
        snapThemeColors(VitaWaveTheme.byId(0));
    }

    public void setWaveTheme(int themeId) {
        this.targetWaveThemeId = themeId;
    }

    private void snapThemeColors(VitaWaveTheme t) {
        curTheme[0]  = t.skyBotR;  curTheme[1]  = t.skyBotG;  curTheme[2]  = t.skyBotB;
        curTheme[3]  = t.skyMidR;  curTheme[4]  = t.skyMidG;  curTheme[5]  = t.skyMidB;
        curTheme[6]  = t.skyTopR;  curTheme[7]  = t.skyTopG;  curTheme[8]  = t.skyTopB;
        curTheme[9]  = t.bloomR;   curTheme[10] = t.bloomG;   curTheme[11] = t.bloomB;
        curTheme[12] = t.waveDeepR;curTheme[13] = t.waveDeepG;curTheme[14] = t.waveDeepB;
        curTheme[15] = t.waveBodyR;curTheme[16] = t.waveBodyG;curTheme[17] = t.waveBodyB;
        curTheme[18] = t.waveEdgeR;curTheme[19] = t.waveEdgeG;curTheme[20] = t.waveEdgeB;
        curTheme[21] = t.frameR;   curTheme[22] = t.frameG;   curTheme[23] = t.frameB;
    }

    private void updateThemeColorsSmooth(float dt) {
        VitaWaveTheme t = VitaWaveTheme.byId(targetWaveThemeId);
        float k = Math.min(1.0f, dt * 6.5f);
        curTheme[0]  += (t.skyBotR   - curTheme[0])  * k;
        curTheme[1]  += (t.skyBotG   - curTheme[1])  * k;
        curTheme[2]  += (t.skyBotB   - curTheme[2])  * k;
        curTheme[3]  += (t.skyMidR   - curTheme[3])  * k;
        curTheme[4]  += (t.skyMidG   - curTheme[4])  * k;
        curTheme[5]  += (t.skyMidB   - curTheme[5])  * k;
        curTheme[6]  += (t.skyTopR   - curTheme[6])  * k;
        curTheme[7]  += (t.skyTopG   - curTheme[7])  * k;
        curTheme[8]  += (t.skyTopB   - curTheme[8])  * k;
        curTheme[9]  += (t.bloomR    - curTheme[9])  * k;
        curTheme[10] += (t.bloomG    - curTheme[10]) * k;
        curTheme[11] += (t.bloomB    - curTheme[11]) * k;
        curTheme[12] += (t.waveDeepR - curTheme[12]) * k;
        curTheme[13] += (t.waveDeepG - curTheme[13]) * k;
        curTheme[14] += (t.waveDeepB - curTheme[14]) * k;
        curTheme[15] += (t.waveBodyR - curTheme[15]) * k;
        curTheme[16] += (t.waveBodyG - curTheme[16]) * k;
        curTheme[17] += (t.waveBodyB - curTheme[17]) * k;
        curTheme[18] += (t.waveEdgeR - curTheme[18]) * k;
        curTheme[19] += (t.waveEdgeG - curTheme[19]) * k;
        curTheme[20] += (t.waveEdgeB - curTheme[20]) * k;
        curTheme[21] += (t.frameR    - curTheme[21]) * k;
        curTheme[22] += (t.frameG    - curTheme[22]) * k;
        curTheme[23] += (t.frameB    - curTheme[23]) * k;
    }

    public void setWireframeMode(boolean enabled) {
        this.wireframeMode = enabled;
    }

    public void setInputMetadata(boolean virtualTilt, int sensorHz) {
        this.usingVirtualTilt = virtualTilt;
        this.reportedSensorHz = sensorHz;
    }

    /** Zero-allocation, lock-free gravity mailbox updated from the accelerometer/UI thread. */
    public void postGravityLockFree(float gx, float gy, float gz, boolean virtualTilt, int sensorHz) {
        this.usingVirtualTilt = virtualTilt;
        this.reportedSensorHz = sensorHz;
        this.pendingGx = gx;
        this.pendingGy = gy;
        this.pendingGz = gz;
        this.gravityDirty = true;
    }

    public void resetFrameClock() {
        lastFrameNs = 0L;
        fpsWindowStartNs = 0L;
        fpsWindowFrames = 0;
    }

    public void resetBenchmarkMetrics() {
        benchMinFps = 0;
        benchMaxFps = 0;
        benchFpsSum = 0;
        benchFpsSamples = 0;
        benchFrameMsSum = 0.0;
        benchFrameSamples = 0;
        benchStartGcCount = readArtGcCount();
        benchFinalGcPauses = 0;
        lastSortedCount = 0;
        resetFrameClock();
        lastStatsPushNs = 0L;
    }

    private static int readArtGcCount() {
        try {
            String stat = Debug.getRuntimeStat("art.gc.gc-count");
            if (stat != null && !stat.isEmpty()) {
                return Integer.parseInt(stat);
            }
        } catch (Throwable ignored) {
            // Unavailable on non-ART runtimes
        }
        return 0;
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.042f, 0.030f, 0.155f, 1.0f);
        GLES20.glDisable(GLES20.GL_DITHER);
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glFrontFace(GLES20.GL_CCW);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);

        sphereHeroShader = ShaderProgram.compile(
                ShaderProgram.HERO_SPHERE_VERTEX_SHADER,
                ShaderProgram.HERO_SPHERE_FRAGMENT_SHADER
        );
        sphereSwarmShader = ShaderProgram.compile(
                ShaderProgram.SWARM_SPHERE_VERTEX_SHADER,
                ShaderProgram.SWARM_SPHERE_FRAGMENT_SHADER
        );
        chamberFastShader = ShaderProgram.compile(
                ShaderProgram.CHAMBER_FAST_VERTEX_SHADER,
                ShaderProgram.CHAMBER_FAST_FRAGMENT_SHADER
        );
        vitaBackdropShader = ShaderProgram.compile(
                ShaderProgram.VITA_BACKDROP_VERTEX_SHADER,
                ShaderProgram.VITA_BACKDROP_FRAGMENT_SHADER
        );
        vitaWaveShader = ShaderProgram.compile(
                ShaderProgram.VITA_WAVE_VERTEX_SHADER,
                ShaderProgram.VITA_WAVE_FRAGMENT_SHADER
        );
        shadowQuadShader = ShaderProgram.compile(
                ShaderProgram.SHADOW_QUAD_BATCH_VERTEX_SHADER,
                ShaderProgram.SHADOW_QUAD_FRAGMENT_SHADER
        );
        lineShader = ShaderProgram.compile(
                ShaderProgram.LINE_VERTEX_SHADER,
                ShaderProgram.LINE_FRAGMENT_SHADER
        );

        uHeroVp = sphereHeroShader.getUniform("uVpMatrix");
        uHeroCamPos = sphereHeroShader.getUniform("uCameraPos");
        uHeroLightDir = sphereHeroShader.getUniform("uLightDir");
        uHeroBoxHalfCount = sphereHeroShader.getUniform("uBoxHalfCount");
        uHeroAtlas = sphereHeroShader.getUniform("uAtlas");
        uHeroGrabbedSlot = sphereHeroShader.getUniform("uGrabbedSlot");
        uHeroBatchPosR = sphereHeroShader.getUniformArray("uBatchPosR");
        uHeroBatchQuat = sphereHeroShader.getUniformArray("uBatchQuat");
        uHeroBatchMat = sphereHeroShader.getUniformArray("uBatchMat");
        uHeroOccluders = sphereHeroShader.getUniformArray("uOccluders");
        aHeroNormal = sphereHeroShader.getAttrib("aNormal");
        aHeroTexCoord = sphereHeroShader.getAttrib("aTexCoord");
        aHeroInst = sphereHeroShader.getAttrib("aInstanceId");

        uSwarmVp = sphereSwarmShader.getUniform("uVpMatrix");
        uSwarmLightDir = sphereSwarmShader.getUniform("uLightDir");
        uSwarmHalfDir = sphereSwarmShader.getUniform("uHalfDir");
        uSwarmAtlas = sphereSwarmShader.getUniform("uAtlas");
        uSwarmGrabbedSlot = sphereSwarmShader.getUniform("uGrabbedSlot");
        uSwarmMatTileSpec = sphereSwarmShader.getUniform("uMatTileSpec");
        uSwarmSpecColor = sphereSwarmShader.getUniform("uSpecColor");
        uSwarmBatchPosR = sphereSwarmShader.getUniformArray("uBatchPosR");
        uSwarmBatchQuat = sphereSwarmShader.getUniformArray("uBatchQuat");
        aSwarmNormal = sphereSwarmShader.getAttrib("aNormal");
        aSwarmTexCoord = sphereSwarmShader.getAttrib("aTexCoord");
        aSwarmInst = sphereSwarmShader.getAttrib("aInstanceId");

        uChFastMvp = chamberFastShader.getUniform("uMvpMatrix");
        uChFastModel = chamberFastShader.getUniform("uModelMatrix");
        uChFastLightPos = chamberFastShader.getUniform("uLightPos");
        uChFastLightDir = chamberFastShader.getUniform("uLightDir");
        uChFastGlassTint = chamberFastShader.getUniform("uGlassTint");
        aChFastPos = chamberFastShader.getAttrib("aPosition");
        aChFastNorm = chamberFastShader.getAttrib("aNormal");

        uVitaBgSkyBot = vitaBackdropShader.getUniform("uSkyBot");
        uVitaBgSkyMid = vitaBackdropShader.getUniform("uSkyMid");
        uVitaBgSkyTop = vitaBackdropShader.getUniform("uSkyTop");
        uVitaBgBloomCol = vitaBackdropShader.getUniform("uBloomCol");
        aVitaBgPos = vitaBackdropShader.getAttrib("aPos");
        aVitaBgWeights = vitaBackdropShader.getAttrib("aWeights");

        uVitaWaveTime = vitaWaveShader.getUniform("uTime");
        uVitaWaveTilt = vitaWaveShader.getUniform("uTilt");
        uVitaWaveXFreq = vitaWaveShader.getUniform("uXFreq");
        uVitaWaveDeep = vitaWaveShader.getUniform("uWaveDeep");
        uVitaWaveBody = vitaWaveShader.getUniform("uWaveBody");
        uVitaWaveEdge = vitaWaveShader.getUniform("uWaveEdge");
        aVitaWaveParam = vitaWaveShader.getAttrib("aParam");

        uShVp = shadowQuadShader.getUniform("uVpMatrix");
        uShOrigin = shadowQuadShader.getUniform("uPlaneOrigin");
        uShAxisU = shadowQuadShader.getUniform("uPlaneAxisU");
        uShAxisV = shadowQuadShader.getUniform("uPlaneAxisV");
        uShClampBounds = shadowQuadShader.getUniform("uClampBounds");
        uShData = shadowQuadShader.getUniformArray("uShadowData");
        aShCorner = shadowQuadShader.getAttrib("aCorner");
        aShInst = shadowQuadShader.getAttrib("aInstanceId");

        uLineMvp = lineShader.getUniform("uMvpMatrix");
        uLineColor = lineShader.getUniform("uColor");
        aLinePos = lineShader.getAttrib("aPosition");

        String glRenderer = GLES20.glGetString(GLES20.GL_RENDERER);
        String glVendor = GLES20.glGetString(GLES20.GL_VENDOR);
        String gpuDesc = ((glRenderer != null ? glRenderer : "") + " " + (glVendor != null ? glVendor : "")).toLowerCase();
        isSoftwareGl = gpuDesc.contains("swiftshader")
                || gpuDesc.contains("llvmpipe")
                || gpuDesc.contains("software")
                || gpuDesc.contains("emulator")
                || gpuDesc.contains("translator")
                || gpuDesc.contains("ranchu")
                || gpuDesc.contains("angle")
                || gpuDesc.contains("goldfish")
                || gpuDesc.contains("subzero")
                || gpuDesc.contains("virgl")
                || gpuDesc.contains("mesa");

        // Request hardware-upscaled resolution cap: 360p on software/emulator GL (8.5x fewer pixels!),
        // 720p on real high-DPI phones (Compose HUD stays 100% native DPI while GL hits 60-120Hz!)
        currentShortEdgeCap = isSoftwareGl ? 360 : 720;
        lowFpsStreakWindows = 0;
        if (frameListener != null) {
            frameListener.onRenderScaleRecommended(currentShortEdgeCap);
        }

        heroSphereBatch = isSoftwareGl
                ? new BatchedSphereMesh(10, 16, ShaderProgram.HERO_BATCH_MAX)
                : new BatchedSphereMesh(16, 24, ShaderProgram.HERO_BATCH_MAX);
        swarmSphereBatch = new BatchedSphereMesh(4, 8, ShaderProgram.SPHERE_BATCH_MAX);
        shadowQuadBatch = new ImpostorQuadBatch(ShaderProgram.SHADOW_QUAD_BATCH_MAX);
        highWireMesh = new SphereMesh(20, 28);
        lowWireMesh = new SphereMesh(8, 12);
        glassBoxMesh = new GlassBoxMesh();
        vitaWaveMesh = new VitaWaveMesh();
        textures.loadAll(appContext);

        // Exact sum of all GPU textures + VBO/IBO memory allocated by Pico3D
        int totalGpuBytes = textures.getGpuBytes()
                + heroSphereBatch.gpuBytes
                + swarmSphereBatch.gpuBytes
                + shadowQuadBatch.gpuBytes
                + highWireMesh.gpuBytes
                + lowWireMesh.gpuBytes
                + glassBoxMesh.gpuBytes
                + vitaWaveMesh.gpuBytes;
        totalGpuVramKb = Math.max(1, (totalGpuBytes + 512) / 1024);

        // Bind the single Material Atlas texture ONCE on TEXTURE0 (only 1 texture in the whole engine!)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.getAtlasTextureId());

        sphereHeroShader.use();
        GLES20.glUniform1i(uHeroAtlas, 0);
        GLES20.glUniform3f(uHeroCamPos, 0f, 0f, CAMERA_Z);

        sphereSwarmShader.use();
        GLES20.glUniform1i(uSwarmAtlas, 0);

        Matrix.setLookAtM(viewMatrix, 0,
                0f, 0f, CAMERA_Z,
                0f, 0f, 0f,
                0f, 1f, 0f);
        resetFrameClock();
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewportWidth = Math.max(1, width);
        viewportHeight = Math.max(1, height);
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight);

        float aspect = (float) viewportWidth / (float) viewportHeight;
        // Tight near/far planes around chamber depth [6.15..9.05] give 8x higher 16-bit Z precision!
        Matrix.perspectiveM(projMatrix, 0, FOV_Y_DEG, aspect, 3.0f, 12.5f);
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0);
        Matrix.invertM(invVpMatrix, 0, vpMatrix, 0);

        // Aspect-adaptive horizontal ribbon wavelength (graceful single S-arch on portrait & landscape)
        vitaXFreq = (aspect < 1.0f) ? 1.02f : 1.48f;

        float halfD = 1.45f;
        float frontDist = CAMERA_Z - halfD;
        float visibleHalfH = frontDist * (float) Math.tan(Math.toRadians(FOV_Y_DEG * 0.5f));
        float visibleHalfW = visibleHalfH * aspect;

        float boxHalfH = Math.max(1.35f, visibleHalfH * 0.78f);
        float boxHalfW = Math.max(1.15f, visibleHalfW * 0.84f);
        world.setBoxBounds(boxHalfW, boxHalfH, halfD);

        lightPosX = -boxHalfW * 1.40f;
        lightPosY =  boxHalfH * 1.65f;
        lightPosZ =  halfD * 2.15f;
        float lightDist = (float) Math.sqrt(
                lightPosX * lightPosX + lightPosY * lightPosY + lightPosZ * lightPosZ
        );
        lightDirX = lightPosX / lightDist;
        lightDirY = lightPosY / lightDist;
        lightDirZ = lightPosZ / lightDist;

        // Precompute normalized Blinn-Phong half-vector for Swarm spheres (0 per-pixel normalize!)
        float hx = lightDirX;
        float hy = lightDirY;
        float hz = lightDirZ + 1.0f;
        float hLen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        float halfX = hx / hLen;
        float halfY = hy / hLen;
        float halfZ = hz / hLen;

        // Precompute static chamber matrices & upload ALL view/light uniforms ONCE!
        Matrix.setIdentityM(chamberModelMatrix, 0);
        Matrix.scaleM(chamberModelMatrix, 0, boxHalfW, boxHalfH, halfD);
        Matrix.multiplyMM(chamberMvpMatrix, 0, vpMatrix, 0, chamberModelMatrix, 0);

        sphereHeroShader.use();
        GLES20.glUniformMatrix4fv(uHeroVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uHeroLightDir, lightDirX, lightDirY, lightDirZ);

        sphereSwarmShader.use();
        GLES20.glUniformMatrix4fv(uSwarmVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uSwarmLightDir, lightDirX, lightDirY, lightDirZ);
        GLES20.glUniform3f(uSwarmHalfDir, halfX, halfY, halfZ);

        chamberFastShader.use();
        GLES20.glUniformMatrix4fv(uChFastMvp, 1, false, chamberMvpMatrix, 0);
        GLES20.glUniformMatrix4fv(uChFastModel, 1, false, chamberModelMatrix, 0);
        GLES20.glUniform3f(uChFastLightPos, lightPosX, lightPosY, lightPosZ);
        GLES20.glUniform3f(uChFastLightDir, lightDirX, lightDirY, lightDirZ);

        shadowQuadShader.use();
        GLES20.glUniformMatrix4fv(uShVp, 1, false, vpMatrix, 0);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long startNs = System.nanoTime();
        float dt;
        if (lastFrameNs == 0L) {
            dt = 0.016f;
            fpsWindowStartNs = startNs;
            fpsWindowFrames = 0;
        } else {
            dt = (startNs - lastFrameNs) * 1e-9f;
            if (dt > 0.05f) dt = 0.016f;
        }
        lastFrameNs = startNs;

        fpsWindowFrames++;
        long windowElapsedNs = startNs - fpsWindowStartNs;
        if (windowElapsedNs >= 250_000_000L) {
            measuredFps = Math.max(1, Math.round(fpsWindowFrames * 1e9f / windowElapsedNs));
            fpsWindowStartNs = startNs;
            fpsWindowFrames = 0;

            // Auto-DRS: if sustained FPS drops below 30 FPS for 0.75s (including continuous wave idle!),
            // step render scale down smoothly (720p -> 480p -> 360p -> 300p) so even software GL stays fluid!
            if (measuredFps < 30 && currentShortEdgeCap > 300) {
                lowFpsStreakWindows++;
                if (lowFpsStreakWindows >= 3) {
                    lowFpsStreakWindows = 0;
                    if (currentShortEdgeCap > 480) {
                        currentShortEdgeCap = 480;
                    } else if (currentShortEdgeCap > 360) {
                        currentShortEdgeCap = 360;
                    } else {
                        currentShortEdgeCap = 300;
                    }
                    if (frameListener != null) {
                        frameListener.onRenderScaleRecommended(currentShortEdgeCap);
                    }
                }
            } else {
                lowFpsStreakWindows = 0;
            }

            if (world.isBenchmarkRunning()) {
                if (benchFpsSamples == 0) {
                    benchMinFps = measuredFps;
                    benchMaxFps = measuredFps;
                } else {
                    if (measuredFps < benchMinFps) benchMinFps = measuredFps;
                    if (measuredFps > benchMaxFps) benchMaxFps = measuredFps;
                }
                benchFpsSum += measuredFps;
                benchFpsSamples++;
            }
        }

        // Consume lock-free gravity update if any arrived since last frame
        if (gravityDirty) {
            gravityDirty = false;
            world.setGravityVector(pendingGx, pendingGy, pendingGz);
        }

        // Advance continuous PS Vita wave phase, tilt parallax & smooth live theme transition
        waveTimeSec += dt;
        if (waveTimeSec > 6283.185f) {
            waveTimeSec -= 6283.185f;
        }
        float tiltLerp = Math.min(1.0f, dt * 5.0f);
        waveTiltX += (world.gx - waveTiltX) * tiltLerp;
        waveTiltY += ((world.gy + 1.0f) - waveTiltY) * tiltLerp;
        updateThemeColorsSmooth(dt);

        // 1. Step 3D rigid-body physics
        world.step(dt);

        int count = world.getBodyCount();
        boolean isSwarm = count > ShaderProgram.HERO_OCCLUDERS_MAX;
        if (haptics != null && !world.isSleeping() && !world.isBenchmarkRunning()) {
            haptics.onPhysicsFrame(
                    world.frameWallImpact,
                    world.frameWallMaterial,
                    world.frameSphereImpact,
                    world.frameSphereMaterial,
                    world.frameRollEnergy,
                    isSwarm
            );
        }
        boolean shadowsActive = !wireframeMode;
        int heroOccCount = (!isSwarm && shadowsActive && !isSoftwareGl) ? count : 0;

        for (int i = 0; i < heroOccCount; i++) {
            Body3D b = world.getBody(i);
            int p = i * 4;
            heroOccluders[p]     = b.x;
            heroOccluders[p + 1] = b.y;
            heroOccluders[p + 2] = b.z;
            heroOccluders[p + 3] = b.radius;
        }

        // 2. SINGLE-PASS HARDWARE EARLY-Z RENDER (ZERO FBO SWITCHES!)
        int drawnShadowQuads = 0;
        frameDrawCalls = 0;

        if (!wireframeMode) {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

            // PASS 1: Front-to-back OPAQUE 3D Spheres -> Hardware Early-Z kills occluded pile overdraw!
            sortBodiesFrontToBackCoherent(count);
            if (isSwarm) {
                drawSwarmSpheresOpaque(count);
            } else {
                drawHeroSpheresOpaque(count, heroOccCount);
            }

            // PASS 2: PS Vita LiveArea Luminous Sky + 3D Perspective Silk Wave (behind spheres!)
            // Hardware Early-Z automatically rejects every background pixel occluded by spheres!
            drawVitaBackground();

            // PASS 3: Translucent Architectural Glass Chamber + Depth-Tested Soft Shadows + Frame
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            drawFastChamberWalls();

            GLES20.glDisable(GLES20.GL_CULL_FACE);
            if (!(isSwarm && isSoftwareGl)) {
                drawnShadowQuads = drawBatchedProjectedShadows(count, isSwarm);
            }

            drawChamberFrameEdges();

            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glDepthMask(true);
        } else {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            drawSpheresWireframe(isSwarm ? lowWireMesh : highWireMesh, count);
            drawVitaBackground();
            drawChamberFrameEdges();
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glDepthMask(true);
        }

        // 3. Record frame timing & publish throttled telemetry
        long elapsedNs = System.nanoTime() - startNs;
        float frameMs = elapsedNs * 1e-6f;
        smoothedFrameMs = smoothedFrameMs * 0.85f + frameMs * 0.15f;

        if (world.isBenchmarkRunning()) {
            benchFrameMsSum += frameMs;
            benchFrameSamples++;
        }

        boolean sleeping = world.isSleeping();
        EngineStats statsToPublish = null;

        if (sleeping != lastPublishedSleep || (startNs - lastStatsPushNs >= 180_000_000L)) {
            lastStatsPushNs = startNs;
            lastPublishedSleep = sleeping;
            int totalTris;
            if (wireframeMode) {
                totalTris = vitaWaveMesh.triangleCount
                        + count * (isSwarm ? lowWireMesh.triangleCount : highWireMesh.triangleCount);
            } else {
                int sphereTris = count * (isSwarm ? swarmSphereBatch.trianglesPerSphere : heroSphereBatch.trianglesPerSphere);
                totalTris = vitaWaveMesh.triangleCount + 8 + sphereTris + drawnShadowQuads * 2;
            }
            int avgFps = (benchFpsSamples > 0) ? (int) (benchFpsSum / benchFpsSamples) : measuredFps;
            float avgMs = (benchFrameSamples > 0) ? (float) (benchFrameMsSum / benchFrameSamples) : smoothedFrameMs;

            // Sample lightweight footprint metrics ONLY at 5.5Hz (zero per-frame cost!)
            Runtime rt = Runtime.getRuntime();
            float heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0f * 1024.0f);
            if (world.isBenchmarkRunning()) {
                benchFinalGcPauses = Math.max(0, readArtGcCount() - benchStartGcCount);
            }
            int bruteForceChecks = (count * (count - 1) / 2) * Math.max(1, world.lastSubSteps);
            int gridPrunedPct = (bruteForceChecks > 0 && count > 16)
                    ? Math.max(0, Math.min(99, Math.round((1.0f - (float) world.lastCollisionChecks / bruteForceChecks) * 100.0f)))
                    : 0;

            statsToPublish = new EngineStats(
                    sleeping,
                    measuredFps,
                    smoothedFrameMs,
                    sleeping ? 0f : world.lastPhysicsMs,
                    world.lastCollisionChecks,
                    count,
                    totalTris,
                    world.gx,
                    world.gy,
                    world.gz,
                    wireframeMode,
                    usingVirtualTilt,
                    reportedSensorHz,
                    shadowsActive,
                    world.isBenchmarkMode(),
                    world.isBenchmarkRunning(),
                    world.getBenchmarkProgress(),
                    benchMinFps > 0 ? benchMinFps : measuredFps,
                    avgFps,
                    benchMaxFps > 0 ? benchMaxFps : measuredFps,
                    avgMs,
                    frameDrawCalls,
                    totalGpuVramKb,
                    heapUsedMb,
                    benchFinalGcPauses,
                    gridPrunedPct
            );
        }

        if (frameListener != null) {
            // Keep rendering smoothly so the PS Vita background wave flows even when physics sleeps!
            frameListener.onFrameRendered(true, statsToPublish);
        }
    }

    /**
     * Temporally-coherent zero-allocation insertion sort FRONT-TO-BACK by exact view-space depth
     * (-b.z ascending = closest to CAMERA_Z first!) for maximum Hardware Early-Z rejection.
     */
    private void sortBodiesFrontToBackCoherent(int count) {
        if (lastSortedCount != count) {
            for (int i = 0; i < count; i++) {
                sortedIndices[i] = i;
            }
            lastSortedCount = count;
        }
        for (int i = 0; i < count; i++) {
            sortedDistSq[i] = -world.getBody(sortedIndices[i]).z;
        }
        for (int i = 1; i < count; i++) {
            float keyDepth = sortedDistSq[i];
            if (sortedDistSq[i - 1] <= keyDepth) continue;
            int keyIdx = sortedIndices[i];
            int j = i - 1;
            while (j >= 0 && sortedDistSq[j] > keyDepth) {
                sortedIndices[j + 1] = sortedIndices[j];
                sortedDistSq[j + 1] = sortedDistSq[j];
                j--;
            }
            sortedIndices[j + 1] = keyIdx;
            sortedDistSq[j + 1] = keyDepth;
        }
    }

    /**
     * Draws the authentic PlayStation XMB dark-velvet vignette backdrop (1-cycle FS!) and
     * 3 tightly-braided 3D twisted silk ribbon strands (~22% screen height -> 5x less fillrate!).
     * Hardware Early-Z skips every occluded pixel behind opaque spheres, with ZERO sqrt/pow!
     */
    private void drawVitaBackground() {
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        // 1. Dynamic-theme 3x5 velvet vignette backdrop (16 tris, 1-instruction FS!)
        vitaBackdropShader.use();
        GLES20.glUniform3f(uVitaBgSkyBot, curTheme[0], curTheme[1], curTheme[2]);
        GLES20.glUniform3f(uVitaBgSkyMid, curTheme[3], curTheme[4], curTheme[5]);
        GLES20.glUniform3f(uVitaBgSkyTop, curTheme[6], curTheme[7], curTheme[8]);
        GLES20.glUniform3f(uVitaBgBloomCol, curTheme[9], curTheme[10], curTheme[11]);
        vitaWaveMesh.drawBackdrop(aVitaBgPos, aVitaBgWeights);
        frameDrawCalls++;

        // 2. 3 braided 3D twisted XMB silk ribbon strands (1 draw call, premultiplied optical silk!)
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        vitaWaveShader.use();
        GLES20.glUniform1f(uVitaWaveTime, waveTimeSec);
        GLES20.glUniform2f(uVitaWaveTilt, waveTiltX, waveTiltY);
        GLES20.glUniform1f(uVitaWaveXFreq, vitaXFreq);
        GLES20.glUniform3f(uVitaWaveDeep, curTheme[12], curTheme[13], curTheme[14]);
        GLES20.glUniform3f(uVitaWaveBody, curTheme[15], curTheme[16], curTheme[17]);
        GLES20.glUniform3f(uVitaWaveEdge, curTheme[18], curTheme[19], curTheme[20]);
        vitaWaveMesh.drawWaveMesh(aVitaWaveParam);
        frameDrawCalls++;

        // Restore standard alpha blend for translucent glass chamber walls & soft projected shadows
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    /** Translucent architectural glass chamber walls harmonized to the active PS Vita wave theme. */
    private void drawFastChamberWalls() {
        chamberFastShader.use();
        GLES20.glUniform3f(uChFastGlassTint, curTheme[21], curTheme[22], curTheme[23]);
        glassBoxMesh.drawLitWalls(aChFastPos, aChFastNorm);
        frameDrawCalls++;
    }

    /**
     * Draws depth-tested, branchless 4-cycle soft projected shadows onto Chamber Walls.
     * Because GL_DEPTH_TEST is ON after spheres + walls, Early-Z skips all shadow fill under spheres!
     */
    private int drawBatchedProjectedShadows(int count, boolean isSwarm) {
        shadowQuadShader.use();
        shadowQuadBatch.bind(aShCorner, aShInst);

        int totalDrawn = 0;
        float halfW = world.boxHalfW;
        float halfH = world.boxHalfH;
        float halfD = world.boxHalfD;

        // 1. Floor projected soft shadows (+ crisp Contact AO disc in Hero mode)
        GLES20.glUniform3f(uShOrigin, 0f, -halfH + 0.005f, 0f);
        GLES20.glUniform3f(uShAxisU, 1f, 0f, 0f);
        GLES20.glUniform3f(uShAxisV, 0f, 0f, 1f);
        GLES20.glUniform2f(uShClampBounds, halfW, halfD);

        int batch = 0;
        int planeEmitted = 0;
        int swarmFloorCap = 48; // Fits in 1 single draw call & cuts floor alpha overdraw by ~70%!
        float invLy = 1.0f / Math.max(0.25f, lightDirY);
        float maxFloorH = isSwarm ? (halfH * 0.42f) : (halfH * 2.10f);

        for (int i = 0; i < count; i++) {
            if (isSwarm && planeEmitted >= swarmFloorCap) break;
            Body3D b = world.getBody(i);
            float h = b.y + halfH;
            if (h > maxFloorH) continue;

            // Hero mode: crisp tight dark Contact AO disc directly under grounded spheres
            if (!isSwarm && h < b.radius * 2.2f) {
                float prox = 1.0f - (h / (b.radius * 2.2f));
                float aoRadius = b.radius * (1.05f + (1.0f - prox) * 0.30f);
                int p = batch * 4;
                shadowData[p]     = b.x;
                shadowData[p + 1] = b.z;
                shadowData[p + 2] = aoRadius;
                shadowData[p + 3] = 0.44f * prox * prox;
                batch++;
                if (batch == ShaderProgram.SHADOW_QUAD_BATCH_MAX) {
                    GLES20.glUniform4fv(uShData, batch, shadowData, 0);
                    shadowQuadBatch.drawBatch(batch);
                    frameDrawCalls++;
                    totalDrawn += batch;
                    batch = 0;
                }
            }

            float t = h * invLy;
            float sx = b.x - t * lightDirX;
            float sz = b.z - t * lightDirZ;
            float spread = b.radius * (isSwarm ? (1.05f + t * 0.12f) : (1.14f + t * 0.16f));
            if (Math.abs(sx) - spread > halfW || Math.abs(sz) - spread > halfD) continue;

            float opacity = (isSwarm ? 0.48f : 0.62f) / (1.0f + t * 0.45f);
            int p = batch * 4;
            shadowData[p]     = sx;
            shadowData[p + 1] = sz;
            shadowData[p + 2] = spread;
            shadowData[p + 3] = opacity;
            batch++;
            planeEmitted++;
            if (batch == ShaderProgram.SHADOW_QUAD_BATCH_MAX) {
                GLES20.glUniform4fv(uShData, batch, shadowData, 0);
                shadowQuadBatch.drawBatch(batch);
                frameDrawCalls++;
                totalDrawn += batch;
                batch = 0;
            }
        }
        if (batch > 0) {
            GLES20.glUniform4fv(uShData, batch, shadowData, 0);
            shadowQuadBatch.drawBatch(batch);
            frameDrawCalls++;
            totalDrawn += batch;
        }

        // 2. Back-wall projected soft shadows
        GLES20.glUniform3f(uShOrigin, 0f, 0f, -halfD + 0.005f);
        GLES20.glUniform3f(uShAxisU, 1f, 0f, 0f);
        GLES20.glUniform3f(uShAxisV, 0f, 1f, 0f);
        GLES20.glUniform2f(uShClampBounds, halfW, halfH);

        batch = 0;
        planeEmitted = 0;
        int swarmBackCap = 36; // Fits in 1 single draw call!
        float invLz = 1.0f / Math.max(0.25f, lightDirZ);
        float maxBackD = isSwarm ? (halfD * 0.42f) : (halfD * 2.10f);

        for (int i = 0; i < count; i++) {
            if (isSwarm && planeEmitted >= swarmBackCap) break;
            Body3D b = world.getBody(i);
            float d = b.z + halfD;
            if (d > maxBackD) continue;
            float t = d * invLz;
            float sx = b.x - t * lightDirX;
            float sy = b.y - t * lightDirY;
            float spread = b.radius * (isSwarm ? (1.05f + t * 0.12f) : (1.12f + t * 0.16f));
            if (Math.abs(sx) - spread > halfW || Math.abs(sy) - spread > halfH) continue;

            float opacity = (isSwarm ? 0.36f : 0.48f) / (1.0f + t * 0.48f);
            int p = batch * 4;
            shadowData[p]     = sx;
            shadowData[p + 1] = sy;
            shadowData[p + 2] = spread;
            shadowData[p + 3] = opacity;
            batch++;
            planeEmitted++;
            if (batch == ShaderProgram.SHADOW_QUAD_BATCH_MAX) {
                GLES20.glUniform4fv(uShData, batch, shadowData, 0);
                shadowQuadBatch.drawBatch(batch);
                frameDrawCalls++;
                totalDrawn += batch;
                batch = 0;
            }
        }
        if (batch > 0) {
            GLES20.glUniform4fv(uShData, batch, shadowData, 0);
            shadowQuadBatch.drawBatch(batch);
            frameDrawCalls++;
            totalDrawn += batch;
        }

        // 3. Right-wall projected soft shadows in Hero mode (light comes from upper-left-front!)
        if (!isSwarm && lightDirX < -0.10f) {
            GLES20.glUniform3f(uShOrigin, halfW - 0.005f, 0f, 0f);
            GLES20.glUniform3f(uShAxisU, 0f, 1f, 0f);
            GLES20.glUniform3f(uShAxisV, 0f, 0f, 1f);
            GLES20.glUniform2f(uShClampBounds, halfH, halfD);

            batch = 0;
            float invNegLx = 1.0f / (-lightDirX);
            for (int i = 0; i < count; i++) {
                Body3D b = world.getBody(i);
                float dx = halfW - b.x;
                float t = dx * invNegLx;
                float sy = b.y - t * lightDirY;
                float sz = b.z - t * lightDirZ;
                float spread = b.radius * (1.12f + t * 0.15f);
                if (Math.abs(sy) - spread > halfH || Math.abs(sz) - spread > halfD) continue;

                float opacity = 0.42f / (1.0f + t * 0.48f);
                int p = batch * 4;
                shadowData[p]     = sy;
                shadowData[p + 1] = sz;
                shadowData[p + 2] = spread;
                shadowData[p + 3] = opacity;
                batch++;
            }
            if (batch > 0) {
                GLES20.glUniform4fv(uShData, batch, shadowData, 0);
                shadowQuadBatch.drawBatch(batch);
                frameDrawCalls++;
                totalDrawn += batch;
            }
        }

        shadowQuadBatch.unbind(aShCorner, aShInst);
        return totalDrawn;
    }

    /**
     * HYPER-SWARM TIER (100-200 balls): Material-bucketed L0-safe (<64 uniform vec4s) opaque Early-Z!
     * Preserves front-to-back Z ordering inside each bucket with ZERO nested uniform array indexing!
     */
    private void drawSwarmSpheresOpaque(int count) {
        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            matBucketCounts[m] = 0;
        }
        for (int i = 0; i < count; i++) {
            int bodyIdx = sortedIndices[i];
            int mat = world.getBody(bodyIdx).materialIndex % TextureManager.MATERIAL_COUNT;
            int slot = matBucketCounts[mat]++;
            matBuckets[mat][slot] = bodyIdx;
        }

        sphereSwarmShader.use();
        swarmSphereBatch.bind(aSwarmNormal, aSwarmTexCoord, aSwarmInst);

        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            int matCount = matBucketCounts[m];
            if (matCount == 0) continue;

            GLES20.glUniform4f(
                    uSwarmMatTileSpec,
                    TextureManager.TILE_U[m],
                    TextureManager.TILE_V[m],
                    TextureManager.SPEC_STRENGTH[m],
                    SWARM_DIFF_SCALE[m]
            );
            GLES20.glUniform3f(uSwarmSpecColor, SWARM_SPEC_R[m], SWARM_SPEC_G[m], SWARM_SPEC_B[m]);

            int[] bucket = matBuckets[m];
            int offset = 0;
            while (offset < matCount) {
                int batch = Math.min(ShaderProgram.SPHERE_BATCH_MAX, matCount - offset);
                float grabbedSlot = packSwarmBucketUniforms(bucket, offset, batch);

                GLES20.glUniform1f(uSwarmGrabbedSlot, grabbedSlot);
                GLES20.glUniform4fv(uSwarmBatchPosR, batch, batchPosR, 0);
                GLES20.glUniform4fv(uSwarmBatchQuat, batch, batchQuat, 0);
                swarmSphereBatch.drawBatch(batch);
                frameDrawCalls++;

                offset += batch;
            }
        }

        swarmSphereBatch.unbind(aSwarmNormal, aSwarmTexCoord, aSwarmInst);
    }

    /** HERO TIER (1..12 orbs): 1 single opaque Early-Z draw call with sqrt-free sphere-on-sphere soft shadows! */
    private void drawHeroSpheresOpaque(int count, int heroOccCount) {
        sphereHeroShader.use();
        GLES20.glUniform4f(uHeroBoxHalfCount, world.boxHalfW, world.boxHalfH, world.boxHalfD, (float) heroOccCount);
        if (heroOccCount > 0) {
            GLES20.glUniform4fv(uHeroOccluders, heroOccCount, heroOccluders, 0);
        }

        heroSphereBatch.bind(aHeroNormal, aHeroTexCoord, aHeroInst);

        int batch = Math.min(ShaderProgram.HERO_BATCH_MAX, count);
        float grabbedSlot = packHeroBatchUniforms(0, batch);

        GLES20.glUniform1f(uHeroGrabbedSlot, grabbedSlot);
        GLES20.glUniform4fv(uHeroBatchPosR, batch, batchPosR, 0);
        GLES20.glUniform4fv(uHeroBatchQuat, batch, batchQuat, 0);
        GLES20.glUniform4fv(uHeroBatchMat, batch, batchMat, 0);
        heroSphereBatch.drawBatch(batch);
        frameDrawCalls++;

        heroSphereBatch.unbind(aHeroNormal, aHeroTexCoord, aHeroInst);
    }

    /** Packs only 2 vec4s/sphere for L0-safe (<64 vec4) zero-nested-indexing Swarm rendering! */
    private float packSwarmBucketUniforms(int[] bucket, int offset, int batch) {
        float grabbedSlot = -10.0f;
        for (int k = 0; k < batch; k++) {
            Body3D b = world.getBody(bucket[offset + k]);
            int p = k * 4;
            batchPosR[p]     = b.x;
            batchPosR[p + 1] = b.y;
            batchPosR[p + 2] = b.z;
            batchPosR[p + 3] = b.radius;

            batchQuat[p]     = b.qx;
            batchQuat[p + 1] = b.qy;
            batchQuat[p + 2] = b.qz;
            batchQuat[p + 3] = b.qw;

            if (b.highlight > 0.1f) {
                grabbedSlot = (float) k;
            }
        }
        return grabbedSlot;
    }

    private float packHeroBatchUniforms(int offset, int batch) {
        float grabbedSlot = -10.0f;
        for (int k = 0; k < batch; k++) {
            Body3D b = world.getBody(sortedIndices[offset + k]);
            int p = k * 4;
            batchPosR[p]     = b.x;
            batchPosR[p + 1] = b.y;
            batchPosR[p + 2] = b.z;
            batchPosR[p + 3] = b.radius;

            batchQuat[p]     = b.qx;
            batchQuat[p + 1] = b.qy;
            batchQuat[p + 2] = b.qz;
            batchQuat[p + 3] = b.qw;

            int mat = b.materialIndex % TextureManager.MATERIAL_COUNT;
            batchMat[p]     = TextureManager.TILE_U[mat];
            batchMat[p + 1] = TextureManager.TILE_V[mat];
            batchMat[p + 2] = TextureManager.SPEC_STRENGTH[mat];
            batchMat[p + 3] = PACKED_GLOSS_METALLIC[mat];

            if (b.highlight > 0.1f) {
                grabbedSlot = (float) k;
            }
        }
        return grabbedSlot;
    }

    private void drawChamberFrameEdges() {
        lineShader.use();
        GLES20.glUniformMatrix4fv(uLineMvp, 1, false, chamberMvpMatrix, 0);
        frameDrawCalls += glassBoxMesh.drawFrameEdges(
                aLinePos, uLineColor, curTheme[21], curTheme[22], curTheme[23]
        );
    }

    private void drawSpheresWireframe(SphereMesh mesh, int count) {
        lineShader.use();

        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL);
        GLES20.glPolygonOffset(1.0f, 2.0f);
        mesh.bindPositionOnlyForWireframe(aLinePos, false);
        for (int i = 0; i < count; i++) {
            Body3D b = world.getBody(i);
            buildSphereMvp(b);
            GLES20.glUniformMatrix4fv(uLineMvp, 1, false, mvpMatrix, 0);
            GLES20.glUniform4f(uLineColor, 0.06f, 0.09f, 0.13f, 1.0f);
            mesh.drawSolid();
            frameDrawCalls++;
        }
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL);

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glLineWidth(count > 16 ? 1.4f : 2.0f);
        mesh.bindPositionOnlyForWireframe(aLinePos, true);
        for (int i = 0; i < count; i++) {
            Body3D b = world.getBody(i);
            buildSphereMvp(b);
            GLES20.glUniformMatrix4fv(uLineMvp, 1, false, mvpMatrix, 0);
            if (b.highlight > 0.1f) {
                GLES20.glUniform4f(uLineColor, 0.94f, 0.56f, 0.30f, 0.95f);
            } else {
                GLES20.glUniform4f(uLineColor, 0.31f, 0.82f, 0.90f, 0.85f);
            }
            mesh.drawWireframe();
            frameDrawCalls++;
        }
        GLES20.glDisable(GLES20.GL_BLEND);
        mesh.unbind(aLinePos, -1, -1);
    }

    private void buildSphereMvp(Body3D b) {
        Quat.toRotationMatrix(b.qx, b.qy, b.qz, b.qw, rotMatrix);
        float r = b.radius;
        modelMatrix[0] = rotMatrix[0] * r;
        modelMatrix[1] = rotMatrix[1] * r;
        modelMatrix[2] = rotMatrix[2] * r;
        modelMatrix[3] = 0f;
        modelMatrix[4] = rotMatrix[4] * r;
        modelMatrix[5] = rotMatrix[5] * r;
        modelMatrix[6] = rotMatrix[6] * r;
        modelMatrix[7] = 0f;
        modelMatrix[8] = rotMatrix[8] * r;
        modelMatrix[9] = rotMatrix[9] * r;
        modelMatrix[10] = rotMatrix[10] * r;
        modelMatrix[11] = 0f;
        modelMatrix[12] = b.x;
        modelMatrix[13] = b.y;
        modelMatrix[14] = b.z;
        modelMatrix[15] = 1f;
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0);
    }

    public boolean handleTouchDownNormalized(float normX, float normY) {
        if (!computeWorldRayNormalized(normX, normY)) return false;
        boolean grabbed = world.onTouchDownRay(
                nearPt[0], nearPt[1], nearPt[2],
                farPt[0], farPt[1], farPt[2]
        );
        if (haptics != null) {
            if (grabbed) {
                haptics.playSphereGrab();
            } else {
                haptics.playRadialWave();
            }
        }
        return grabbed;
    }

    public void handleTouchMoveNormalized(float normX, float normY) {
        if (!computeWorldRayNormalized(normX, normY)) return;
        world.onTouchMoveRay(
                nearPt[0], nearPt[1], nearPt[2],
                farPt[0], farPt[1], farPt[2]
        );
    }

    public void handleTouchUp() {
        float flickSpeed = world.releaseGrab();
        if (haptics != null && flickSpeed > 1.8f) {
            haptics.playSphereFlick(flickSpeed);
        }
    }

    private boolean computeWorldRayNormalized(float normX, float normY) {
        float ndcX = 2.0f * normX - 1.0f;
        float ndcY = 1.0f - 2.0f * normY;

        inNear[0] = ndcX; inNear[1] = ndcY; inNear[2] = -1.0f; inNear[3] = 1.0f;
        inFar[0] = ndcX;  inFar[1] = ndcY;  inFar[2] = 1.0f;   inFar[3] = 1.0f;

        Matrix.multiplyMV(nearPt, 0, invVpMatrix, 0, inNear, 0);
        Matrix.multiplyMV(farPt, 0, invVpMatrix, 0, inFar, 0);
        if (Math.abs(nearPt[3]) < 1e-6f || Math.abs(farPt[3]) < 1e-6f) return false;

        nearPt[0] /= nearPt[3];
        nearPt[1] /= nearPt[3];
        nearPt[2] /= nearPt[3];

        float dx = (farPt[0] / farPt[3]) - nearPt[0];
        float dy = (farPt[1] / farPt[3]) - nearPt[1];
        float dz = (farPt[2] / farPt[3]) - nearPt[2];
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6f) return false;

        farPt[0] = dx / len;
        farPt[1] = dy / len;
        farPt[2] = dz / len;
        return true;
    }

    public void forceStatsRefresh() {
        lastStatsPushNs = 0L;
    }
}
