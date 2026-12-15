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
    private static final int MAX_TABLE_TRIS = 4000;
    private static final int MAX_CUE_TRIS = 180;
    private static final int MAX_AIM_VERTS = 240;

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
    private float cueVisualStandOff = 0.16f;
    private float cueVisualPitchDeg = 0f;
    private float lastCueAnchorX = 0f, lastCueAnchorY = -0.8f;

    private final float[] tableScratch = new float[MAX_TABLE_TRIS * 3 * FLOATS_PER_VERT];
    private final float[] cueScratch = new float[MAX_CUE_TRIS * 3 * FLOATS_PER_VERT];
    private final FloatBuffer cueBuf;

    private final float[] aimLineScratch = new float[MAX_AIM_VERTS * 3];
    private final FloatBuffer aimLineBuf;
    private final float[] aimGuideOut = new float[9];
    private int aimPrimaryVertCount = 0;
    private int aimTangentStart = 0;
    private int aimTangentVertCount = 0;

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
        float railW = r * 1.72f;
        float cushH = r * 1.16f;
        float railH = r * 1.48f;
        float cornerJaw = r * 2.02f;
        float sideJaw = r * 1.66f;
        // 100% symmetrical Brunswick Gold Crown VI / Diamond Pro-Am outer rectangle!
        float outW = hw + cushW + railW;
        float outH = hh + cushW + railW;
        float outBot = -outH;
        float outTop =  outH;
        float skirtZ = -r * 4.2f;

        // 1. Tournament Simonis 860 emerald-green slate bed (z = 0)
        addQuad(tableScratch,
                -hw - cushW * 0.88f, -hh - cushW * 0.88f, 0f,
                 hw + cushW * 0.88f, -hh - cushW * 0.88f, 0f,
                 hw + cushW * 0.88f,  hh + cushW * 0.88f, 0f,
                -hw - cushW * 0.88f,  hh + cushW * 0.88f, 0f,
                0f, 0f, 1f, 0.035f, 0.43f, 0.255f, 0.05f);

        // Crisp white regulation markings: head-string baulk line, "D" kitchen arc, center/head/foot spots
        float hsY = pool.headSpotY;
        addQuad(tableScratch,
                -hw + r * 0.10f, hsY - 0.0052f, 0.002f,
                 hw - r * 0.10f, hsY - 0.0052f, 0.002f,
                 hw - r * 0.10f, hsY + 0.0052f, 0.002f,
                -hw + r * 0.10f, hsY + 0.0052f, 0.002f,
                0f, 0f, 1f, 0.78f, 0.94f, 0.85f, 0.95f);

        float dRad = hw * 0.34f;
        float dThick = 0.0060f;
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
                    0f, 0f, 1f, 0.78f, 0.94f, 0.85f, 0.95f);
        }
        addDisc(tableScratch, 0f, 0f, 0.003f, r * 0.12f, 10, 0.94f, 0.97f, 0.92f, 0.95f);
        addDisc(tableScratch, 0f, hsY, 0.003f, r * 0.12f, 10, 0.94f, 0.97f, 0.92f, 0.95f);
        addDisc(tableScratch, 0f, hh * 0.28f, 0.003f, r * 0.16f, 10, 0.94f, 0.97f, 0.92f, 0.95f);

        // 2. Real Tapered 3D Angled K-66 Rubber Cushions stopping cleanly at all 6 open pocket jaws
        float jawTaper = r * 0.70f;
        addTaperedVertCushion(-hw - cushW, -hw, -hh + cornerJaw, -sideJaw, cushH, jawTaper, r * 0.34f, true);
        addTaperedVertCushion(-hw - cushW, -hw, sideJaw, hh - cornerJaw, cushH, r * 0.34f, jawTaper, true);
        addTaperedVertCushion(hw, hw + cushW, -hh + cornerJaw, -sideJaw, cushH, jawTaper, r * 0.34f, false);
        addTaperedVertCushion(hw, hw + cushW, sideJaw, hh - cornerJaw, cushH, jawTaper, r * 0.34f, false);
        addTaperedHorizCushion(-hw + cornerJaw, hw - cornerJaw, -hh - cushW, -hh, cushH, jawTaper, jawTaper, true);
        addTaperedHorizCushion(-hw + cornerJaw, hw - cornerJaw, hh, hh + cushW, cushH, jawTaper, jawTaper, false);

        // 3. Recessed Espresso-Walnut Cabinet Apron + Iconic Brunswick Brushed-Nickel Trim Band + 4 Pedestal Legs
        float aprX = outW - r * 0.24f;
        float aprY = outH - r * 0.24f;
        addQuad(tableScratch, -aprX, -aprY, skirtZ, aprX, -aprY, skirtZ, aprX, -aprY, 0f, -aprX, -aprY, 0f,
                0f, -0.96f, 0.25f, 0.12f, 0.06f, 0.036f, 0.35f);
        addQuad(tableScratch, -aprX, -aprY, skirtZ, -aprX, -aprY, 0f, -aprX, aprY, 0f, -aprX, aprY, skirtZ,
                -0.96f, 0f, 0.25f, 0.10f, 0.05f, 0.030f, 0.35f);
        addQuad(tableScratch, aprX, -aprY, 0f, aprX, -aprY, skirtZ, aprX, aprY, skirtZ, aprX, aprY, 0f,
                0.96f, 0f, 0.25f, 0.12f, 0.06f, 0.036f, 0.35f);
        addQuad(tableScratch, -aprX, aprY, 0f, aprX, aprY, 0f, aprX, aprY, skirtZ, -aprX, aprY, skirtZ,
                0f, 0.96f, 0.25f, 0.12f, 0.06f, 0.036f, 0.35f);
        // Sleek Brunswick Gold Crown VI horizontal brushed-nickel trim strip along the front apron
        float trimZ0 = skirtZ + r * 0.55f;
        float trimZ1 = trimZ0 + r * 0.42f;
        addQuad(tableScratch, -aprX - 0.008f, -aprY - 0.008f, trimZ0, aprX + 0.008f, -aprY - 0.008f, trimZ0,
                aprX + 0.008f, -aprY - 0.008f, trimZ1, -aprX - 0.008f, -aprY - 0.008f, trimZ1,
                0f, -1f, 0.15f, 0.72f, 0.75f, 0.80f, 0.76f);

        // 4 Sculpted Tapered Espresso-Walnut Pedestal Legs with satin-nickel leveling shoes
        float legInX = aprX - r * 1.9f;
        float legInY = aprY - r * 1.9f;
        addTableLeg(-legInX, -legInY, skirtZ, r * 1.10f, r * 6.4f);
        addTableLeg( legInX, -legInY, skirtZ, r * 1.10f, r * 6.4f);
        addTableLeg(-legInX,  legInY, skirtZ, r * 1.10f, r * 6.4f);
        addTableLeg( legInX,  legInY, skirtZ, r * 1.10f, r * 6.4f);

        // 4. MULTI-BEVEL CONTOURED ESPRESSO-WALNUT HARDWOOD RAILS (Diamond Pro-Am / Gold Crown VI ergonomic profile!)
        float cornerCastSpan = r * 2.18f;
        float sideCastHalf = r * 1.68f;
        // Left & right side rails (stopping seamlessly at flush corner & side brushed-nickel castings!)
        addContouredVertRail(-outW, -hw - cushW, -hh + cornerCastSpan, -sideCastHalf, railH, true);
        addContouredVertRail(-outW, -hw - cushW,  sideCastHalf, hh - cornerCastSpan, railH, true);
        addContouredVertRail(hw + cushW, outW, -hh + cornerCastSpan, -sideCastHalf, railH, false);
        addContouredVertRail(hw + cushW, outW,  sideCastHalf, hh - cornerCastSpan, railH, false);
        // Bottom & Top end rails (100% symmetrical!)
        addContouredHorizRail(-hw + cornerCastSpan, hw - cornerCastSpan, outBot, -hh - cushW, railH, true);
        addContouredHorizRail(-hw + cornerCastSpan, hw - cornerCastSpan, hh + cushW, outTop, railH, false);

        // 5. 18 Symmetrical Inlaid Mother-of-Pearl Tournament Diamond Sights + Satin-Nickel Brunswick Nameplates!
        float midRailX = hw + cushW + railW * 0.50f;
        float midRailY = hh + cushW + railW * 0.50f;
        float dSz = r * 0.20f;
        for (int k = 1; k <= 3; k++) {
            float yPos = (hh * 0.25f) * k;
            addDiamond(-midRailX,  yPos, railH + 0.010f, dSz);
            addDiamond(-midRailX, -yPos, railH + 0.010f, dSz);
            addDiamond( midRailX,  yPos, railH + 0.010f, dSz);
            addDiamond( midRailX, -yPos, railH + 0.010f, dSz);
        }
        for (int k = -1; k <= 1; k++) {
            addDiamond(k * hw * 0.5f, -midRailY, railH + 0.010f, dSz);
            addDiamond(k * hw * 0.5f,  midRailY, railH + 0.010f, dSz);
        }
        // Iconic brushed-nickel tournament nameplate inlaid on outer head & foot rail bezels
        float plateHalfW = hw * 0.22f;
        float plateHalfH = railW * 0.17f;
        addQuad(tableScratch,
                -plateHalfW,  midRailY + railW * 0.20f - plateHalfH, railH + 0.011f,
                 plateHalfW,  midRailY + railW * 0.20f - plateHalfH, railH + 0.011f,
                 plateHalfW,  midRailY + railW * 0.20f + plateHalfH, railH + 0.011f,
                -plateHalfW,  midRailY + railW * 0.20f + plateHalfH, railH + 0.011f,
                0f, 0f, 1f, 0.76f, 0.79f, 0.84f, 0.76f);
        addQuad(tableScratch,
                -plateHalfW, -midRailY - railW * 0.20f - plateHalfH, railH + 0.011f,
                 plateHalfW, -midRailY - railW * 0.20f - plateHalfH, railH + 0.011f,
                 plateHalfW, -midRailY - railW * 0.20f + plateHalfH, railH + 0.011f,
                -plateHalfW, -midRailY - railW * 0.20f + plateHalfH, railH + 0.011f,
                0f, 0f, 1f, 0.76f, 0.79f, 0.84f, 0.76f);

        // 6. FLUSH-MITRED BRUNSWICK GOLD CROWN VI BRUSHED-NICKEL CASTINGS + BI-LEVEL BLACK LEATHER POCKETS!
        // Pocket order in PoolPhysics3D: 0=TL, 1=TR, 2=ML, 3=MR, 4=BL, 5=BR
        float cornerHoleR = r * 1.60f;
        float sideHoleR = r * 1.42f;
        float outerCornerR = r * 0.54f;

        for (int p = 0; p < PoolPhysics3D.POCKET_COUNT; p++) {
            boolean isSide = (p == 2 || p == 3);
            int sx = (p == 0 || p == 2 || p == 4) ? -1 : 1;
            int sy = (p == 0 || p == 1) ? 1 : (p == 4 || p == 5 ? -1 : 0);
            float holeCx = isSide ? (sx * (hw + r * 0.44f)) : (sx * (hw + r * 0.24f));
            float holeCy = isSide ? 0f : (sy * (hh + r * 0.24f));
            float holeR = isSide ? sideHoleR : cornerHoleR;

            // Deep pitch-black cylindrical pocket drop abyss
            addPocketWellCylinder(holeCx, holeCy, holeR, 0.014f, -r * 3.4f, 18);
            addDisc(tableScratch, holeCx, holeCy, 0.012f, holeR, 18, 0.01f, 0.01f, 0.015f, 0.05f);

            if (isSide) {
                addFlushSideCasting(sx, outW, hw + cushW, sideCastHalf, holeCx, holeCy, holeR, railH);
            } else {
                addFlushCornerCasting(sx, sy, outW, outH, hw + cushW, hh + cushW,
                        hw - cornerCastSpan, hh - cornerCastSpan,
                        holeCx, holeCy, holeR, outerCornerR, railH);
            }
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
                0f, r * 0.34f, r * 0.78f, r * 7.10f, r * 7.55f, r * 11.8f, r * 15.0f
        };
        float[] radii = new float[]{ r * 0.17f, r * 0.19f, r * 0.21f, r * 0.33f, r * 0.34f, r * 0.43f, r * 0.48f };
        // Natural slight pro bridge elevation (~6.5°) so the cue cleanly clears nearby cushion/balls!
        float[] zLift = new float[]{ r * 1.08f, r * 1.12f, r * 1.18f, r * 1.85f, r * 1.90f, r * 2.38f, r * 2.75f };
        float[][] cols = new float[][]{
                {0.14f, 0.48f, 0.84f, 0.95f}, // blue Master chalk tip
                {0.96f, 0.94f, 0.88f, 0.95f}, // ivory ferrule
                {0.92f, 0.80f, 0.58f, 0.35f}, // Grade-A Canadian hard-rock maple shaft
                {0.76f, 0.78f, 0.82f, 0.76f}, // brushed stainless joint collar
                {0.08f, 0.08f, 0.09f, 0.10f}, // black Irish linen grip wrap
                {0.20f, 0.09f, 0.055f, 0.35f} // spliced espresso-walnut/ebony butt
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

        // 2. Seamless Home->Pool Ball Flight: icons fly directly from Home into Aramith 15-ball 8-Ball rack!
        int bCount = 0;
        if (!pool.isCueBallScratched() && ease > 0.05f) {
            Body3D cue = pool.cueBall;
            packPoolBallMorphed(bCount++,
                    cue.x, cue.y - (1.0f - ease) * 0.9f, cue.z + (1.0f - ease) * 1.8f, cue.radius * (0.4f + 0.6f * ease),
                    cue.qx, cue.qy, cue.qz, cue.qw, -1, 0xFFF8F4EA, 1.0f);
        }
        int objN = pool.getObjectBallCount();
        float arcLift = (float) Math.sin(ease * Math.PI) * 0.48f;
        for (int i = 0; i < objN && bCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
            if (pool.isObjectBallPotted(i)) continue;
            Body3D b = pool.getObjectBall(i);
            int slot = pool.getObjectAtlasSlot(i);
            int bNum = pool.getObjectBallNumber(i);
            int rgb = pool.isEightBallGame
                    ? PoolPhysics3D.getAramithColorArgb(bNum)
                    : ((iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF2888FF);
            float ballStyle = pool.isEightBallGame
                    ? (bNum == 8 ? 3.0f : (bNum >= 9 ? 2.0f : 1.0f))
                    : 1.0f;
            if (morphStartPosR != null && mp < 0.999f && i * 4 + 3 < morphStartPosR.length) {
                int sp = i * 4;
                float mx = morphStartPosR[sp]     + (b.x - morphStartPosR[sp]) * ease;
                float my = morphStartPosR[sp + 1] + (b.y - morphStartPosR[sp + 1]) * ease;
                float mz = morphStartPosR[sp + 2] + (b.z - morphStartPosR[sp + 2]) * ease + arcLift;
                float mr = morphStartPosR[sp + 3] + (b.radius - morphStartPosR[sp + 3]) * ease;
                packPoolBallMorphed(bCount++, mx, my, mz, mr, b.qx, b.qy, b.qz, b.qw, slot, rgb, ballStyle);
            } else {
                packPoolBall(bCount++, b, slot, rgb, ballStyle);
            }
        }
        drawCalls += launcherRenderer.drawVitaOrbBatch(
                bCount, ballPosR, ballUvRect, ballAccentAlpha, ballQuat, 0f, 0f, true, curTheme
        );

        // 3. Potted App Balls lined neatly along the sleek top rail display row (showing Solid/Stripe/8-Ball colors!)
        int pottedN = pool.getPottedCount();
        if (pottedN > 0) {
            float r = pool.ballRadius;
            float trayY = pool.playHalfH + r * 0.82f + r * 1.72f + r * 0.92f;
            float trayZ = r * 1.38f;
            float trayBallR = r * 0.64f;
            float stepX = Math.min(trayBallR * 2.15f, (pool.playHalfW * 2.10f) / Math.max(1, pottedN));
            float totalRowW = (pottedN - 1) * stepX;
            float startX = -totalRowW * 0.5f;
            int pCount = 0;
            for (int i = 0; i < pottedN && pCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
                int slot = pool.getPottedAtlasSlot(i);
                int bNum = pool.getPottedBallNumber(i);
                int rgb = pool.isEightBallGame
                        ? PoolPhysics3D.getAramithColorArgb(bNum)
                        : ((iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF40C0FF);
                float ballStyle = pool.isEightBallGame
                        ? (bNum == 8 ? 3.0f : (bNum >= 9 ? 2.0f : 1.0f))
                        : 1.0f;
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
                ballAccentAlpha[p + 3] = ballStyle;
                ballQuat[p] = 0f; ballQuat[p + 1] = 0f; ballQuat[p + 2] = 0f; ballQuat[p + 3] = 1f;
                pCount++;
            }
            drawCalls += launcherRenderer.drawVitaOrbBatch(
                    pCount, ballPosR, ballUvRect, ballAccentAlpha, ballQuat, 0f, 0f, true, curTheme
            );
        }

        // 4. Pro Dual-Line Aim Guide + Contact Impact Flash + Persistent 3D Cue Stick with Real Stroke Lunge!
        if (!pool.areAllBallsStopped() || mp < 0.99f || pool.impactFlashTimer > 0.01f || pool.ballInHand) {
            lastAimAngle = Float.NaN;
        }
        if (mp > 0.85f) {
            if (!pool.isCueBallScratched() && pool.areAllBallsStopped() && pool.gameState == PoolPhysics3D.GAME_PLAYING) {
                drawCalls += drawAimGuide(pool, vpMatrix);
            }
            if (pool.impactFlashTimer > 0.02f) {
                drawCalls += drawImpactFlashRing(pool, vpMatrix);
            }
            drawCalls += draw3DCueStick(pool, chromeMesh, vpMatrix, tableVpMat, camX, camY, cameraZ, curTheme);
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
            float z = pool.ballRadius * 0.58f;

            int v = 0;
            float ox = pool.cueBall.x;
            float oy = pool.cueBall.y;
            float dx = gx - ox;
            float dy = gy - oy;
            float dist = (float) Math.hypot(dx, dy);
            // 1. Primary cue-ball aim line (crisp dashes)
            if (dist > 0.02f) {
                float dash = 0.075f;
                float gap = 0.052f;
                float step = dash + gap;
                float ux = dx / dist;
                float uy = dy / dist;
                for (float t = pool.ballRadius * 1.12f; t < dist && v + 2 <= MAX_AIM_VERTS - 70; t += step) {
                    float t1 = Math.min(dist, t + dash);
                    v = putAimVert(v, ox + ux * t, oy + uy * t, z);
                    v = putAimVert(v, ox + ux * t1, oy + uy * t1, z);
                }
            }

            // 2. Ghost-ball impact ring
            float gr = pool.ballRadius * 0.98f;
            for (int i = 0; i < 18 && v + 2 <= MAX_AIM_VERTS - 32; i++) {
                float a0 = (float) (i * Math.PI * 2.0 / 18.0);
                float a1 = (float) ((i + 1) * Math.PI * 2.0 / 18.0);
                v = putAimVert(v, gx + (float) Math.cos(a0) * gr, gy + (float) Math.sin(a0) * gr, z);
                v = putAimVert(v, gx + (float) Math.cos(a1) * gr, gy + (float) Math.sin(a1) * gr, z);
            }

            // 3. Target object-ball trajectory line (bold cyan pro guide!)
            float defLen = hitBall ? (pool.ballRadius * 6.8f) : (pool.ballRadius * 3.4f);
            float startOff = hitBall ? (pool.ballRadius * 1.05f) : 0f;
            if (v + 2 <= MAX_AIM_VERTS - 24) {
                v = putAimVert(v, gx + aimGuideOut[3] * startOff, gy + aimGuideOut[4] * startOff, z);
                v = putAimVert(v, gx + aimGuideOut[3] * (startOff + defLen), gy + aimGuideOut[4] * (startOff + defLen), z);
            }
            aimPrimaryVertCount = v;

            // 4. Cue-ball tangent deflection line + Ball-In-Hand placement halo!
            aimTangentStart = v;
            if (hitBall) {
                float tx = aimGuideOut[7];
                float ty = aimGuideOut[8];
                float tMag = (float) Math.hypot(tx, ty);
                if (tMag > 0.06f && v + 2 <= MAX_AIM_VERTS - 20) {
                    float tanLen = pool.ballRadius * (1.6f + 3.8f * Math.min(1f, tMag));
                    float ux = tx / tMag;
                    float uy = ty / tMag;
                    v = putAimVert(v, gx, gy, z);
                    v = putAimVert(v, gx + ux * tanLen, gy + uy * tanLen, z);
                }
            }
            if (pool.ballInHand) {
                float hr = pool.ballRadius * 1.48f;
                for (int i = 0; i < 16 && v + 2 <= MAX_AIM_VERTS; i++) {
                    float a0 = (float) (i * Math.PI * 2.0 / 16.0);
                    float a1 = (float) ((i + 1) * Math.PI * 2.0 / 16.0);
                    v = putAimVert(v, ox + (float) Math.cos(a0) * hr, oy + (float) Math.sin(a0) * hr, z);
                    v = putAimVert(v, ox + (float) Math.cos(a1) * hr, oy + (float) Math.sin(a1) * hr, z);
                }
            }
            aimTangentVertCount = v - aimTangentStart;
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
        GLES20.glLineWidth(3.2f);

        lineShader.use();
        GLES20.glUniformMatrix4fv(uLineMvp, 1, false, vpMatrix, 0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, aimLineVbo);
        GLES20.glEnableVertexAttribArray(aLinePos);
        GLES20.glVertexAttribPointer(aLinePos, 3, GLES20.GL_FLOAT, false, 0, 0);
        if (aimPrimaryVertCount > 0) {
            GLES20.glUniform4f(uLineColor, hitBall ? 0.65f : 0.92f, 0.98f, 1.0f, 0.88f);
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, aimPrimaryVertCount);
        }
        if (aimTangentVertCount > 0) {
            if (pool.ballInHand) {
                GLES20.glUniform4f(uLineColor, 0.35f, 1.0f, 0.82f, 0.92f);
            } else {
                GLES20.glUniform4f(uLineColor, 1.0f, 0.92f, 0.62f, 0.82f);
            }
            GLES20.glDrawArrays(GLES20.GL_LINES, aimTangentStart, aimTangentVertCount);
        }
        GLES20.glDisableVertexAttribArray(aLinePos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return 1;
    }

    /** Crisp expanding chalk/contact burst ring when cue strikes cue-ball or balls clack hard! */
    private int drawImpactFlashRing(PoolPhysics3D pool, float[] vpMatrix) {
        float t = 1.0f - pool.impactFlashTimer; // 0 -> 1
        float rad = pool.ballRadius * (0.45f + t * 2.15f);
        float z = pool.ballRadius * 0.92f;
        int segs = 16;
        int v = 0;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            v = putAimVert(v, pool.impactX + (float) Math.cos(a0) * rad, pool.impactY + (float) Math.sin(a0) * rad, z);
            v = putAimVert(v, pool.impactX + (float) Math.cos(a1) * rad, pool.impactY + (float) Math.sin(a1) * rad, z);
        }
        aimLineBuf.position(0);
        aimLineBuf.put(aimLineScratch, 0, v * 3).position(0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE);
        GLES20.glLineWidth(3.5f);
        lineShader.use();
        GLES20.glUniformMatrix4fv(uLineMvp, 1, false, vpMatrix, 0);
        GLES20.glUniform4f(uLineColor, 0.85f, 0.96f, 1.0f, pool.impactFlashTimer * 0.85f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, aimLineVbo);
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, v * 3 * 4, aimLineBuf);
        GLES20.glEnableVertexAttribArray(aLinePos);
        GLES20.glVertexAttribPointer(aLinePos, 3, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, v);
        GLES20.glDisableVertexAttribArray(aLinePos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        return 1;
    }

    private int putAimVert(int vIdx, float x, float y, float z) {
        int p = vIdx * 3;
        aimLineScratch[p] = x; aimLineScratch[p + 1] = y; aimLineScratch[p + 2] = z;
        return vIdx + 1;
    }

    private int draw3DCueStick(
            PoolPhysics3D pool,
            Vita3DChromeMesh chromeMesh,
            float[] vpMatrix,
            float[] tableVpMat,
            float camX,
            float camY,
            float cameraZ,
            float[] curTheme
    ) {
        if (cueVertCount <= 0 || cueVbo == 0) return 0;
        float r = pool.ballRadius;
        if (!pool.isCueBallScratched()) {
            lastCueAnchorX = pool.cueBall.x;
            lastCueAnchorY = pool.cueBall.y;
        }
        float ax = lastCueAnchorX;
        float ay = lastCueAnchorY;

        boolean readyToShoot = !pool.isCueBallScratched() && pool.areAllBallsStopped()
                && pool.gameState == PoolPhysics3D.GAME_PLAYING;
        float targetStandOff;
        if (pool.cueStrikeAnim > 0.02f) {
            // Pro accelerating forward lunge + crisp follow-through past the cue ball!
            float pullDist = r * (1.35f + pool.lastShotPower * 5.6f);
            float followDist = -r * (0.25f + pool.lastShotPower * 1.15f);
            if (pool.cueStrikeAnim > 0.72f) {
                // Fast forward strike acceleration (1.0 -> 0.72)
                float u = (1.0f - pool.cueStrikeAnim) / 0.28f;
                float accel = u * u;
                targetStandOff = pullDist + (followDist - pullDist) * accel;
            } else {
                // Smooth damped follow-through recovery back to elevated resting stance (0.72 -> 0.0)
                float u = 1.0f - (pool.cueStrikeAnim / 0.72f);
                float easeBack = 1.0f - (1.0f - u) * (1.0f - u);
                targetStandOff = followDist + (r * 3.15f - followDist) * easeBack;
            }
            cueVisualStandOff = targetStandOff;
        } else if (readyToShoot) {
            targetStandOff = r * 1.35f + pool.powerPull * (r * 5.6f);
            if (pool.powerPull > 0.01f) {
                cueVisualStandOff = targetStandOff;
            } else {
                cueVisualStandOff += (targetStandOff - cueVisualStandOff) * 0.26f;
            }
        } else {
            // Stay smoothly visible in a clean elevated resting stance while balls roll!
            targetStandOff = r * 3.15f;
            cueVisualStandOff += (targetStandOff - cueVisualStandOff) * 0.20f;
        }

        // Dynamic pro bridge jack-up: automatically elevates cue shaft over any obstructing ball behind cue ball!
        float backDirX = -(float) Math.cos(pool.cueAngle);
        float backDirY = -(float) Math.sin(pool.cueAngle);
        float perpX = -backDirY;
        float perpY = backDirX;
        float targetPitchDeg = readyToShoot ? 0f : 4.5f;
        int objN = pool.getObjectBallCount();
        for (int i = 0; i < objN; i++) {
            if (pool.isObjectBallPotted(i)) continue;
            Body3D b = pool.getObjectBall(i);
            float dx = b.x - ax;
            float dy = b.y - ay;
            float along = dx * backDirX + dy * backDirY;
            float perp = Math.abs(dx * perpX + dy * perpY);
            if (along > r * 0.35f && along < r * 14.0f && perp < r * 1.65f) {
                float distFromTip = Math.max(r * 1.05f, along - cueVisualStandOff);
                // Baseline shaft height at distFromTip is roughly 1.15r + 0.11 * distFromTip; raise to clear 2.38r!
                float neededZ = r * 2.38f;
                float baseZ = r * 1.12f + distFromTip * 0.112f;
                if (neededZ > baseZ) {
                    float reqDeg = (float) Math.toDegrees(Math.atan2(neededZ - baseZ, distFromTip));
                    if (reqDeg > targetPitchDeg) targetPitchDeg = reqDeg;
                }
            }
        }
        targetPitchDeg = Math.min(18.0f, targetPitchDeg);
        cueVisualPitchDeg += (targetPitchDeg - cueVisualPitchDeg) * 0.26f;

        // Soft cast shadow on the emerald Simonis felt beneath the cue shaft (grounds the 3D stick cleanly!)
        if (chromeMesh != null) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDepthMask(false);
            chromeMesh.beginFrame(tableVpMat, camX, camY, cameraZ, curTheme, null);
            for (int k = 0; k < 5; k++) {
                float d = cueVisualStandOff + r * (1.2f + k * 2.55f);
                float sx = ax + backDirX * d + r * 0.22f;
                float sy = ay + backDirY * d - r * 0.26f;
                if (Math.abs(sx) <= pool.playHalfW + r * 0.5f && Math.abs(sy) <= pool.playHalfH + r * 0.5f) {
                    float sr = r * (0.48f + k * 0.11f);
                    chromeMesh.drawDropShadow(sx, sy, 0.008f, sr, sr, 0.24f);
                }
            }
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        Matrix.setIdentityM(cueModelMat, 0);
        Matrix.translateM(cueModelMat, 0, ax, ay, 0f);
        Matrix.rotateM(cueModelMat, 0, (float) Math.toDegrees(pool.cueAngle), 0f, 0f, 1f);
        Matrix.translateM(cueModelMat, 0, -cueVisualStandOff, 0f, 0f);
        if (cueVisualPitchDeg > 0.1f) {
            // Pivot butt UP (+Z along -X shaft) cleanly over obstructing balls while tip stays on cue ball!
            Matrix.translateM(cueModelMat, 0, 0f, 0f, r * 1.08f);
            Matrix.rotateM(cueModelMat, 0, cueVisualPitchDeg, 0f, 1f, 0f);
            Matrix.translateM(cueModelMat, 0, 0f, 0f, -r * 1.08f);
        }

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

    /** Multi-bevel contoured espresso-walnut vertical rail (Diamond Pro-Am / Brunswick Gold Crown VI profile). */
    private void addContouredVertRail(float x0, float x1, float y0, float y1, float h, boolean isLeft) {
        float w = x1 - x0;
        float xIn = isLeft ? x1 : x0;
        float xOut = isLeft ? x0 : x1;
        float outSign = isLeft ? -1f : 1f;
        float xInBev = xIn + outSign * (w * 0.14f);
        float xOutCrown = xIn + outSign * (w * 0.78f);
        float hInLip = h * 0.84f;
        float hOutShoulder = h * 0.90f;
        float hOutBot = h * 0.42f;
        // Rich satin espresso-walnut hardwood palette
        float rT = 0.22f, gT = 0.105f, bT = 0.060f;
        float rS = 0.17f, gS = 0.080f, bS = 0.046f;
        float rD = 0.11f, gD = 0.052f, bD = 0.030f;

        // Inner bevel rising cleanly from K-66 cushion to crowned top deck
        addQuad(tableScratch, xIn, y0, hInLip, xInBev, y0, h, xInBev, y1, h, xIn, y1, hInLip,
                -outSign * 0.45f, 0f, 0.89f, rS, gS, bS, 0.35f);
        // Wide gently crowned ergonomic hardwood top deck
        addQuad(tableScratch, xInBev, y0, h, xOutCrown, y0, h, xOutCrown, y1, h, xInBev, y1, h,
                0f, 0f, 1f, rT, gT, bT, 0.35f);
        // Contoured outer bullnose slope
        addQuad(tableScratch, xOutCrown, y0, h, xOut, y0, hOutShoulder, xOut, y1, hOutShoulder, xOutCrown, y1, h,
                outSign * 0.58f, 0f, 0.81f, rS, gS, bS, 0.35f);
        // Outer vertical reveal
        addQuad(tableScratch, xOut, y0, hOutShoulder, xOut, y0, hOutBot, xOut, y1, hOutBot, xOut, y1, hOutShoulder,
                outSign, 0f, 0f, rD, gD, bD, 0.35f);
        // Under-lip tucking into recessed cabinet apron
        addQuad(tableScratch, xOut, y0, hOutBot, xOut, y0, 0f, xOut, y1, 0f, xOut, y1, hOutBot,
                outSign * 0.7f, 0f, -0.7f, rD * 0.8f, gD * 0.8f, bD * 0.8f, 0.35f);
        // End caps flush against castings
        addQuad(tableScratch, x0, y0, 0f, x1, y0, 0f, x1, y0, h, x0, y0, h,
                0f, -1f, 0f, rD, gD, bD, 0.35f);
        addQuad(tableScratch, x0, y1, h, x1, y1, h, x1, y1, 0f, x0, y1, 0f,
                0f, 1f, 0f, rD, gD, bD, 0.35f);
    }

    /** Multi-bevel contoured espresso-walnut horizontal end rail (100% symmetrical head & foot rails!). */
    private void addContouredHorizRail(float x0, float x1, float y0, float y1, float h, boolean isBottom) {
        float w = y1 - y0;
        float yIn = isBottom ? y1 : y0;
        float yOut = isBottom ? y0 : y1;
        float outSign = isBottom ? -1f : 1f;
        float yInBev = yIn + outSign * (w * 0.14f);
        float yOutCrown = yIn + outSign * (w * 0.78f);
        float hInLip = h * 0.84f;
        float hOutShoulder = h * 0.90f;
        float hOutBot = h * 0.42f;
        float rT = 0.22f, gT = 0.105f, bT = 0.060f;
        float rS = 0.17f, gS = 0.080f, bS = 0.046f;
        float rD = 0.11f, gD = 0.052f, bD = 0.030f;

        addQuad(tableScratch, x0, yIn, hInLip, x1, yIn, hInLip, x1, yInBev, h, x0, yInBev, h,
                0f, -outSign * 0.45f, 0.89f, rS, gS, bS, 0.35f);
        addQuad(tableScratch, x0, yInBev, h, x1, yInBev, h, x1, yOutCrown, h, x0, yOutCrown, h,
                0f, 0f, 1f, rT, gT, bT, 0.35f);
        addQuad(tableScratch, x0, yOutCrown, h, x1, yOutCrown, h, x1, yOut, hOutShoulder, x0, yOut, hOutShoulder,
                0f, outSign * 0.58f, 0.81f, rS, gS, bS, 0.35f);
        addQuad(tableScratch, x0, yOut, hOutShoulder, x1, yOut, hOutShoulder, x1, yOut, hOutBot, x0, yOut, hOutBot,
                0f, outSign, 0f, rD, gD, bD, 0.35f);
        addQuad(tableScratch, x0, yOut, hOutBot, x1, yOut, hOutBot, x1, yOut, 0f, x0, yOut, 0f,
                0f, outSign * 0.7f, -0.7f, rD * 0.8f, gD * 0.8f, bD * 0.8f, 0.35f);
        addQuad(tableScratch, x0, y0, 0f, x0, y1, 0f, x0, y1, h, x0, y0, h,
                -1f, 0f, 0f, rD, gD, bD, 0.35f);
        addQuad(tableScratch, x1, y0, h, x1, y1, h, x1, y1, 0f, x1, y0, 0f,
                1f, 0f, 0f, rD, gD, bD, 0.35f);
    }

    /**
     * Flush-mitred Brunswick Gold Crown VI brushed-nickel corner casting with integrated matte-black leather pocket liner.
     * Aligns 100% flush with straight outer rails ±outW / ±outH (zero sticking-out Mickey-Mouse ear bulges!).
     */
    private void addFlushCornerCasting(
            int sx, int sy, float outW, float outH,
            float railInX, float railInY, float seamX, float seamY,
            float holeCx, float holeCy, float holeR, float cornerR, float railH
    ) {
        // Local quadrant frame centered at pocket (holeCx, holeCy), +u = outward X (sx), +v = outward Y (sy)
        float uOut = outW - Math.abs(holeCx);
        float vOut = outH - Math.abs(holeCy);
        float uIn = railInX - Math.abs(holeCx);
        float vIn = railInY - Math.abs(holeCy);
        float uSeam = seamX - Math.abs(holeCx); // negative, along horizontal rail
        float vSeam = seamY - Math.abs(holeCy); // negative, along vertical rail

        float rLeatherIn = holeR * 0.96f;
        float rCastIn = holeR * 1.14f;
        float zCast = railH + 0.014f;
        float zOutEdge = railH * 0.90f;
        float zLeather = railH + 0.008f;

        // Exact pocket arc entry/exit angles where circular pocket meets inner rail boundaries
        float aStart = (float) Math.atan2(vIn, -Math.sqrt(Math.max(0.0001f, rCastIn * rCastIn - vIn * vIn)));
        float aEnd = (float) Math.atan2(-Math.sqrt(Math.max(0.0001f, rCastIn * rCastIn - uIn * uIn)), uIn);

        int steps = 16;
        float[] inU = new float[steps + 1];
        float[] inV = new float[steps + 1];
        float[] liU = new float[steps + 1];
        float[] liV = new float[steps + 1];
        float[] outU = new float[steps + 1];
        float[] outV = new float[steps + 1];

        for (int i = 0; i <= steps; i++) {
            float t = (float) i / steps;
            // Inner curve: horizontal rail tab -> circular pocket cutout -> vertical rail tab
            if (i == 0) {
                inU[i] = uSeam; inV[i] = vIn;
                liU[i] = uSeam; liV[i] = vIn;
            } else if (i == steps) {
                inU[i] = uIn; inV[i] = vSeam;
                liU[i] = uIn; liV[i] = vSeam;
            } else {
                float uT = (float) (i - 1) / (steps - 2);
                float ang = aStart + (aEnd - aStart) * uT;
                float ca = (float) Math.cos(ang), sa = (float) Math.sin(ang);
                inU[i] = ca * rCastIn; inV[i] = sa * rCastIn;
                liU[i] = ca * rLeatherIn; liV[i] = sa * rLeatherIn;
            }

            // Outer curve: straight horizontal edge -> crisp rounded outer corner -> straight vertical edge (100% FLUSH!)
            if (t <= 0.38f) {
                float f = t / 0.38f;
                outU[i] = uSeam + f * ((uOut - cornerR) - uSeam);
                outV[i] = vOut;
            } else if (t <= 0.62f) {
                float f = (t - 0.38f) / 0.24f;
                float ang = (float) (Math.PI * 0.5 * (1.0 - f));
                outU[i] = (uOut - cornerR) + (float) Math.cos(ang) * cornerR;
                outV[i] = (vOut - cornerR) + (float) Math.sin(ang) * cornerR;
            } else {
                float f = (t - 0.62f) / 0.38f;
                outU[i] = uOut;
                outV[i] = (vOut - cornerR) + f * (vSeam - (vOut - cornerR));
            }
        }

        // Brushed satin-nickel / pewter corner casting (Brunswick Gold Crown VI signature!)
        float nr = 0.72f, ng = 0.75f, nb = 0.79f;
        for (int i = 0; i < steps; i++) {
            float ix0 = holeCx + sx * inU[i],     iy0 = holeCy + sy * inV[i];
            float ix1 = holeCx + sx * inU[i + 1], iy1 = holeCy + sy * inV[i + 1];
            float ox0 = holeCx + sx * outU[i],    oy0 = holeCy + sy * outV[i];
            float ox1 = holeCx + sx * outU[i + 1], oy1 = holeCy + sy * outV[i + 1];
            float mx0 = ix0 + (ox0 - ix0) * 0.80f, my0 = iy0 + (oy0 - iy0) * 0.80f;
            float mx1 = ix1 + (ox1 - ix1) * 0.80f, my1 = iy1 + (oy1 - iy1) * 0.80f;

            // Main crowned brushed-nickel casting top face
            addQuad(tableScratch, ix0, iy0, zCast, mx0, my0, zCast, mx1, my1, zCast, ix1, iy1, zCast,
                    0f, 0f, 1f, nr, ng, nb, 0.76f);
            // Smooth outer chamfer matching the rail bullnose
            float nx = sx * ((outU[i] + outU[i + 1]) * 0.5f > (uOut - cornerR * 0.8f) ? 0.65f : 0f);
            float ny = sy * ((outV[i] + outV[i + 1]) * 0.5f > (vOut - cornerR * 0.8f) ? 0.65f : 0f);
            addQuad(tableScratch, mx0, my0, zCast, ox0, oy0, zOutEdge, ox1, oy1, zOutEdge, mx1, my1, zCast,
                    nx, ny, 0.76f, nr * 0.88f, ng * 0.88f, nb * 0.90f, 0.76f);
            // Outer vertical metal skirt flush with outer rail
            addQuad(tableScratch, ox0, oy0, zOutEdge, ox0, oy0, 0f, ox1, oy1, 0f, ox1, oy1, zOutEdge,
                    nx, ny, 0.05f, nr * 0.62f, ng * 0.64f, nb * 0.68f, 0.76f);

            // Bi-level recessed matte-black stitched leather pocket liner along the pocket arc
            if (i >= 1 && i < steps - 1) {
                float lx0 = holeCx + sx * liU[i],     ly0 = holeCy + sy * liV[i];
                float lx1 = holeCx + sx * liU[i + 1], ly1 = holeCy + sy * liV[i + 1];
                addQuad(tableScratch, lx0, ly0, zLeather * 0.85f, ix0, iy0, zLeather, ix1, iy1, zLeather, lx1, ly1, zLeather * 0.85f,
                        0f, 0f, 1f, 0.085f, 0.078f, 0.078f, 0.14f);
                addQuad(tableScratch, lx0, ly0, 0.015f, lx0, ly0, zLeather * 0.85f, lx1, ly1, zLeather * 0.85f, lx1, ly1, 0.015f,
                        -sx * 0.6f, -sy * 0.6f, 0.25f, 0.05f, 0.045f, 0.045f, 0.14f);
            }
        }
    }

    /** Flush-mitred Brunswick Gold Crown VI brushed-nickel side pocket casting (100% straight outer edge!). */
    private void addFlushSideCasting(
            int sx, float outW, float railInX, float sideCastHalf,
            float holeCx, float holeCy, float holeR, float railH
    ) {
        float uOut = outW - Math.abs(holeCx);
        float uIn = railInX - Math.abs(holeCx);
        float rLeatherIn = holeR * 0.96f;
        float rCastIn = holeR * 1.14f;
        float zCast = railH + 0.014f;
        float zOutEdge = railH * 0.90f;
        float zLeather = railH + 0.008f;

        float maxSin = (float) Math.sqrt(Math.max(0.0001f, rCastIn * rCastIn - uIn * uIn));
        float aHalf = (float) Math.atan2(maxSin, uIn);

        int steps = 12;
        float[] inU = new float[steps + 1];
        float[] inV = new float[steps + 1];
        float[] liU = new float[steps + 1];
        float[] liV = new float[steps + 1];
        float[] outV = new float[steps + 1];

        for (int i = 0; i <= steps; i++) {
            float t = (float) i / steps;
            outV[i] = -sideCastHalf + t * (sideCastHalf * 2.0f);
            if (i == 0) {
                inU[i] = uIn; inV[i] = -sideCastHalf;
                liU[i] = uIn; liV[i] = -sideCastHalf;
            } else if (i == steps) {
                inU[i] = uIn; inV[i] = sideCastHalf;
                liU[i] = uIn; liV[i] = sideCastHalf;
            } else {
                float uT = (float) (i - 1) / (steps - 2);
                float ang = -aHalf + (2.0f * aHalf) * uT;
                float ca = (float) Math.cos(ang), sa = (float) Math.sin(ang);
                inU[i] = ca * rCastIn; inV[i] = sa * rCastIn;
                liU[i] = ca * rLeatherIn; liV[i] = sa * rLeatherIn;
            }
        }

        float nr = 0.72f, ng = 0.75f, nb = 0.79f;
        for (int i = 0; i < steps; i++) {
            float ix0 = holeCx + sx * inU[i],     iy0 = holeCy + inV[i];
            float ix1 = holeCx + sx * inU[i + 1], iy1 = holeCy + inV[i + 1];
            float ox0 = holeCx + sx * uOut,       oy0 = holeCy + outV[i];
            float ox1 = holeCx + sx * uOut,       oy1 = holeCy + outV[i + 1];
            float mx0 = ix0 + (ox0 - ix0) * 0.78f, my0 = iy0 + (oy0 - iy0) * 0.78f;
            float mx1 = ix1 + (ox1 - ix1) * 0.78f, my1 = iy1 + (oy1 - iy1) * 0.78f;

            addQuad(tableScratch, ix0, iy0, zCast, mx0, my0, zCast, mx1, my1, zCast, ix1, iy1, zCast,
                    0f, 0f, 1f, nr, ng, nb, 0.76f);
            addQuad(tableScratch, mx0, my0, zCast, ox0, oy0, zOutEdge, ox1, oy1, zOutEdge, mx1, my1, zCast,
                    sx * 0.62f, 0f, 0.78f, nr * 0.88f, ng * 0.88f, nb * 0.90f, 0.76f);
            addQuad(tableScratch, ox0, oy0, zOutEdge, ox0, oy0, 0f, ox1, oy1, 0f, ox1, oy1, zOutEdge,
                    sx, 0f, 0f, nr * 0.62f, ng * 0.64f, nb * 0.68f, 0.76f);

            if (i >= 1 && i < steps - 1) {
                float lx0 = holeCx + sx * liU[i],     ly0 = holeCy + liV[i];
                float lx1 = holeCx + sx * liU[i + 1], ly1 = holeCy + liV[i + 1];
                addQuad(tableScratch, lx0, ly0, zLeather * 0.85f, ix0, iy0, zLeather, ix1, iy1, zLeather, lx1, ly1, zLeather * 0.85f,
                        0f, 0f, 1f, 0.085f, 0.078f, 0.078f, 0.14f);
                addQuad(tableScratch, lx0, ly0, 0.015f, lx0, ly0, zLeather * 0.85f, lx1, ly1, zLeather * 0.85f, lx1, ly1, 0.015f,
                        -sx * 0.85f, 0f, 0.25f, 0.05f, 0.045f, 0.045f, 0.14f);
            }
        }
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
                    0.015f, 0.015f, 0.02f, 0.05f);
        }
    }

    private void addTableLeg(float cx, float cy, float zTop, float halfTop, float height) {
        float halfBot = halfTop * 0.58f;
        float zBot = zTop - height;
        float footH = height * 0.12f;
        // 4 tapered dark espresso-walnut pedestal faces
        addQuad(tableScratch, cx - halfBot, cy - halfBot, zBot + footH, cx + halfBot, cy - halfBot, zBot + footH,
                cx + halfTop, cy - halfTop, zTop, cx - halfTop, cy - halfTop, zTop,
                0f, -0.98f, 0.18f, 0.14f, 0.07f, 0.04f, 0.35f);
        addQuad(tableScratch, cx + halfBot, cy + halfBot, zBot + footH, cx - halfBot, cy + halfBot, zBot + footH,
                cx - halfTop, cy + halfTop, zTop, cx + halfTop, cy + halfTop, zTop,
                0f, 0.98f, 0.18f, 0.11f, 0.055f, 0.032f, 0.35f);
        addQuad(tableScratch, cx - halfBot, cy + halfBot, zBot + footH, cx - halfBot, cy - halfBot, zBot + footH,
                cx - halfTop, cy - halfTop, zTop, cx - halfTop, cy + halfTop, zTop,
                -0.98f, 0f, 0.18f, 0.11f, 0.055f, 0.032f, 0.35f);
        addQuad(tableScratch, cx + halfBot, cy - halfBot, zBot + footH, cx + halfBot, cy + halfBot, zBot + footH,
                cx + halfTop, cy + halfTop, zTop, cx + halfTop, cy - halfTop, zTop,
                0.98f, 0f, 0.18f, 0.15f, 0.075f, 0.042f, 0.35f);
        // Brushed nickel leveling foot shoe
        addQuad(tableScratch, cx - halfBot, cy - halfBot, zBot, cx + halfBot, cy - halfBot, zBot,
                cx + halfBot, cy - halfBot, zBot + footH, cx - halfBot, cy - halfBot, zBot + footH,
                0f, -1f, 0f, 0.72f, 0.75f, 0.80f, 0.76f);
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
