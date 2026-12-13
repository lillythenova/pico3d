package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Clean, grid-free 3D architectural glass chamber mesh (unit cube [-1, 1]^3 scaled to physics bounds).
 * Stores:
 * - Whisper-light Floor, Ceiling, Left, and Right interior glass panes (back pane omitted so the
 *   PS Vita wave shines cleanly with ~60% less alpha-blend fillrate).
 * - Clean 12-edge architectural glass outline (interior grid lines removed -> 1 fewer draw call
 *   and unobstructed PS Vita silk wave curves!).
 */
public final class GlassBoxMesh {

    private static final int WALL_FLOATS_PER_VERTEX = 6; // px, py, pz, nx, ny, nz
    private static final int WALL_STRIDE_BYTES = WALL_FLOATS_PER_VERTEX * 4;

    private final int wallsVboId;
    private final int frameVboId;
    private final int wallVertexCount;
    private final int frameVertexCount;
    public final int gpuBytes;

    public GlassBoxMesh() {
        // 4 interior faces (Floor, Ceiling, Left, Right = 24 vertices, 8 tris), CCW from INSIDE.
        float[] walls = new float[]{
                // Floor (y = -1, normal +Y)
                -1f, -1f,  1f,   0f, 1f, 0f,
                 1f, -1f,  1f,   0f, 1f, 0f,
                 1f, -1f, -1f,   0f, 1f, 0f,
                -1f, -1f,  1f,   0f, 1f, 0f,
                 1f, -1f, -1f,   0f, 1f, 0f,
                -1f, -1f, -1f,   0f, 1f, 0f,

                // Ceiling (y = +1, normal -Y)
                -1f,  1f, -1f,   0f, -1f, 0f,
                 1f,  1f, -1f,   0f, -1f, 0f,
                 1f,  1f,  1f,   0f, -1f, 0f,
                -1f,  1f, -1f,   0f, -1f, 0f,
                 1f,  1f,  1f,   0f, -1f, 0f,
                -1f,  1f,  1f,   0f, -1f, 0f,

                // Left wall (x = -1, normal +X)
                -1f, -1f,  1f,   1f, 0f, 0f,
                -1f, -1f, -1f,   1f, 0f, 0f,
                -1f,  1f, -1f,   1f, 0f, 0f,
                -1f, -1f,  1f,   1f, 0f, 0f,
                -1f,  1f, -1f,   1f, 0f, 0f,
                -1f,  1f,  1f,   1f, 0f, 0f,

                // Right wall (x = +1, normal -X)
                 1f, -1f, -1f,  -1f, 0f, 0f,
                 1f, -1f,  1f,  -1f, 0f, 0f,
                 1f,  1f,  1f,  -1f, 0f, 0f,
                 1f, -1f, -1f,  -1f, 0f, 0f,
                 1f,  1f,  1f,  -1f, 0f, 0f,
                 1f,  1f, -1f,  -1f, 0f, 0f
        };
        this.wallVertexCount = walls.length / WALL_FLOATS_PER_VERTEX;

        // Clean 12 outer edges of unit cube [-1, 1]^3 (interior grid lines removed!)
        float[] edges = new float[]{
                // Back face
                -1, -1, -1,   1, -1, -1,
                 1, -1, -1,   1,  1, -1,
                 1,  1, -1,  -1,  1, -1,
                -1,  1, -1,  -1, -1, -1,
                // Front face
                -1, -1,  1,   1, -1,  1,
                 1, -1,  1,   1,  1,  1,
                 1,  1,  1,  -1,  1,  1,
                -1,  1,  1,  -1, -1,  1,
                // 4 depth rails
                -1, -1, -1,  -1, -1,  1,
                 1, -1, -1,   1, -1,  1,
                 1,  1, -1,   1,  1,  1,
                -1,  1, -1,  -1,  1,  1
        };
        this.frameVertexCount = edges.length / 3;

        int[] bufs = new int[2];
        GLES20.glGenBuffers(2, bufs, 0);
        this.wallsVboId = bufs[0];
        this.frameVboId = bufs[1];
        this.gpuBytes = walls.length * 4 + edges.length * 4;

        uploadFloatVbo(wallsVboId, walls);
        uploadFloatVbo(frameVboId, edges);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    private static void uploadFloatVbo(int vboId, float[] data) {
        FloatBuffer fb = ByteBuffer.allocateDirect(data.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        fb.put(data).position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.length * 4, fb, GLES20.GL_STATIC_DRAW);
    }

    public void drawLitWalls(int posLoc, int normalLoc) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, wallsVboId);
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, WALL_STRIDE_BYTES, 0);
        if (normalLoc >= 0) {
            GLES20.glEnableVertexAttribArray(normalLoc);
            GLES20.glVertexAttribPointer(normalLoc, 3, GLES20.GL_FLOAT, false, WALL_STRIDE_BYTES, 3 * 4);
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, wallVertexCount);
        GLES20.glDisableVertexAttribArray(posLoc);
        if (normalLoc >= 0) GLES20.glDisableVertexAttribArray(normalLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    /** Draws ONLY the clean 12-edge glass outline harmonized to the active PS Vita wave theme. */
    public int drawFrameEdges(int posLoc, int colorLoc, float r, float g, float b) {
        GLES20.glEnableVertexAttribArray(posLoc);
        GLES20.glLineWidth(2.0f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, frameVboId);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glUniform4f(colorLoc, r, g, b, 0.46f);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, frameVertexCount);
        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return 1;
    }

    public void delete() {
        GLES20.glDeleteBuffers(2, new int[]{wallsVboId, frameVboId}, 0);
    }
}
