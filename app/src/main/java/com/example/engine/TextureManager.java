package com.example.engine;

import android.content.Context;
import android.opengl.GLES20;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Instant-boot mipmapped PBR + PS3/PS Vita silk texture loader.
 *
 * Loads 6 offline-baked, illumination-leveled, reflectance-calibrated RGBA textures from
 * assets/pico3d_textures.pack (pre-inflated asynchronously from MainActivity.onCreate) directly
 * into OpenGL ES 2.0 via glTexImage2D with zero runtime JPEG decoding, zero Bitmap allocations,
 * zero premultiplied-alpha distortion, and zero FBM CPU loops on cold boot.
 *
 * Slots:
 * 0 = Veined Carrara Marble (256x256)
 * 1 = Warm Walnut Wood (256x256)
 * 2 = Brushed Copper Metal (128x128)
 * 3 = Honed Basalt Stone (128x128)
 * 4 = Studio Checkerboard (256x256)
 * 5 = PS3/PS Vita 4-Channel Silk Flow (128x128)
 */
public final class TextureManager {

    public static final int MATERIAL_MARBLE = 0;
    public static final int MATERIAL_WOOD = 1;
    public static final int MATERIAL_COPPER = 2;
    public static final int MATERIAL_STONE = 3;
    public static final int MATERIAL_CHECKER = 4;
    public static final int MATERIAL_COUNT = 5;

    private static final int PACK_MAGIC = 0x50335458; // "P3TX"
    private static final int PACK_SLOT_COUNT = MATERIAL_COUNT + 1;
    private static final String PACK_ASSET_NAME = "pico3d_textures.pack";

    private static final int TILE_SIZE_DETAIL = 256;
    private static final int TILE_SIZE_COMPACT = 128;
    private static final int WAVE_TEX_SIZE = 128;
    public static final int WAVE_ONLY_GPU_BYTES = (WAVE_TEX_SIZE * WAVE_TEX_SIZE * 4 * 4) / 3;

    private static int tileSizeForSlot(int slot) {
        return (slot == MATERIAL_COPPER || slot == MATERIAL_STONE) ? TILE_SIZE_COMPACT : TILE_SIZE_DETAIL;
    }

    // Physically-based material parameters (GGX roughness, metallic, alpha rough variation, triplanar scale)
    public static final float[] ROUGHNESS = new float[]{
            0.18f, // Marble: polished stone
            0.42f, // Wood: hand-rubbed satin oil
            0.26f, // Copper: brushed solid metal
            0.78f, // Stone: honed matte terrazzo/basalt
            0.22f  // Checker: satin studio calibration ceramic
    };

    public static final float[] METALLIC = new float[]{
            0.00f, // Marble
            0.00f, // Wood
            0.92f, // Copper (metallic tinted GGX + environment reflection)
            0.00f, // Stone
            0.04f  // Checker
    };

    public static final float[] ROUGH_VAR = new float[]{
            0.24f, // Marble: veins slightly rougher than polished body
            0.28f, // Wood: grain pores rougher than smooth fiber
            0.22f, // Copper: micro-brush specular variation
            0.20f, // Stone: mineral chips subtly smoother than mortar
            0.16f  // Checker: subtle tile seam matte groove
    };

    public static final float[] TILE_SCALE = new float[]{
            0.58f, // Marble
            0.66f, // Wood
            0.72f, // Copper
            0.42f, // Stone (larger architectural terrazzo pebbles, zero static noise)
            1.00f  // Checker (equirectangular calibration globe)
    };

    public static final float[] USE_TRIPLANAR = new float[]{
            1.0f, // Marble: seamless 3D triplanar (zero pole pinch!)
            1.0f, // Wood: seamless 3D triplanar (zero bullseye swirl!)
            1.0f, // Copper: seamless 3D triplanar (zero pole star!)
            1.0f, // Stone: seamless 3D triplanar (zero pole stretch!)
            0.0f  // Checker: clean anti-aliased calibration globe
    };

    private static final class DecodedPack {
        final int[] sizes = new int[PACK_SLOT_COUNT];
        final ByteBuffer[] pixels = new ByteBuffer[PACK_SLOT_COUNT];
    }

    private static final Object PREWARM_LOCK = new Object();
    private static boolean prewarmInFlight = false;
    private static DecodedPack prewarmedPack = null;

    private final int[] materialTexIds = new int[MATERIAL_COUNT];
    private final int[] uploadedSizes = new int[PACK_SLOT_COUNT];
    private int waveTexId = 0;
    private boolean waveLoaded = false;
    private boolean materialsLoaded = false;

    /**
     * Kicks off background decompression of pico3d_textures.pack right from MainActivity.onCreate()
     * so RGBA buffers are already sitting in RAM by the time EGL invokes onSurfaceCreated().
     */
    public static void prewarmAsync(Context context) {
        final Context appCtx = context.getApplicationContext();
        synchronized (PREWARM_LOCK) {
            if (prewarmInFlight || prewarmedPack != null) return;
            prewarmInFlight = true;
        }
        Thread t = new Thread(() -> {
            DecodedPack pack = readPack(appCtx);
            synchronized (PREWARM_LOCK) {
                prewarmedPack = pack;
                prewarmInFlight = false;
                PREWARM_LOCK.notifyAll();
            }
        }, "Pico3D-TexPrewarm");
        t.setPriority(Thread.MAX_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    private static DecodedPack consumePrewarmedOrLoad(Context context) {
        synchronized (PREWARM_LOCK) {
            while (prewarmInFlight) {
                try {
                    PREWARM_LOCK.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (prewarmedPack != null) {
                DecodedPack pack = prewarmedPack;
                prewarmedPack = null; // Free CPU buffers immediately after GL upload
                return pack;
            }
        }
        return readPack(context);
    }

    private static DecodedPack readPack(Context context) {
        try (InputStream raw = context.getAssets().open(PACK_ASSET_NAME);
             DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 65536))) {
            int magic = in.readInt();
            int count = in.readInt();
            if (magic != PACK_MAGIC || count != PACK_SLOT_COUNT) {
                return null;
            }
            DecodedPack pack = new DecodedPack();
            byte[] scratch = new byte[65536];
            for (int i = 0; i < PACK_SLOT_COUNT; i++) {
                int sz = in.readInt();
                int byteLen = sz * sz * 4;
                ByteBuffer buf = ByteBuffer.allocateDirect(byteLen).order(ByteOrder.nativeOrder());
                int remaining = byteLen;
                while (remaining > 0) {
                    int n = in.read(scratch, 0, Math.min(scratch.length, remaining));
                    if (n < 0) return null;
                    buf.put(scratch, 0, n);
                    remaining -= n;
                }
                buf.position(0);
                pack.sizes[i] = sz;
                pack.pixels[i] = buf;
            }
            return pack;
        } catch (IOException ignored) {
            return null;
        }
    }

    /**
     * Ultra-lean launcher boot path: uploads ONLY the 128x128 PS3/PS Vita silk wave texture (~85 KB)
     * and keeps the 5 legacy sandbox PBR textures unloaded until "3D Physics Chamber" is opened.
     */
    public void loadWaveOnly(Context context) {
        delete();
        int[] wIds = new int[1];
        GLES20.glGenTextures(1, wIds, 0);
        waveTexId = wIds[0];

        DecodedPack pack = consumePrewarmedOrLoad(context);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        if (pack != null && pack.pixels[MATERIAL_COUNT] != null) {
            uploadRgba(waveTexId, pack.sizes[MATERIAL_COUNT], pack.pixels[MATERIAL_COUNT], true);
            uploadedSizes[MATERIAL_COUNT] = pack.sizes[MATERIAL_COUNT];
        } else {
            ByteBuffer fb = createTinyFallback(MATERIAL_COUNT);
            uploadRgba(waveTexId, 4, fb, true);
            uploadedSizes[MATERIAL_COUNT] = 4;
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        waveLoaded = true;
        materialsLoaded = false;
    }

    /** Lazy-loads the 5 marble/wood/copper/stone/checker PBR textures only for Sandbox mode. */
    public void ensureSandboxMaterialsLoaded(Context context) {
        if (materialsLoaded) return;
        if (!waveLoaded) {
            loadAll(context);
            return;
        }
        GLES20.glGenTextures(MATERIAL_COUNT, materialTexIds, 0);
        DecodedPack pack = readPack(context);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        for (int slot = 0; slot < MATERIAL_COUNT; slot++) {
            boolean repeatT = (slot != MATERIAL_CHECKER);
            if (pack != null && pack.pixels[slot] != null) {
                uploadRgba(materialTexIds[slot], pack.sizes[slot], pack.pixels[slot], repeatT);
                uploadedSizes[slot] = pack.sizes[slot];
            } else {
                ByteBuffer fb = createTinyFallback(slot);
                uploadRgba(materialTexIds[slot], 4, fb, repeatT);
                uploadedSizes[slot] = 4;
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        materialsLoaded = true;
    }

    public void loadAll(Context context) {
        delete();
        GLES20.glGenTextures(MATERIAL_COUNT, materialTexIds, 0);
        int[] wIds = new int[1];
        GLES20.glGenTextures(1, wIds, 0);
        waveTexId = wIds[0];

        DecodedPack pack = consumePrewarmedOrLoad(context);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);

        for (int slot = 0; slot < MATERIAL_COUNT; slot++) {
            boolean repeatT = (slot != MATERIAL_CHECKER);
            if (pack != null && pack.pixels[slot] != null) {
                uploadRgba(materialTexIds[slot], pack.sizes[slot], pack.pixels[slot], repeatT);
                uploadedSizes[slot] = pack.sizes[slot];
            } else {
                ByteBuffer fb = createTinyFallback(slot);
                uploadRgba(materialTexIds[slot], 4, fb, repeatT);
                uploadedSizes[slot] = 4;
            }
        }

        if (pack != null && pack.pixels[MATERIAL_COUNT] != null) {
            uploadRgba(waveTexId, pack.sizes[MATERIAL_COUNT], pack.pixels[MATERIAL_COUNT], true);
            uploadedSizes[MATERIAL_COUNT] = pack.sizes[MATERIAL_COUNT];
        } else {
            ByteBuffer fb = createTinyFallback(MATERIAL_COUNT);
            uploadRgba(waveTexId, 4, fb, true);
            uploadedSizes[MATERIAL_COUNT] = 4;
        }

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        waveLoaded = true;
        materialsLoaded = true;
    }

    private static void uploadRgba(int texId, int size, ByteBuffer rgba, boolean repeatT) {
        rgba.position(0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT);
        GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T,
                repeatT ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE
        );
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                size,
                size,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                rgba
        );
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
    }

    private static ByteBuffer createTinyFallback(int slot) {
        int r, g, b, a;
        if (slot == MATERIAL_MARBLE) { r = 210; g = 214; b = 212; a = 190; }
        else if (slot == MATERIAL_WOOD) { r = 110; g = 68; b = 38; a = 140; }
        else if (slot == MATERIAL_COPPER) { r = 224; g = 148; b = 112; a = 150; }
        else if (slot == MATERIAL_STONE) { r = 92; g = 98; b = 108; a = 110; }
        else if (slot == MATERIAL_CHECKER) { r = 180; g = 186; b = 194; a = 180; }
        else { r = 160; g = 140; b = 160; a = 160; }

        ByteBuffer buf = ByteBuffer.allocateDirect(4 * 4 * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 16; i++) {
            buf.put((byte) r).put((byte) g).put((byte) b).put((byte) a);
        }
        buf.position(0);
        return buf;
    }

    public int getMaterialTextureId(int materialIndex) {
        int slot = Math.abs(materialIndex) % MATERIAL_COUNT;
        return materialTexIds[slot];
    }

    public int getWaveTextureId() {
        return waveTexId;
    }

    public int getGpuBytes() {
        long total = 0L;
        if (materialsLoaded) {
            for (int i = 0; i < MATERIAL_COUNT; i++) {
                long sz = uploadedSizes[i] > 0 ? uploadedSizes[i] : tileSizeForSlot(i);
                total += (sz * sz * 4L * 4L) / 3L;
            }
        }
        if (waveLoaded) {
            long sz = uploadedSizes[MATERIAL_COUNT] > 0 ? uploadedSizes[MATERIAL_COUNT] : WAVE_TEX_SIZE;
            total += (sz * sz * 4L * 4L) / 3L;
        }
        return (int) total;
    }

    public void delete() {
        if (materialsLoaded) {
            GLES20.glDeleteTextures(MATERIAL_COUNT, materialTexIds, 0);
            for (int i = 0; i < MATERIAL_COUNT; i++) {
                materialTexIds[i] = 0;
                uploadedSizes[i] = 0;
            }
            materialsLoaded = false;
        }
        if (waveLoaded && waveTexId != 0) {
            GLES20.glDeleteTextures(1, new int[]{waveTexId}, 0);
            waveTexId = 0;
            uploadedSizes[MATERIAL_COUNT] = 0;
            waveLoaded = false;
        }
    }
}
