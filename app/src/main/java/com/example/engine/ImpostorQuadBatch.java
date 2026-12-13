package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Ultra-lightweight pure-Java GLES 2.0 Batched Impostor Quad Mesh.
 * Each sphere (or soft shadow) is just 1 quad = 4 vertices, 2 triangles!
 *
 * Drawing 25 mathematically perfect ray-cast 3D spheres takes only 50 triangles in 1 draw call
 * (just 4 draw calls = 200 triangles total for ALL 100 balls — 144x fewer triangles than meshes!).
 */
public final class ImpostorQuadBatch {

    // Interleaved layout: cornerX, cornerY, instanceId (3 floats = 12 bytes/vertex!)
    private static final int FLOATS_PER_VERTEX = 3;
    private static final int STRIDE_BYTES = FLOATS_PER_VERTEX * 4;

    private final int vboId;
    private final int iboId;
    public final int batchSize;
    public final int gpuBytes;

    public ImpostorQuadBatch(int batchSize) {
        this.batchSize = batchSize;

        float[] verts = new float[batchSize * 4 * FLOATS_PER_VERTEX];
        short[] indices = new short[batchSize * 6];

        int v = 0;
        int idx = 0;
        for (int i = 0; i < batchSize; i++) {
            float id = (float) i;
            short base = (short) (i * 4);

            // 4 corners of [-1, 1]^2 quad
            verts[v++] = -1f; verts[v++] = -1f; verts[v++] = id;
            verts[v++] =  1f; verts[v++] = -1f; verts[v++] = id;
            verts[v++] =  1f; verts[v++] =  1f; verts[v++] = id;
            verts[v++] = -1f; verts[v++] =  1f; verts[v++] = id;

            indices[idx++] = base;
            indices[idx++] = (short) (base + 1);
            indices[idx++] = (short) (base + 2);

            indices[idx++] = base;
            indices[idx++] = (short) (base + 2);
            indices[idx++] = (short) (base + 3);
        }

        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        this.vboId = bufs[0];
        this.iboId = bufs[1];
        this.gpuBytes = verts.length * 4 + indices.length * 2;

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

    public void bind(int cornerLoc, int instLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);

        GLES20.glEnableVertexAttribArray(cornerLoc);
        GLES20.glVertexAttribPointer(cornerLoc, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0);

        GLES20.glEnableVertexAttribArray(instLoc);
        GLES20.glVertexAttribPointer(instLoc, 1, GLES20.GL_FLOAT, false, STRIDE_BYTES, 2 * 4);
    }

    public void drawBatch(int count) {
        int safe = Math.max(0, Math.min(batchSize, count));
        if (safe == 0) return;
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, safe * 6, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    public void unbind(int cornerLoc, int instLoc) {
        if (cornerLoc >= 0) GLES20.glDisableVertexAttribArray(cornerLoc);
        if (instLoc >= 0) GLES20.glDisableVertexAttribArray(instLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void delete() {
        GLES20.glDeleteBuffers(2, new int[]{vboId, iboId}, 0);
    }
}
