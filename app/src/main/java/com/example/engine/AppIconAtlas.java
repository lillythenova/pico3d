package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.opengl.GLES20;
import android.os.Build;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Asynchronous GPU App Icon Atlas (2048x2048 RGBA_8888, up to 256 crisp 124x124 Vita icon tiles).
 *
 * Rasterizes Android AdaptiveIconDrawables & legacy icons at high DPI off the main/GL threads into
 * sharp full-bleed circular art with trilinear mipmaps, extracting each app's dominant rim color.
 */
public final class AppIconAtlas {

    public static final int ATLAS_SIZE = 2048;
    public static final int TILE_SIZE = 124;
    public static final int CELL_STRIDE = 128; // 124px tile + 4px gutter -> 16 * 128 = 2048
    public static final int COLS = 16;
    public static final int MAX_TILES = COLS * COLS; // 256 retina icons in 1 GPU texture (~16-21MB VRAM)

    private static final class PendingUpload {
        final int slot;
        final ByteBuffer rgba;
        final int dominantRgb;
        final int generation;

        PendingUpload(int slot, ByteBuffer rgba, int dominantRgb, int generation) {
            this.slot = slot;
            this.rgba = rgba;
            this.dominantRgb = dominantRgb;
            this.generation = generation;
        }
    }

    private final HashMap<String, Integer> keyToSlot = new HashMap<>(MAX_TILES * 2);
    private final String[] slotKeys = new String[MAX_TILES];
    private final int[] dominantColors = new int[MAX_TILES];
    private final int[] slotRasterizedGen = new int[MAX_TILES];
    private final boolean[] slotUploaded = new boolean[MAX_TILES];
    private int nextSlotCursor = 0;

    private final ConcurrentLinkedQueue<PendingUpload> highPriorityQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<PendingUpload> normalPriorityQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger inFlightJobs = new AtomicInteger(0);
    private volatile int glGeneration = 1;
    private volatile Runnable onTileReadyListener = null;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Vita3D-IconRaster");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });

    private int textureId = 0;
    private boolean glInitialized = false;
    private boolean mipmapsDirty = false;
    private boolean mipmapsReady = false;

    public AppIconAtlas() {
        for (int i = 0; i < MAX_TILES; i++) {
            dominantColors[i] = defaultPaletteForSlot(i);
            slotRasterizedGen[i] = -1;
        }
    }

    public void setOnTileReadyListener(Runnable listener) {
        this.onTileReadyListener = listener;
    }

    /**
     * Writes normalized [u0, v0, uScale, vScale] for {@code slot} with a 1-texel bleed guard
     * so linear/mipmap filtering never bleeds adjacent app icons.
     */
    public static void getTileUvRect(int slot, float[] out4) {
        int s = Math.max(0, Math.min(MAX_TILES - 1, slot));
        int col = s % COLS;
        int row = s / COLS;
        float inv = 1.0f / ATLAS_SIZE;
        float pad = 1.0f;
        float px0 = col * CELL_STRIDE + 2.0f + pad;
        float py0 = row * CELL_STRIDE + 2.0f + pad;
        float span = TILE_SIZE - pad * 2.0f;
        out4[0] = px0 * inv;
        out4[1] = py0 * inv;
        out4[2] = span * inv;
        out4[3] = span * inv;
    }

    public synchronized int allocateOrGetSlot(String key) {
        if (key == null) return 0;
        Integer existing = keyToSlot.get(key);
        if (existing != null) return existing;

        // Prefer any freed slot (e.g., after Private Space locks) before evicting normal app icons
        int slot = -1;
        for (int i = 0; i < MAX_TILES; i++) {
            if (slotKeys[i] == null) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            slot = nextSlotCursor % MAX_TILES;
            nextSlotCursor = (nextSlotCursor + 1) % MAX_TILES;
        }
        String evicted = slotKeys[slot];
        if (evicted != null) {
            keyToSlot.remove(evicted);
        }
        slotKeys[slot] = key;
        slotRasterizedGen[slot] = -1;
        slotUploaded[slot] = false;
        keyToSlot.put(key, slot);
        return slot;
    }

    /** Clears all cached icon slots matching {@code prefix} (e.g., "private:" when Private Space locks). */
    public synchronized void evictKeysWithPrefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) return;
        for (int i = 0; i < MAX_TILES; i++) {
            String k = slotKeys[i];
            if (k != null && k.startsWith(prefix)) {
                keyToSlot.remove(k);
                slotKeys[i] = null;
                slotRasterizedGen[i] = -1;
                slotUploaded[i] = false;
                dominantColors[i] = defaultPaletteForSlot(i);
            }
        }
    }

    public synchronized boolean isSlotRasterized(int slot) {
        return slot >= 0 && slot < MAX_TILES && slotRasterizedGen[slot] == glGeneration;
    }

    public boolean isSlotUploaded(int slot) {
        return slot >= 0 && slot < MAX_TILES && slotUploaded[slot];
    }

    public int getDominantColorArgb(int slot) {
        if (slot < 0 || slot >= MAX_TILES) return 0xFF3FA8FF;
        return dominantColors[slot];
    }

    public void enqueueIconRasterize(String key, Drawable icon, boolean highPriority) {
        final int slot = allocateOrGetSlot(key);
        if (icon == null) return;
        final int gen;
        synchronized (this) {
            gen = glGeneration;
            if (slotRasterizedGen[slot] == gen) return;
            slotRasterizedGen[slot] = gen;
        }
        inFlightJobs.incrementAndGet();
        worker.execute(() -> {
            try {
                if (gen != glGeneration) return;
                PendingUpload upload = rasterizeToVitaTile(slot, icon, gen);
                if (upload != null && gen == glGeneration) {
                    if (highPriority) highPriorityQueue.offer(upload);
                    else normalPriorityQueue.offer(upload);
                    Runnable cb = onTileReadyListener;
                    if (cb != null) cb.run();
                } else {
                    synchronized (AppIconAtlas.this) {
                        if (slotRasterizedGen[slot] == gen) slotRasterizedGen[slot] = -1;
                    }
                }
            } catch (Throwable ignored) {
                synchronized (AppIconAtlas.this) {
                    if (slotRasterizedGen[slot] == gen) slotRasterizedGen[slot] = -1;
                }
            } finally {
                inFlightJobs.decrementAndGet();
            }
        });
    }

    public void initGl() {
        delete();
        synchronized (this) {
            glGeneration++;
            highPriorityQueue.clear();
            normalPriorityQueue.clear();
            for (int i = 0; i < MAX_TILES; i++) {
                slotRasterizedGen[i] = -1;
                slotUploaded[i] = false;
            }
        }
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        textureId = ids[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        // Start with GL_LINEAR until first mipmap chain builds -> avoids 16MB blank CPU buffer fill on Frame 1!
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                ATLAS_SIZE, ATLAS_SIZE, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        );
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        glInitialized = true;
        mipmapsDirty = false;
        mipmapsReady = false;
    }

    /**
     * Drains up to {@code maxPerFrame} freshly rasterized icons directly into the GPU atlas via
     * glTexSubImage2D. Regenerates mipmaps ONCE the full rasterization wave finishes!
     */
    public int uploadPendingBatchOnGlThread(int maxPerFrame) {
        if (!glInitialized || textureId == 0) return 0;
        int uploaded = 0;
        int curGen = glGeneration;
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);

        while (uploaded < maxPerFrame) {
            PendingUpload item = highPriorityQueue.poll();
            if (item == null) item = normalPriorityQueue.poll();
            if (item == null) break;
            if (item.generation != curGen) continue;

            dominantColors[item.slot] = item.dominantRgb;
            int col = item.slot % COLS;
            int row = item.slot / COLS;
            int px = col * CELL_STRIDE + 2;
            int py = row * CELL_STRIDE + 2;
            item.rgba.position(0);
            GLES20.glTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0,
                    px, py, TILE_SIZE, TILE_SIZE,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, item.rgba
            );
            slotUploaded[item.slot] = true;
            uploaded++;
            mipmapsDirty = true;
        }

        if (uploaded > 0 && mipmapsReady) {
            // Keep GL_LINEAR while new tiles have only mip level 0 so mip level 1 never flashes stale/black!
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            mipmapsReady = false;
        }

        if (mipmapsDirty && inFlightJobs.get() == 0 && highPriorityQueue.isEmpty() && normalPriorityQueue.isEmpty()) {
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
            mipmapsReady = true;
            mipmapsDirty = false;
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        return uploaded;
    }

    public boolean hasPendingUploads() {
        return inFlightJobs.get() > 0 || !highPriorityQueue.isEmpty() || !normalPriorityQueue.isEmpty();
    }

    public int getTextureId() {
        return textureId;
    }

    public int getGpuBytes() {
        if (!glInitialized) return 0;
        return (int) (((long) ATLAS_SIZE * ATLAS_SIZE * 4L * 4L) / 3L);
    }

    public void delete() {
        if (glInitialized && textureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
            textureId = 0;
            glInitialized = false;
        }
    }

    public synchronized void markAllForReupload() {
        glGeneration++;
        highPriorityQueue.clear();
        normalPriorityQueue.clear();
        for (int i = 0; i < MAX_TILES; i++) {
            slotRasterizedGen[i] = -1;
            slotUploaded[i] = false;
        }
    }

    private static PendingUpload rasterizeToVitaTile(int slot, Drawable icon, int generation) {
        Bitmap bmp = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int fallback = defaultPaletteForSlot(slot);
        int rimColor;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && icon instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
            // Canonical Android home-screen circle variant: 108dp adaptive art centered on 72dp circle!
            Bitmap src = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888);
            Canvas sc = new Canvas(src);
            int bgOver = Math.round(TILE_SIZE * 0.25f);
            int fgOver = Math.round(TILE_SIZE * 0.20f);
            Drawable bg = adaptive.getBackground();
            if (bg != null) {
                bg.setBounds(-bgOver, -bgOver, TILE_SIZE + bgOver, TILE_SIZE + bgOver);
                bg.draw(sc);
            } else {
                sc.drawColor(fallback);
            }
            Drawable fg = adaptive.getForeground();
            if (fg != null) {
                fg.setBounds(-fgOver, -fgOver, TILE_SIZE + fgOver, TILE_SIZE + fgOver);
                fg.draw(sc);
            }
            rimColor = extractCircularRimColor(src, TILE_SIZE * 0.44f, fallback);
            composeSeamlessCircleTile(canvas, src, rimColor, 1.0f);
            src.recycle();
        } else {
            // Legacy / non-adaptive icon: detect full-bleed box (e.g. Mi Fitness) vs transparent silhouette
            Bitmap src = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888);
            Canvas sc = new Canvas(src);
            icon.setBounds(0, 0, TILE_SIZE, TILE_SIZE);
            icon.draw(sc);

            if (isFilledBoxIcon(src)) {
                // Crop to true circle like Pixel Launcher & extend the perimeter color seamlessly all around the orb!
                rimColor = extractCircularRimColor(src, TILE_SIZE * 0.39f, extractDominantColor(src, fallback));
                composeSeamlessCircleTile(canvas, src, rimColor, 1.07f);
            } else {
                // Freeform transparent logo: pick clean solid seamless color & center crisply inside circle
                int dom = extractDominantColor(src, fallback);
                float lum = (0.299f * Color.red(dom) + 0.587f * Color.green(dom) + 0.114f * Color.blue(dom));
                // Dark monochrome silhouettes (e.g. black molecule/icon) stay readable on crisp soft-white orb
                rimColor = (lum < 58f) ? 0xFFF4F6FA : buildCleanSolidBackdrop(dom);
                canvas.drawColor(rimColor);
                int pad = Math.round(TILE_SIZE * 0.14f);
                icon.setBounds(pad, pad, TILE_SIZE - pad, TILE_SIZE - pad);
                icon.draw(canvas);
            }
            src.recycle();
        }

        int[] argb = new int[TILE_SIZE * TILE_SIZE];
        bmp.getPixels(argb, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE);
        bmp.recycle();

        ByteBuffer buf = ByteBuffer.allocateDirect(TILE_SIZE * TILE_SIZE * 4).order(ByteOrder.nativeOrder());
        for (int c : argb) {
            buf.put((byte) ((c >> 16) & 0xFF));
            buf.put((byte) ((c >> 8) & 0xFF));
            buf.put((byte) (c & 0xFF));
            buf.put((byte) 255); // Opaque enamel orb face
        }
        buf.position(0);
        return new PendingUpload(slot, buf, rimColor, generation);
    }

    /** Clips icon art into a clean Android Home-style circle over its exact rim color for a 100% seamless 3D wrap! */
    private static void composeSeamlessCircleTile(Canvas dst, Bitmap src, int rimColor, float zoom) {
        dst.drawColor(rimColor);
        float cx = TILE_SIZE * 0.5f;
        float cy = TILE_SIZE * 0.5f;
        float clipR = TILE_SIZE * 0.465f;

        dst.save();
        Path circle = new Path();
        circle.addCircle(cx, cy, clipR, Path.Direction.CW);
        dst.clipPath(circle);
        if (Math.abs(zoom - 1.0f) > 0.005f) {
            dst.scale(zoom, zoom, cx, cy);
        }
        Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        dst.drawBitmap(src, 0f, 0f, imgPaint);
        dst.restore();

        // Ultra-subtle 2.5px feather ring at the circle edge so the transition into rimColor is 100% invisible on 3D spheres
        int transparentRim = Color.argb(0, Color.red(rimColor), Color.green(rimColor), Color.blue(rimColor));
        Paint feather = new Paint(Paint.ANTI_ALIAS_FLAG);
        feather.setShader(new RadialGradient(
                cx, cy, clipR + 1.5f,
                new int[]{transparentRim, transparentRim, rimColor},
                new float[]{0.0f, 0.90f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        dst.drawRect(0f, 0f, TILE_SIZE, TILE_SIZE, feather);
    }

    private static boolean isFilledBoxIcon(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int opaqueCount = 0;
        float[] pts = new float[]{
                0.22f, 0.22f, 0.78f, 0.22f, 0.22f, 0.78f, 0.78f, 0.78f,
                0.50f, 0.12f, 0.50f, 0.88f, 0.12f, 0.50f, 0.88f, 0.50f
        };
        for (int i = 0; i < pts.length; i += 2) {
            int px = Math.max(0, Math.min(w - 1, Math.round(pts[i] * w)));
            int py = Math.max(0, Math.min(h - 1, Math.round(pts[i + 1] * h)));
            if (((bmp.getPixel(px, py) >>> 24) & 0xFF) >= 180) {
                opaqueCount++;
            }
        }
        return opaqueCount >= 6;
    }

    /** Samples 48 pixels along the circular outer perimeter so the 3D orb wraps seamlessly in the exact edge color! */
    private static int extractCircularRimColor(Bitmap bmp, float radiusPx, int fallback) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        int samples = 48;
        int[] cols = new int[samples];
        int valid = 0;
        for (int i = 0; i < samples; i++) {
            double ang = (2.0 * Math.PI * i) / samples;
            int px = Math.max(0, Math.min(w - 1, Math.round(cx + (float) Math.cos(ang) * radiusPx)));
            int py = Math.max(0, Math.min(h - 1, Math.round(cy + (float) Math.sin(ang) * radiusPx)));
            int c = bmp.getPixel(px, py);
            if (((c >>> 24) & 0xFF) >= 200) {
                cols[valid++] = c;
            }
        }
        if (valid < 6) return fallback;

        // Pick the mode color cluster along the rim (robust against foreground strokes crossing the rim!)
        int bestIdx = 0;
        int bestNeighbors = -1;
        for (int i = 0; i < valid; i++) {
            int ri = Color.red(cols[i]), gi = Color.green(cols[i]), bi = Color.blue(cols[i]);
            int near = 0;
            for (int j = 0; j < valid; j++) {
                int dr = ri - Color.red(cols[j]);
                int dg = gi - Color.green(cols[j]);
                int db = bi - Color.blue(cols[j]);
                if (dr * dr + dg * dg + db * db <= 1600) {
                    near++;
                }
            }
            if (near > bestNeighbors) {
                bestNeighbors = near;
                bestIdx = i;
            }
        }
        int mr = Color.red(cols[bestIdx]), mg = Color.green(cols[bestIdx]), mb = Color.blue(cols[bestIdx]);
        int rSum = 0, gSum = 0, bSum = 0, n = 0;
        for (int i = 0; i < valid; i++) {
            int dr = mr - Color.red(cols[i]);
            int dg = mg - Color.green(cols[i]);
            int db = mb - Color.blue(cols[i]);
            if (dr * dr + dg * dg + db * db <= 1600) {
                rSum += Color.red(cols[i]);
                gSum += Color.green(cols[i]);
                bSum += Color.blue(cols[i]);
                n++;
            }
        }
        return (n > 0) ? Color.rgb(rSum / n, gSum / n, bSum / n) : cols[bestIdx];
    }

    private static int buildCleanSolidBackdrop(int baseArgb) {
        float[] hsv = new float[3];
        Color.colorToHSV(baseArgb, hsv);
        hsv[1] = Math.min(0.82f, Math.max(0.32f, hsv[1]));
        hsv[2] = Math.min(0.92f, Math.max(0.42f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    private static int extractDominantColor(Bitmap bmp, int fallback) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        float rSum = 0f, gSum = 0f, bSum = 0f, wSum = 0f;
        float[] hsv = new float[3];
        for (int y = h / 6; y < h * 5 / 6; y += 3) {
            for (int x = w / 6; x < w * 5 / 6; x += 3) {
                int c = bmp.getPixel(x, y);
                int a = (c >>> 24) & 0xFF;
                if (a < 180) continue;
                Color.colorToHSV(c, hsv);
                float weight = 0.25f + hsv[1] * 2.2f;
                rSum += ((c >> 16) & 0xFF) * weight;
                gSum += ((c >> 8) & 0xFF) * weight;
                bSum += (c & 0xFF) * weight;
                wSum += weight;
            }
        }
        if (wSum < 1f) return fallback;
        int r = Math.max(0, Math.min(255, Math.round(rSum / wSum)));
        int g = Math.max(0, Math.min(255, Math.round(gSum / wSum)));
        int b = Math.max(0, Math.min(255, Math.round(bSum / wSum)));
        return Color.rgb(r, g, b);
    }

    private static int defaultPaletteForSlot(int slot) {
        int[] palette = new int[]{
                0xFF22B866, 0xFF2B88F0, 0xFF5674A8, 0xFF2E68E6,
                0xFFE84878, 0xFF20A898, 0xFFE89828, 0xFF7B4CE8
        };
        return palette[Math.abs(slot) % palette.length];
    }
}
