package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Pure-Java GLES 2.0 Batched Opaque 3D Sphere VBO/IBO.
 *
 * Packs {@code batchSize} indexed UV-spheres into a single static GPU VBO/IBO with a per-vertex
 * instanceId attribute so 12 high-detail Hero spheres draw in 1 single draw call and 200 Swarm
 * spheres draw in only 7 draw calls — with ZERO discard, ZERO alpha-blend, full backface culling,
 * and 100% Hardware Early-Z / HSR rejection!
 */
public final class BatchedSphereMesh {

    // Interleaved layout: nx, ny, nz, u, v, instanceId (6 floats = 24 bytes/vertex)
    private static final int FLOATS_PER_VERTEX = 6;
    private static final int STRIDE_BYTES = FLOATS_PER_VERTEX * 4;

    private final int vboId;
    private final int iboId;
    public final int batchSize;
    public final int trianglesPerSphere;
    public final int indicesPerSphere;
    public final int gpuBytes;

    public BatchedSphereMesh(int stacks, int slices, int batchSize) {
        this.batchSize = batchSize;
        int vertsPerSphere = (stacks + 1) * (slices + 1);
        // Pole-trimmed: north & south pole stacks emit 1 triangle/slice (skipping zero-area slivers)
        this.trianglesPerSphere = (stacks - 1) * slices * 2;
        this.indicesPerSphere = trianglesPerSphere * 3;

        int totalVerts = vertsPerSphere * batchSize;
        if (totalVerts > 32767) {
            throw new IllegalArgumentException("BatchedSphereMesh exceeds 16-bit index limit: " + totalVerts);
        }

        // Precompute one unit sphere template once
        float[] templateVerts = new float[vertsPerSphere * 5]; // nx, ny, nz, u, v
        int tv = 0;
        for (int i = 0; i <= stacks; i++) {
            float v = (float) i / stacks;
            double phi = v * Math.PI;
            float sinPhi = (float) Math.sin(phi);
            float cosPhi = (float) Math.cos(phi);

            for (int j = 0; j <= slices; j++) {
                float uRaw = (float) j / slices;
                double theta = uRaw * 2.0 * Math.PI;
                float sinTheta = (float) Math.sin(theta);
                float cosTheta = (float) Math.cos(theta);

                templateVerts[tv++] = sinPhi * cosTheta;
                templateVerts[tv++] = cosPhi;
                templateVerts[tv++] = sinPhi * sinTheta;
                templateVerts[tv++] = 1.0f - uRaw;
                templateVerts[tv++] = v;
            }
        }

        float[] allVerts = new float[totalVerts * FLOATS_PER_VERTEX];
        short[] allIndices = new short[indicesPerSphere * batchSize];
        int ringStride = slices + 1;

        int vOut = 0;
        int iOut = 0;
        for (int inst = 0; inst < batchSize; inst++) {
            float instId = (float) inst;
            int baseVert = inst * vertsPerSphere;

            for (int k = 0; k < vertsPerSphere; k++) {
                int src = k * 5;
                allVerts[vOut++] = templateVerts[src];
                allVerts[vOut++] = templateVerts[src + 1];
                allVerts[vOut++] = templateVerts[src + 2];
                allVerts[vOut++] = templateVerts[src + 3];
                allVerts[vOut++] = templateVerts[src + 4];
                allVerts[vOut++] = instId;
            }

            // Counter-clockwise outward-facing triangles for GL_CULL_FACE (GL_BACK), pole-trimmed!
            for (int i = 0; i < stacks; i++) {
                for (int j = 0; j < slices; j++) {
                    short a = (short) (baseVert + i * ringStride + j);
                    short b = (short) (baseVert + (i + 1) * ringStride + j);
                    short c = (short) (baseVert + (i + 1) * ringStride + (j + 1));
                    short d = (short) (baseVert + i * ringStride + (j + 1));

                    if (i > 0) {
                        allIndices[iOut++] = a;
                        allIndices[iOut++] = d;
                        allIndices[iOut++] = b;
                    }
                    if (i < stacks - 1) {
                        allIndices[iOut++] = d;
                        allIndices[iOut++] = c;
                        allIndices[iOut++] = b;
                    }
                }
            }
        }

        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        this.vboId = bufs[0];
        this.iboId = bufs[1];
        this.gpuBytes = allVerts.length * 4 + allIndices.length * 2;

        FloatBuffer vb = ByteBuffer.allocateDirect(allVerts.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        vb.put(allVerts).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, allVerts.length * 4, vb, GLES20.GL_STATIC_DRAW);

        ShortBuffer ib = ByteBuffer.allocateDirect(allIndices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        ib.put(allIndices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, allIndices.length * 2, ib, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void bind(int normalLoc, int uvLoc, int instLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);

        GLES20.glEnableVertexAttribArray(normalLoc);
        GLES20.glVertexAttribPointer(normalLoc, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0);

        GLES20.glEnableVertexAttribArray(uvLoc);
        GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, 3 * 4);

        GLES20.glEnableVertexAttribArray(instLoc);
        GLES20.glVertexAttribPointer(instLoc, 1, GLES20.GL_FLOAT, false, STRIDE_BYTES, 5 * 4);
    }

    public void drawBatch(int count) {
        int safe = Math.max(0, Math.min(batchSize, count));
        if (safe == 0) return;
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, safe * indicesPerSphere, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    public void unbind(int normalLoc, int uvLoc, int instLoc) {
        if (normalLoc >= 0) GLES20.glDisableVertexAttribArray(normalLoc);
        if (uvLoc >= 0) GLES20.glDisableVertexAttribArray(uvLoc);
        if (instLoc >= 0) GLES20.glDisableVertexAttribArray(instLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void delete() {
        GLES20.glDeleteBuffers(2, new int[]{vboId, iboId}, 0);
    }
}
