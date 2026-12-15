package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Debug;
import android.os.SystemClock;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Hardware Early-Z Pure-Java OpenGL ES 2.0 Single-Pass Dual-Tier 3D Engine.
 *
 * - Full native resolution + hardware MSAA + 512px trilinear-mipmapped PBR textures.
 * - Aspect-adaptive horizontal-FOV-clamped camera & aspect-independent studio 3-point lighting so
 *   spheres stay perfectly round and cleanly framed in both portrait and landscape orientations.
 * - PASS 1 (FRONT-TO-BACK OPAQUE SPHERES): Linear Cook-Torrance GGX PBR + theme-harmonized IBL +
 *   triplanar seamless projection (Hero) or L0-safe material-bucketed spheres (Swarm).
 * - PASS 2 (XMB VELVET BACKDROP + 3D SILK RIBBON): Per-pixel dithered Gaussian bloom + 72x14 silk.
 * - PASS 3 (ARCHITECTURAL GLASS CHAMBER + SOFT SHADOWS + FRAME): Per-pixel smooth glass shading.
 */
public final class Tiny3DRenderer implements GLSurfaceView.Renderer {

    public static final int MODE_LAUNCHER = 0;
    public static final int MODE_POOL = 1;
    public static final int MODE_SANDBOX = 2;

    // Matches LauncherCategory (Home=1, Games=3, Social=2, Media=6, Tools=0, Misc=4)
    private static final int[] CATEGORY_WAVE_THEMES = new int[]{1, 3, 2, 6, 0, 4};

    public interface FrameListener {
        void onFrameRendered(boolean physicsActive, boolean benchmarkMode, EngineStats maybeStats);
        default void onSurfaceRecreated() {}
    }

    private static final float PORTRAIT_FOV_Y_DEG = 42.0f;
    private static final float MAX_FOV_X_DEG = 54.0f;

    private final Context appContext;
    public final PhysicsWorld world;
    public final LauncherWorld launcherWorld;
    public final PoolPhysics3D poolPhysics;
    public final AppIconAtlas iconAtlas;
    public final GlLabelAtlas labelAtlas;
    public final VitaLauncherRenderer vitaLauncherRenderer;
    public final PoolSoundEngine poolSoundEngine;
    private final LauncherGestureController gestureController;
    private final FrameListener frameListener;
    private final TactileHapticsEngine haptics;

    public static final int WALLPAPER_VITA_WAVE = 0;
    public static final int WALLPAPER_SYSTEM = 1;
    public static final int WALLPAPER_CUSTOM_PHOTO = 2;
    public static final int WAVE_THEME_CUSTOM = -2;

    private volatile int engineMode = MODE_LAUNCHER;
    private volatile float modeTrans = 1.0f; // Smooth 0..1 3D camera transition between modes!
    private volatile int waveThemeLock = -1; // -2 = custom picked RGB, -1 = auto per category, 0..7 = locked preset
    private volatile int customWaveColorArgb = 0xFF288CFF;
    private volatile int wallpaperMode = WALLPAPER_VITA_WAVE;
    private volatile boolean showSparkles = true;
    private volatile Bitmap pendingCustomWallpaper = null;
    private volatile float[] externalEnv9 = null;
    private final float[] activeEnv9 = new float[]{
            0.16f, 0.36f, 0.78f,
            0.24f, 0.56f, 0.92f,
            0.08f, 0.16f, 0.42f
    };
    private float topInsetPx = 110f;
    private float bottomInsetPx = 56f;
    private float worldHalfWAtZ0 = 1.2f;
    private float worldHalfHAtZ0 = 2.6f;
    private float curGx = 0f, curGy = -1f, curGz = 0f;
    private float curIx = 0f, curIy = 0f;
    private final int[] poolRackSlotsTmp = new int[PoolPhysics3D.MAX_OBJECT_BALLS];
    // Seamless Home->Pool orb flight start positions (world x, y, z, r per orb!)
    private final float[] poolMorphStartPosR = new float[PoolPhysics3D.MAX_OBJECT_BALLS * 4];
    private final float[] poolMorphTmp4 = new float[4];
    private float poolMorphProgress = 1.0f;

    private ShaderProgram sphereHeroShader;
    private ShaderProgram sphereSwarmShader;
    private ShaderProgram chamberFastShader;
    private ShaderProgram vitaBgShader;
    private ShaderProgram shadowQuadShader;
    private ShaderProgram lineShader;

    private BatchedSphereMesh heroSphereBatch;     // 16x24 smooth high-detail spheres (shared: 16 Vita orbs or 12 Hero)
    private BatchedSphereMesh swarmSphereBatch;    // 4x8 smooth compact spheres, 25/call
    private ImpostorQuadBatch shadowQuadBatch;     // 50 soft shadow quads / draw call
    private SphereMesh highWireMesh;
    private SphereMesh lowWireMesh;
    private GlassBoxMesh glassBoxMesh;
    private VitaWaveMesh vitaWaveMesh;
    private PoolTableMesh poolTableMesh;
    private final TextureManager textures = new TextureManager();

    // Hero Batched Sphere PBR shader locations
    private int uHeroVp, uHeroCamPos, uHeroLightDir, uHeroBoxHalfCount, uHeroTex, uHeroGrabbedSlot;
    private int uHeroBatchPosR, uHeroBatchQuat, uHeroOccluders;
    private int uHeroMatPbr, uHeroUseTriplanar, uHeroThemeAmbient, uHeroThemeGlow;
    private int aHeroNormal, aHeroTexCoord, aHeroInst;

    // Hyper-Swarm L0-safe (<64 uniforms) Material-Bucketed Opaque Sphere shader locations
    private int uSwarmVp, uSwarmLightDir, uSwarmHalfDir, uSwarmTex, uSwarmGrabbedSlot;
    private int uSwarmMatSpecDiff, uSwarmSpecColor, uSwarmThemeAmbient;
    private int uSwarmBatchPosR, uSwarmBatchQuat;
    private int aSwarmNormal, aSwarmTexCoord, aSwarmInst;

    // Per-pixel Translucent Glass Chamber shader locations
    private int uChFastMvp, uChFastModel, uChFastLightPos, uChFastLightDir, uChFastGlassTint;
    private int aChFastPos, aChFastNorm;

    // Single-pass PlayStation XMB / PS Vita Velvet Backdrop & Volumetric Silk Ribbon locations
    private int uVitaBgWaveTex, uVitaBgTime, uVitaBgAspect, uVitaBgTilt;
    private int uVitaBgSkyBot, uVitaBgSkyMid, uVitaBgSkyTop, uVitaBgBloomCol;
    private int uVitaBgWaveDeep, uVitaBgWaveBody, uVitaBgWaveEdge;
    private int aVitaBgPos;

    // Batched Soft Projected Shadow Quad shader locations
    private int uShVp, uShOrigin, uShAxisU, uShAxisV, uShClampBounds, uShData;
    private int aShCorner, aShInst;

    // Flat Line / Wireframe locations
    private int uLineMvp, uLineColor, aLinePos;

    // Pre-allocated zero-GC math scratch arrays
    private final float[] projMatrix = new float[16];
    private final float[] viewMatrix = new float[16];
    private final float[] vpMatrix = new float[16];
    private final float[] liveViewMatrix = new float[16];
    private final float[] liveVpMatrix = new float[16];
    private final float[] invVpMatrix = new float[16];

    // Pre-allocated scratch for App Icon Orbs rendered inside the 3D Physics Box (MODE_SANDBOX)
    private final float[] sandboxOrbPosR = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] sandboxOrbUv = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] sandboxOrbAccent = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] sandboxOrbQuat = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] sandboxUvTmp = new float[4];

    private float cameraZ = 8.2f;
    private float viewportAspect = 0.5f;
    private float lightPosX, lightPosY, lightPosZ;
    private float lightDirX, lightDirY, lightDirZ;
    private float halfDirX, halfDirY, halfDirZ;

    private final float[] chamberModelMatrix = new float[16];
    private final float[] chamberMvpMatrix = new float[16];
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
    private final float[] shadowData = new float[ShaderProgram.SHADOW_QUAD_BATCH_MAX * 4];

    // Zero-GC 5-material buckets (preserves front-to-back Z order for Hardware Early-Z!)
    private final int[][] matBuckets = new int[TextureManager.MATERIAL_COUNT][PhysicsWorld.MAX_CAPACITY];
    private final int[] matBucketCounts = new int[TextureManager.MATERIAL_COUNT];

    // Lock-free zero-allocation gravity & inertial acceleration mailboxes
    private volatile boolean gravityDirty = false;
    private volatile float pendingGx = 0f;
    private volatile float pendingGy = -1f;
    private volatile float pendingGz = 0f;
    private volatile boolean inertialDirty = false;
    private volatile float pendingIx = 0f;
    private volatile float pendingIy = 0f;
    private volatile float pendingIz = 0f;

    // Precomputed per-material Swarm specular/diffuse constants derived from PBR params
    private static final float[] SWARM_SPEC_STRENGTH = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_DIFF_SCALE = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_GLOSS_MIX = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_R = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_G = new float[TextureManager.MATERIAL_COUNT];
    private static final float[] SWARM_SPEC_B = new float[TextureManager.MATERIAL_COUNT];
    static {
        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            float rough = TextureManager.ROUGHNESS[m];
            float metal = TextureManager.METALLIC[m];
            float gloss = Math.max(0.0f, Math.min(1.0f, 1.0f - rough));
            SWARM_SPEC_STRENGTH[m] = (0.14f + gloss * 0.44f) * (1.0f + metal * 0.45f);
            SWARM_DIFF_SCALE[m] = 1.0f - metal * 0.25f;
            SWARM_GLOSS_MIX[m] = gloss;
            SWARM_SPEC_R[m] = 1.00f * (1.0f - metal) + 0.96f * metal;
            SWARM_SPEC_G[m] = 0.97f * (1.0f - metal) + 0.68f * metal;
            SWARM_SPEC_B[m] = 0.93f * (1.0f - metal) + 0.52f * metal;
        }
    }

    private boolean isSoftwareGl = false;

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

    // Lightweight engine telemetry
    private int totalGpuVramKb = 0;
    private int frameDrawCalls = 0;
    private int benchStartGcCount = 0;
    private int benchFinalGcPauses = 0;

    // PS Vita/XMB background wave animation, gravity parallax & smooth live theme transition
    private float waveTimeSec = 0f;
    private float waveTiltX = 0f;
    private float waveTiltY = 0f;
    private volatile int targetWaveThemeId = 0;
    // 8 RGB triples: [0..2]skyBot [3..5]skyMid [6..8]skyTop [9..11]bloom [12..14]deep [15..17]body [18..20]edge [21..23]frame
    private final float[] curTheme = new float[24];
    private final float[] targetThemeBuf = new float[24];

    public Tiny3DRenderer(
            Context context,
            PhysicsWorld world,
            LauncherWorld launcherWorld,
            PoolPhysics3D poolPhysics,
            AppIconAtlas iconAtlas,
            LauncherGestureController gestureController,
            PoolSoundEngine poolSoundEngine,
            TactileHapticsEngine haptics,
            FrameListener frameListener
    ) {
        this.appContext = context.getApplicationContext();
        this.world = world;
        this.launcherWorld = launcherWorld;
        this.poolPhysics = poolPhysics;
        this.iconAtlas = iconAtlas;
        this.labelAtlas = new GlLabelAtlas();
        this.vitaLauncherRenderer = new VitaLauncherRenderer();
        this.poolSoundEngine = poolSoundEngine;
        this.gestureController = gestureController;
        this.haptics = haptics;
        this.frameListener = frameListener;
        for (int i = 0; i < sortedIndices.length; i++) {
            sortedIndices[i] = i;
        }
        targetWaveThemeId = CATEGORY_WAVE_THEMES[0];
        snapThemeColors(VitaWaveTheme.byId(targetWaveThemeId));
    }

    public int getEngineMode() {
        return engineMode;
    }

    public void setEngineMode(int mode) {
        if (this.engineMode != mode) {
            this.modeTrans = 0.0f;
        }
        this.engineMode = mode;
        if (mode == MODE_POOL) {
            launcherWorld.poolActive = true;
            poolSoundEngine.ensureInitializedAsync(appContext);
            rackPoolFromCurrentPage();
        } else {
            // Always reset pinchTarget & poolActive cleanly (fixes Back from pinch-entered Pool!)
            launcherWorld.exitPoolMode();
            if (mode == MODE_SANDBOX) {
                // Compact, nimble 3D App Icon Orbs tumbling inside the 3D glass physics box!
                world.setSandboxRadiusScale(0.58f);
                int availApps = launcherWorld.visibleOrbCount > 0
                        ? launcherWorld.visibleOrbCount
                        : launcherWorld.getTotalAppCount();
                int appCount = Math.max(5, Math.min(10, availApps));
                world.resetSandbox(appCount);
            }
        }
        resetFrameClock();
        forceStatsRefresh();
    }

    public boolean needsIdleAnimation() {
        if (engineMode == MODE_POOL) return false;
        // Static wallpapers (Phone Wall & Photo) enter TRUE 0-FPS LTPO 1Hz sleep when settled -> matches Stock Launcher power!
        return wallpaperMode == WALLPAPER_VITA_WAVE;
    }

    public void setWallpaperMode(int mode) {
        this.wallpaperMode = mode;
        this.launcherWorld.settingsWallpaperMode = mode;
    }

    public void setShowSparkles(boolean show) {
        this.showSparkles = show;
    }

    public void setCustomWallpaperBitmap(Bitmap bmp) {
        this.pendingCustomWallpaper = bmp;
    }

    public void setExternalEnvColors(float[] env9) {
        if (env9 != null && env9.length >= 9) {
            float[] copy = new float[9];
            System.arraycopy(env9, 0, copy, 0, 9);
            this.externalEnv9 = copy;
        }
    }

    private void syncActiveEnvironmentToLauncher() {
        int wpMode = this.wallpaperMode;
        float[] ext = this.externalEnv9;
        if ((wpMode == WALLPAPER_SYSTEM || wpMode == WALLPAPER_CUSTOM_PHOTO) && ext != null) {
            System.arraycopy(ext, 0, activeEnv9, 0, 9);
        } else {
            // Live PS Vita silk-wave sky/ribbon/floor palette for true environment reflections!
            activeEnv9[0] = curTheme[6]; activeEnv9[1] = curTheme[7]; activeEnv9[2] = curTheme[8];
            activeEnv9[3] = curTheme[15] * 0.55f + curTheme[18] * 0.45f;
            activeEnv9[4] = curTheme[16] * 0.55f + curTheme[19] * 0.45f;
            activeEnv9[5] = curTheme[17] * 0.55f + curTheme[20] * 0.45f;
            activeEnv9[6] = curTheme[0]; activeEnv9[7] = curTheme[1]; activeEnv9[8] = curTheme[2];
        }
        vitaLauncherRenderer.setEnvironmentColors(activeEnv9);
    }

    public void rackPoolFromCurrentPage() {
        // Capture exact 3D Home screen orb coordinates BEFORE switching so icons fly continuously onto the table!
        int visCount = Math.min(launcherWorld.visibleOrbCount, PoolPhysics3D.MAX_OBJECT_BALLS);
        for (int i = 0; i < PoolPhysics3D.MAX_OBJECT_BALLS; i++) {
            int p = i * 4;
            if (i < visCount) {
                vitaLauncherRenderer.projectNormOrbToWorld(
                        launcherWorld.orbNormX[i], launcherWorld.orbNormY[i],
                        launcherWorld.orbDepthZ[i], launcherWorld.orbNormR[i],
                        poolMorphTmp4
                );
                poolMorphStartPosR[p]     = poolMorphTmp4[0];
                poolMorphStartPosR[p + 1] = poolMorphTmp4[1];
                poolMorphStartPosR[p + 2] = poolMorphTmp4[2];
                poolMorphStartPosR[p + 3] = poolMorphTmp4[3];
            } else {
                // Graceful floating launch halo if Home had fewer icons than racked balls
                float ang = (float) (i * Math.PI * 2.0 / Math.max(1, PoolPhysics3D.MAX_OBJECT_BALLS));
                poolMorphStartPosR[p]     = (float) Math.cos(ang) * worldHalfWAtZ0 * 0.65f;
                poolMorphStartPosR[p + 1] = (float) Math.sin(ang) * worldHalfHAtZ0 * 0.45f;
                poolMorphStartPosR[p + 2] = 0.60f;
                poolMorphStartPosR[p + 3] = 0.18f;
            }
        }
        poolMorphProgress = 0.0f;

        int count = launcherWorld.getCurrentPageAppsForPool(poolRackSlotsTmp, PoolPhysics3D.MAX_OBJECT_BALLS);
        if (count == 0) {
            count = 6;
            for (int i = 0; i < count; i++) poolRackSlotsTmp[i] = i;
        }
        // Strict regulation 1:2 tournament pool table proportions in BOTH portrait and landscape!
        float maxHalfH = Math.max(1.05f, worldHalfHAtZ0 * 0.66f);
        float maxHalfW = Math.max(0.55f, worldHalfWAtZ0 * 0.72f);
        float halfW = Math.min(maxHalfW, maxHalfH * 0.50f);
        float halfH = halfW * 2.0f;
        poolPhysics.rackEightBall(poolRackSlotsTmp, count, halfW, halfH);
    }

    public void setSystemInsetsPx(float topPx, float bottomPx) {
        this.topInsetPx = Math.max(0f, topPx);
        this.bottomInsetPx = Math.max(0f, bottomPx);
        launcherWorld.setViewport(viewportWidth, viewportHeight, this.topInsetPx, this.bottomInsetPx);
    }

    public void setWaveThemeLock(int themeMode) {
        this.waveThemeLock = themeMode;
        if (themeMode >= 0) {
            this.targetWaveThemeId = themeMode;
        } else if (themeMode != WAVE_THEME_CUSTOM) {
            this.targetWaveThemeId = CATEGORY_WAVE_THEMES[launcherWorld.categoryIndex % CATEGORY_WAVE_THEMES.length];
        }
    }

    public void setCustomWaveColor(int argb) {
        this.customWaveColorArgb = argb;
    }

    public void setWaveTheme(int themeId) {
        this.targetWaveThemeId = themeId;
    }

    private void fillTargetTheme(float[] out24) {
        if (waveThemeLock == WAVE_THEME_CUSTOM) {
            VitaWaveTheme.buildCustomThemeFromArgb(customWaveColorArgb, out24);
        } else {
            VitaWaveTheme.fillPresetTheme(VitaWaveTheme.byId(targetWaveThemeId), out24);
        }
    }

    private boolean isThemeTransitioning() {
        fillTargetTheme(targetThemeBuf);
        return Math.abs(targetThemeBuf[15] - curTheme[15]) > 0.008f
                || Math.abs(targetThemeBuf[16] - curTheme[16]) > 0.008f
                || Math.abs(targetThemeBuf[17] - curTheme[17]) > 0.008f
                || Math.abs(targetThemeBuf[3] - curTheme[3]) > 0.008f;
    }

    private void snapThemeColors(VitaWaveTheme t) {
        VitaWaveTheme.fillPresetTheme(t, curTheme);
    }

    private void updateThemeColorsSmooth(float dt) {
        fillTargetTheme(targetThemeBuf);
        float k = Math.min(1.0f, dt * 8.5f);
        for (int i = 0; i < 24; i++) {
            curTheme[i] += (targetThemeBuf[i] - curTheme[i]) * k;
        }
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

    /** Zero-allocation, lock-free inertial phone acceleration mailbox (-a_phone). */
    public void postInertialAccelLockFree(float ix, float iy, float iz) {
        this.pendingIx = ix;
        this.pendingIy = iy;
        this.pendingIz = iz;
        this.inertialDirty = true;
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
        GLES20.glEnable(GLES20.GL_DITHER);
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glFrontFace(GLES20.GL_CCW);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);

        // Reset lazy sandbox / pool / benchmark / wireframe resources on GL context (re)creation
        sphereHeroShader = null;
        chamberFastShader = null;
        shadowQuadShader = null;
        sphereSwarmShader = null;
        swarmSphereBatch = null;
        shadowQuadBatch = null;
        glassBoxMesh = null;
        highWireMesh = null;
        lowWireMesh = null;
        poolTableMesh = null;

        // Core instant-boot shaders ONLY (~2ms compile): Vita silk wave + line + VitaLauncher suite
        vitaBgShader = ShaderProgram.compile(
                ShaderProgram.VITA_BACKGROUND_VERTEX_SHADER,
                ShaderProgram.VITA_BACKGROUND_FRAGMENT_SHADER
        );
        lineShader = ShaderProgram.compile(
                ShaderProgram.LINE_VERTEX_SHADER,
                ShaderProgram.LINE_FRAGMENT_SHADER
        );

        uVitaBgWaveTex = vitaBgShader.getUniform("uWaveTex");
        uVitaBgTime = vitaBgShader.getUniform("uTime");
        uVitaBgAspect = vitaBgShader.getUniform("uAspect");
        uVitaBgTilt = vitaBgShader.getUniform("uTilt");
        uVitaBgSkyBot = vitaBgShader.getUniform("uSkyBot");
        uVitaBgSkyMid = vitaBgShader.getUniform("uSkyMid");
        uVitaBgSkyTop = vitaBgShader.getUniform("uSkyTop");
        uVitaBgBloomCol = vitaBgShader.getUniform("uBloomCol");
        uVitaBgWaveDeep = vitaBgShader.getUniform("uWaveDeep");
        uVitaBgWaveBody = vitaBgShader.getUniform("uWaveBody");
        uVitaBgWaveEdge = vitaBgShader.getUniform("uWaveEdge");
        aVitaBgPos = vitaBgShader.getAttrib("aPos");

        uLineMvp = lineShader.getUniform("uMvpMatrix");
        uLineColor = lineShader.getUniform("uColor");
        aLinePos = lineShader.getAttrib("aPosition");

        // Only detect genuine CPU software rasterizers (modern Android phones use hardware ANGLE!)
        String glRenderer = GLES20.glGetString(GLES20.GL_RENDERER);
        String glVendor = GLES20.glGetString(GLES20.GL_VENDOR);
        String gpuDesc = ((glRenderer != null ? glRenderer : "") + " " + (glVendor != null ? glVendor : "")).toLowerCase();
        isSoftwareGl = gpuDesc.contains("swiftshader")
                || gpuDesc.contains("llvmpipe")
                || gpuDesc.contains("softpipe")
                || gpuDesc.contains("subzero")
                || gpuDesc.contains("software");

        // Authentic 2011 PS Vita hardware orb tessellation (12x18 = 44% fewer tris & vertex shading ops!)
        heroSphereBatch = new BatchedSphereMesh(12, 18, ShaderProgram.VITA_ORB_BATCH_MAX);
        vitaWaveMesh = new VitaWaveMesh();

        // Ultra-lean launcher boot: upload ONLY 85KB silk wave + icon/label atlases!
        textures.loadWaveOnly(appContext);
        iconAtlas.initGl();
        iconAtlas.markAllForReupload();
        labelAtlas.initGl(appContext);
        vitaLauncherRenderer.onSurfaceCreated(appContext, heroSphereBatch, iconAtlas, labelAtlas);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        vitaBgShader.use();
        GLES20.glUniform1i(uVitaBgWaveTex, 0);

        recomputeGpuVramKb();
        resetFrameClock();
        if (frameListener != null) {
            frameListener.onSurfaceRecreated();
        }
    }

    private void ensurePoolResources() {
        if (poolTableMesh != null) return;
        poolTableMesh = new PoolTableMesh();
        poolTableMesh.onSurfaceCreated(lineShader);
        recomputeGpuVramKb();
    }

    private void ensureSandboxResources() {
        textures.ensureSandboxMaterialsLoaded(appContext);
        if (sphereHeroShader != null) return;

        sphereHeroShader = ShaderProgram.compile(
                ShaderProgram.HERO_SPHERE_VERTEX_SHADER,
                ShaderProgram.HERO_SPHERE_FRAGMENT_SHADER
        );
        chamberFastShader = ShaderProgram.compile(
                ShaderProgram.CHAMBER_FAST_VERTEX_SHADER,
                ShaderProgram.CHAMBER_FAST_FRAGMENT_SHADER
        );
        shadowQuadShader = ShaderProgram.compile(
                ShaderProgram.SHADOW_QUAD_BATCH_VERTEX_SHADER,
                ShaderProgram.SHADOW_QUAD_FRAGMENT_SHADER
        );

        uHeroVp = sphereHeroShader.getUniform("uVpMatrix");
        uHeroCamPos = sphereHeroShader.getUniform("uCameraPos");
        uHeroLightDir = sphereHeroShader.getUniform("uLightDir");
        uHeroBoxHalfCount = sphereHeroShader.getUniform("uBoxHalfCount");
        uHeroTex = sphereHeroShader.getUniform("uTex");
        uHeroGrabbedSlot = sphereHeroShader.getUniform("uGrabbedSlot");
        uHeroBatchPosR = sphereHeroShader.getUniformArray("uBatchPosR");
        uHeroBatchQuat = sphereHeroShader.getUniformArray("uBatchQuat");
        uHeroOccluders = sphereHeroShader.getUniformArray("uOccluders");
        uHeroMatPbr = sphereHeroShader.getUniform("uMatPbr");
        uHeroUseTriplanar = sphereHeroShader.getUniform("uUseTriplanar");
        uHeroThemeAmbient = sphereHeroShader.getUniform("uThemeAmbient");
        uHeroThemeGlow = sphereHeroShader.getUniform("uThemeGlow");
        aHeroNormal = sphereHeroShader.getAttrib("aNormal");
        aHeroTexCoord = sphereHeroShader.getAttrib("aTexCoord");
        aHeroInst = sphereHeroShader.getAttrib("aInstanceId");

        uChFastMvp = chamberFastShader.getUniform("uMvpMatrix");
        uChFastModel = chamberFastShader.getUniform("uModelMatrix");
        uChFastLightPos = chamberFastShader.getUniform("uLightPos");
        uChFastLightDir = chamberFastShader.getUniform("uLightDir");
        uChFastGlassTint = chamberFastShader.getUniform("uGlassTint");
        aChFastPos = chamberFastShader.getAttrib("aPosition");
        aChFastNorm = chamberFastShader.getAttrib("aNormal");

        uShVp = shadowQuadShader.getUniform("uVpMatrix");
        uShOrigin = shadowQuadShader.getUniform("uPlaneOrigin");
        uShAxisU = shadowQuadShader.getUniform("uPlaneAxisU");
        uShAxisV = shadowQuadShader.getUniform("uPlaneAxisV");
        uShClampBounds = shadowQuadShader.getUniform("uClampBounds");
        uShData = shadowQuadShader.getUniformArray("uShadowData");
        aShCorner = shadowQuadShader.getAttrib("aCorner");
        aShInst = shadowQuadShader.getAttrib("aInstanceId");

        shadowQuadBatch = new ImpostorQuadBatch(ShaderProgram.SHADOW_QUAD_BATCH_MAX);
        glassBoxMesh = new GlassBoxMesh();

        sphereHeroShader.use();
        GLES20.glUniform1i(uHeroTex, 0);
        syncSandboxCameraUniforms();
        recomputeGpuVramKb();
    }

    private void syncSandboxCameraUniforms() {
        if (sphereHeroShader != null) {
            sphereHeroShader.use();
            GLES20.glUniformMatrix4fv(uHeroVp, 1, false, vpMatrix, 0);
            GLES20.glUniform3f(uHeroCamPos, 0f, 0f, cameraZ);
            GLES20.glUniform3f(uHeroLightDir, lightDirX, lightDirY, lightDirZ);
        }
        if (sphereSwarmShader != null) {
            sphereSwarmShader.use();
            GLES20.glUniformMatrix4fv(uSwarmVp, 1, false, vpMatrix, 0);
            GLES20.glUniform3f(uSwarmLightDir, lightDirX, lightDirY, lightDirZ);
            GLES20.glUniform3f(uSwarmHalfDir, halfDirX, halfDirY, halfDirZ);
        }
        if (chamberFastShader != null) {
            chamberFastShader.use();
            GLES20.glUniformMatrix4fv(uChFastMvp, 1, false, chamberMvpMatrix, 0);
            GLES20.glUniformMatrix4fv(uChFastModel, 1, false, chamberModelMatrix, 0);
            GLES20.glUniform3f(uChFastLightPos, lightPosX, lightPosY, lightPosZ);
            GLES20.glUniform3f(uChFastLightDir, lightDirX, lightDirY, lightDirZ);
        }
        if (shadowQuadShader != null) {
            shadowQuadShader.use();
            GLES20.glUniformMatrix4fv(uShVp, 1, false, vpMatrix, 0);
        }
    }

    private void recomputeGpuVramKb() {
        int totalGpuBytes = textures.getGpuBytes()
                + iconAtlas.getGpuBytes()
                + labelAtlas.getGpuBytes()
                + vitaLauncherRenderer.getGpuBytes()
                + (poolTableMesh != null ? poolTableMesh.getGpuBytes() : 0)
                + (heroSphereBatch != null ? heroSphereBatch.gpuBytes : 0)
                + (swarmSphereBatch != null ? swarmSphereBatch.gpuBytes : 0)
                + (shadowQuadBatch != null ? shadowQuadBatch.gpuBytes : 0)
                + (highWireMesh != null ? highWireMesh.gpuBytes : 0)
                + (lowWireMesh != null ? lowWireMesh.gpuBytes : 0)
                + (glassBoxMesh != null ? glassBoxMesh.gpuBytes : 0)
                + (vitaWaveMesh != null ? vitaWaveMesh.gpuBytes : 0);
        totalGpuVramKb = Math.max(1, (totalGpuBytes + 512) / 1024);
    }

    private void ensureSwarmResources() {
        if (sphereSwarmShader != null && swarmSphereBatch != null) return;
        sphereSwarmShader = ShaderProgram.compile(
                ShaderProgram.SWARM_SPHERE_VERTEX_SHADER,
                ShaderProgram.SWARM_SPHERE_FRAGMENT_SHADER
        );
        uSwarmVp = sphereSwarmShader.getUniform("uVpMatrix");
        uSwarmLightDir = sphereSwarmShader.getUniform("uLightDir");
        uSwarmHalfDir = sphereSwarmShader.getUniform("uHalfDir");
        uSwarmTex = sphereSwarmShader.getUniform("uTex");
        uSwarmGrabbedSlot = sphereSwarmShader.getUniform("uGrabbedSlot");
        uSwarmMatSpecDiff = sphereSwarmShader.getUniform("uMatSpecDiff");
        uSwarmSpecColor = sphereSwarmShader.getUniform("uSpecColor");
        uSwarmThemeAmbient = sphereSwarmShader.getUniform("uThemeAmbient");
        uSwarmBatchPosR = sphereSwarmShader.getUniformArray("uBatchPosR");
        uSwarmBatchQuat = sphereSwarmShader.getUniformArray("uBatchQuat");
        aSwarmNormal = sphereSwarmShader.getAttrib("aNormal");
        aSwarmTexCoord = sphereSwarmShader.getAttrib("aTexCoord");
        aSwarmInst = sphereSwarmShader.getAttrib("aInstanceId");

        swarmSphereBatch = new BatchedSphereMesh(4, 8, ShaderProgram.SPHERE_BATCH_MAX);
        sphereSwarmShader.use();
        GLES20.glUniform1i(uSwarmTex, 0);
        GLES20.glUniformMatrix4fv(uSwarmVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uSwarmLightDir, lightDirX, lightDirY, lightDirZ);
        GLES20.glUniform3f(uSwarmHalfDir, halfDirX, halfDirY, halfDirZ);
        recomputeGpuVramKb();
    }

    private SphereMesh ensureWireMesh(boolean lowDetail) {
        if (lowDetail) {
            if (lowWireMesh == null) {
                lowWireMesh = new SphereMesh(8, 12);
                recomputeGpuVramKb();
            }
            return lowWireMesh;
        }
        if (highWireMesh == null) {
            highWireMesh = new SphereMesh(20, 28);
            recomputeGpuVramKb();
        }
        return highWireMesh;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewportWidth = Math.max(1, width);
        viewportHeight = Math.max(1, height);
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight);

        float aspect = (float) viewportWidth / (float) viewportHeight;
        viewportAspect = aspect;

        // Clamp horizontal FOV to <= 54 deg so landscape viewports never stretch spheres into ovals
        float tanHalfFovY = (float) Math.tan(Math.toRadians(PORTRAIT_FOV_Y_DEG * 0.5f));
        float maxTanHalfFovX = (float) Math.tan(Math.toRadians(MAX_FOV_X_DEG * 0.5f));
        if (tanHalfFovY * aspect > maxTanHalfFovX) {
            tanHalfFovY = maxTanHalfFovX / aspect;
        }
        float effectiveFovY = (float) Math.toDegrees(2.0 * Math.atan(tanHalfFovY));

        float halfD = 1.45f;
        float targetVisibleHalfH = (aspect >= 1.0f) ? 1.98f : 2.38f;
        float frontDist = targetVisibleHalfH / tanHalfFovY;
        if (aspect < 1.0f) {
            // Keep portrait chamber comfortably inside the left/right edges (no clipped front rails)
            float minFrontDistForWidth = 1.28f / (tanHalfFovY * aspect);
            frontDist = Math.max(frontDist, minFrontDistForWidth);
        }
        cameraZ = frontDist + halfD;

        Matrix.setLookAtM(viewMatrix, 0,
                0f, 0f, cameraZ,
                0f, 0f, 0f,
                0f, 1f, 0f);
        float nearPlane = Math.max(1.0f, frontDist - 2.2f);
        float farPlane = cameraZ + halfD + 3.0f;
        Matrix.perspectiveM(projMatrix, 0, effectiveFovY, aspect, nearPlane, farPlane);
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0);
        Matrix.invertM(invVpMatrix, 0, vpMatrix, 0);

        float visibleHalfH = frontDist * tanHalfFovY;
        float visibleHalfW = visibleHalfH * aspect;

        // Make the 3D physics glass box fill the ENTIRE screen edge-to-edge in both portrait & landscape!
        float boxHalfH = Math.max(1.35f, visibleHalfH * 0.985f);
        float boxHalfW = Math.max(1.05f, visibleHalfW * 0.985f);
        world.setBoxBounds(boxHalfW, boxHalfH, halfD);

        // Fixed aspect-independent studio upper-front-left key light (consistent lighting in portrait & landscape!)
        float rawLx = -0.42f;
        float rawLy =  0.72f;
        float rawLz =  0.55f;
        float rawLen = (float) Math.sqrt(rawLx * rawLx + rawLy * rawLy + rawLz * rawLz);
        lightDirX = rawLx / rawLen;
        lightDirY = rawLy / rawLen;
        lightDirZ = rawLz / rawLen;

        float lightRadius = Math.max(boxHalfW, boxHalfH) * 2.15f;
        lightPosX = lightDirX * lightRadius;
        lightPosY = lightDirY * lightRadius;
        lightPosZ = lightDirZ * lightRadius;

        // Precompute normalized Blinn-Phong half-vector for Swarm spheres
        float hx = lightDirX;
        float hy = lightDirY;
        float hz = lightDirZ + 1.0f;
        float hLen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        halfDirX = hx / hLen;
        halfDirY = hy / hLen;
        halfDirZ = hz / hLen;

        Matrix.setIdentityM(chamberModelMatrix, 0);
        Matrix.scaleM(chamberModelMatrix, 0, boxHalfW, boxHalfH, halfD);
        Matrix.multiplyMM(chamberMvpMatrix, 0, vpMatrix, 0, chamberModelMatrix, 0);

        // World half-extents at z = 0 for exact 3D Vita orb projection & Pool felt aiming
        worldHalfHAtZ0 = cameraZ * tanHalfFovY;
        worldHalfWAtZ0 = worldHalfHAtZ0 * aspect;
        vitaLauncherRenderer.onSurfaceChanged(
                viewportWidth, viewportHeight, vpMatrix, cameraZ, worldHalfWAtZ0, worldHalfHAtZ0
        );
        launcherWorld.setViewport(viewportWidth, viewportHeight, topInsetPx, bottomInsetPx);
        if (gestureController != null) {
            gestureController.setPoolWorldMapping(worldHalfWAtZ0, worldHalfHAtZ0);
        }

        syncSandboxCameraUniforms();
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

        if (gravityDirty) {
            gravityDirty = false;
            curGx = pendingGx;
            curGy = pendingGy;
            curGz = pendingGz;
            world.setGravityVector(pendingGx, pendingGy, pendingGz);
        }
        if (inertialDirty) {
            inertialDirty = false;
            curIx = pendingIx;
            curIy = pendingIy;
            world.setInertialAccel(pendingIx, pendingIy, pendingIz);
        }

        waveTimeSec += dt;
        if (waveTimeSec > 6283.185f) {
            waveTimeSec -= 6283.185f;
        }
        float tiltLerp = Math.min(1.0f, dt * 5.0f);
        waveTiltX += (curGx - waveTiltX) * tiltLerp;
        waveTiltY += ((curGy + 1.0f) - waveTiltY) * tiltLerp;

        int mode = this.engineMode;
        if (mode == MODE_LAUNCHER) {
            drawLauncherModeFrame(dt);
            return;
        }
        if (mode == MODE_POOL) {
            drawPoolModeFrame(dt);
            return;
        }

        ensureSandboxResources();
        updateThemeColorsSmooth(dt);
        syncActiveEnvironmentToLauncher();

        Bitmap pendingWpSb = this.pendingCustomWallpaper;
        if (pendingWpSb != null) {
            this.pendingCustomWallpaper = null;
            vitaLauncherRenderer.uploadCustomWallpaperBitmap(pendingWpSb);
            pendingWpSb.recycle();
            recomputeGpuVramKb();
        }
        int sbWpMode = this.wallpaperMode;
        boolean sbUseSystemWp = (sbWpMode == WALLPAPER_SYSTEM);
        boolean sbUseCustomWp = (sbWpMode == WALLPAPER_CUSTOM_PHOTO && vitaLauncherRenderer.hasCustomWallpaper());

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

        // 2. SINGLE-PASS HARDWARE EARLY-Z MAIN FRAMEBUFFER RENDER (ZERO FBO SWITCHES!)
        int drawnShadowQuads = 0;
        frameDrawCalls = 0;

        if (sbUseSystemWp) {
            GLES20.glClearColor(0f, 0f, 0f, 0f);
        } else {
            GLES20.glClearColor(0.042f, 0.030f, 0.155f, 1.0f);
        }

        boolean renderedAsAppOrbs = false;
        if (!wireframeMode) {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            // Start CPU submit timer after glClear() so ANGLE/Vulkan VSync acquire wait isn't miscounted as CPU work
            long renderWorkStartNs = System.nanoTime();

            // Draw real Custom Photo wallpaper first when active (0-zoom full screen behind the 3D glass chamber!)
            if (sbUseCustomWp) {
                vitaLauncherRenderer.drawCustomWallpaperBackdrop(waveTiltX, waveTiltY);
                frameDrawCalls++;
            }

            // PASS 1: Front-to-back OPAQUE 3D App Icon Spheres (supports 1..64+ app orbs seamlessly!)
            sortBodiesFrontToBackCoherent(count);
            if (!world.isBenchmarkMode() && (launcherWorld.visibleOrbCount > 0 || launcherWorld.getTotalAppCount() > 0)) {
                renderedAsAppOrbs = true;
                drawAllSandboxAppOrbs(count);
            } else if (isSwarm) {
                drawSwarmSpheresOpaque(count);
            } else {
                drawHeroSpheresOpaque(count, heroOccCount);
            }

            // PASS 2: Real active background (PS Vita silk wave ONLY when wallpaper mode is Vita Wave!)
            if (!sbUseSystemWp && !sbUseCustomWp) {
                drawVitaBackground();
            } else {
                GLES20.glEnable(GLES20.GL_DEPTH_TEST);
                GLES20.glDepthMask(false);
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFuncSeparate(
                        GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                        GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
                );
            }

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
            startNs = renderWorkStartNs - (long) (world.lastPhysicsMs * 1e6f);
        } else {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthMask(true);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            long renderWorkStartNs = System.nanoTime();
            if (sbUseCustomWp) {
                vitaLauncherRenderer.drawCustomWallpaperBackdrop(waveTiltX, waveTiltY);
                frameDrawCalls++;
            }
            drawSpheresWireframe(ensureWireMesh(isSwarm), count);
            if (!sbUseSystemWp && !sbUseCustomWp) {
                drawVitaBackground();
            }
            drawChamberFrameEdges();
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glDepthMask(true);
            startNs = renderWorkStartNs - (long) (world.lastPhysicsMs * 1e6f);
        }

        // 4. Record pure CPU+GL submit timing & publish throttled telemetry (1Hz when idle to stop Compose churn!)
        long nowNs = System.nanoTime();
        float frameMs = Math.max(0.05f, (nowNs - startNs) * 1e-6f);
        smoothedFrameMs = smoothedFrameMs * 0.85f + frameMs * 0.15f;

        if (world.isBenchmarkRunning()) {
            benchFrameMsSum += frameMs;
            benchFrameSamples++;
        }

        boolean sleeping = world.isSleeping();
        EngineStats statsToPublish = null;
        long statsIntervalNs = sleeping ? 1_000_000_000L : 200_000_000L;

        if (sleeping != lastPublishedSleep || (nowNs - lastStatsPushNs >= statsIntervalNs)) {
            lastStatsPushNs = nowNs;
            lastPublishedSleep = sleeping;
            int totalTris;
            if (wireframeMode) {
                SphereMesh wm = ensureWireMesh(isSwarm);
                totalTris = vitaWaveMesh.triangleCount + count * wm.triangleCount;
            } else {
                int trisPerSphere = (isSwarm && !renderedAsAppOrbs && swarmSphereBatch != null)
                        ? swarmSphereBatch.trianglesPerSphere
                        : (heroSphereBatch != null ? heroSphereBatch.trianglesPerSphere : 0);
                int sphereTris = count * trisPerSphere;
                totalTris = vitaWaveMesh.triangleCount + 8 + sphereTris + drawnShadowQuads * 2;
            }
            int avgFps = (benchFpsSamples > 0) ? (int) (benchFpsSum / benchFpsSamples) : measuredFps;
            float avgMs = (benchFrameSamples > 0) ? (float) (benchFrameMsSum / benchFrameSamples) : smoothedFrameMs;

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
            frameListener.onFrameRendered(!sleeping, world.isBenchmarkMode(), statsToPublish);
        }
    }

    private void drawLauncherModeFrame(float dt) {
        if (gestureController != null) {
            gestureController.onFrame(SystemClock.uptimeMillis());
        }
        int uploadBudget = launcherWorld.isIdleSettled() ? 4 : 2;
        int uploaded = iconAtlas.uploadPendingBatchOnGlThread(uploadBudget);

        if (waveThemeLock != WAVE_THEME_CUSTOM) {
            int desiredTheme = (waveThemeLock >= 0)
                    ? waveThemeLock
                    : CATEGORY_WAVE_THEMES[launcherWorld.categoryIndex % CATEGORY_WAVE_THEMES.length];
            targetWaveThemeId = desiredTheme;
        }
        updateThemeColorsSmooth(dt);
        syncActiveEnvironmentToLauncher();

        launcherWorld.step(dt, curGx, curGy, curGz, curIx, curIy);

        Bitmap pendingWp = this.pendingCustomWallpaper;
        if (pendingWp != null) {
            this.pendingCustomWallpaper = null;
            vitaLauncherRenderer.uploadCustomWallpaperBitmap(pendingWp);
            pendingWp.recycle();
            recomputeGpuVramKb();
        }

        int wpMode = this.wallpaperMode;
        boolean useSystemWp = (wpMode == WALLPAPER_SYSTEM);
        boolean useCustomWp = (wpMode == WALLPAPER_CUSTOM_PHOTO && vitaLauncherRenderer.hasCustomWallpaper());

        if (useSystemWp) {
            GLES20.glClearColor(0f, 0f, 0f, 0f);
        } else {
            GLES20.glClearColor(0.042f, 0.030f, 0.155f, 1.0f);
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

        frameDrawCalls = 0;
        if (useCustomWp) {
            vitaLauncherRenderer.drawCustomWallpaperBackdrop(waveTiltX, waveTiltY);
            frameDrawCalls++;
        }

        // Smooth cubic ease-out 3D camera transition when entering/returning to Launcher
        if (modeTrans < 1.0f) {
            modeTrans = Math.min(1.0f, modeTrans + dt * 3.4f);
        }
        float invT = 1.0f - modeTrans;
        float ease = 1.0f - invT * invT * invT;
        float camZoomZ = cameraZ * (1.14f - 0.14f * ease);

        // Live 3D perspective camera orbit from gyro tilt (subtle & crisp so 3D depth pops while hitboxes stay dead-on!)
        float eyeX = Math.max(-0.38f, Math.min(0.38f, waveTiltX * 0.44f));
        float eyeY = Math.max(-0.24f, Math.min(0.24f, -waveTiltY * 0.26f));
        Matrix.setLookAtM(liveViewMatrix, 0,
                eyeX, eyeY, camZoomZ,
                0f, 0f, -0.35f,
                0f, 1f, 0f);
        Matrix.multiplyMM(liveVpMatrix, 0, projMatrix, 0, liveViewMatrix, 0);
        vitaLauncherRenderer.updateLiveCamera(liveVpMatrix, eyeX, eyeY, camZoomZ);

        // Pass 1 (Opaque Early-Z): 3D PS Vita jewel app orbs + Settings orb + Glass Tube marble + Orbit/Theme jewels
        frameDrawCalls += vitaLauncherRenderer.drawLauncherOrbsPass(launcherWorld, waveTiltX, waveTiltY, curTheme, waveTimeSec);

        // Pass 2 (Depth GL_LEQUAL behind orbs): Native-res FP16 PS Vita silk wave + optional twinkling bokeh motes
        if (!useSystemWp && !useCustomWp) {
            drawVitaBackground();
            if (showSparkles) {
                vitaLauncherRenderer.drawSparkles(waveTimeSec, launcherWorld.waveParallaxX, curTheme);
                frameDrawCalls++;
            }
        }

        // Pass 3 (True 3D Beveled Chrome, Crystal Glass Tube, 3D Orbit Rings, 3D Settings Deck & 3D-Projected Labels)
        frameDrawCalls += vitaLauncherRenderer.drawLauncherChromeAndLabels(launcherWorld, waveTimeSec, curTheme);

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);

        boolean active = !launcherWorld.isIdleSettled()
                || iconAtlas.hasPendingUploads()
                || uploaded > 0
                || modeTrans < 0.999f
                || isThemeTransitioning();
        // Authentic PS Vita 60Hz active launcher pacing (never pins Tensor GPU to 120Hz for simple UI glides!)
        if (frameListener != null) {
            frameListener.onFrameRendered(active, false, null);
        }
    }

    private void drawPoolModeFrame(float dt) {
        ensurePoolResources();
        if (gestureController != null) {
            gestureController.onFrame(SystemClock.uptimeMillis());
        }
        int uploaded = iconAtlas.uploadPendingBatchOnGlThread(2);
        updateThemeColorsSmooth(dt);
        syncActiveEnvironmentToLauncher();

        poolPhysics.step(dt);

        // Dispatch Pool audio & HD haptics cleanly
        if (poolPhysics.frameCueStrike > 0.01f) {
            poolSoundEngine.playCueStrike(poolPhysics.frameCueStrike);
            poolPhysics.frameCueStrike = 0f;
        }
        if (poolPhysics.frameClackSpeed > 0.22f) {
            poolSoundEngine.playClack(poolPhysics.frameClackSpeed);
            if (haptics != null) {
                haptics.onPhysicsFrame(0f, 0, poolPhysics.frameClackSpeed, 0, 0f, false);
            }
        }
        if (poolPhysics.frameCushionSpeed > 0.22f) {
            poolSoundEngine.playCushion(poolPhysics.frameCushionSpeed);
            if (haptics != null) {
                haptics.onPhysicsFrame(poolPhysics.frameCushionSpeed, 1, 0f, 0, 0f, false);
            }
        }
        if (poolPhysics.framePocketDrop) {
            poolSoundEngine.playPocketDrop();
            if (haptics != null) {
                haptics.playUiClick(true);
            }
        }

        boolean useSystemWp = (this.wallpaperMode == WALLPAPER_SYSTEM);
        boolean useCustomWp = (this.wallpaperMode == WALLPAPER_CUSTOM_PHOTO && vitaLauncherRenderer.hasCustomWallpaper());
        if (useSystemWp) {
            GLES20.glClearColor(0f, 0f, 0f, 0f);
        } else {
            GLES20.glClearColor(0.042f, 0.030f, 0.155f, 1.0f);
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

        frameDrawCalls = 0;
        if (useCustomWp) {
            vitaLauncherRenderer.drawCustomWallpaperBackdrop(waveTiltX, waveTiltY);
            frameDrawCalls++;
        }

        // Fluid 3D camera swoop + continuous Home-orb-to-Pool-ball morph (ZERO icons disappearing!)
        if (modeTrans < 1.0f) {
            modeTrans = Math.min(1.0f, modeTrans + dt * 2.2f);
        }
        if (poolMorphProgress < 1.0f) {
            poolMorphProgress = Math.min(1.0f, poolMorphProgress + dt * 1.95f);
        }
        float pInv = 1.0f - modeTrans;
        float pEase = 1.0f - pInv * pInv * pInv;
        float poolEyeX = Math.max(-0.35f, Math.min(0.35f, waveTiltX * 0.28f));
        float poolEyeY = (viewportAspect >= 1.0f ? -1.55f : -1.78f) * pEase;
        float targetZ = (viewportAspect >= 1.0f) ? (cameraZ * 1.18f) : (cameraZ * 0.98f);
        float poolEyeZ = cameraZ + (targetZ - cameraZ) * pEase;
        Matrix.setLookAtM(liveViewMatrix, 0,
                poolEyeX, poolEyeY, poolEyeZ,
                0f, 0.04f * pEase, 0f,
                0f, 1f, 0f);
        Matrix.multiplyMM(liveVpMatrix, 0, projMatrix, 0, liveViewMatrix, 0);
        vitaLauncherRenderer.updateLiveCamera(liveVpMatrix, poolEyeX, poolEyeY, poolEyeZ);

        frameDrawCalls += poolTableMesh.drawPoolScene(
                poolPhysics, vitaLauncherRenderer, vitaLauncherRenderer.chromeMesh,
                iconAtlas, liveVpMatrix, poolEyeX, poolEyeY, poolEyeZ, curTheme,
                poolMorphProgress, poolMorphStartPosR
        );
        if (!useSystemWp && !useCustomWp) {
            drawVitaBackground();
        }

        // Restore straight-on perspective for floating 3D Pool HUD capsules & 3D Glass Power Tube
        vitaLauncherRenderer.updateLiveCamera(vpMatrix, 0f, 0f, cameraZ);
        vitaLauncherRenderer.drawPoolHudGooeyAndLabels(
                poolPhysics.powerPull,
                !poolPhysics.areAllBallsStopped(),
                poolPhysics.getShots(),
                poolPhysics.isCleared(),
                poolPhysics.statusBanner,
                poolPhysics.gameState,
                launcherWorld.topInsetNorm,
                curTheme
        );
        frameDrawCalls += 2;

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDepthMask(true);

        boolean ballsMoving = !poolPhysics.areAllBallsStopped()
                || poolPhysics.cueStrikeAnim > 0.02f
                || poolPhysics.impactFlashTimer > 0.02f;
        boolean aiming = (gestureController != null && gestureController.isPoolAiming());
        if (frameListener != null) {
            frameListener.onFrameRendered(true, ballsMoving || aiming || poolPhysics.powerPull > 0.01f, null);
        }
    }

    /**
     * Temporally-coherent zero-allocation insertion sort FRONT-TO-BACK by view-space depth
     * (-b.z ascending = closest to camera first) for Hardware Early-Z rejection.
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

    private void drawVitaBackground() {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        // Single-pass native-res FP16 PS3 XMB / PS Vita silk wave (Early-Z skips sphere pixels, zero FBO flush!)
        vitaBgShader.use();
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.getWaveTextureId());
        GLES20.glUniform1f(uVitaBgTime, waveTimeSec);
        GLES20.glUniform1f(uVitaBgAspect, viewportAspect);
        GLES20.glUniform2f(uVitaBgTilt, waveTiltX, waveTiltY);
        GLES20.glUniform3f(uVitaBgSkyBot, curTheme[0], curTheme[1], curTheme[2]);
        GLES20.glUniform3f(uVitaBgSkyMid, curTheme[3], curTheme[4], curTheme[5]);
        GLES20.glUniform3f(uVitaBgSkyTop, curTheme[6], curTheme[7], curTheme[8]);
        GLES20.glUniform3f(uVitaBgBloomCol, curTheme[9], curTheme[10], curTheme[11]);
        GLES20.glUniform3f(uVitaBgWaveDeep, curTheme[12], curTheme[13], curTheme[14]);
        GLES20.glUniform3f(uVitaBgWaveBody, curTheme[15], curTheme[16], curTheme[17]);
        GLES20.glUniform3f(uVitaBgWaveEdge, curTheme[18], curTheme[19], curTheme[20]);
        vitaWaveMesh.drawFullscreenQuad(aVitaBgPos);
        frameDrawCalls++;

        // Enable standard alpha blend for Pass 3 (translucent glass chamber, shadows, frame edges)
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void drawFastChamberWalls() {
        chamberFastShader.use();
        GLES20.glUniform3f(uChFastGlassTint, curTheme[21], curTheme[22], curTheme[23]);
        glassBoxMesh.drawLitWalls(aChFastPos, aChFastNorm);
        frameDrawCalls++;
    }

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
        int swarmFloorCap = 48;
        float invLy = 1.0f / Math.max(0.25f, lightDirY);
        float maxFloorH = isSwarm ? (halfH * 0.42f) : (halfH * 2.10f);

        for (int i = 0; i < count; i++) {
            if (isSwarm && planeEmitted >= swarmFloorCap) break;
            Body3D b = world.getBody(i);
            float h = b.y + halfH;
            if (h > maxFloorH) continue;

            if (!isSwarm && h < b.radius * 2.2f) {
                float prox = 1.0f - (h / (b.radius * 2.2f));
                float aoRadius = b.radius * (1.05f + (1.0f - prox) * 0.30f);
                int p = batch * 4;
                shadowData[p]     = b.x;
                shadowData[p + 1] = b.z;
                shadowData[p + 2] = aoRadius;
                shadowData[p + 3] = 0.42f * prox * prox;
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

            float opacity = (isSwarm ? 0.44f : 0.54f) / (1.0f + t * 0.45f);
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
        int swarmBackCap = 36;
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

            float opacity = (isSwarm ? 0.32f : 0.40f) / (1.0f + t * 0.48f);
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

        // 3. Right-wall projected soft shadows in Hero mode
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

                float opacity = 0.36f / (1.0f + t * 0.48f);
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

    private void bucketBodiesByMaterial(int count) {
        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            matBucketCounts[m] = 0;
        }
        for (int i = 0; i < count; i++) {
            int bodyIdx = sortedIndices[i];
            int mat = world.getBody(bodyIdx).materialIndex % TextureManager.MATERIAL_COUNT;
            int slot = matBucketCounts[mat]++;
            matBuckets[mat][slot] = bodyIdx;
        }
    }

    /**
     * HYPER-SWARM TIER (100-200 balls): Material-bucketed L0-safe (<64 uniform vec4s) opaque Early-Z
     * with per-material trilinear-mipmapped textures!
     */
    private void drawSwarmSpheresOpaque(int count) {
        ensureSwarmResources();
        bucketBodiesByMaterial(count);

        sphereSwarmShader.use();
        GLES20.glUniform3f(
                uSwarmThemeAmbient,
                0.28f + curTheme[15] * 0.72f,
                0.28f + curTheme[16] * 0.72f,
                0.28f + curTheme[17] * 0.72f
        );
        swarmSphereBatch.bind(aSwarmNormal, aSwarmTexCoord, aSwarmInst);

        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            int matCount = matBucketCounts[m];
            if (matCount == 0) continue;

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.getMaterialTextureId(m));
            GLES20.glUniform4f(
                    uSwarmMatSpecDiff,
                    SWARM_SPEC_STRENGTH[m],
                    SWARM_DIFF_SCALE[m],
                    SWARM_GLOSS_MIX[m],
                    0f
            );
            GLES20.glUniform3f(uSwarmSpecColor, SWARM_SPEC_R[m], SWARM_SPEC_G[m], SWARM_SPEC_B[m]);

            int[] bucket = matBuckets[m];
            int offset = 0;
            while (offset < matCount) {
                int batch = Math.min(ShaderProgram.SPHERE_BATCH_MAX, matCount - offset);
                float grabbedSlot = packBucketUniforms(bucket, offset, batch);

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

    /**
     * Renders ALL 1..64+ 3D Physics Box spheres as crisp rolling 3D App Icon Orbs in batched GPU calls!
     */
    private void drawAllSandboxAppOrbs(int count) {
        int totalInstalled = launcherWorld.getTotalAppCount();
        int visCount = launcherWorld.visibleOrbCount;
        vitaLauncherRenderer.updateLiveCamera(vpMatrix, 0f, 0f, cameraZ);
        int offset = 0;
        while (offset < count) {
            int batch = Math.min(ShaderProgram.VITA_ORB_BATCH_MAX, count - offset);
            for (int i = 0; i < batch; i++) {
                int bodyIdx = sortedIndices[offset + i];
                Body3D b = world.getBody(bodyIdx);
                int slot = (visCount > 0 && count <= visCount)
                        ? launcherWorld.orbAtlasSlot[bodyIdx % visCount]
                        : (totalInstalled > 0 ? launcherWorld.getAppAtlasSlot(bodyIdx % totalInstalled) : bodyIdx);
                int argb = iconAtlas.getDominantColorArgb(slot);
                int p = i * 4;
                sandboxOrbPosR[p] = b.x; sandboxOrbPosR[p + 1] = b.y; sandboxOrbPosR[p + 2] = b.z; sandboxOrbPosR[p + 3] = b.radius;
                AppIconAtlas.getTileUvRect(slot, sandboxUvTmp);
                sandboxOrbUv[p] = sandboxUvTmp[0]; sandboxOrbUv[p + 1] = sandboxUvTmp[1];
                sandboxOrbUv[p + 2] = sandboxUvTmp[2]; sandboxOrbUv[p + 3] = sandboxUvTmp[3];
                sandboxOrbAccent[p]     = ((argb >> 16) & 0xFF) / 255f;
                sandboxOrbAccent[p + 1] = ((argb >> 8) & 0xFF) / 255f;
                sandboxOrbAccent[p + 2] = (argb & 0xFF) / 255f;
                sandboxOrbAccent[p + 3] = (b.highlight > 0.1f) ? 2.0f : 1.0f;
                sandboxOrbQuat[p] = b.qx; sandboxOrbQuat[p + 1] = b.qy; sandboxOrbQuat[p + 2] = b.qz; sandboxOrbQuat[p + 3] = b.qw;
            }
            frameDrawCalls += vitaLauncherRenderer.drawVitaOrbBatch(
                    batch, sandboxOrbPosR, sandboxOrbUv, sandboxOrbAccent, sandboxOrbQuat,
                    waveTiltX, waveTiltY, true, curTheme
            );
            offset += batch;
        }
    }

    /**
     * HERO TIER (1..12 orbs): Material-bucketed linear GGX PBR + triplanar seamless mapping +
     * theme-harmonized studio IBL + soft sphere-on-sphere shadows!
     */
    private void drawHeroSpheresOpaque(int count, int heroOccCount) {
        // Always render 3D Physics Box spheres as REAL rolling 3D App Icon Orbs (even when Home is empty!)
        int totalInstalled = launcherWorld.getTotalAppCount();
        if ((launcherWorld.visibleOrbCount > 0 || totalInstalled > 0) && count <= ShaderProgram.VITA_ORB_BATCH_MAX) {
            vitaLauncherRenderer.updateLiveCamera(vpMatrix, 0f, 0f, cameraZ);
            int n = Math.min(count, ShaderProgram.VITA_ORB_BATCH_MAX);
            for (int i = 0; i < n; i++) {
                int bodyIdx = sortedIndices[i];
                Body3D b = world.getBody(bodyIdx);
                int slot = (launcherWorld.visibleOrbCount > 0)
                        ? launcherWorld.orbAtlasSlot[bodyIdx % launcherWorld.visibleOrbCount]
                        : launcherWorld.getAppAtlasSlot(bodyIdx % totalInstalled);
                int argb = iconAtlas.getDominantColorArgb(slot);
                int p = i * 4;
                sandboxOrbPosR[p] = b.x; sandboxOrbPosR[p + 1] = b.y; sandboxOrbPosR[p + 2] = b.z; sandboxOrbPosR[p + 3] = b.radius;
                AppIconAtlas.getTileUvRect(slot, sandboxUvTmp);
                sandboxOrbUv[p] = sandboxUvTmp[0]; sandboxOrbUv[p + 1] = sandboxUvTmp[1];
                sandboxOrbUv[p + 2] = sandboxUvTmp[2]; sandboxOrbUv[p + 3] = sandboxUvTmp[3];
                sandboxOrbAccent[p]     = ((argb >> 16) & 0xFF) / 255f;
                sandboxOrbAccent[p + 1] = ((argb >> 8) & 0xFF) / 255f;
                sandboxOrbAccent[p + 2] = (argb & 0xFF) / 255f;
                sandboxOrbAccent[p + 3] = (b.highlight > 0.1f) ? 2.0f : 1.0f;
                sandboxOrbQuat[p] = b.qx; sandboxOrbQuat[p + 1] = b.qy; sandboxOrbQuat[p + 2] = b.qz; sandboxOrbQuat[p + 3] = b.qw;
            }
            frameDrawCalls += vitaLauncherRenderer.drawVitaOrbBatch(
                    n, sandboxOrbPosR, sandboxOrbUv, sandboxOrbAccent, sandboxOrbQuat,
                    waveTiltX, waveTiltY, true, curTheme
            );
            return;
        }
        bucketBodiesByMaterial(count);

        sphereHeroShader.use();
        GLES20.glUniform4f(uHeroBoxHalfCount, world.boxHalfW, world.boxHalfH, world.boxHalfD, (float) heroOccCount);
        if (heroOccCount > 0) {
            GLES20.glUniform4fv(uHeroOccluders, heroOccCount, heroOccluders, 0);
        }

        // Derive smooth linear-space ambient & silk glow tints from the active XMB/Vita theme
        float ambR = curTheme[3] * 0.60f + curTheme[15] * 0.40f;
        float ambG = curTheme[4] * 0.60f + curTheme[16] * 0.40f;
        float ambB = curTheme[5] * 0.60f + curTheme[17] * 0.40f;
        GLES20.glUniform3f(uHeroThemeAmbient, ambR, ambG, ambB);

        float glowR = curTheme[15] * 0.48f + curTheme[18] * 0.52f;
        float glowG = curTheme[16] * 0.48f + curTheme[19] * 0.52f;
        float glowB = curTheme[17] * 0.48f + curTheme[20] * 0.52f;
        GLES20.glUniform3f(uHeroThemeGlow, glowR, glowG, glowB);

        heroSphereBatch.bind(aHeroNormal, aHeroTexCoord, aHeroInst);

        for (int m = 0; m < TextureManager.MATERIAL_COUNT; m++) {
            int matCount = matBucketCounts[m];
            if (matCount == 0) continue;

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.getMaterialTextureId(m));
            GLES20.glUniform4f(
                    uHeroMatPbr,
                    TextureManager.ROUGHNESS[m],
                    TextureManager.METALLIC[m],
                    TextureManager.ROUGH_VAR[m],
                    TextureManager.TILE_SCALE[m]
            );
            GLES20.glUniform1f(uHeroUseTriplanar, TextureManager.USE_TRIPLANAR[m]);

            int batch = Math.min(ShaderProgram.HERO_BATCH_MAX, matCount);
            float grabbedSlot = packBucketUniforms(matBuckets[m], 0, batch);

            GLES20.glUniform1f(uHeroGrabbedSlot, grabbedSlot);
            GLES20.glUniform4fv(uHeroBatchPosR, batch, batchPosR, 0);
            GLES20.glUniform4fv(uHeroBatchQuat, batch, batchQuat, 0);
            heroSphereBatch.drawBatch(batch);
            frameDrawCalls++;
        }

        heroSphereBatch.unbind(aHeroNormal, aHeroTexCoord, aHeroInst);
    }

    private float packBucketUniforms(int[] bucket, int offset, int batch) {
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
