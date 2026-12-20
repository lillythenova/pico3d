package com.example.engine;

import android.opengl.GLES20;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Pure-Java 3D Procedural Mesh Suite for ALL Launcher UI Elements:
 * - Real 3D beveled stadium capsules (Category Bar pills, ▶ START 3D button, active letter 3D pill)
 * - Real 3D crystal glass cylinder tube with hemispherical glass end-caps (A-Z glass tube housing a 3D marble!)
 * - Real 3D torus halo ring (for 3D LiveArea Orbit orbital track & focus halo)
 * - Real 3D floating drop-shadow disc quads (behind every orb & capsule to anchor 3D depth)
 */
public final class Vita3DChromeMesh {

    private static final int FLOATS_PER_VERT = 6; // px, py, pz, nx, ny, nz

    private ShaderProgram chromeShader;
    private int uVp, uModel, uRoundBox, uCam, uBaseCol, uParams, uThemeGlow, uVitaLightMap;
    private int uEnvTop, uEnvMid, uEnvBot;
    private int aPos, aNormal;

    // 1. Unit 3D sleek PS Vita stadium lozenge UI button (flat crystal front + thin chamfered rim!)
    private int pillVbo = 0, pillIbo = 0, pillIdxCount = 0;
    // 2. Unit 3D straight open crystal glass cylinder tube (height [-1..+1], radius 1)
    private int tubeVbo = 0, tubeIbo = 0, tubeIdxCount = 0;
    // 2B. Unit 3D solid chamfered metallic cylinder end-cap (height [-1..+1], radius 1) for top & bottom of sidebar!
    private int capVbo = 0, capIbo = 0, capIdxCount = 0;
    // 3. Unit 3D torus ring in XY plane (major R = 1.0, minor r = 0.055)
    private int torusVbo = 0, torusIbo = 0, torusIdxCount = 0;
    // 4. Unit shadow disc quad in XY plane ([-1..+1])
    private int shadowVbo = 0;

    private int totalGpuBytes = 0;
    private final float[] modelMat = new float[16];

    public void onSurfaceCreated() {
        chromeShader = ShaderProgram.compile(
                ShaderProgram.VITA_3D_CHROME_VERTEX_SHADER,
                ShaderProgram.VITA_3D_CHROME_FRAGMENT_SHADER
        );
        uVp = chromeShader.getUniform("uVpMatrix");
        uModel = chromeShader.getUniform("uModelMatrix");
        uRoundBox = chromeShader.getUniform("uRoundBox");
        uCam = chromeShader.getUniform("uCameraPos");
        uBaseCol = chromeShader.getUniform("uBaseColor");
        uParams = chromeShader.getUniform("uChromeParams");
        uThemeGlow = chromeShader.getUniform("uThemeGlow");
        uVitaLightMap = chromeShader.getUniform("uVitaLightMap");
        uEnvTop = chromeShader.getUniform("uEnvTop");
        uEnvMid = chromeShader.getUniform("uEnvMid");
        uEnvBot = chromeShader.getUniform("uEnvBot");
        aPos = chromeShader.getAttrib("aPos");
        aNormal = chromeShader.getAttrib("aNormal");

        chromeShader.use();
        GLES20.glUniform1i(uVitaLightMap, 2);

        totalGpuBytes = 0;
        buildPillMesh();
        buildGlassTubeMesh();
        buildCylinderCapMesh();
        buildTorusMesh();
        buildShadowQuad();
    }

    public int getGpuBytes() {
        return totalGpuBytes;
    }

    public void beginFrame(float[] vpMatrix, float camX, float camY, float camZ, float[] curTheme, float[] env9) {
        beginFrame(vpMatrix, camX, camY, camZ, curTheme, env9, false, 0);
    }

    public void beginFrame(
            float[] vpMatrix, float camX, float camY, float camZ,
            float[] curTheme, float[] env9, boolean useEnvGlow, int vitaLightMapTexId
    ) {
        chromeShader.use();
        if (vitaLightMapTexId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vitaLightMapTexId);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        }
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uCam, camX, camY, camZ);
        if (useEnvGlow && env9 != null && env9.length >= 9) {
            GLES20.glUniform3f(uThemeGlow, env9[3], env9[4], env9[5]);
        } else {
            GLES20.glUniform3f(uThemeGlow,
                    curTheme[15] * 0.45f + curTheme[18] * 0.55f,
                    curTheme[16] * 0.45f + curTheme[19] * 0.55f,
                    curTheme[17] * 0.45f + curTheme[20] * 0.55f
            );
        }
        if (env9 != null && env9.length >= 9) {
            GLES20.glUniform3f(uEnvTop, env9[0], env9[1], env9[2]);
            GLES20.glUniform3f(uEnvMid, env9[3], env9[4], env9[5]);
            GLES20.glUniform3f(uEnvBot, env9[6], env9[7], env9[8]);
        } else {
            GLES20.glUniform3f(uEnvTop, curTheme[6], curTheme[7], curTheme[8]);
            GLES20.glUniform3f(uEnvMid, curTheme[15], curTheme[16], curTheme[17]);
            GLES20.glUniform3f(uEnvBot, curTheme[0], curTheme[1], curTheme[2]);
        }
    }

    /**
     * Draws a precision CAD 3D rounded-rectangle slab or stadium pill with razor-straight edges,
     * true circular corner arcs (zero superellipse egg distortion!), and crisp machined bevels.
     */
    public void draw3DRoundedBox(
            float wx, float wy, float wz,
            float halfW, float halfH, float halfD,
            float cornerRadius,
            float rotXDeg, float rotYDeg,
            float r, float g, float b, float a,
            float gloss, float rimBoost
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        if (Math.abs(rotYDeg) > 0.05f) Matrix.rotateM(modelMat, 0, rotYDeg, 0f, 1f, 0f);
        if (Math.abs(rotXDeg) > 0.05f) Matrix.rotateM(modelMat, 0, rotXDeg, 1f, 0f, 0f);

        float cr = Math.max(0.004f, Math.min(cornerRadius, Math.min(halfW, halfH)));
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uRoundBox, halfW, halfH, halfD, cr);
        GLES20.glUniform4f(uBaseCol, r, g, b, a);
        GLES20.glUniform4f(uParams, 0.0f, gloss, rimBoost, 0f);

        bindAndDrawIndexed(pillVbo, pillIbo, pillIdxCount);
    }

    /** Convenience wrapper for stadium-pill capsules (semicircular ends + flat straight top/bottom). */
    public void draw3DCapsule(
            float wx, float wy, float wz,
            float halfW, float halfH, float halfD,
            float rotXDeg, float rotYDeg,
            float r, float g, float b, float a,
            float gloss, float rimBoost
    ) {
        draw3DRoundedBox(
                wx, wy, wz, halfW, halfH, halfD,
                Math.min(halfW, halfH) * 0.96f,
                rotXDeg, rotYDeg, r, g, b, a, gloss, rimBoost
        );
    }

    /**
     * Draws the translucent 3D Crystal Glass Tube (back-face pass FIRST before inner marble, then front-face
     * pass AFTER inner marble so curved specular glass glints visibly shine OVER the ball inside!).
     */
    public void drawGlassTubePass(
            float wx, float wy, float wz,
            float radiusX, float halfHeightY, float radiusZ,
            boolean frontFaces,
            float r, float g, float b, float alpha
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        Matrix.scaleM(modelMat, 0, radiusX, halfHeightY, radiusZ);

        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(frontFaces ? GLES20.GL_BACK : GLES20.GL_FRONT);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);

        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uRoundBox, 0f, 0f, 0f, 0f);
        GLES20.glUniform4f(uBaseCol, r, g, b, alpha);
        GLES20.glUniform4f(uParams, 1.0f, 1.0f, 1.0f, 0f);

        bindAndDrawIndexed(tubeVbo, tubeIbo, tubeIdxCount);
        GLES20.glCullFace(GLES20.GL_BACK);
    }

    /** Draws a solid machined 3D cylindrical cap (for top & bottom of the 3D sidebar glass tube!). */
    public void drawCylinderCap(
            float wx, float wy, float wz,
            float radiusX, float halfHeightY, float radiusZ,
            float r, float g, float b, float a,
            float gloss, float rimBoost
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        Matrix.scaleM(modelMat, 0, radiusX, halfHeightY, radiusZ);

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glDisable(GLES20.GL_BLEND);

        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uRoundBox, 0f, 0f, 0f, 0f);
        GLES20.glUniform4f(uBaseCol, r, g, b, a);
        GLES20.glUniform4f(uParams, 0.0f, gloss, rimBoost, 0f);

        bindAndDrawIndexed(capVbo, capIbo, capIdxCount);
    }

    /** Draws a tilted glowing 3D torus ring (Orbit orbital track / selection halo). */
    public void draw3DOrbitRing(
            float wx, float wy, float wz,
            float radius, float tiltXDeg, float tiltYDeg, float spinZDeg,
            float r, float g, float b, float alpha
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        Matrix.rotateM(modelMat, 0, tiltXDeg, 1f, 0f, 0f);
        Matrix.rotateM(modelMat, 0, tiltYDeg, 0f, 1f, 0f);
        Matrix.rotateM(modelMat, 0, spinZDeg, 0f, 0f, 1f);
        Matrix.scaleM(modelMat, 0, radius, radius, radius);

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
        );

        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uRoundBox, 0f, 0f, 0f, 0f);
        GLES20.glUniform4f(uBaseCol, r, g, b, alpha);
        GLES20.glUniform4f(uParams, 2.0f, 1.0f, 1.0f, 0f);

        bindAndDrawIndexed(torusVbo, torusIbo, torusIdxCount);
    }

    /** Draws a soft floating 3D drop shadow disc behind an orb or capsule to reinforce 3D height. */
    public void drawDropShadow(float wx, float wy, float wz, float rx, float ry, float alpha) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        Matrix.scaleM(modelMat, 0, rx, ry, 1f);

        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uRoundBox, 0f, 0f, 0f, 0f);
        GLES20.glUniform4f(uBaseCol, 0.01f, 0.04f, 0.14f, alpha);
        GLES20.glUniform4f(uParams, 3.0f, 0f, 0f, 0f);

        int stride = FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shadowVbo);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 3 * 4);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    private void bindAndDrawIndexed(int vbo, int ibo, int idxCount) {
        int stride = FLOATS_PER_VERT * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 3 * 4);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, idxCount, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    // Precision CAD parametric 3D rounded-rectangle mesh (4 exact 90-deg corner arcs + flat straight sides + crisp bevel)
    private void buildPillMesh() {
        int arcSteps = 8; // 9 points per 90-deg corner -> 36 perimeter points + 1 closing point = 37
        int segs = 4 * (arcSteps + 1);
        // 6 cross-section rings: back-center, back-face chamfer, back-rim, front-rim, front-face chamfer, front-center
        float[] ringScale = new float[]{ 0.0f, 0.76f, 1.00f, 1.00f, 0.76f, 0.0f };
        float[] ringZ     = new float[]{ -1.00f, -1.00f, -0.52f, 0.52f, 1.00f, 1.00f };
        float[] ringNz    = new float[]{ -1.00f, -0.985f, -0.18f, 0.18f, 0.985f, 1.00f };
        float[] ringNr    = new float[]{  0.00f,  0.172f,  0.984f, 0.984f, 0.172f, 0.00f };
        float[] cornerSx  = new float[]{  1f, -1f, -1f,  1f };
        float[] cornerSy  = new float[]{  1f,  1f, -1f, -1f };

        int rings = ringScale.length;
        int vCount = rings * (segs + 1);
        float[] verts = new float[vCount * FLOATS_PER_VERT];
        short[] idx = new short[(rings - 1) * segs * 6];

        int p = 0;
        for (int r = 0; r < rings; r++) {
            float sc = ringScale[r];
            float z = ringZ[r];
            float nz = ringNz[r];
            float nr = ringNr[r];
            boolean isCenter = (r == 0 || r == rings - 1);
            for (int j = 0; j <= segs; j++) {
                int ptIdx = (j == segs) ? 0 : j;
                int c = ptIdx / (arcSteps + 1);
                int s = ptIdx % (arcSteps + 1);
                double th = (c * 0.5 * Math.PI) + (0.5 * Math.PI * s / arcSteps);
                float ct = (float) Math.cos(th);
                float st = (float) Math.sin(th);

                if (isCenter) {
                    verts[p++] = 0f;
                    verts[p++] = 0f;
                    verts[p++] = z;
                    verts[p++] = 0f;
                    verts[p++] = 0f;
                    verts[p++] = nz;
                } else {
                    // Encode quadrant sign (±2.0) + exact unit-circle arc offset so VS expands ANY (halfW, halfH, cornerR)!
                    verts[p++] = cornerSx[c] * 2.0f + ct * sc;
                    verts[p++] = cornerSy[c] * 2.0f + st * sc;
                    verts[p++] = z;
                    verts[p++] = ct * nr;
                    verts[p++] = st * nr;
                    verts[p++] = nz;
                }
            }
        }
        int ix = 0;
        for (int r = 0; r < rings - 1; r++) {
            for (int j = 0; j < segs; j++) {
                short a = (short) (r * (segs + 1) + j);
                short b = (short) (a + segs + 1);
                short c = (short) (b + 1);
                short d = (short) (a + 1);
                idx[ix++] = a; idx[ix++] = d; idx[ix++] = c;
                idx[ix++] = a; idx[ix++] = c; idx[ix++] = b;
            }
        }
        int[] bufs = uploadIndexed(verts, idx);
        pillVbo = bufs[0]; pillIbo = bufs[1]; pillIdxCount = idx.length;
    }

    // Clean straight open-ended 3D crystal glass cylinder tube (seated cleanly between top & bottom solid cylinder caps!)
    private void buildGlassTubeMesh() {
        int slices = 24;
        int rings = 3; // y = -1, 0, +1
        int vCount = rings * (slices + 1);
        float[] verts = new float[vCount * FLOATS_PER_VERT];
        short[] idx = new short[(rings - 1) * slices * 6];

        float[] ys = new float[]{-1.0f, 0.0f, 1.0f};
        int p = 0;
        for (int r = 0; r < rings; r++) {
            float y = ys[r];
            for (int j = 0; j <= slices; j++) {
                double th = 2.0 * Math.PI * j / slices;
                float ct = (float) Math.cos(th);
                float st = (float) Math.sin(th);
                verts[p++] = ct;
                verts[p++] = y;
                verts[p++] = st;
                verts[p++] = ct;
                verts[p++] = 0f;
                verts[p++] = st;
            }
        }
        int ix = 0;
        for (int r = 0; r < rings - 1; r++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (r * (slices + 1) + j);
                short b = (short) (a + slices + 1);
                short c = (short) (b + 1);
                short d = (short) (a + 1);
                idx[ix++] = a; idx[ix++] = c; idx[ix++] = d;
                idx[ix++] = a; idx[ix++] = b; idx[ix++] = c;
            }
        }
        int[] bufs = uploadIndexed(verts, idx);
        tubeVbo = bufs[0]; tubeIbo = bufs[1]; tubeIdxCount = idx.length;
    }

    // Solid machined 3D chamfered cylinder end-cap (2 of these cap the top & bottom of the glass sidebar tube!)
    private void buildCylinderCapMesh() {
        int slices = 24;
        // Bottom center -> bottom chamfer -> lower wall -> upper wall -> top chamfer -> top center
        float[] rads = new float[]{ 0.0f, 0.84f, 1.0f, 1.0f, 0.84f, 0.0f };
        float[] ys   = new float[]{ -1.0f, -1.0f, -0.72f, 0.72f, 1.0f, 1.0f };
        float[] nys  = new float[]{ -1.0f, -0.78f, 0.0f, 0.0f, 0.78f, 1.0f };
        float[] nrs  = new float[]{  0.0f,  0.62f, 1.0f, 1.0f, 0.62f, 0.0f };

        int rings = rads.length;
        int vCount = rings * (slices + 1);
        float[] verts = new float[vCount * FLOATS_PER_VERT];
        short[] idx = new short[(rings - 1) * slices * 6];

        int p = 0;
        for (int r = 0; r < rings; r++) {
            float rad = rads[r];
            float y = ys[r];
            float ny = nys[r];
            float nr = nrs[r];
            for (int j = 0; j <= slices; j++) {
                double th = 2.0 * Math.PI * j / slices;
                float ct = (float) Math.cos(th);
                float st = (float) Math.sin(th);
                verts[p++] = rad * ct;
                verts[p++] = y;
                verts[p++] = rad * st;
                verts[p++] = nr * ct;
                verts[p++] = ny;
                verts[p++] = nr * st;
            }
        }
        int ix = 0;
        for (int r = 0; r < rings - 1; r++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (r * (slices + 1) + j);
                short b = (short) (a + slices + 1);
                short c = (short) (b + 1);
                short d = (short) (a + 1);
                idx[ix++] = a; idx[ix++] = c; idx[ix++] = d;
                idx[ix++] = a; idx[ix++] = b; idx[ix++] = c;
            }
        }
        int[] bufs = uploadIndexed(verts, idx);
        capVbo = bufs[0]; capIbo = bufs[1]; capIdxCount = idx.length;
    }

    // 3D Torus ring for LiveArea Orbit orbital halo
    private void buildTorusMesh() {
        int majSegs = 36;
        int minSegs = 10;
        float R = 1.0f;
        float rMinor = 0.042f;
        float[] verts = new float[(majSegs + 1) * (minSegs + 1) * FLOATS_PER_VERT];
        short[] idx = new short[majSegs * minSegs * 6];
        int p = 0;
        for (int i = 0; i <= majSegs; i++) {
            double u = 2.0 * Math.PI * i / majSegs;
            float cu = (float) Math.cos(u), su = (float) Math.sin(u);
            for (int j = 0; j <= minSegs; j++) {
                double v = 2.0 * Math.PI * j / minSegs;
                float cv = (float) Math.cos(v), sv = (float) Math.sin(v);
                float radial = R + rMinor * cv;
                verts[p++] = radial * cu;
                verts[p++] = radial * su;
                verts[p++] = rMinor * sv;
                verts[p++] = cv * cu;
                verts[p++] = cv * su;
                verts[p++] = sv;
            }
        }
        int ix = 0;
        for (int i = 0; i < majSegs; i++) {
            for (int j = 0; j < minSegs; j++) {
                short a = (short) (i * (minSegs + 1) + j);
                short b = (short) (a + minSegs + 1);
                short c = (short) (b + 1);
                short d = (short) (a + 1);
                idx[ix++] = a; idx[ix++] = b; idx[ix++] = c;
                idx[ix++] = a; idx[ix++] = c; idx[ix++] = d;
            }
        }
        int[] bufs = uploadIndexed(verts, idx);
        torusVbo = bufs[0]; torusIbo = bufs[1]; torusIdxCount = idx.length;
    }

    private void buildShadowQuad() {
        float[] v = new float[]{
                -1f, -1f, 0f,  0f, 0f, 1f,
                 1f, -1f, 0f,  0f, 0f, 1f,
                -1f,  1f, 0f,  0f, 0f, 1f,
                 1f,  1f, 0f,  0f, 0f, 1f
        };
        int[] b = new int[1];
        GLES20.glGenBuffers(1, b, 0);
        shadowVbo = b[0];
        FloatBuffer fb = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(v).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shadowVbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, v.length * 4, fb, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        totalGpuBytes += v.length * 4;
    }

    private int[] uploadIndexed(float[] verts, short[] idx) {
        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        FloatBuffer vb = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        vb.put(verts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufs[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.length * 4, vb, GLES20.GL_STATIC_DRAW);

        ShortBuffer ib = ByteBuffer.allocateDirect(idx.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        ib.put(idx).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, bufs[1]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, idx.length * 2, ib, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        totalGpuBytes += verts.length * 4 + idx.length * 2;
        return bufs;
    }

    private static float signedPow(double v, double exp) {
        if (Math.abs(v) < 1e-6) return 0f;
        return (float) (Math.signum(v) * Math.pow(Math.abs(v), exp));
    }
}
