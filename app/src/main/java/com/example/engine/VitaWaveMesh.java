package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Ultra-Lightweight Pure-Java OpenGL ES 2.0 PlayStation XMB Twisted Silk Ribbon Mesh (~18 KB VRAM!).
 *
 * Engineered for 100% visual authenticity AND ultra-high FPS (even on software/emulator GL):
 * - 15-vertex (3x5 grid, 16 tris) radial+vertical dark-velvet vignette backdrop -> literally a
 *   1-instruction fragment shader (gl_FragColor = vec4(vSkyCol, 1.0)) with zero per-pixel math!
 * - 3 tightly-braided 3D twisted silk ribbon strands (36x6 quads each = 777 verts, 1,296 tris
 *   total, ONE draw call) confined to a sleek horizontal band (~22% screen height) so ~78% of
 *   the screen incurs ZERO blended wave pixel fillrate!
 */
public final class VitaWaveMesh {

    // Backdrop vertex: x, y, wBot, wMid, wTop, wBloom (6 floats = 24 bytes)
    private static final int BG_FLOATS_PER_VERTEX = 6;
    private static final int BG_STRIDE_BYTES = BG_FLOATS_PER_VERTEX * 4;

    // Ribbon vertex: u [-1.14..1.14], v [-1..1], strandId {0, 1, 2} (3 floats = 12 bytes)
    private static final int WAVE_FLOATS_PER_VERTEX = 3;
    private static final int WAVE_STRIDE_BYTES = WAVE_FLOATS_PER_VERTEX * 4;

    private static final int STRAND_COUNT = 3;
    private static final int SEG_U = 36;
    private static final int SEG_V = 6;

    private final int backdropVboId;
    private final int backdropIboId;
    private final int backdropIndexCount;

    private final int waveVboId;
    private final int waveIboId;
    private final int waveIndexCount;

    public final int triangleCount;
    public final int gpuBytes;

    public VitaWaveMesh() {
        // 1. 3x5 smooth dark-velvet XMB backdrop vignette (15 verts, 16 tris, 1-cycle FS!)
        final float[] colsX = {-1.0f, 0.0f, 1.0f};
        final float[] rowsY = {-1.00f, -0.34f, 0.09f, 0.48f, 1.00f};
        // Per-row (wBot, wMid, wTop) + center/edge bloom boost behind the central silk ribbon
        final float[][] rowWeights = {
                {1.00f, 0.00f, 0.00f, 0.00f, 0.00f}, // y = -1.00 (deep midnight bottom)
                {0.58f, 0.42f, 0.00f, 0.28f, 0.06f}, // y = -0.34
                {0.00f, 1.00f, 0.00f, 1.00f, 0.26f}, // y = +0.09 (luminous ribbon horizon)
                {0.00f, 0.45f, 0.55f, 0.34f, 0.08f}, // y = +0.48
                {0.00f, 0.00f, 1.00f, 0.00f, 0.00f}  // y = +1.00 (deep midnight top)
        };

        float[] bgVerts = new float[5 * 3 * BG_FLOATS_PER_VERTEX];
        int bv = 0;
        for (int r = 0; r < 5; r++) {
            float[] rw = rowWeights[r];
            for (int c = 0; c < 3; c++) {
                boolean isCenter = (c == 1);
                bgVerts[bv++] = colsX[c];
                bgVerts[bv++] = rowsY[r];
                bgVerts[bv++] = rw[0];
                bgVerts[bv++] = rw[1];
                bgVerts[bv++] = rw[2];
                bgVerts[bv++] = isCenter ? rw[3] : rw[4];
            }
        }

        int bgTris = 4 * 2 * 2; // 16 tris
        this.backdropIndexCount = bgTris * 3;
        short[] bgIndices = new short[backdropIndexCount];
        int bi = 0;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 2; c++) {
                short a = (short) (r * 3 + c);
                short b = (short) (r * 3 + c + 1);
                short d = (short) ((r + 1) * 3 + c);
                short e = (short) ((r + 1) * 3 + c + 1);
                bgIndices[bi++] = a;
                bgIndices[bi++] = b;
                bgIndices[bi++] = d;
                bgIndices[bi++] = b;
                bgIndices[bi++] = e;
                bgIndices[bi++] = d;
            }
        }

        // 2. 3 tightly-braided 3D twisted silk ribbon strands packed in ONE static VBO/IBO
        int vertsPerStrand = (SEG_U + 1) * (SEG_V + 1);
        int totalVerts = STRAND_COUNT * vertsPerStrand;
        int trisPerStrand = SEG_U * SEG_V * 2;
        int totalTris = STRAND_COUNT * trisPerStrand;

        this.waveIndexCount = totalTris * 3;
        this.triangleCount = totalTris + bgTris;

        float[] verts = new float[totalVerts * WAVE_FLOATS_PER_VERTEX];
        short[] indices = new short[waveIndexCount];

        int vOut = 0;
        int iOut = 0;
        int rowStride = SEG_U + 1;

        for (int strand = 0; strand < STRAND_COUNT; strand++) {
            float strandId = (float) strand;
            int baseVert = strand * vertsPerStrand;

            for (int iv = 0; iv <= SEG_V; iv++) {
                float v = (2.0f * iv / (float) SEG_V) - 1.0f; // [-1..1] across silk ribbon width
                for (int iu = 0; iu <= SEG_U; iu++) {
                    float u = ((2.0f * iu / (float) SEG_U) - 1.0f) * 1.14f;
                    verts[vOut++] = u;
                    verts[vOut++] = v;
                    verts[vOut++] = strandId;
                }
            }

            for (int iv = 0; iv < SEG_V; iv++) {
                for (int iu = 0; iu < SEG_U; iu++) {
                    short a = (short) (baseVert + iv * rowStride + iu);
                    short b = (short) (baseVert + iv * rowStride + iu + 1);
                    short c = (short) (baseVert + (iv + 1) * rowStride + iu);
                    short d = (short) (baseVert + (iv + 1) * rowStride + iu + 1);

                    indices[iOut++] = a;
                    indices[iOut++] = b;
                    indices[iOut++] = c;

                    indices[iOut++] = b;
                    indices[iOut++] = d;
                    indices[iOut++] = c;
                }
            }
        }

        int[] bufs = new int[4];
        GLES20.glGenBuffers(4, bufs, 0);
        this.backdropVboId = bufs[0];
        this.backdropIboId = bufs[1];
        this.waveVboId = bufs[2];
        this.waveIboId = bufs[3];
        this.gpuBytes = bgVerts.length * 4 + bgIndices.length * 2 + verts.length * 4 + indices.length * 2;

        FloatBuffer bvb = ByteBuffer.allocateDirect(bgVerts.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        bvb.put(bgVerts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, backdropVboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bgVerts.length * 4, bvb, GLES20.GL_STATIC_DRAW);

        ShortBuffer bib = ByteBuffer.allocateDirect(bgIndices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        bib.put(bgIndices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, backdropIboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, bgIndices.length * 2, bib, GLES20.GL_STATIC_DRAW);

        FloatBuffer vb = ByteBuffer.allocateDirect(verts.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        vb.put(verts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, waveVboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.length * 4, vb, GLES20.GL_STATIC_DRAW);

        ShortBuffer ib = ByteBuffer.allocateDirect(indices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        ib.put(indices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, waveIboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.length * 2, ib, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void drawBackdrop(int posLoc, int weightsLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, backdropVboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, backdropIboId);
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, BG_STRIDE_BYTES, 0);
        GLES20.glEnableVertexAttribArray(weightsLoc);
        GLES20.glVertexAttribPointer(weightsLoc, 4, GLES20.GL_FLOAT, false, BG_STRIDE_BYTES, 2 * 4);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, backdropIndexCount, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glDisableVertexAttribArray(weightsLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void drawWaveMesh(int paramLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, waveVboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, waveIboId);
        GLES20.glEnableVertexAttribArray(paramLoc);
        GLES20.glVertexAttribPointer(paramLoc, 3, GLES20.GL_FLOAT, false, WAVE_STRIDE_BYTES, 0);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, waveIndexCount, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(paramLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void delete() {
        GLES20.glDeleteBuffers(4, new int[]{backdropVboId, backdropIboId, waveVboId, waveIboId}, 0);
    }
}
