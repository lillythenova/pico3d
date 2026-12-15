package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.text.TextPaint;
import android.text.TextUtils;

import androidx.core.content.res.ResourcesCompat;

import com.example.R;

import java.util.HashMap;

/**
 * 0-frame-locked Canvas-to-GL text & glyph atlas (512x512 RGBA_8888, 1.0 MB VRAM).
 *
 * Layout:
 * - Dynamic region (y = 0..335): 4 cols x 12 rows = 48 LRU-cached 128x28 cells for crisp
 *   Space Grotesk single-line orb labels, Orbit shortcut tooltips, and A-Z fan names.
 * - Fixed static region (y = 336..512, baked once on GL init):
 *   - 5 Category names ("Home", "All", "Talk", "Media", "Play")
 *   - 28 A-Z rail index glyphs ("★", "A".."Z", "#")
 *   - Fixed UI badges ("▶ START", "SHOTS", "0".."9", "Pin", "Unpin", "Category", "App Info", "Uninstall", "Cleared!", "Rack Again")
 *
 * All text is baked crisp pure-white (+ subtle dark shadow for orb labels) so the GL quad shader
 * can tint any glyph cleanly (dark-navy on active cyan-white pills, bright white on colored pills).
 */
public final class GlLabelAtlas {

    public static final int ATLAS_SIZE = 512;
    private static final int DYN_COLS = 4;
    private static final int DYN_ROWS = 12;
    private static final int DYN_COUNT = DYN_COLS * DYN_ROWS; // 48 LRU cells
    private static final int DYN_CELL_W = 128;
    private static final int DYN_CELL_H = 28;

    // Fixed glyph IDs
    public static final int FIXED_CAT_BASE = 0;          // 0..5 (Home, Games, Social, Media, Tools, Misc)
    public static final int FIXED_AZ_BASE = 6;           // 6..32 (A..Z, # — zero star!)
    public static final int FIXED_START = 33;            // ▶ START
    public static final int FIXED_SHOTS = 34;            // SHOTS
    public static final int FIXED_DIGIT_BASE = 35;       // 35..44 (0..9)
    public static final int FIXED_PIN = 45;
    public static final int FIXED_UNPIN = 46;
    public static final int FIXED_CATEGORY = 47;
    public static final int FIXED_INFO = 48;
    public static final int FIXED_UNINSTALL = 49;
    public static final int FIXED_CLEARED = 50;
    public static final int FIXED_SYM_STAR = 51;
    public static final int FIXED_SYM_CAT = 52;
    public static final int FIXED_SYM_INFO = 53;
    public static final int FIXED_SYM_DEL = 54;
    public static final int FIXED_SYM_GEAR = 55;
    public static final int FIXED_RERACK = 56;
    private static final int FIXED_TOTAL = 57;

    private final HashMap<String, Integer> dynMap = new HashMap<>(DYN_COUNT * 2);
    private final String[] dynText = new String[DYN_COUNT];
    private final float[] dynTextAspect = new float[DYN_COUNT];
    private final int[] dynLastUse = new int[DYN_COUNT];
    private final boolean[] dynDirty = new boolean[DYN_COUNT];
    private int lruTick = 0;

    private final float[] fixedU0 = new float[FIXED_TOTAL];
    private final float[] fixedV0 = new float[FIXED_TOTAL];
    private final float[] fixedUs = new float[FIXED_TOTAL];
    private final float[] fixedVs = new float[FIXED_TOTAL];
    private final float[] fixedAspect = new float[FIXED_TOTAL];

    private int textureId = 0;
    private boolean initialized = false;
    private Typeface typeface = Typeface.DEFAULT_BOLD;
    private TextPaint labelPaint;
    private Bitmap scratchCell;
    private Canvas scratchCanvas;

    public void initGl(Context context) {
        delete();
        try {
            Typeface tf = ResourcesCompat.getFont(context, R.font.space_grotesk);
            if (tf != null) typeface = tf;
        } catch (Throwable ignored) {
            typeface = Typeface.DEFAULT_BOLD;
        }

        labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        labelPaint.setTypeface(Typeface.create(typeface, Typeface.BOLD));
        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        scratchCell = Bitmap.createBitmap(DYN_CELL_W, DYN_CELL_H, Bitmap.Config.ARGB_8888);
        scratchCanvas = new Canvas(scratchCell);

        Bitmap full = Bitmap.createBitmap(ATLAS_SIZE, ATLAS_SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(full);
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        bakeStaticGlyphs(c);

        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        textureId = ids[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, full, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        full.recycle();

        dynMap.clear();
        for (int i = 0; i < DYN_COUNT; i++) {
            dynText[i] = null;
            dynLastUse[i] = 0;
            dynDirty[i] = false;
        }
        initialized = true;
    }

    private void bakeStaticGlyphs(Canvas c) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(Typeface.create(typeface, Typeface.BOLD));
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);

        // 1. Six Play-Store-aligned category names at y=336..364 (6 * 84 = 504 <= 512!)
        String[] cats = new String[]{"Home", "Games", "Social", "Media", "Tools", "Misc"};
        p.setTextSize(17.0f);
        for (int i = 0; i < cats.length; i++) {
            int x = i * 84;
            int y = 336;
            drawCenteredText(c, p, cats[i], x, y, 82, 28, false);
            recordFixed(FIXED_CAT_BASE + i, x, y, 82, 28);
        }

        // 2. 27 A-Z + # ticks at y=366..422 (14 cols x 2 rows of 34x28, zero star!)
        p.setTextSize(19.0f);
        for (int i = 0; i < LauncherWorld.AZ_TICK_COUNT; i++) {
            int col = i % 14;
            int row = i / 14;
            int x = col * 36;
            int y = 366 + row * 28;
            String s = String.valueOf(LauncherWorld.getAzTickChar(i));
            drawCenteredText(c, p, s, x, y, 34, 28, false);
            recordFixed(FIXED_AZ_BASE + i, x, y, 34, 28);
        }

        // 3. Fixed UI badges at y=424..510
        p.setTextSize(17.5f);
        drawCenteredText(c, p, "\u25B6 START", 0, 424, 112, 28, false);
        recordFixed(FIXED_START, 0, 424, 112, 28);

        drawCenteredText(c, p, "SHOTS", 116, 424, 88, 28, false);
        recordFixed(FIXED_SHOTS, 116, 424, 88, 28);

        for (int d = 0; d < 10; d++) {
            int x = 208 + d * 24;
            drawCenteredText(c, p, String.valueOf(d), x, 424, 24, 28, false);
            recordFixed(FIXED_DIGIT_BASE + d, x, 424, 24, 28);
        }

        p.setTextSize(16.0f);
        String[] actions = new String[]{"Pin", "Unpin", "Category", "App Info", "Uninstall", "Cleared!"};
        int[] ids = new int[]{FIXED_PIN, FIXED_UNPIN, FIXED_CATEGORY, FIXED_INFO, FIXED_UNINSTALL, FIXED_CLEARED};
        for (int i = 0; i < actions.length; i++) {
            int x = (i % 4) * 124;
            int y = 456 + (i / 4) * 28;
            drawCenteredText(c, p, actions[i], x, y, 120, 28, true);
            recordFixed(ids[i], x, y, 120, 28);
        }

        // Pool Rerack badge in spare slot on y=424 row (x=448..512 -> 64px)
        p.setTextSize(15.0f);
        drawCenteredText(c, p, "Rack", 448, 424, 62, 28, false);
        recordFixed(FIXED_RERACK, 448, 424, 62, 28);

        // 4. Bold centered 3D sub-orb glyphs at y=484..512, x=256..496
        p.setTextSize(20.5f);
        String[] syms = new String[]{"\u2605", "\u2261", "i", "\u00D7", "\u2699"};
        int[] symIds = new int[]{FIXED_SYM_STAR, FIXED_SYM_CAT, FIXED_SYM_INFO, FIXED_SYM_DEL, FIXED_SYM_GEAR};
        for (int i = 0; i < syms.length; i++) {
            int x = 256 + i * 44;
            int y = 484;
            drawCenteredText(c, p, syms[i], x, y, 40, 28, true);
            recordFixed(symIds[i], x, y, 40, 28);
        }
    }

    private void recordFixed(int id, int px, int py, int w, int h) {
        float inv = 1.0f / ATLAS_SIZE;
        fixedU0[id] = (px + 0.5f) * inv;
        fixedV0[id] = (py + 0.5f) * inv;
        fixedUs[id] = (w - 1.0f) * inv;
        fixedVs[id] = (h - 1.0f) * inv;
        fixedAspect[id] = (float) w / (float) h;
    }

    public void getFixedUv(int fixedId, float[] outUv4, float[] outAspect1) {
        int id = Math.max(0, Math.min(FIXED_TOTAL - 1, fixedId));
        outUv4[0] = fixedU0[id];
        outUv4[1] = fixedV0[id];
        outUv4[2] = fixedUs[id];
        outUv4[3] = fixedVs[id];
        if (outAspect1 != null) outAspect1[0] = fixedAspect[id];
    }

    /**
     * Resolves or allocates an LRU dynamic label cell for {@code text} (must be called on GL thread).
     * Dirty cells are uploaded immediately via glTexSubImage2D on cache miss (0 cost on cache hit!).
     */
    public void getDynamicLabelUv(String rawText, float[] outUv4, float[] outAspect1) {
        if (!initialized || textureId == 0) {
            outUv4[0] = 0f; outUv4[1] = 0f; outUv4[2] = 0.01f; outUv4[3] = 0.01f;
            if (outAspect1 != null) outAspect1[0] = 4.0f;
            return;
        }
        String text = (rawText == null || rawText.isEmpty()) ? " " : rawText;
        lruTick++;
        Integer existing = dynMap.get(text);
        int slot;
        if (existing != null) {
            slot = existing;
            dynLastUse[slot] = lruTick;
        } else {
            // Find least recently used slot
            slot = 0;
            int oldest = Integer.MAX_VALUE;
            for (int i = 0; i < DYN_COUNT; i++) {
                if (dynText[i] == null) {
                    slot = i;
                    break;
                }
                if (dynLastUse[i] < oldest) {
                    oldest = dynLastUse[i];
                    slot = i;
                }
            }
            if (dynText[slot] != null) {
                dynMap.remove(dynText[slot]);
            }
            dynText[slot] = text;
            dynLastUse[slot] = lruTick;
            dynMap.put(text, slot);
            dynDirty[slot] = true;
            bakeAndUploadDynamicCell(slot, text);
        }

        int col = slot % DYN_COLS;
        int row = slot / DYN_COLS;
        float inv = 1.0f / ATLAS_SIZE;
        outUv4[0] = (col * DYN_CELL_W + 0.5f) * inv;
        outUv4[1] = (row * DYN_CELL_H + 0.5f) * inv;
        outUv4[2] = (DYN_CELL_W - 1.0f) * inv;
        outUv4[3] = (DYN_CELL_H - 1.0f) * inv;
        if (outAspect1 != null) outAspect1[0] = dynTextAspect[slot];
    }

    private void bakeAndUploadDynamicCell(int slot, String text) {
        scratchCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        labelPaint.setTextSize(16.5f);
        CharSequence clipped = TextUtils.ellipsize(text, labelPaint, DYN_CELL_W - 10f, TextUtils.TruncateAt.END);
        drawCenteredText(scratchCanvas, labelPaint, clipped.toString(), 0, 0, DYN_CELL_W, DYN_CELL_H, true);
        dynTextAspect[slot] = (float) DYN_CELL_W / (float) DYN_CELL_H;

        int col = slot % DYN_COLS;
        int row = slot / DYN_COLS;
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, col * DYN_CELL_W, row * DYN_CELL_H, scratchCell);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        dynDirty[slot] = false;
    }

    private static void drawCenteredText(
            Canvas canvas, TextPaint paint, String text,
            int x, int y, int w, int h, boolean withShadow
    ) {
        if (withShadow) {
            paint.setShadowLayer(2.6f, 0f, 1.4f, 0xCC030816);
        } else {
            paint.clearShadowLayer();
        }
        Paint.FontMetrics fm = paint.getFontMetrics();
        float cx = x + w * 0.5f;
        float cy = y + h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(text, cx, cy, paint);
    }

    public int getTextureId() {
        return textureId;
    }

    public int getGpuBytes() {
        return initialized ? (ATLAS_SIZE * ATLAS_SIZE * 4) : 0;
    }

    public void delete() {
        if (initialized && textureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
            textureId = 0;
            initialized = false;
        }
        if (scratchCell != null) {
            scratchCell.recycle();
            scratchCell = null;
            scratchCanvas = null;
        }
    }
}
