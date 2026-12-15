package com.example.engine;

import android.opengl.GLES20;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Authentic Tournament-Grade 3D Pool Table Renderer (Pure-Java OpenGL ES 2.0):
 * - Rich Simonis tournament emerald cloth with baulk head-string, kitchen "D" semicircle, spots & rack triangle
 * - Tapered 45-deg / 15-deg angled vulcanized rubber cushions feeding cleanly into all 6 pocket jaws
 * - Deep 3D recessed cylindrical pocket drop wells with dark stitched-leather collars & curved brass corner castings
 * - Stepped rosewood-mahogany cabinet apron, crown molding rails, inlaid pearl diamond sights, & brass-trimmed ball-return rack
 * - Grounded felt ball contact shadows + red pro-cup dots on rolling cue ball
 * - 12-sided lathe-turned spliced maple-and-ebony 3D cue stick with cast felt shadow & dashed aim guide
 */
public final class PoolTableMesh {

    private static final int FLOATS_PER_VERT = 10; // px, py, pz, nx, ny, nz, r, g, b, matTag
    private static final int MAX_TABLE_TRIS = 2800;
    private static final int MAX_CUE_TRIS = 180;
    private static final int MAX_AIM_VERTS = 160;

    private ShaderProgram tableShader;
    private ShaderProgram lineShader;

    private int uVp, uModel, uCam, uPlayHalf;
    private int aPos, aNormal, aColor;
    private int uLineMvp, uLineColor, aLinePos;

    private int tableVbo = 0;
    private int tableVertCount = 0;
    private int cueVbo = 0;
    private int cueVertCount = 0;
    private int aimLineVbo = 0;
    private int cachedAimVertCount = 0;
    private float lastAimAngle = Float.NaN, lastAimCueX = Float.NaN, lastAimCueY = Float.NaN;
    private float builtHalfW = -1f, builtHalfH = -1f;

    private final float[] tableScratch = new float[MAX_TABLE_TRIS * 3 * FLOATS_PER_VERT];
    private final float[] cueScratch = new float[MAX_CUE_TRIS * 3 * FLOATS_PER_VERT];
    private final FloatBuffer cueBuf;

    private final float[] aimLineScratch = new float[MAX_AIM_VERTS * 3];
    private final FloatBuffer aimLineBuf;
    private final float[] aimGuideOut = new float[7];

    private final float[] ballPosR = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballUvRect = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballAccentAlpha = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballQuat = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] uvTmp = new float[4];
    private final float[] tableModelMat = new float[16];
    private final float[] cueModelMat = new float[16];
    private final float[] tableVpMat = new float[16];

    private int buildCursor = 0;

    public PoolTableMesh() {
        cueBuf = ByteBuffer.allocateDirect(cueScratch.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        aimLineBuf = ByteBuffer.allocateDirect(aimLineScratch.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    public void onSurfaceCreated(ShaderProgram sharedLineShader) {
        this.lineShader = sharedLineShader;
        tableShader = ShaderProgram.compile(
                ShaderProgram.POOL_TABLE_VERTEX_SHADER,
                ShaderProgram.POOL_TABLE_FRAGMENT_SHADER
        );
        uVp = tableShader.getUniform("uVpMatrix");
        uModel = tableShader.getUniform("uModelMatrix");
        uCam = tableShader.getUniform("uCameraPos");
        uPlayHalf = tableShader.getUniform("uPlayHalf");
        aPos = tableShader.getAttrib("aPos");
        aNormal = tableShader.getAttrib("aNormal");
        aColor = tableShader.getAttrib("aColor");

        uLineMvp = lineShader.getUniform("uMvpMatrix");
        uLineColor = lineShader.getUniform("uColor");
        aLinePos = lineShader.getAttrib("aPosition");

        int[] b = new int[3];
        GLES20.glGenBuffers(3, b, 0);
        tableVbo = b[0];
        cueVbo = b[1];
        aimLineVbo = b[2];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, aimLineVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, MAX_AIM_VERTS * 3 * 4, null, GLES20.GL_DYNAMIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        builtHalfW = -1f;
        lastAimAngle = Float.NaN;
    }

    public int getGpuBytes() {
        return (tableVertCount + cueVertCount) * FLOATS_PER_VERT * 4 + MAX_AIM_VERTS * 3 * 4;
    }

    public void ensureGeometryBuilt(PoolPhysics3D pool) {
        if (Math.abs(builtHalfW - pool.playHalfW) < 0.002f
                && Math.abs(builtHalfH - pool.playHalfH) < 0.002f) {
            return;
        }
        builtHalfW = pool.playHalfW;
        builtHalfH = pool.playHalfH;
        buildCursor = 0;

        float hw = pool.playHalfW;
        float hh = pool.playHalfH;
        float r = pool.ballRadius;
        float cushW = r * 0.82f;
        float railW = r * 1.65f;
        float cushH = r * 1.16f;
        float railH = r * 1.54f;
        float cornerJaw = r * 2.08f;
        float sideJaw = r * 1.72f;
        float outW = hw + cushW + railW;
        float outBot = -hh - cushW - railW;
        float outTop = hh + cushW + railW * 2.15f;
        float skirtZ = -r * 4.4f;

        // 1. Tournament Simonis emerald-green slate bed (z = 0)
        addQuad(tableScratch,
                -hw - cushW * 0.85f, -hh - cushW * 0.85f, 0f,
                 hw + cushW * 0.85f, -hh - cushW * 0.85f, 0f,
                 hw + cushW * 0.85f,  hh + cushW * 0.85f, 0f,
                -hw - cushW * 0.85f,  hh + cushW * 0.85f, 0f,
                0f, 0f, 1f, 0.04f, 0.44f, 0.25f, 0.05f);

        // Crisp white regulation markings: head-string baulk line, "D" kitchen arc, center/head/foot spots
        float hsY = pool.headSpotY;
        addQuad(tableScratch,
                -hw + r * 0.10f, hsY - 0.0055f, 0.002f,
                 hw - r * 0.10f, hsY - 0.0055f, 0.002f,
                 hw - r * 0.10f, hsY + 0.0055f, 0.002f,
                -hw + r * 0.10f, hsY + 0.0055f, 0.002f,
                0f, 0f, 1f, 0.78f, 0.94f, 0.84f, 0.95f);

        float dRad = hw * 0.34f;
        float dThick = 0.0065f;
        for (int k = 0; k < 18; k++) {
            float a0 = (float) (-Math.PI + (Math.PI * k / 18.0));
            float a1 = (float) (-Math.PI + (Math.PI * (k + 1) / 18.0));
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            addQuad(tableScratch,
                    c0 * (dRad - dThick), hsY + s0 * (dRad - dThick), 0.002f,
                    c0 * (dRad + dThick), hsY + s0 * (dRad + dThick), 0.002f,
                    c1 * (dRad + dThick), hsY + s1 * (dRad + dThick), 0.002f,
                    c1 * (dRad - dThick), hsY + s1 * (dRad - dThick), 0.002f,
                    0f, 0f, 1f, 0.78f, 0.94f, 0.84f, 0.95f);
        }
        addDisc(tableScratch, 0f, 0f, 0.003f, r * 0.13f, 10, 0.94f, 0.97f, 0.92f, 0.95f);
        addDisc(tableScratch, 0f, hsY, 0.003f, r * 0.13f, 10, 0.94f, 0.97f, 0.92f, 0.95f);
        addDisc(tableScratch, 0f, hh * 0.28f, 0.003f, r * 0.18f, 10, 0.94f, 0.97f, 0.92f, 0.95f);

        // 2. Real Tapered 3D Angled K-66 Rubber Cushions stopping cleanly at all 6 open pocket jaws
        float jawTaper = r * 0.72f;
        addTaperedVertCushion(-hw - cushW, -hw, -hh + cornerJaw, -sideJaw, cushH, jawTaper, r * 0.36f, true);
        addTaperedVertCushion(-hw - cushW, -hw, sideJaw, hh - cornerJaw, cushH, r * 0.36f, jawTaper, true);
        addTaperedVertCushion(hw, hw + cushW, -hh + cornerJaw, -sideJaw, cushH, jawTaper, r * 0.36f, false);
        addTaperedVertCushion(hw, hw + cushW, sideJaw, hh - cornerJaw, cushH, r * 0.36f, jawTaper, false);
        addTaperedHorizCushion(-hw + cornerJaw, hw - cornerJaw, -hh - cushW, -hh, cushH, jawTaper, jawTaper, true);
        addTaperedHorizCushion(-hw + cornerJaw, hw - cornerJaw, hh, hh + cushW, cushH, jawTaper, jawTaper, false);

        // 3. Solid 3D Rosewood-Mahogany Table Cabinet Apron + Brushed Brass Trim Band + 4 Sculpted Table Legs!
        addQuad(tableScratch, -outW, outBot, skirtZ, outW, outBot, skirtZ, outW, outBot, 0f, -outW, outBot, 0f,
                0f, -0.96f, 0.25f, 0.22f, 0.08f, 0.04f, 0.35f);
        addQuad(tableScratch, -outW, outBot, skirtZ, -outW, outBot, 0f, -outW, outTop, 0f, -outW, outTop, skirtZ,
                -0.96f, 0f, 0.25f, 0.18f, 0.06f, 0.04f, 0.35f);
        addQuad(tableScratch, outW, outBot, 0f, outW, outBot, skirtZ, outW, outTop, skirtZ, outW, outTop, 0f,
                0.96f, 0f, 0.25f, 0.22f, 0.08f, 0.05f, 0.35f);
        addQuad(tableScratch, -outW, outTop, 0f, outW, outTop, 0f, outW, outTop, skirtZ, -outW, outTop, skirtZ,
                0f, 0.96f, 0.25f, 0.22f, 0.08f, 0.05f, 0.35f);
        // Brushed brass bottom cabinet molding band
        addQuad(tableScratch, -outW - 0.01f, outBot - 0.01f, skirtZ, outW + 0.01f, outBot - 0.01f, skirtZ,
                outW + 0.01f, outBot - 0.01f, skirtZ + r * 0.48f, -outW - 0.01f, outBot - 0.01f, skirtZ + r * 0.48f,
                0f, -1f, 0.2f, 0.80f, 0.65f, 0.32f, 0.72f);

        // 4 Sculpted Tapered Rosewood Pedestal Legs beneath the cabinet corners!
        float legInX = outW - r * 2.1f;
        float legBotY = outBot + r * 2.0f;
        float legTopY = outTop - r * 2.2f;
        addTableLeg(-legInX, legBotY, skirtZ, r * 1.15f, r * 6.8f);
        addTableLeg( legInX, legBotY, skirtZ, r * 1.15f, r * 6.8f);
        addTableLeg(-legInX, legTopY, skirtZ, r * 1.15f, r * 6.8f);
        addTableLeg( legInX, legTopY, skirtZ, r * 1.15f, r * 6.8f);

        // 4. REAL SPLIT CROWNED ROSEWOOD RAILS (6 separate beams stopping cleanly at every open pocket mouth!)
        float railCornerCut = r * 1.85f;
        float railSideCut = r * 1.48f;
        float railBev = r * 0.20f;
        // Left rails (bottom half + top half -> wide open side pocket & corner pockets!)
        addCrownRail(-outW, -hw - cushW, -hh + railCornerCut, -railSideCut, railH, railBev);
        addCrownRail(-outW, -hw - cushW,  railSideCut, hh - railCornerCut, railH, railBev);
        // Right rails (bottom half + top half)
        addCrownRail(hw + cushW, outW, -hh + railCornerCut, -railSideCut, railH, railBev);
        addCrownRail(hw + cushW, outW,  railSideCut, hh - railCornerCut, railH, railBev);
        // Bottom & Top end rails (stopping cleanly at corner pocket mouths!)
        addCrownRail(-hw + railCornerCut, hw - railCornerCut, outBot, -hh - cushW, railH, railBev);
        addCrownRail(-hw + railCornerCut, hw - railCornerCut, hh + cushW, outTop, railH, railBev);

        // 5. Recessed Dark-Felt Ball-Return Channel along Top Apron with Brass Trim Lips
        float trayY0 = hh + cushW + railW * 0.56f;
        float trayY1 = outTop - railW * 0.32f;
        float trayX = hw - railCornerCut - r * 0.15f;
        addQuad(tableScratch,
                -trayX, trayY0, railH + 0.006f,
                 trayX, trayY0, railH + 0.006f,
                 trayX, trayY1, railH + 0.006f,
                -trayX, trayY1, railH + 0.006f,
                0f, 0f, 1f, 0.05f, 0.03f, 0.02f, 0.35f);
        addQuad(tableScratch,
                -trayX, trayY0 - 0.016f, railH + 0.012f,
                 trayX, trayY0 - 0.016f, railH + 0.012f,
                 trayX, trayY0, railH + 0.012f,
                -trayX, trayY0, railH + 0.012f,
                0f, 0f, 1f, 0.86f, 0.70f, 0.32f, 0.72f);
        addQuad(tableScratch,
                -trayX, trayY1, railH + 0.012f,
                 trayX, trayY1, railH + 0.012f,
                 trayX, trayY1 + 0.016f, railH + 0.012f,
                -trayX, trayY1 + 0.016f, railH + 0.012f,
                0f, 0f, 1f, 0.86f, 0.70f, 0.32f, 0.72f);

        // 6. 18 Inlaid Mother-of-Pearl Tournament Diamond Sights
        float midRailX = hw + cushW + railW * 0.50f;
        float dSz = r * 0.21f;
        for (int k = 1; k <= 3; k++) {
            float yPos = (hh * 0.25f) * k;
            addDiamond(-midRailX,  yPos, railH + 0.012f, dSz);
            addDiamond(-midRailX, -yPos, railH + 0.012f, dSz);
            addDiamond( midRailX,  yPos, railH + 0.012f, dSz);
            addDiamond( midRailX, -yPos, railH + 0.012f, dSz);
        }
        float midBotY = -hh - cushW - railW * 0.50f;
        float midTopY =  hh + cushW + railW * 0.26f;
        for (int k = -1; k <= 1; k++) {
            addDiamond(k * hw * 0.5f, midBotY, railH + 0.012f, dSz);
            addDiamond(k * hw * 0.5f, midTopY, railH + 0.012f, dSz);
        }

        // 7. REAL OPEN CARVED POCKETS: deep pitch-black drop shafts + outer curved brass/leather pocket castings!
        // Pocket order in PoolPhysics3D: 0=TL, 1=TR, 2=ML, 3=MR, 4=BL, 5=BR
        float[] outerStartDeg = new float[]{  25f, -65f,  95f, -85f, 115f, 205f };
        float[] outerSweepDeg = new float[]{ 220f, 220f, 170f, 170f, 220f, 220f };
        for (int p = 0; p < PoolPhysics3D.POCKET_COUNT; p++) {
            boolean isSide = (p == 2 || p == 3);
            float px = pool.pocketX[p] + (p == 0 || p == 4 ? -r * 0.22f : (p == 1 || p == 5 ? r * 0.22f : (p == 2 ? -r * 0.45f : r * 0.45f)));
            float py = pool.pocketY[p] + (p == 0 || p == 1 ? r * 0.22f : (p == 4 || p == 5 ? -r * 0.22f : 0f));
            float holeR = isSide ? (r * 1.48f) : (r * 1.72f);

            // Pitch-black recessed pocket drop abyss (visible right through the open rails!)
            addPocketWellCylinder(px, py, holeR, 0.014f, -r * 3.4f, 16);
            addDisc(tableScratch, px, py, 0.012f, holeR, 16, 0.01f, 0.01f, 0.02f, 0.05f);

            // Stitched dark-leather inner drop-pocket liner wrapping ONLY the outer rim (mouth stays wide open!)
            addArcRing3D(px, py, 0.015f, railH + 0.036f, holeR * 0.96f, holeR * 1.18f,
                    outerStartDeg[p], outerSweepDeg[p], 14, 0.09f, 0.06f, 0.04f, 0.35f);
            // Brushed Brunswick-style brass corner/side casting plate wrapping the outside of the pocket!
            addArcRing3D(px, py, railH * 0.65f, railH + 0.042f, holeR * 1.14f, holeR * 1.56f,
                    outerStartDeg[p] - 8f, outerSweepDeg[p] + 16f, 14, 0.86f, 0.72f, 0.36f, 0.72f);
        }

        tableVertCount = buildCursor / FLOATS_PER_VERT;
        FloatBuffer fb = ByteBuffer.allocateDirect(buildCursor * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(tableScratch, 0, buildCursor).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, tableVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, buildCursor * 4, fb, GLES20.GL_STATIC_DRAW);

        // Pre-build static GPU VBO for the 3D Cue Stick ONCE (zero per-frame CPU trig or Vulkan buffer staging!)
        buildStaticCueStickVbo(r);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    private void buildStaticCueStickVbo(float r) {
        buildCursor = 0;
        float[] dists = new float[]{
                0f, r * 0.32f, r * 0.72f, r * 6.80f, r * 7.25f, r * 11.4f, r * 14.5f
        };
        float[] radii = new float[]{ r * 0.18f, r * 0.20f, r * 0.22f, r * 0.34f, r * 0.35f, r * 0.44f, r * 0.49f };
        float[] zLift = new float[]{ r * 1.05f, r * 1.08f, r * 1.12f, r * 1.48f, r * 1.51f, r * 1.82f, r * 2.08f };
        float[][] cols = new float[][]{
                {0.15f, 0.48f, 0.82f, 0.95f}, // blue Master chalk tip
                {0.96f, 0.94f, 0.88f, 0.95f}, // ivory ferrule
                {0.93f, 0.82f, 0.62f, 0.35f}, // hard-rock maple shaft
                {0.85f, 0.70f, 0.34f, 0.72f}, // brass joint collar
                {0.10f, 0.09f, 0.10f, 0.05f}, // black Irish linen grip wrap
                {0.24f, 0.09f, 0.06f, 0.35f}  // spliced rosewood/ebony butt
        };
        int segs = 10;
        for (int s = 0; s < 6; s++) {
            float x0 = -dists[s], x1 = -dists[s + 1];
            float r0 = radii[s], r1 = radii[s + 1];
            float z0 = zLift[s], z1 = zLift[s + 1];
            float[] c = cols[s];
            for (int k = 0; k < segs; k++) {
                float a0 = (float) (k * Math.PI * 2.0 / segs);
                float a1 = (float) ((k + 1) * Math.PI * 2.0 / segs);
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                float mny = (c0 + c1) * 0.5f, mnz = (s0 + s1) * 0.5f;
                addQuad(cueScratch,
                        x0, c0 * r0, z0 + s0 * r0,
                        x1, c0 * r1, z1 + s0 * r1,
                        x1, c1 * r1, z1 + s1 * r1,
                        x0, c1 * r0, z0 + s1 * r0,
                        0f, mny, mnz, c[0], c[1], c[2], c[3]);
            }
        }
        cueVertCount = buildCursor / FLOATS_PER_VERT;
        cueBuf.position(0);
        cueBuf.put(cueScratch, 0, buildCursor).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cueVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, buildCursor * 4, cueBuf, GLES20.GL_STATIC_DRAW);
    }

    public int drawPoolScene(
            PoolPhysics3D pool,
            VitaLauncherRenderer launcherRenderer,
            Vita3DChromeMesh chromeMesh,
            AppIconAtlas iconAtlas,
            float[] vpMatrix,
            float camX,
            float camY,
            float cameraZ,
            float[] curTheme,
            float morphProgress,
            float[] morphStartPosR
    ) {
        ensureGeometryBuilt(pool);
        int drawCalls = 0;
        float mp = Math.max(0f, Math.min(1f, morphProgress));
        // Smooth ease-in-out curve for Home-icon-to-Pool-ball flight!
        float ease = mp * mp * (3.0f - 2.0f * mp);
        float tableDropZ = -(1.0f - ease) * 3.6f;

        Matrix.setIdentityM(tableModelMat, 0);
        Matrix.translateM(tableModelMat, 0, 0f, 0f, tableDropZ);
        Matrix.multiplyMM(tableVpMat, 0, vpMatrix, 0, tableModelMat, 0);

        // 1. Tournament 3D Pool Table rising smoothly beneath the flying icons!
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        tableShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, tableModelMat, 0);
        GLES20.glUniform3f(uCam, camX, camY, cameraZ);
        GLES20.glUniform2f(uPlayHalf, pool.playHalfW, pool.playHalfH);

        int stride = FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, tableVbo);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 3 * 4);
        GLES20.glEnableVertexAttribArray(aColor);
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, 6 * 4);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, tableVertCount);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glDisableVertexAttribArray(aColor);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        drawCalls++;

        // 1B. Soft grounded contact shadows on the emerald felt fading in as balls touch down!
        if (chromeMesh != null && ease > 0.25f) {
            float shAlpha = 0.56f * ((ease - 0.25f) / 0.75f);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDepthMask(false);
            chromeMesh.beginFrame(tableVpMat, camX, camY, cameraZ, curTheme, null);
            float shR = pool.ballRadius * 1.24f;
            if (!pool.isCueBallScratched()) {
                chromeMesh.drawDropShadow(pool.cueBall.x + 0.022f, pool.cueBall.y - 0.028f, 0.006f, shR, shR, shAlpha);
            }
            for (int i = 0; i < pool.getObjectBallCount(); i++) {
                if (pool.isObjectBallPotted(i)) continue;
                Body3D b = pool.getObjectBall(i);
                chromeMesh.drawDropShadow(b.x + 0.022f, b.y - 0.028f, 0.006f, shR, shR, shAlpha);
            }
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
            drawCalls++;
        }

        // 2. Seamless Home->Pool Ball Flight: icons fly directly from Home positions into the 3D rack!
        int bCount = 0;
        if (!pool.isCueBallScratched() && ease > 0.05f) {
            Body3D cue = pool.cueBall;
            packPoolBallMorphed(bCount++,
                    cue.x, cue.y - (1.0f - ease) * 0.9f, cue.z + (1.0f - ease) * 1.8f, cue.radius * (0.4f + 0.6f * ease),
                    cue.qx, cue.qy, cue.qz, cue.qw, -1, 0xFFF7F5EE, 1.0f);
        }
        int objN = pool.getObjectBallCount();
        float arcLift = (float) Math.sin(ease * Math.PI) * 0.48f;
        for (int i = 0; i < objN && bCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
            if (pool.isObjectBallPotted(i)) continue;
            Body3D b = pool.getObjectBall(i);
            int slot = pool.getObjectAtlasSlot(i);
            int rgb = (iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF2888FF;
            if (morphStartPosR != null && mp < 0.999f && i * 4 + 3 < morphStartPosR.length) {
                int sp = i * 4;
                float mx = morphStartPosR[sp]     + (b.x - morphStartPosR[sp]) * ease;
                float my = morphStartPosR[sp + 1] + (b.y - morphStartPosR[sp + 1]) * ease;
                float mz = morphStartPosR[sp + 2] + (b.z - morphStartPosR[sp + 2]) * ease + arcLift;
                float mr = morphStartPosR[sp + 3] + (b.radius - morphStartPosR[sp + 3]) * ease;
                packPoolBallMorphed(bCount++, mx, my, mz, mr, b.qx, b.qy, b.qz, b.qw, slot, rgb, 1.0f);
            } else {
                packPoolBall(bCount++, b, slot, rgb, 1.0f);
            }
        }
        drawCalls += launcherRenderer.drawVitaOrbBatch(
                bCount, ballPosR, ballUvRect, ballAccentAlpha, ballQuat, 0f, 0f, true, curTheme
        );

        // 3. Potted App Balls lined neatly inside the top brass-trimmed mahogany ball-return rack
        int pottedN = pool.getPottedCount();
        if (pottedN > 0) {
            float r = pool.ballRadius;
            float trayY = pool.playHalfH + r * 0.85f + r * 1.65f * 1.15f;
            float trayZ = r * 1.56f + r * 0.45f;
            float trayBallR = r * 0.74f;
            float startX = -pool.playHalfW + r * 1.15f;
            float stepX = trayBallR * 2.18f;
            int pCount = 0;
            for (int i = 0; i < pottedN && pCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
                int slot = pool.getPottedAtlasSlot(i);
                int rgb = (iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF40C0FF;
                int p = pCount * 4;
                ballPosR[p] = startX + i * stepX;
                ballPosR[p + 1] = trayY;
                ballPosR[p + 2] = trayZ + tableDropZ;
                ballPosR[p + 3] = trayBallR;
                AppIconAtlas.getTileUvRect(slot, uvTmp);
                ballUvRect[p] = uvTmp[0]; ballUvRect[p + 1] = uvTmp[1];
                ballUvRect[p + 2] = uvTmp[2]; ballUvRect[p + 3] = uvTmp[3];
                ballAccentAlpha[p]     = ((rgb >> 16) & 0xFF) / 255f;
                ballAccentAlpha[p + 1] = ((rgb >> 8) & 0xFF) / 255f;
                ballAccentAlpha[p + 2] = (rgb & 0xFF) / 255f;
                ballAccentAlpha[p + 3] = 1.0f;
                ballQuat[p] = 0f; ballQuat[p + 1] = 0f; ballQuat[p + 2] = 0f; ballQuat[p + 3] = 1f;
                pCount++;
            }
            drawCalls += launcherRenderer.drawVitaOrbBatch(
                    pCount, ballPosR, ballUvRect, ballAccentAlpha, ballQuat, 0f, 0f, false, curTheme
            );
        }

        // 4. Aim guide + pre-built static GPU VBO 3D Cue Stick (appears cleanly once balls land!)
        if (!pool.areAllBallsStopped() || mp < 0.99f) {
            lastAimAngle = Float.NaN;
        }
        if (mp > 0.85f && !pool.isCueBallScratched() && (pool.areAllBallsStopped() || pool.cueStrikeAnim > 0.05f)) {
            if (pool.areAllBallsStopped()) {
                drawCalls += drawAimGuide(pool, vpMatrix);
            }
            drawCalls += draw3DCueStick(pool, vpMatrix, camX, camY, cameraZ);
        }

        return drawCalls;
    }

    private void packPoolBallMorphed(
            int idx, float x, float y, float z, float r,
            float qx, float qy, float qz, float qw,
            int atlasSlot, int argb, float alphaFlag
    ) {
        int p = idx * 4;
        ballPosR[p] = x; ballPosR[p + 1] = y; ballPosR[p + 2] = z; ballPosR[p + 3] = r;
        if (atlasSlot >= 0) {
            AppIconAtlas.getTileUvRect(atlasSlot, uvTmp);
            ballUvRect[p] = uvTmp[0]; ballUvRect[p + 1] = uvTmp[1];
            ballUvRect[p + 2] = uvTmp[2]; ballUvRect[p + 3] = uvTmp[3];
        } else {
            ballUvRect[p] = 0f; ballUvRect[p + 1] = 0f; ballUvRect[p + 2] = -1f; ballUvRect[p + 3] = -1f;
        }
        ballAccentAlpha[p]     = ((argb >> 16) & 0xFF) / 255f;
        ballAccentAlpha[p + 1] = ((argb >> 8) & 0xFF) / 255f;
        ballAccentAlpha[p + 2] = (argb & 0xFF) / 255f;
        ballAccentAlpha[p + 3] = alphaFlag;
        ballQuat[p] = qx; ballQuat[p + 1] = qy; ballQuat[p + 2] = qz; ballQuat[p + 3] = qw;
    }

    private void packPoolBall(int idx, Body3D b, int atlasSlot, int argb, float alphaFlag) {
        int p = idx * 4;
        ballPosR[p] = b.x; ballPosR[p + 1] = b.y; ballPosR[p + 2] = b.z; ballPosR[p + 3] = b.radius;
        if (atlasSlot >= 0) {
            AppIconAtlas.getTileUvRect(atlasSlot, uvTmp);
            ballUvRect[p] = uvTmp[0]; ballUvRect[p + 1] = uvTmp[1];
            ballUvRect[p + 2] = uvTmp[2]; ballUvRect[p + 3] = uvTmp[3];
        } else {
            ballUvRect[p] = 0f; ballUvRect[p + 1] = 0f; ballUvRect[p + 2] = -1f; ballUvRect[p + 3] = -1f;
        }
        ballAccentAlpha[p]     = ((argb >> 16) & 0xFF) / 255f;
        ballAccentAlpha[p + 1] = ((argb >> 8) & 0xFF) / 255f;
        ballAccentAlpha[p + 2] = (argb & 0xFF) / 255f;
        ballAccentAlpha[p + 3] = alphaFlag;
        ballQuat[p] = b.qx; ballQuat[p + 1] = b.qy; ballQuat[p + 2] = b.qz; ballQuat[p + 3] = b.qw;
    }

    private int drawAimGuide(PoolPhysics3D pool, float[] vpMatrix) {
        boolean dirty = Float.isNaN(lastAimAngle)
                || Math.abs(pool.cueAngle - lastAimAngle) > 1e-4f
                || Math.abs(pool.cueBall.x - lastAimCueX) > 1e-4f
                || Math.abs(pool.cueBall.y - lastAimCueY) > 1e-4f;
        if (dirty) {
            lastAimAngle = pool.cueAngle;
            lastAimCueX = pool.cueBall.x;
            lastAimCueY = pool.cueBall.y;
            pool.computeAimGuide(aimGuideOut);
            float gx = aimGuideOut[5];
            float gy = aimGuideOut[6];
            boolean hitBall = aimGuideOut[2] > 0.5f;
            float z = pool.ballRadius * 0.55f;

            int v = 0;
            float ox = pool.cueBall.x;
            float oy = pool.cueBall.y;
            float dx = gx - ox;
            float dy = gy - oy;
            float dist = (float) Math.hypot(dx, dy);
            if (dist > 0.02f) {
                float dash = 0.085f;
                float gap = 0.065f;
                float step = dash + gap;
                float ux = dx / dist;
                float uy = dy / dist;
                for (float t = pool.ballRadius * 1.15f; t < dist && v + 2 <= MAX_AIM_VERTS; t += step) {
                    float t1 = Math.min(dist, t + dash);
                    v = putAimVert(v, ox + ux * t, oy + uy * t, z);
                    v = putAimVert(v, ox + ux * t1, oy + uy * t1, z);
                }
            }

            float gr = pool.ballRadius * 0.96f;
            for (int i = 0; i < 16 && v + 2 <= MAX_AIM_VERTS; i++) {
                float a0 = (float) (i * Math.PI * 2.0 / 16.0);
                float a1 = (float) ((i + 1) * Math.PI * 2.0 / 16.0);
                v = putAimVert(v, gx + (float) Math.cos(a0) * gr, gy + (float) Math.sin(a0) * gr, z);
                v = putAimVert(v, gx + (float) Math.cos(a1) * gr, gy + (float) Math.sin(a1) * gr, z);
            }

            float defLen = hitBall ? (pool.ballRadius * 5.2f) : (pool.ballRadius * 3.0f);
            float startOff = hitBall ? (pool.ballRadius * 1.2f) : 0f;
            if (v + 2 <= MAX_AIM_VERTS) {
                v = putAimVert(v, gx + aimGuideOut[3] * startOff, gy + aimGuideOut[4] * startOff, z);
                v = putAimVert(v, gx + aimGuideOut[3] * (startOff + defLen), gy + aimGuideOut[4] * (startOff + defLen), z);
            }
            cachedAimVertCount = v;
            if (v > 0) {
                aimLineBuf.position(0);
                aimLineBuf.put(aimLineScratch, 0, v * 3).position(0);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, aimLineVbo);
                GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, v * 3 * 4, aimLineBuf);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
            }
        }
        if (cachedAimVertCount == 0) return 0;

        boolean hitBall = aimGuideOut[2] > 0.5f;
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glLineWidth(3.0f);

        lineShader.use();
        GLES20.glUniformMatrix4fv(uLineMvp, 1, false, vpMatrix, 0);
        GLES20.glUniform4f(uLineColor, hitBall ? 0.80f : 0.92f, 0.98f, 1.0f, 0.84f);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, aimLineVbo);
        GLES20.glEnableVertexAttribArray(aLinePos);
        GLES20.glVertexAttribPointer(aLinePos, 3, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, cachedAimVertCount);
        GLES20.glDisableVertexAttribArray(aLinePos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return 1;
    }

    private int putAimVert(int vIdx, float x, float y, float z) {
        int p = vIdx * 3;
        aimLineScratch[p] = x; aimLineScratch[p + 1] = y; aimLineScratch[p + 2] = z;
        return vIdx + 1;
    }

    private int draw3DCueStick(PoolPhysics3D pool, float[] vpMatrix, float camX, float camY, float cameraZ) {
        if (cueVertCount <= 0 || cueVbo == 0) return 0;
        float r = pool.ballRadius;
        float pullback = r * 1.45f + pool.powerPull * (r * 5.2f) - pool.cueStrikeAnim * (r * 0.95f);
        float tipDist = Math.max(r * 0.95f, pullback);

        Matrix.setIdentityM(cueModelMat, 0);
        Matrix.translateM(cueModelMat, 0, pool.cueBall.x, pool.cueBall.y, 0f);
        Matrix.rotateM(cueModelMat, 0, (float) Math.toDegrees(pool.cueAngle), 0f, 0f, 1f);
        Matrix.translateM(cueModelMat, 0, -tipDist, 0f, 0f);

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);

        tableShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, cueModelMat, 0);
        GLES20.glUniform3f(uCam, camX, camY, cameraZ);
        GLES20.glUniform2f(uPlayHalf, pool.playHalfW, pool.playHalfH);

        int stride = FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, cueVbo);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 3 * 4);
        GLES20.glEnableVertexAttribArray(aColor);
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, 6 * 4);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, cueVertCount);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glDisableVertexAttribArray(aColor);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return 1;
    }

    // --- Tournament 3D Geometry Builders ---

    private void addTaperedVertCushion(float x0, float x1, float y0, float y1, float h,
                                       float botTaper, float topTaper, boolean facesRight) {
        float backX = facesRight ? x0 : x1;
        float noseX = facesRight ? x1 : x0;
        float ny0 = y0 + botTaper;
        float ny1 = y1 - topTaper;
        float nx = facesRight ? 0.88f : -0.88f;
        // Top felt-wrapped cushion shelf (trapezoid tapering into pocket jaws!)
        addQuad(tableScratch,
                backX, y0, h, noseX, ny0, h, noseX, ny1, h, backX, y1, h,
                0f, 0f, 1f, 0.04f, 0.39f, 0.22f, 0.05f);
        // Angled rubber playing nose face
        addQuad(tableScratch,
                noseX, ny0, 0f, noseX, ny0, h, noseX, ny1, h, noseX, ny1, 0f,
                nx, 0f, 0.48f, 0.03f, 0.31f, 0.17f, 0.05f);
        // Bottom & top angled pocket-jaw facings!
        addQuad(tableScratch,
                backX, y0, 0f, noseX, ny0, 0f, noseX, ny0, h, backX, y0, h,
                nx * 0.6f, -0.75f, 0.3f, 0.02f, 0.26f, 0.14f, 0.05f);
        addQuad(tableScratch,
                backX, y1, h, noseX, ny1, h, noseX, ny1, 0f, backX, y1, 0f,
                nx * 0.6f, 0.75f, 0.3f, 0.02f, 0.26f, 0.14f, 0.05f);
    }

    private void addTaperedHorizCushion(float x0, float x1, float y0, float y1, float h,
                                        float leftTaper, float rightTaper, boolean facesUp) {
        float backY = facesUp ? y0 : y1;
        float noseY = facesUp ? y1 : y0;
        float nx0 = x0 + leftTaper;
        float nx1 = x1 - rightTaper;
        float ny = facesUp ? 0.88f : -0.88f;
        addQuad(tableScratch,
                x0, backY, h, x1, backY, h, nx1, noseY, h, nx0, noseY, h,
                0f, 0f, 1f, 0.04f, 0.39f, 0.22f, 0.05f);
        addQuad(tableScratch,
                nx0, noseY, 0f, nx1, noseY, 0f, nx1, noseY, h, nx0, noseY, h,
                0f, ny, 0.48f, 0.03f, 0.31f, 0.17f, 0.05f);
        addQuad(tableScratch,
                x0, backY, 0f, nx0, noseY, 0f, nx0, noseY, h, x0, backY, h,
                -0.75f, ny * 0.6f, 0.3f, 0.02f, 0.26f, 0.14f, 0.05f);
        addQuad(tableScratch,
                x1, backY, h, nx1, noseY, h, nx1, noseY, 0f, x1, backY, 0f,
                0.75f, ny * 0.6f, 0.3f, 0.02f, 0.26f, 0.14f, 0.05f);
    }

    private void addCrownRail(float x0, float x1, float y0, float y1, float h, float bev) {
        float ix0 = x0 + bev, ix1 = x1 - bev, iy0 = y0 + bev, iy1 = y1 - bev;
        float hLow = h - bev * 0.85f;
        // Polished mahogany top face
        addQuad(tableScratch, ix0, iy0, h, ix1, iy0, h, ix1, iy1, h, ix0, iy1, h,
                0f, 0f, 1f, 0.36f, 0.13f, 0.07f, 0.35f);
        // 45-degree chamfered glossy crown bevels
        addQuad(tableScratch, x0, y0, hLow, x1, y0, hLow, ix1, iy0, h, ix0, iy0, h,
                0f, -0.70f, 0.70f, 0.30f, 0.11f, 0.06f, 0.35f);
        addQuad(tableScratch, ix0, iy1, h, ix1, iy1, h, x1, y1, hLow, x0, y1, hLow,
                0f, 0.70f, 0.70f, 0.33f, 0.12f, 0.07f, 0.35f);
        addQuad(tableScratch, x0, y0, hLow, ix0, iy0, h, ix0, iy1, h, x0, y1, hLow,
                -0.70f, 0f, 0.70f, 0.29f, 0.10f, 0.06f, 0.35f);
        addQuad(tableScratch, ix1, iy0, h, x1, y0, hLow, x1, y1, hLow, ix1, iy1, h,
                0.70f, 0f, 0.70f, 0.34f, 0.12f, 0.07f, 0.35f);
        // Vertical sides
        addQuad(tableScratch, x0, y0, 0f, x1, y0, 0f, x1, y0, hLow, x0, y0, hLow,
                0f, -1f, 0f, 0.24f, 0.09f, 0.05f, 0.35f);
        addQuad(tableScratch, x0, y1, hLow, x1, y1, hLow, x1, y1, 0f, x0, y1, 0f,
                0f, 1f, 0f, 0.26f, 0.10f, 0.06f, 0.35f);
        addQuad(tableScratch, x0, y0, 0f, x0, y0, hLow, x0, y1, hLow, x0, y1, 0f,
                -1f, 0f, 0f, 0.24f, 0.09f, 0.05f, 0.35f);
        addQuad(tableScratch, x1, y0, hLow, x1, y0, 0f, x1, y1, 0f, x1, y1, hLow,
                1f, 0f, 0f, 0.27f, 0.10f, 0.06f, 0.35f);
    }

    private void addPocketWellCylinder(float cx, float cy, float r, float zTop, float zBot, int segs) {
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            addQuad(tableScratch,
                    cx + c0 * r, cy + s0 * r, zTop,
                    cx + c1 * r, cy + s1 * r, zTop,
                    cx + c1 * r, cy + s1 * r, zBot,
                    cx + c0 * r, cy + s0 * r, zBot,
                    -(c0 + c1) * 0.5f, -(s0 + s1) * 0.5f, 0.2f,
                    0.02f, 0.02f, 0.03f, 0.05f);
        }
    }

    private void addArcRing3D(float cx, float cy, float zBase, float zTop, float rIn, float rOut,
                              float startDeg, float sweepDeg, int segs,
                              float cr, float cg, float cb, float mat) {
        float rMid = (rIn + rOut) * 0.5f;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.toRadians(startDeg + sweepDeg * i / (double) segs);
            double a1 = Math.toRadians(startDeg + sweepDeg * (i + 1) / (double) segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float mx = (c0 + c1) * 0.5f, my = (s0 + s1) * 0.5f;
            // Inner lip up to crest
            addQuad(tableScratch,
                    cx + c0 * rIn, cy + s0 * rIn, zBase,
                    cx + c0 * rMid, cy + s0 * rMid, zTop,
                    cx + c1 * rMid, cy + s1 * rMid, zTop,
                    cx + c1 * rIn, cy + s1 * rIn, zBase,
                    -mx * 0.45f, -my * 0.45f, 0.88f, cr, cg, cb, mat);
            // Outer bevel down from crest
            addQuad(tableScratch,
                    cx + c0 * rMid, cy + s0 * rMid, zTop,
                    cx + c0 * rOut, cy + s0 * rOut, zBase,
                    cx + c1 * rOut, cy + s1 * rOut, zBase,
                    cx + c1 * rMid, cy + s1 * rMid, zTop,
                    mx * 0.45f, my * 0.45f, 0.88f, cr, cg, cb, mat);
            // Outer skirt wall
            addQuad(tableScratch,
                    cx + c0 * rOut, cy + s0 * rOut, 0f,
                    cx + c1 * rOut, cy + s1 * rOut, 0f,
                    cx + c1 * rOut, cy + s1 * rOut, zBase,
                    cx + c0 * rOut, cy + s0 * rOut, zBase,
                    mx, my, 0.1f, cr * 0.78f, cg * 0.78f, cb * 0.78f, mat);
        }
    }

    private void addTableLeg(float cx, float cy, float zTop, float halfTop, float height) {
        float halfBot = halfTop * 0.58f;
        float zBot = zTop - height;
        float footH = height * 0.12f;
        // 4 tapered mahogany faces
        addQuad(tableScratch, cx - halfBot, cy - halfBot, zBot + footH, cx + halfBot, cy - halfBot, zBot + footH,
                cx + halfTop, cy - halfTop, zTop, cx - halfTop, cy - halfTop, zTop,
                0f, -0.98f, 0.18f, 0.24f, 0.09f, 0.05f, 0.35f);
        addQuad(tableScratch, cx + halfBot, cy + halfBot, zBot + footH, cx - halfBot, cy + halfBot, zBot + footH,
                cx - halfTop, cy + halfTop, zTop, cx + halfTop, cy + halfTop, zTop,
                0f, 0.98f, 0.18f, 0.20f, 0.07f, 0.04f, 0.35f);
        addQuad(tableScratch, cx - halfBot, cy + halfBot, zBot + footH, cx - halfBot, cy - halfBot, zBot + footH,
                cx - halfTop, cy - halfTop, zTop, cx - halfTop, cy + halfTop, zTop,
                -0.98f, 0f, 0.18f, 0.19f, 0.07f, 0.04f, 0.35f);
        addQuad(tableScratch, cx + halfBot, cy - halfBot, zBot + footH, cx + halfBot, cy + halfBot, zBot + footH,
                cx + halfTop, cy + halfTop, zTop, cx + halfTop, cy - halfTop, zTop,
                0.98f, 0f, 0.18f, 0.25f, 0.09f, 0.05f, 0.35f);
        // Brushed brass leveling foot shoe
        addQuad(tableScratch, cx - halfBot, cy - halfBot, zBot, cx + halfBot, cy - halfBot, zBot,
                cx + halfBot, cy - halfBot, zBot + footH, cx - halfBot, cy - halfBot, zBot + footH,
                0f, -1f, 0f, 0.80f, 0.66f, 0.32f, 0.72f);
    }

    private void addDiamond(float cx, float cy, float z, float s) {
        addQuad(tableScratch,
                cx, cy - s, z, cx + s * 0.7f, cy, z, cx, cy + s, z, cx - s * 0.7f, cy, z,
                0f, 0f, 1f, 0.95f, 0.93f, 0.86f, 0.95f);
    }

    private void addDisc(float[] dst, float cx, float cy, float z, float r, int segs,
                         float cr, float cg, float cb, float mat) {
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            addTri(dst,
                    cx, cy, z,
                    cx + (float) Math.cos(a0) * r, cy + (float) Math.sin(a0) * r, z,
                    cx + (float) Math.cos(a1) * r, cy + (float) Math.sin(a1) * r, z,
                    0f, 0f, 1f, cr, cg, cb, mat);
        }
    }

    private void addQuad(float[] dst,
                         float x0, float y0, float z0,
                         float x1, float y1, float z1,
                         float x2, float y2, float z2,
                         float x3, float y3, float z3,
                         float nx, float ny, float nz,
                         float r, float g, float b, float mat) {
        addTri(dst, x0, y0, z0, x1, y1, z1, x2, y2, z2, nx, ny, nz, r, g, b, mat);
        addTri(dst, x0, y0, z0, x2, y2, z2, x3, y3, z3, nx, ny, nz, r, g, b, mat);
    }

    private void addTri(float[] dst,
                        float x0, float y0, float z0,
                        float x1, float y1, float z1,
                        float x2, float y2, float z2,
                        float nx, float ny, float nz,
                        float r, float g, float b, float mat) {
        if (buildCursor + 3 * FLOATS_PER_VERT > dst.length) return;
        putVert(dst, x0, y0, z0, nx, ny, nz, r, g, b, mat);
        putVert(dst, x1, y1, z1, nx, ny, nz, r, g, b, mat);
        putVert(dst, x2, y2, z2, nx, ny, nz, r, g, b, mat);
    }

    private void putVert(float[] dst, float x, float y, float z,
                         float nx, float ny, float nz,
                         float r, float g, float b, float mat) {
        int p = buildCursor;
        dst[p++] = x;  dst[p++] = y;  dst[p++] = z;
        dst[p++] = nx; dst[p++] = ny; dst[p++] = nz;
        dst[p++] = r;  dst[p++] = g;  dst[p++] = b;  dst[p++] = mat;
        buildCursor = p;
    }

    public void delete() {
        if (tableVbo != 0) {
            GLES20.glDeleteBuffers(1, new int[]{tableVbo}, 0);
            tableVbo = 0;
        }
    }
}
