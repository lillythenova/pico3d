package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import com.example.R;

/**
 * Packs all 5 tactile studio materials into ONE compact 1024x512 RGB_565 Texture Atlas
 * (4x2 grid of 256x256 tiles) so ALL 100 depth-sorted spheres render with ZERO texture switches!
 *
 * Slots:
 * 0 = Veined Carrara Marble   (col 0, row 0)
 * 1 = Warm Walnut Wood        (col 1, row 0)
 * 2 = Brushed Copper Metal    (col 2, row 0)
 * 3 = Speckled Basalt Stone   (col 3, row 0)
 * 4 = Studio Checkerboard     (col 0, row 1)
 */
public final class TextureManager {

    public static final int MATERIAL_MARBLE = 0;
    public static final int MATERIAL_WOOD = 1;
    public static final int MATERIAL_COPPER = 2;
    public static final int MATERIAL_STONE = 3;
    public static final int MATERIAL_CHECKER = 4;
    public static final int MATERIAL_COUNT = 5;

    private static final int TILE_SIZE = 256;
    private static final int ATLAS_W = 1024;
    private static final int ATLAS_H = 512;

    private int atlasTexId = 0;

    // Tile UV origins inside the 4x2 atlas
    public static final float[] TILE_U = new float[]{0.00f, 0.25f, 0.50f, 0.75f, 0.00f};
    public static final float[] TILE_V = new float[]{0.00f, 0.00f, 0.00f, 0.00f, 0.50f};

    // Per-material PBR-inspired surface response
    public static final float[] SPEC_STRENGTH = new float[]{
            0.95f, // Marble: glossy polished stone
            0.48f, // Wood: warm satin oil
            1.20f, // Copper: bright metallic sheen
            0.30f, // Stone: matte speckled basalt
            0.82f  // Checker: glossy studio enamel
    };

    public static final float[] GLOSS_TIGHT = new float[]{
            0.95f, // Marble
            0.35f, // Wood
            0.85f, // Copper
            0.15f, // Stone
            0.80f  // Checker
    };

    public static final float[] METALLIC = new float[]{
            0.05f, // Marble
            0.00f, // Wood
            0.88f, // Copper (metallic tinted specular)
            0.00f, // Stone
            0.08f  // Checker
    };

    public void loadAll(Context context) {
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        atlasTexId = ids[0];

        Bitmap atlas = Bitmap.createBitmap(ATLAS_W, ATLAS_H, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(atlas);

        drawResourceTile(context, canvas, MATERIAL_MARBLE, R.drawable.img_tex_marble_1797114181434, 0, 0);
        drawResourceTile(context, canvas, MATERIAL_WOOD, R.drawable.img_tex_wood_1797114182012, 1, 0);
        drawResourceTile(context, canvas, MATERIAL_COPPER, R.drawable.img_tex_copper_1797114180754, 2, 0);
        drawResourceTile(context, canvas, MATERIAL_STONE, R.drawable.img_tex_stone_1797114180539, 3, 0);

        Bitmap checker = createStudioCheckerBitmap();
        canvas.drawBitmap(checker, 0, TILE_SIZE, null);
        checker.recycle();

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTexId);
        // GL_LINEAR without mipmaps prevents equirectangular UV wrap seams and maximizes cache speed
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, atlas, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        atlas.recycle();
    }

    public int getAtlasTextureId() {
        return atlasTexId;
    }

    public int getGpuBytes() {
        return (atlasTexId != 0) ? (ATLAS_W * ATLAS_H * 2) : 0;
    }

    private void drawResourceTile(Context context, Canvas canvas, int slot, int resId, int col, int row) {
        Bitmap bmp = decodeCompactRgb565(context, resId);
        if (bmp == null) {
            bmp = createFallbackBitmap(slot);
        }
        Rect dst = new Rect(col * TILE_SIZE, row * TILE_SIZE, (col + 1) * TILE_SIZE, (row + 1) * TILE_SIZE);
        canvas.drawBitmap(bmp, null, dst, null);
        bmp.recycle();
    }

    private Bitmap decodeCompactRgb565(Context context, int resId) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeResource(context.getResources(), resId, bounds);

            int sample = 1;
            int minDim = Math.min(bounds.outWidth, bounds.outHeight);
            while (minDim / (sample * 2) >= TILE_SIZE) {
                sample *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inScaled = false;
            return BitmapFactory.decodeResource(context.getResources(), resId, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap createStudioCheckerBitmap() {
        int size = TILE_SIZE;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
        int[] pixels = new int[size * size];

        final int lightTile = 0xFFECEFF4;
        final int darkTile = 0xFF1A222E;
        final int copperBand = 0xFFE08A4B;
        final int cyanAccent = 0xFF4FD1E5;

        int cellsU = 12;
        int cellsV = 6;
        int cellW = size / cellsU;
        int cellH = size / cellsV;

        for (int y = 0; y < size; y++) {
            int cy = y / Math.max(1, cellH);
            boolean isEquator = Math.abs(y - size / 2) <= 3;
            for (int x = 0; x < size; x++) {
                int cx = x / Math.max(1, cellW);
                boolean isMeridian = (x % (size / 4)) <= 2;

                int color;
                if (isEquator) {
                    color = copperBand;
                } else if (isMeridian && (y > size / 8 && y < size - size / 8)) {
                    color = cyanAccent;
                } else {
                    color = ((cx + cy) % 2 == 0) ? lightTile : darkTile;
                }
                pixels[y * size + x] = color;
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size);
        return bmp;
    }

    private static Bitmap createFallbackBitmap(int slot) {
        int size = TILE_SIZE;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
        int[] pixels = new int[size * size];
        int baseColor = (slot == MATERIAL_MARBLE) ? 0xFFE6ECEA
                : (slot == MATERIAL_WOOD) ? 0xFF6B4226
                : (slot == MATERIAL_COPPER) ? 0xFFC97949 : 0xFF3E444E;
        int stripeColor = (slot == MATERIAL_MARBLE) ? 0xFF1F5E59
                : (slot == MATERIAL_WOOD) ? 0xFF9C6638
                : (slot == MATERIAL_COPPER) ? 0xFFE3A071 : 0xFF7B8594;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double wave = Math.sin(x * 0.08 + Math.sin(y * 0.06) * 2.5);
                pixels[y * size + x] = wave > 0.35 ? stripeColor : baseColor;
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size);
        return bmp;
    }

    public void delete() {
        if (atlasTexId != 0) {
            GLES20.glDeleteTextures(1, new int[]{atlasTexId}, 0);
            atlasTexId = 0;
        }
    }
}
