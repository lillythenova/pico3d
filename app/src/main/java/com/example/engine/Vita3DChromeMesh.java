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
    private int uVp, uModel, uCam, uBaseCol, uParams, uThemeGlow;
    private int aPos, aNormal;

    // 1. Unit 3D beveled pill/capsule (built around a stretched superellipsoid/stadium with real Z thickness!)
    private int pillVbo = 0, pillIbo = 0, pillIdxCount = 0;
    // 2. Unit 3D vertical glass cylinder tube with hemispherical glass end-caps (height [-1..+1], radius 1)
    private int tubeVbo = 0, tubeIbo = 0, tubeIdxCount = 0;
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
        uCam = chromeShader.getUniform("uCameraPos");
        uBaseCol = chromeShader.getUniform("uBaseColor");
        uParams = chromeShader.getUniform("uChromeParams");
        uThemeGlow = chromeShader.getUniform("uThemeGlow");
        aPos = chromeShader.getAttrib("aPos");
        aNormal = chromeShader.getAttrib("aNormal");

        totalGpuBytes = 0;
        buildPillMesh();
        buildGlassTubeMesh();
        buildTorusMesh();
        buildShadowQuad();
    }

    public int getGpuBytes() {
        return totalGpuBytes;
    }

    public void beginFrame(float[] vpMatrix, float camX, float camY, float camZ, float[] curTheme) {
        chromeShader.use();
        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0);
        GLES20.glUniform3f(uCam, camX, camY, camZ);
        GLES20.glUniform3f(uThemeGlow,
                curTheme[15] * 0.45f + curTheme[18] * 0.55f,
                curTheme[16] * 0.45f + curTheme[19] * 0.55f,
                curTheme[17] * 0.45f + curTheme[20] * 0.55f
        );
    }

    /**
     * Draws a solid glossy 3D beveled capsule (Category pill, ▶ START button, 3D page bead, 3D letter badge).
     * Non-uniform scaling (halfW, halfH, halfD) turns the smooth superellipsoid into a sculpted 3D M3E pill!
     */
    public void draw3DCapsule(
            float wx, float wy, float wz,
            float halfW, float halfH, float halfD,
            float rotXDeg, float rotYDeg,
            float r, float g, float b, float a,
            float gloss, float rimBoost
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, wx, wy, wz);
        if (Math.abs(rotYDeg) > 0.05f) Matrix.rotateM(modelMat, 0, rotYDeg, 0f, 1f, 0f);
        if (Math.abs(rotXDeg) > 0.05f) Matrix.rotateM(modelMat, 0, rotXDeg, 1f, 0f, 0f);
        Matrix.scaleM(modelMat, 0, halfW, halfH, halfD);

        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        GLES20.glUniform4f(uBaseCol, r, g, b, a);
        GLES20.glUniform4f(uParams, 0.0f, gloss, rimBoost, 0f);

        bindAndDrawIndexed(pillVbo, pillIbo, pillIdxCount);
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
        GLES20.glUniform4f(uBaseCol, r, g, b, alpha);
        GLES20.glUniform4f(uParams, 1.0f, 1.0f, 1.0f, 0f);

        bindAndDrawIndexed(tubeVbo, tubeIbo, tubeIdxCount);
        GLES20.glCullFace(GLES20.GL_BACK);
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

    // Superellipsoid (pillowy beveled 3D capsule: flat front/back face with rich curved 3D bevel walls!)
    private void buildPillMesh() {
        int stacks = 12;
        int slices = 24;
        float e1 = 0.58f; // crisp rounded bevel along Z thickness
        float e2 = 0.78f; // smooth stadium pill contour in XY
        int vCount = (stacks + 1) * (slices + 1);
        float[] verts = new float[vCount * FLOATS_PER_VERT];
        short[] idx = new short[stacks * slices * 6];

        int p = 0;
        for (int i = 0; i <= stacks; i++) {
            double phi = -Math.PI * 0.5 + Math.PI * i / stacks;
            double cPhi = Math.cos(phi);
            double sPhi = Math.sin(phi);
            float z = signedPow(sPhi, e1);
            float rXY = signedPow(cPhi, e1);
            float nzBase = signedPow(sPhi, 2.0 - e1);
            float nrBase = signedPow(cPhi, 2.0 - e1);

            for (int j = 0; j <= slices; j++) {
                double theta = 2.0 * Math.PI * j / slices;
                double cTh = Math.cos(theta);
                double sTh = Math.sin(theta);
                float x = rXY * signedPow(cTh, e2);
                float y = rXY * signedPow(sTh, e2);

                float nx = nrBase * signedPow(cTh, 2.0 - e2);
                float ny = nrBase * signedPow(sTh, 2.0 - e2);
                float nz = nzBase;
                float nLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nLen < 1e-5f) { nx = 0f; ny = 0f; nz = (z >= 0 ? 1f : -1f); nLen = 1f; }

                verts[p++] = x; verts[p++] = y; verts[p++] = z;
                verts[p++] = nx / nLen; verts[p++] = ny / nLen; verts[p++] = nz / nLen;
            }
        }
        int ix = 0;
        for (int i = 0; i < stacks; i++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (i * (slices + 1) + j);
                short b = (short) (a + slices + 1);
                short c = (short) (b + 1);
                short d = (short) (a + 1);
                idx[ix++] = a; idx[ix++] = d; idx[ix++] = c;
                idx[ix++] = a; idx[ix++] = c; idx[ix++] = b;
            }
        }
        int[] bufs = uploadIndexed(verts, idx);
        pillVbo = bufs[0]; pillIbo = bufs[1]; pillIdxCount = idx.length;
    }

    // Real 3D Crystal Glass Tube: cylindrical shaft + smooth rounded top & bottom hemispherical caps
    private void buildGlassTubeMesh() {
        int slices = 22;
        int capRings = 5;
        int totalRings = capRings * 2 + 2; // bottom cap + cylinder shaft + top cap
        int vCount = (totalRings + 1) * (slices + 1);
        float[] verts = new float[vCount * FLOATS_PER_VERT];
        short[] idx = new short[totalRings * slices * 6];

        float capFrac = 0.06f; // compact hemispherical glass end-caps
        int p = 0;
        for (int r = 0; r <= totalRings; r++) {
            float y, rad, ny, nr;
            if (r <= capRings) {
                double a = -Math.PI * 0.5 + (Math.PI * 0.5) * (r / (double) capRings);
                y = -(1.0f - capFrac) + (float) Math.sin(a) * capFrac;
                rad = (float) Math.cos(a);
                ny = (float) Math.sin(a);
                nr = (float) Math.cos(a);
            } else if (r == capRings + 1) {
                y = 0f; rad = 1f; ny = 0f; nr = 1f;
            } else {
                int kr = r - (capRings + 2);
                double a = (Math.PI * 0.5) * (kr / (double) capRings);
                y = (1.0f - capFrac) + (float) Math.sin(a) * capFrac;
                rad = (float) Math.cos(a);
                ny = (float) Math.sin(a);
                nr = (float) Math.cos(a);
            }
            for (int j = 0; j <= slices; j++) {
                double th = 2.0 * Math.PI * j / slices;
                float ct = (float) Math.cos(th);
                float st = (float) Math.sin(th);
                verts[p++] = rad * ct;
                verts[p++] = y;
                verts[p++] = rad * st;
                float nx = nr * ct;
                float nz = nr * st;
                float nLen = Math.max(1e-5f, (float) Math.sqrt(nx * nx + ny * ny + nz * nz));
                verts[p++] = nx / nLen;
                verts[p++] = ny / nLen;
                verts[p++] = nz / nLen;
            }
        }
        int ix = 0;
        for (int r = 0; r < totalRings; r++) {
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
