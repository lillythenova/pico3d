package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Pure-Java 3D PS Vita Pool Table & Cue Stick Renderer.
 *
 * Builds an authentic 3D rosewood-mahogany billiard table with:
 * - Lit teal-emerald felt bed + crisp head-string & foot-spot markings
 * - Angled 3D vulcanized cushions broken cleanly at all 6 pocket jaws
 * - Beveled rosewood-mahogany outer rails + inlaid pearl diamond sights
 * - Brushed-brass pocket corner & side collars + deep recessed dark pocket wells
 * - Recessed rosewood potted-ball tray along the top rail
 * - 3D tapered maple-and-ebony cue stick (blue tip, ivory ferrule, maple shaft, ebony butt)
 * - Dashed cyan-white swept-circle ghost-ball aim guide
 */
public final class PoolTableMesh {

    private static final int FLOATS_PER_VERT = 10; // px, py, pz, nx, ny, nz, r, g, b, matTag
    private static final int MAX_TABLE_TRIS = 1200;
    private static final int MAX_CUE_TRIS = 96;
    private static final int MAX_AIM_VERTS = 160;

    private ShaderProgram tableShader;
    private ShaderProgram lineShader;

    private int uVp, uCam, uPlayHalf;
    private int aPos, aNormal, aColor;
    private int uLineMvp, uLineColor, aLinePos;

    private int tableVbo = 0;
    private int tableVertCount = 0;
    private float builtHalfW = -1f, builtHalfH = -1f;

    private final float[] tableScratch = new float[MAX_TABLE_TRIS * 3 * FLOATS_PER_VERT];
    private final float[] cueScratch = new float[MAX_CUE_TRIS * 3 * FLOATS_PER_VERT];
    private final FloatBuffer cueBuf;

    private final float[] aimLineScratch = new float[MAX_AIM_VERTS * 3];
    private final FloatBuffer aimLineBuf;
    private final float[] aimGuideOut = new float[7];

    // Scratch arrays for rendering rolling Pool app balls + cue ball + tray balls via VitaLauncherRenderer
    private final float[] ballPosR = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballUvRect = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballAccentAlpha = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] ballQuat = new float[ShaderProgram.VITA_ORB_BATCH_MAX * 4];
    private final float[] uvTmp = new float[4];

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
        uCam = tableShader.getUniform("uCameraPos");
        uPlayHalf = tableShader.getUniform("uPlayHalf");
        aPos = tableShader.getAttrib("aPos");
        aNormal = tableShader.getAttrib("aNormal");
        aColor = tableShader.getAttrib("aColor");

        uLineMvp = lineShader.getUniform("uMvpMatrix");
        uLineColor = lineShader.getUniform("uColor");
        aLinePos = lineShader.getAttrib("aPosition");

        int[] b = new int[1];
        GLES20.glGenBuffers(1, b, 0);
        tableVbo = b[0];
        builtHalfW = -1f;
    }

    public int getGpuBytes() {
        return tableVertCount * FLOATS_PER_VERT * 4;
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
        float cushW = r * 0.72f;
        float railW = r * 1.48f;
        float cushH = r * 1.15f;
        float railH = r * 1.45f;
        float cornerGap = r * 2.05f;
        float sideGap = r * 1.72f;

        // 1. Main tournament emerald-green woven billiard felt bed (z = 0)
        addQuad(tableScratch,
                -hw - cushW * 0.5f, -hh - cushW * 0.5f, 0f,
                 hw + cushW * 0.5f, -hh - cushW * 0.5f, 0f,
                 hw + cushW * 0.5f,  hh + cushW * 0.5f, 0f,
                -hw - cushW * 0.5f,  hh + cushW * 0.5f, 0f,
                0f, 0f, 1f, 0.04f, 0.42f, 0.25f, 0.05f);

        // Tournament felt chalk markings: baulk head-string line, D-kitchen semicircle, center & foot spots!
        float hsY = pool.headSpotY;
        addQuad(tableScratch,
                -hw + r * 0.15f, hsY - 0.006f, 0.002f,
                 hw - r * 0.15f, hsY - 0.006f, 0.002f,
                 hw - r * 0.15f, hsY + 0.006f, 0.002f,
                -hw + r * 0.15f, hsY + 0.006f, 0.002f,
                0f, 0f, 1f, 0.72f, 0.92f, 0.80f, 0.95f);
        // "D" kitchen semicircle arc (16 segments behind head string)
        float dRad = hw * 0.34f;
        float dThick = 0.008f;
        for (int k = 0; k < 16; k++) {
            float a0 = (float) (-Math.PI + (Math.PI * k / 16.0));
            float a1 = (float) (-Math.PI + (Math.PI * (k + 1) / 16.0));
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            addQuad(tableScratch,
                    c0 * (dRad - dThick), hsY + s0 * (dRad - dThick), 0.002f,
                    c0 * (dRad + dThick), hsY + s0 * (dRad + dThick), 0.002f,
                    c1 * (dRad + dThick), hsY + s1 * (dRad + dThick), 0.002f,
                    c1 * (dRad - dThick), hsY + s1 * (dRad - dThick), 0.002f,
                    0f, 0f, 1f, 0.72f, 0.92f, 0.80f, 0.95f);
        }
        // Center spot, head spot & foot spot
        addDisc(tableScratch, 0f, 0f, 0.003f, r * 0.14f, 10, 0.92f, 0.96f, 0.90f, 0.95f);
        addDisc(tableScratch, 0f, hsY, 0.003f, r * 0.14f, 10, 0.92f, 0.96f, 0.90f, 0.95f);
        addDisc(tableScratch, 0f, hh * 0.28f, 0.003f, r * 0.20f, 10, 0.92f, 0.96f, 0.90f, 0.95f);

        // 2. Angled green vulcanized cushions (6 segments between pockets)
        addCushionStrip(-hw - cushW, -hw, -hh + cornerGap, -sideGap, cushH, true);
        addCushionStrip(-hw - cushW, -hw, sideGap, hh - cornerGap, cushH, true);
        addCushionStrip(hw, hw + cushW, -hh + cornerGap, -sideGap, cushH, false);
        addCushionStrip(hw, hw + cushW, sideGap, hh - cornerGap, cushH, false);
        addHorizCushionStrip(-hw + cornerGap, hw - cornerGap, -hh - cushW, -hh, cushH, true);
        addHorizCushionStrip(-hw + cornerGap, hw - cornerGap, hh, hh + cushW, cushH, false);

        // 3. Solid 3D Rosewood-Mahogany Table Cabinet Skirt & Beveled Rails + Top Ball Tray
        float outW = hw + cushW + railW;
        float outBot = -hh - cushW - railW;
        float outTop = hh + cushW + railW * 2.05f;
        float skirtZ = -r * 4.2f; // deep 3D wooden cabinet apron visible under 3D tilted camera!

        // Outer mahogany cabinet apron walls (bottom, left, right, top)
        addQuad(tableScratch,
                -outW, outBot, skirtZ, outW, outBot, skirtZ, outW, outBot, 0f, -outW, outBot, 0f,
                0f, -0.95f, 0.30f, 0.22f, 0.08f, 0.05f, 0.35f);
        addQuad(tableScratch,
                -outW, outBot, skirtZ, -outW, outBot, 0f, -outW, outTop, 0f, -outW, outTop, skirtZ,
                -0.95f, 0f, 0.30f, 0.20f, 0.07f, 0.05f, 0.35f);
        addQuad(tableScratch,
                outW, outBot, 0f, outW, outBot, skirtZ, outW, outTop, skirtZ, outW, outTop, 0f,
                0.95f, 0f, 0.30f, 0.24f, 0.09f, 0.06f, 0.35f);
        addQuad(tableScratch,
                -outW, outTop, 0f, outW, outTop, 0f, outW, outTop, skirtZ, -outW, outTop, skirtZ,
                0f, 0.95f, 0.30f, 0.24f, 0.09f, 0.06f, 0.35f);

        // Left, right, bottom, top mahogany rails
        addBeveledRail(-outW, -hw - cushW, outBot, outTop, railH);
        addBeveledRail(hw + cushW, outW, outBot, outTop, railH);
        addBeveledRail(-hw - cushW, hw + cushW, outBot, -hh - cushW, railH);
        addBeveledRail(-hw - cushW, hw + cushW, hh + cushW, outTop, railH);

        // 4. Recessed dark leather-lined potted-ball tray channel along top rail
        float trayY0 = hh + cushW + railW * 0.52f;
        float trayY1 = outTop - railW * 0.32f;
        float trayX = hw - r * 0.55f;
        addQuad(tableScratch,
                -trayX, trayY0, railH + 0.005f,
                 trayX, trayY0, railH + 0.005f,
                 trayX, trayY1, railH + 0.005f,
                -trayX, trayY1, railH + 0.005f,
                0f, 0f, 1f, 0.07f, 0.03f, 0.02f, 0.35f);
        // Brass trim lip around tray
        addQuad(tableScratch,
                -trayX, trayY0 - 0.015f, railH + 0.009f,
                 trayX, trayY0 - 0.015f, railH + 0.009f,
                 trayX, trayY0, railH + 0.009f,
                -trayX, trayY0, railH + 0.009f,
                0f, 0f, 1f, 0.84f, 0.68f, 0.32f, 0.72f);

        // 5. Inlaid mother-of-pearl diamond sights on all 4 rails
        float midRailX = hw + cushW + railW * 0.50f;
        float dSz = r * 0.22f;
        for (int k = 1; k <= 3; k++) {
            float yPos = (hh * 0.25f) * k;
            addDiamond(-midRailX,  yPos, railH + 0.010f, dSz);
            addDiamond(-midRailX, -yPos, railH + 0.010f, dSz);
            addDiamond( midRailX,  yPos, railH + 0.010f, dSz);
            addDiamond( midRailX, -yPos, railH + 0.010f, dSz);
        }
        float midBotY = -hh - cushW - railW * 0.50f;
        float midTopY =  hh + cushW + railW * 0.28f;
        for (int k = -1; k <= 1; k++) {
            addDiamond(k * hw * 0.5f, midBotY, railH + 0.010f, dSz);
            addDiamond(k * hw * 0.5f, midTopY, railH + 0.010f, dSz);
        }

        // 6. Sculpted brushed-brass corner castings + dark leather pocket liners + recessed wells (6 pockets)
        for (int p = 0; p < PoolPhysics3D.POCKET_COUNT; p++) {
            float px = pool.pocketX[p];
            float py = pool.pocketY[p];
            float pr = pool.pocketRadius[p];
            // Outer brushed-brass casting collar
            addRing(tableScratch, px, py, railH + 0.018f, pr * 0.86f, pr * 1.28f, 16,
                    0.85f, 0.69f, 0.32f, 0.72f);
            // Dark stitched-leather pocket liner lip
            addRing(tableScratch, px, py, railH + 0.014f, pr * 0.72f, pr * 0.88f, 16,
                    0.12f, 0.07f, 0.05f, 0.35f);
            // Deep recessed shadow drop well
            addDisc(tableScratch, px, py, 0.008f, pr * 0.84f, 16,
                    0.01f, 0.02f, 0.03f, 0.05f);
        }

        tableVertCount = buildCursor / FLOATS_PER_VERT;
        FloatBuffer fb = ByteBuffer.allocateDirect(buildCursor * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(tableScratch, 0, buildCursor).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, tableVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, buildCursor * 4, fb, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /**
     * Draws the complete 3D Pool scene: 3D table, rolling 3D Vita app billiard balls, cue ball,
     * top-rail potted ball tray, 3D tapered cue stick, and dashed cyan-white aim guide.
     */
    public int drawPoolScene(
            PoolPhysics3D pool,
            VitaLauncherRenderer launcherRenderer,
            Vita3DChromeMesh chromeMesh,
            AppIconAtlas iconAtlas,
            float[] vpMatrix,
            float camX,
            float camY,
            float cameraZ,
            float[] curTheme
    ) {
        ensureGeometryBuilt(pool);
        int drawCalls = 0;

        // 1. Draw 3D Rosewood + Brass + Tournament Felt Pool Table (Early-Z opaque)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);

        tableShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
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

        // 1B. Grounding soft ball contact shadows directly on the green felt (z = 0.006)
        if (chromeMesh != null) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDepthMask(false);
            chromeMesh.beginFrame(vpMatrix, camX, camY, cameraZ, curTheme);
            float shR = pool.ballRadius * 1.18f;
            if (!pool.isCueBallScratched()) {
                chromeMesh.drawDropShadow(pool.cueBall.x + 0.02f, pool.cueBall.y - 0.025f, 0.006f, shR, shR, 0.52f);
            }
            for (int i = 0; i < pool.getObjectBallCount(); i++) {
                if (pool.isObjectBallPotted(i)) continue;
                Body3D b = pool.getObjectBall(i);
                chromeMesh.drawDropShadow(b.x + 0.02f, b.y - 0.025f, 0.006f, shR, shR, 0.52f);
            }
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
            drawCalls++;
        }

        // 2. Draw Cue Ball + Active Object Balls as rolling 3D Vita Billiard Spheres!
        int bCount = 0;
        if (!pool.isCueBallScratched()) {
            packPoolBall(bCount++, pool.cueBall, -1, 0xFFF5F8FF, 1.0f);
        }
        int objN = pool.getObjectBallCount();
        for (int i = 0; i < objN && bCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
            if (pool.isObjectBallPotted(i)) continue;
            int slot = pool.getObjectAtlasSlot(i);
            int rgb = (iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF2888FF;
            packPoolBall(bCount++, pool.getObjectBall(i), slot, rgb, 1.0f);
        }
        drawCalls += launcherRenderer.drawVitaOrbBatch(
                bCount, ballPosR, ballUvRect, ballAccentAlpha, ballQuat, 0f, 0f, true, curTheme
        );

        // 3. Draw Potted App Balls nestled neatly in the recessed top mahogany tray!
        int pottedN = pool.getPottedCount();
        if (pottedN > 0) {
            float r = pool.ballRadius;
            float trayY = pool.playHalfH + r * 0.72f + r * 1.48f * 1.12f;
            float trayZ = r * 1.45f + r * 0.42f;
            float trayBallR = r * 0.72f;
            float startX = -pool.playHalfW + r * 1.25f;
            float stepX = trayBallR * 2.20f;
            int pCount = 0;
            for (int i = 0; i < pottedN && pCount < ShaderProgram.VITA_ORB_BATCH_MAX; i++) {
                int slot = pool.getPottedAtlasSlot(i);
                int rgb = (iconAtlas != null) ? iconAtlas.getDominantColorArgb(slot) : 0xFF40C0FF;
                int p = pCount * 4;
                ballPosR[p] = startX + i * stepX;
                ballPosR[p + 1] = trayY;
                ballPosR[p + 2] = trayZ;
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

        // 4. When ready to shoot (or mid strike lunge), draw dashed Aim Guide + 3D Tapered Cue Stick!
        if (!pool.isCueBallScratched() && (pool.areAllBallsStopped() || pool.cueStrikeAnim > 0.05f)) {
            if (pool.areAllBallsStopped()) {
                drawCalls += drawAimGuide(pool, vpMatrix);
            }
            drawCalls += draw3DCueStick(pool, vpMatrix, cameraZ);
        }

        return drawCalls;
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
        pool.computeAimGuide(aimGuideOut);
        float gx = aimGuideOut[5];
        float gy = aimGuideOut[6];
        boolean hitBall = aimGuideOut[2] > 0.5f;
        float z = pool.ballRadius * 0.55f;

        int v = 0;
        // Dashed main sight line from cue ball to ghost ball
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

        // Ghost ball impact circle (16 segments)
        float gr = pool.ballRadius * 0.96f;
        for (int i = 0; i < 16 && v + 2 <= MAX_AIM_VERTS; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / 16.0);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / 16.0);
            v = putAimVert(v, gx + (float) Math.cos(a0) * gr, gy + (float) Math.sin(a0) * gr, z);
            v = putAimVert(v, gx + (float) Math.cos(a1) * gr, gy + (float) Math.sin(a1) * gr, z);
        }

        // Object ball deflection vector (or cushion reflection line)
        float defLen = hitBall ? (pool.ballRadius * 5.2f) : (pool.ballRadius * 3.0f);
        float startOff = hitBall ? (pool.ballRadius * 1.2f) : 0f;
        if (v + 2 <= MAX_AIM_VERTS) {
            v = putAimVert(v, gx + aimGuideOut[3] * startOff, gy + aimGuideOut[4] * startOff, z);
            v = putAimVert(v, gx + aimGuideOut[3] * (startOff + defLen), gy + aimGuideOut[4] * (startOff + defLen), z);
        }

        if (v == 0) return 0;
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glLineWidth(3.0f);

        lineShader.use();
        GLES20.glUniformMatrix4fv(uLineMvp, 1, false, vpMatrix, 0);
        GLES20.glUniform4f(uLineColor, hitBall ? 0.65f : 0.80f, 0.96f, 1.0f, 0.82f);

        aimLineBuf.position(0);
        aimLineBuf.put(aimLineScratch, 0, v * 3);
        aimLineBuf.position(0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glEnableVertexAttribArray(aLinePos);
        GLES20.glVertexAttribPointer(aLinePos, 3, GLES20.GL_FLOAT, false, 0, aimLineBuf);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, v);
        GLES20.glDisableVertexAttribArray(aLinePos);
        return 1;
    }

    private int putAimVert(int vIdx, float x, float y, float z) {
        int p = vIdx * 3;
        aimLineScratch[p] = x; aimLineScratch[p + 1] = y; aimLineScratch[p + 2] = z;
        return vIdx + 1;
    }

    private int draw3DCueStick(PoolPhysics3D pool, float[] vpMatrix, float cameraZ) {
        buildCursor = 0;
        float dirX = (float) Math.cos(pool.cueAngle);
        float dirY = (float) Math.sin(pool.cueAngle);
        // Side vector perpendicular to cue in XY plane
        float sideX = -dirY;
        float sideY = dirX;

        float r = pool.ballRadius;
        float pullback = r * 1.45f + pool.powerPull * (r * 5.2f) - pool.cueStrikeAnim * (r * 0.95f);
        float tipDist = Math.max(r * 0.95f, pullback);

        // 4 tapered segments: blue chalk tip -> ivory ferrule -> cream maple shaft -> dark ebony butt
        float[] dists = new float[]{
                tipDist,
                tipDist + r * 0.35f,
                tipDist + r * 0.72f,
                tipDist + r * 7.80f,
                tipDist + r * 13.8f
        };
        float[] radii = new float[]{ r * 0.19f, r * 0.21f, r * 0.23f, r * 0.36f, r * 0.48f };
        float[] zLift = new float[]{ r * 1.05f, r * 1.08f, r * 1.12f, r * 1.55f, r * 1.98f };
        float[][] cols = new float[][]{
                {0.18f, 0.56f, 0.88f, 0.95f}, // blue leather chalk tip
                {0.94f, 0.92f, 0.86f, 0.95f}, // ivory ferrule
                {0.92f, 0.80f, 0.58f, 0.35f}, // maple shaft
                {0.16f, 0.08f, 0.07f, 0.35f}  // dark ebony handle
        };

        int segs = 6;
        for (int s = 0; s < 4; s++) {
            float d0 = dists[s], d1 = dists[s + 1];
            float r0 = radii[s], r1 = radii[s + 1];
            float z0 = zLift[s], z1 = zLift[s + 1];
            float x0 = pool.cueBall.x - dirX * d0;
            float y0 = pool.cueBall.y - dirY * d0;
            float x1 = pool.cueBall.x - dirX * d1;
            float y1 = pool.cueBall.y - dirY * d1;
            float[] c = cols[s];

            for (int k = 0; k < segs; k++) {
                float a0 = (float) (k * Math.PI * 2.0 / segs);
                float a1 = (float) ((k + 1) * Math.PI * 2.0 / segs);
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

                float nx0 = sideX * c0, ny0 = sideY * c0, nz0 = s0;
                float nx1 = sideX * c1, ny1 = sideY * c1, nz1 = s1;
                float mnx = (nx0 + nx1) * 0.5f, mny = (ny0 + ny1) * 0.5f, mnz = (nz0 + nz1) * 0.5f;

                addQuad(cueScratch,
                        x0 + nx0 * r0, y0 + ny0 * r0, z0 + nz0 * r0,
                        x1 + nx0 * r1, y1 + ny0 * r1, z1 + nz0 * r1,
                        x1 + nx1 * r1, y1 + ny1 * r1, z1 + nz1 * r1,
                        x0 + nx1 * r0, y0 + ny1 * r0, z0 + nz1 * r0,
                        mnx, mny, mnz, c[0], c[1], c[2], c[3]);
            }
        }

        int vertCount = buildCursor / FLOATS_PER_VERT;
        if (vertCount <= 0) return 0;

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);

        tableShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uCam, 0f, 0f, cameraZ);
        GLES20.glUniform2f(uPlayHalf, pool.playHalfW, pool.playHalfH);

        cueBuf.position(0);
        cueBuf.put(cueScratch, 0, buildCursor);

        int stride = FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glEnableVertexAttribArray(aPos);
        cueBuf.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, cueBuf);
        GLES20.glEnableVertexAttribArray(aNormal);
        cueBuf.position(3);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, cueBuf);
        GLES20.glEnableVertexAttribArray(aColor);
        cueBuf.position(6);
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, cueBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glDisableVertexAttribArray(aColor);
        return 1;
    }

    // --- Geometry builders (zero GC, directly into static float scratch) ---

    private void addCushionStrip(float x0, float x1, float y0, float y1, float h, boolean facesRight) {
        // Top felt-wrapped cushion shelf
        addQuad(tableScratch, x0, y0, h, x1, y0, h, x1, y1, h, x0, y1, h,
                0f, 0f, 1f, 0.04f, 0.38f, 0.31f, 0.05f);
        // Angled rubber nose face
        float nx = facesRight ? 0.85f : -0.85f;
        float edgeX = facesRight ? x1 : x0;
        addQuad(tableScratch, edgeX, y0, 0f, edgeX, y0, h, edgeX, y1, h, edgeX, y1, 0f,
                nx, 0f, 0.52f, 0.03f, 0.30f, 0.25f, 0.05f);
    }

    private void addHorizCushionStrip(float x0, float x1, float y0, float y1, float h, boolean facesUp) {
        addQuad(tableScratch, x0, y0, h, x1, y0, h, x1, y1, h, x0, y1, h,
                0f, 0f, 1f, 0.04f, 0.38f, 0.31f, 0.05f);
        float ny = facesUp ? 0.85f : -0.85f;
        float edgeY = facesUp ? y1 : y0;
        addQuad(tableScratch, x0, edgeY, 0f, x1, edgeY, 0f, x1, edgeY, h, x0, edgeY, h,
                0f, ny, 0.52f, 0.03f, 0.30f, 0.25f, 0.05f);
    }

    private void addBeveledRail(float x0, float x1, float y0, float y1, float h) {
        // Rich satin rosewood-mahogany top face
        addQuad(tableScratch, x0, y0, h, x1, y0, h, x1, y1, h, x0, y1, h,
                0f, 0f, 1f, 0.34f, 0.14f, 0.09f, 0.35f);
        // Subtle bevel walls
        addQuad(tableScratch, x0, y0, 0f, x1, y0, 0f, x1, y0, h, x0, y0, h,
                0f, -0.85f, 0.52f, 0.24f, 0.09f, 0.06f, 0.35f);
        addQuad(tableScratch, x0, y1, h, x1, y1, h, x1, y1, 0f, x0, y1, 0f,
                0f, 0.85f, 0.52f, 0.28f, 0.11f, 0.07f, 0.35f);
        addQuad(tableScratch, x0, y0, 0f, x0, y0, h, x0, y1, h, x0, y1, 0f,
                -0.85f, 0f, 0.52f, 0.24f, 0.09f, 0.06f, 0.35f);
        addQuad(tableScratch, x1, y0, h, x1, y0, 0f, x1, y1, 0f, x1, y1, h,
                0.85f, 0f, 0.52f, 0.28f, 0.11f, 0.07f, 0.35f);
    }

    private void addDiamond(float cx, float cy, float z, float s) {
        addQuad(tableScratch,
                cx, cy - s, z,
                cx + s * 0.7f, cy, z,
                cx, cy + s, z,
                cx - s * 0.7f, cy, z,
                0f, 0f, 1f, 0.94f, 0.92f, 0.86f, 0.95f);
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

    private void addRing(float[] dst, float cx, float cy, float z, float rIn, float rOut, int segs,
                         float cr, float cg, float cb, float mat) {
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (i * Math.PI * 2.0 / segs);
            float a1 = (float) ((i + 1) * Math.PI * 2.0 / segs);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            addQuad(dst,
                    cx + c0 * rIn,  cy + s0 * rIn,  z,
                    cx + c0 * rOut, cy + s0 * rOut, z,
                    cx + c1 * rOut, cy + s1 * rOut, z,
                    cx + c1 * rIn,  cy + s1 * rIn,  z,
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
