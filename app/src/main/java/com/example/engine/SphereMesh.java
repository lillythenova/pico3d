package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Generates a single shared, silky-smooth indexed 3D UV-sphere stored in static GPU VBO/IBO memory.
 * 24 stacks x 32 slices (1,536 triangles, backface-culled to ~768 visible) gives a completely
 * round silhouette while staying ultra-fast even on low-end / potato mobile GPUs.
 */
public final class SphereMesh {

    public static final int DEFAULT_STACKS = 24;
    public static final int DEFAULT_SLICES = 32;

    private static final int FLOATS_PER_VERTEX = 8; // px, py, pz, nx, ny, nz, u, v
    private static final int STRIDE_BYTES = FLOATS_PER_VERTEX * 4;

    private final int vboId;
    private final int iboId;
    private final int wireIboId;
    public final int triangleIndexCount;
    public final int triangleCount;
    public final int wireIndexCount;
    public final int vertexCount;
    public final int gpuBytes;

    public SphereMesh() {
        this(DEFAULT_STACKS, DEFAULT_SLICES);
    }

    public SphereMesh(int stacks, int slices) {
        this.vertexCount = (stacks + 1) * (slices + 1);
        float[] vertices = new float[vertexCount * FLOATS_PER_VERTEX];

        int vIdx = 0;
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

                float x = sinPhi * cosTheta;
                float y = cosPhi;
                float z = sinPhi * sinTheta;

                // Position (unit sphere)
                vertices[vIdx++] = x;
                vertices[vIdx++] = y;
                vertices[vIdx++] = z;
                // Outward surface normal
                vertices[vIdx++] = x;
                vertices[vIdx++] = y;
                vertices[vIdx++] = z;
                // Equirectangular UV (flipped U so textures read naturally left-to-right)
                vertices[vIdx++] = 1.0f - uRaw;
                vertices[vIdx++] = v;
            }
        }

        // Counter-clockwise outward-facing triangles for GL_CULL_FACE (GL_BACK)
        this.triangleCount = stacks * slices * 2;
        this.triangleIndexCount = triangleCount * 3;
        short[] indices = new short[triangleIndexCount];
        int idx = 0;
        int ringStride = slices + 1;

        for (int i = 0; i < stacks; i++) {
            for (int j = 0; j < slices; j++) {
                short a = (short) (i * ringStride + j);
                short b = (short) ((i + 1) * ringStride + j);
                short c = (short) ((i + 1) * ringStride + (j + 1));
                short d = (short) (i * ringStride + (j + 1));

                indices[idx++] = a;
                indices[idx++] = d;
                indices[idx++] = b;

                indices[idx++] = d;
                indices[idx++] = c;
                indices[idx++] = b;
            }
        }

        // Clean CAD wireframe rings (every 2nd latitude ring + every 2nd longitude meridian)
        int latRings = 0;
        for (int i = 2; i < stacks; i += 2) latRings++;
        int lonMeridians = 0;
        for (int j = 0; j < slices; j += 2) lonMeridians++;

        this.wireIndexCount = (latRings * slices + lonMeridians * stacks) * 2;
        short[] wireIndices = new short[wireIndexCount];
        int wIdx = 0;

        for (int i = 2; i < stacks; i += 2) {
            for (int j = 0; j < slices; j++) {
                wireIndices[wIdx++] = (short) (i * ringStride + j);
                wireIndices[wIdx++] = (short) (i * ringStride + (j + 1));
            }
        }
        for (int j = 0; j < slices; j += 2) {
            for (int i = 0; i < stacks; i++) {
                wireIndices[wIdx++] = (short) (i * ringStride + j);
                wireIndices[wIdx++] = (short) ((i + 1) * ringStride + j);
            }
        }

        int[] buffers = new int[3];
        GLES20.glGenBuffers(3, buffers, 0);
        this.vboId = buffers[0];
        this.iboId = buffers[1];
        this.wireIboId = buffers[2];
        this.gpuBytes = vertices.length * 4 + indices.length * 2 + wireIndices.length * 2;

        FloatBuffer vb = ByteBuffer.allocateDirect(vertices.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        vb.put(vertices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.length * 4, vb, GLES20.GL_STATIC_DRAW);

        ShortBuffer ib = ByteBuffer.allocateDirect(indices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        ib.put(indices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.length * 2, ib, GLES20.GL_STATIC_DRAW);

        ShortBuffer wib = ByteBuffer.allocateDirect(wireIndices.length * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer();
        wib.put(wireIndices).position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, wireIboId);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, wireIndices.length * 2, wib, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void bindSolidAttributes(int posLoc, int normalLoc, int uvLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, iboId);

        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0);

        if (normalLoc >= 0) {
            GLES20.glEnableVertexAttribArray(normalLoc);
            GLES20.glVertexAttribPointer(normalLoc, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, 3 * 4);
        }
        if (uvLoc >= 0) {
            GLES20.glEnableVertexAttribArray(uvLoc);
            GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, STRIDE_BYTES, 6 * 4);
        }
    }

    public void drawSolid() {
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, triangleIndexCount, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    public void bindPositionOnlyForWireframe(int posLoc, boolean useWireEdges) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, useWireEdges ? wireIboId : iboId);
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0);
    }

    public void drawWireframe() {
        GLES20.glDrawElements(GLES20.GL_LINES, wireIndexCount, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    public void unbind(int posLoc, int normalLoc, int uvLoc) {
        if (posLoc >= 0) GLES20.glDisableVertexAttribArray(posLoc);
        if (normalLoc >= 0) GLES20.glDisableVertexAttribArray(normalLoc);
        if (uvLoc >= 0) GLES20.glDisableVertexAttribArray(uvLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void delete() {
        int[] ids = new int[]{vboId, iboId, wireIboId};
        GLES20.glDeleteBuffers(3, ids, 0);
    }
}
