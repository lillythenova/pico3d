package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Ultra-lightweight 48-column fullscreen strip VBO/IBO (~1.3 KB VRAM, 98 verts, 96 tris).
 * Precomputing all X-dependent PS3/PS Vita silk wave curves in the vertex shader runs them 49 times
 * per frame instead of millions of fragment invocations while keeping 100% analytical Y precision.
 */
public final class VitaWaveMesh {

    private static final int COLS = 32;
    private static final int FLOATS_PER_VERTEX = 2;
    private static final int STRIDE_BYTES = FLOATS_PER_VERTEX * 4;

    private final int vboId;
    private final int iboId;
    private final int indexCount;

    public final int triangleCount;
    public final int gpuBytes;

    public VitaWaveMesh() {
        int vertCount = (COLS + 1) * 2;
        float[] verts = new float[vertCount * FLOATS_PER_VERTEX];
        int v = 0;
        for (int i = 0; i <= COLS; i++) {
            float x = -1.0f + (2.0f * i / (float) COLS);
            verts[v++] = x; verts[v++] = -1.0f;
            verts[v++] = x; verts[v++] =  1.0f;
        }

        this.triangleCount = COLS * 2;
        this.indexCount = triangleCount * 3;
        short[] indices = new short[indexCount];
        int idx = 0;
        for (int i = 0; i < COLS; i++) {
            short b0 = (short) (i * 2);
            short t0 = (short) (i * 2 + 1);
            short b1 = (short) (i * 2 + 2);
            short t1 = (short) (i * 2 + 3);
            indices[idx++] = b0;
            indices[idx++] = b1;
            indices[idx++] = t0;
            indices[idx++] = b1;
            indices[idx++] = t1;
            indices[idx++] = t0;
        }
        this.gpuBytes = verts.length * 4 + indices.length * 2;

        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        this.vboId = bufs[0];
        this.iboId = bufs[1];

        FloatBuffer vb = ByteBuffer.allocateDirect(verts.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        vb.put(verts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.length * 4, vb, GLES20.GL_STATIC_DRAW);

        ShortBuffer ib = ByteBuffer.allocateDirect(indices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        ib.put(indices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.length * 2, ib, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void drawFullscreenQuad(int posLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void delete() {
        GLES20.glDeleteBuffers(2, new int[]{vboId, iboId}, 0);
    }
}
