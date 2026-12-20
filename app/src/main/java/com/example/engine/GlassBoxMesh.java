package com.example.engine;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Deep 3D Architectural Glass Chamber Mesh (unit cube [-1, 1]^3 scaled to physics bounds).
 *
 * Renders unmistakable 3D recessed room perspective while staying featherweight (<140 verts!):
 * - 5 translucent depth-graded interior glass walls (Floor, Ceiling, Left, Right, subtle Back pane)
 * - Crisp 12-edge bright outer crystal frame
 * - Subtle perspective depth-grid lines on Floor, Left Wall, Right Wall & Back Wall converging into depth
 */
public final class GlassBoxMesh {

    private static final int WALL_FLOATS_PER_VERTEX = 6; // px, py, pz, nx, ny, nz
    private static final int WALL_STRIDE_BYTES = WALL_FLOATS_PER_VERTEX * 4;

    private final int wallsVboId;
    private final int frameVboId;
    private final int gridVboId;
    private final int wallVertexCount;
    private final int frameVertexCount;
    private final int gridVertexCount;
    public final int gpuBytes;

    public GlassBoxMesh() {
        // 5 interior faces (Floor, Ceiling, Left, Right, Back = 30 vertices, 10 tris), CCW from INSIDE.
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
                 1f,  1f, -1f,  -1f, 0f, 0f,

                // Back wall (z = -1, normal +Z)
                -1f, -1f, -1f,   0f, 0f, 1f,
                 1f, -1f, -1f,   0f, 0f, 1f,
                 1f,  1f, -1f,   0f, 0f, 1f,
                -1f, -1f, -1f,   0f, 0f, 1f,
                 1f,  1f, -1f,   0f, 0f, 1f,
                -1f,  1f, -1f,   0f, 0f, 1f
        };
        this.wallVertexCount = walls.length / WALL_FLOATS_PER_VERTEX;

        // Clean 12 outer edges of unit cube [-1, 1]^3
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
                // 4 receding perspective depth rails
                -1, -1, -1,  -1, -1,  1,
                 1, -1, -1,   1, -1,  1,
                 1,  1, -1,   1,  1,  1,
                -1,  1, -1,  -1,  1,  1
        };
        this.frameVertexCount = edges.length / 3;

        // Subtle architectural 3D perspective depth ribs (converging floor/wall/ceiling depth cues!)
        float[] zSlices = new float[]{-0.50f, 0.0f, 0.50f};
        float[] xyDivs = new float[]{-0.50f, 0.0f, 0.50f};
        // 3 depth rings (4 segments each = 12) + 3 floor Z-rails + 3 ceiling Z-rails + 3 left Z-rails + 3 right Z-rails = 24 segments
        float[] grid = new float[(zSlices.length * 4 + xyDivs.length * 4) * 6];
        int p = 0;
        for (float z : zSlices) {
            // Floor cross-rib
            grid[p++] = -1f; grid[p++] = -1f; grid[p++] = z;  grid[p++] =  1f; grid[p++] = -1f; grid[p++] = z;
            // Ceiling cross-rib
            grid[p++] = -1f; grid[p++] =  1f; grid[p++] = z;  grid[p++] =  1f; grid[p++] =  1f; grid[p++] = z;
            // Left wall vertical depth rib
            grid[p++] = -1f; grid[p++] = -1f; grid[p++] = z;  grid[p++] = -1f; grid[p++] =  1f; grid[p++] = z;
            // Right wall vertical depth rib
            grid[p++] =  1f; grid[p++] = -1f; grid[p++] = z;  grid[p++] =  1f; grid[p++] =  1f; grid[p++] = z;
        }
        for (float d : xyDivs) {
            // Floor receding Z-lines (converge straight to the 3D vanishing point!)
            grid[p++] = d;  grid[p++] = -1f; grid[p++] = -1f; grid[p++] = d;  grid[p++] = -1f; grid[p++] = 1f;
            // Ceiling receding Z-lines
            grid[p++] = d;  grid[p++] =  1f; grid[p++] = -1f; grid[p++] = d;  grid[p++] =  1f; grid[p++] = 1f;
            // Left wall receding Z-lines
            grid[p++] = -1f; grid[p++] = d;  grid[p++] = -1f; grid[p++] = -1f; grid[p++] = d;  grid[p++] = 1f;
            // Right wall receding Z-lines
            grid[p++] =  1f; grid[p++] = d;  grid[p++] = -1f; grid[p++] =  1f; grid[p++] = d;  grid[p++] = 1f;
        }
        this.gridVertexCount = p / 3;

        int[] bufs = new int[3];
        GLES20.glGenBuffers(3, bufs, 0);
        this.wallsVboId = bufs[0];
        this.frameVboId = bufs[1];
        this.gridVboId = bufs[2];
        this.gpuBytes = walls.length * 4 + edges.length * 4 + p * 4;

        uploadFloatVbo(wallsVboId, walls);
        uploadFloatVbo(frameVboId, edges);
        uploadFloatVbo(gridVboId, grid);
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

    /** Draws crisp outer 12-edge crystal glass box frame + subtle converging 3D perspective depth ribs. */
    public int drawFrameEdges(int posLoc, int colorLoc, float r, float g, float b) {
        GLES20.glEnableVertexAttribArray(posLoc);

        // 1. Subtle recessed interior perspective ribs (sells immediate 3D room depth!)
        GLES20.glLineWidth(1.5f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVboId);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glUniform4f(colorLoc, r * 0.85f + 0.15f, g * 0.88f + 0.12f, b * 0.92f + 0.08f, 0.24f);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount);

        // 2. Bright outer architectural glass corner edges
        GLES20.glLineWidth(2.6f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, frameVboId);
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glUniform4f(colorLoc, r * 0.65f + 0.35f, g * 0.68f + 0.32f, b * 0.72f + 0.28f, 0.68f);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, frameVertexCount);

        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        return 2;
    }

    public void delete() {
        GLES20.glDeleteBuffers(3, new int[]{wallsVboId, frameVboId, gridVboId}, 0);
    }
}
