package com.example.engine;

/**
 * Immutable zero-allocation catalog of 8 authentic Sony PlayStation XMB / Vita wave color themes.
 * Each preset pairs a deep, velvety vertical+radial vignette backdrop (dark top/bottom, subtly
 * luminous behind the central ribbon) with sheer gossamer chiffon body colors and crisp pearlescent
 * glowing silk fold edges.
 */
public final class VitaWaveTheme {

    public final int id;
    public final String name;
    public final int swatchArgb;

    // 3-stop deep velvet backdrop gradient (bottom -> luminous ribbon horizon -> top)
    public final float skyBotR, skyBotG, skyBotB;
    public final float skyMidR, skyMidG, skyMidB;
    public final float skyTopR, skyTopG, skyTopB;

    // Subtle horizontal center luminance boost right behind the silk ribbon
    public final float bloomR, bloomG, bloomB;

    // Twisted silk ribbon palette (smoky fold shadow -> sheer chiffon veil -> luminous white crease)
    public final float waveDeepR, waveDeepG, waveDeepB;
    public final float waveBodyR, waveBodyG, waveBodyB;
    public final float waveEdgeR, waveEdgeG, waveEdgeB;

    // Subtle glass chamber border outline accent
    public final float frameR, frameG, frameB;

    private VitaWaveTheme(
            int id, String name, int swatchArgb,
            float skyBotR, float skyBotG, float skyBotB,
            float skyMidR, float skyMidG, float skyMidB,
            float skyTopR, float skyTopG, float skyTopB,
            float bloomR, float bloomG, float bloomB,
            float waveDeepR, float waveDeepG, float waveDeepB,
            float waveBodyR, float waveBodyG, float waveBodyB,
            float waveEdgeR, float waveEdgeG, float waveEdgeB,
            float frameR, float frameG, float frameB
    ) {
        this.id = id;
        this.name = name;
        this.swatchArgb = swatchArgb;
        this.skyBotR = skyBotR; this.skyBotG = skyBotG; this.skyBotB = skyBotB;
        this.skyMidR = skyMidR; this.skyMidG = skyMidG; this.skyMidB = skyMidB;
        this.skyTopR = skyTopR; this.skyTopG = skyTopG; this.skyTopB = skyTopB;
        this.bloomR = bloomR; this.bloomG = bloomG; this.bloomB = bloomB;
        this.waveDeepR = waveDeepR; this.waveDeepG = waveDeepG; this.waveDeepB = waveDeepB;
        this.waveBodyR = waveBodyR; this.waveBodyG = waveBodyG; this.waveBodyB = waveBodyB;
        this.waveEdgeR = waveEdgeR; this.waveEdgeG = waveEdgeG; this.waveEdgeB = waveEdgeB;
        this.frameR = frameR; this.frameG = frameG; this.frameB = frameB;
    }

    public static final VitaWaveTheme[] PRESETS = new VitaWaveTheme[]{
            // 0. Midnight Indigo (Iconic PS3 XMB deep violet-indigo velvet + pearlescent silk ribbon)
            new VitaWaveTheme(
                    0, "XMB Indigo", 0xFF31257A,
                    0.042f, 0.030f, 0.155f,
                    0.135f, 0.105f, 0.345f,
                    0.055f, 0.042f, 0.195f,
                    0.090f, 0.070f, 0.195f,
                    0.220f, 0.185f, 0.440f,
                    0.620f, 0.585f, 0.810f,
                    0.985f, 0.975f, 1.000f,
                    0.680f, 0.650f, 0.940f
            ),
            // 1. Classic Blue (PlayStation deep royal cobalt velvet + icy silver-blue silk ribbon)
            new VitaWaveTheme(
                    1, "Classic Blue", 0xFF1458B8,
                    0.015f, 0.055f, 0.185f,
                    0.045f, 0.195f, 0.470f,
                    0.020f, 0.082f, 0.255f,
                    0.050f, 0.145f, 0.285f,
                    0.095f, 0.245f, 0.530f,
                    0.470f, 0.720f, 0.950f,
                    0.955f, 0.985f, 1.000f,
                    0.600f, 0.820f, 1.000f
            ),
            // 2. Aqua Sky (Deep oceanic cyan-teal velvet + crisp translucent aqua silk)
            new VitaWaveTheme(
                    2, "Aqua Sky", 0xFF128DA8,
                    0.012f, 0.105f, 0.165f,
                    0.040f, 0.310f, 0.420f,
                    0.018f, 0.145f, 0.225f,
                    0.055f, 0.205f, 0.245f,
                    0.085f, 0.340f, 0.450f,
                    0.460f, 0.815f, 0.900f,
                    0.945f, 0.995f, 1.000f,
                    0.600f, 0.920f, 0.970f
            ),
            // 3. Emerald (Deep lush forest-emerald velvet + luminous mint-silver silk)
            new VitaWaveTheme(
                    3, "Emerald", 0xFF127A55,
                    0.014f, 0.095f, 0.072f,
                    0.042f, 0.275f, 0.195f,
                    0.018f, 0.130f, 0.095f,
                    0.048f, 0.185f, 0.130f,
                    0.085f, 0.310f, 0.220f,
                    0.450f, 0.810f, 0.650f,
                    0.945f, 1.000f, 0.975f,
                    0.580f, 0.920f, 0.780f
            ),
            // 4. Crimson (Deep ruby-burgundy velvet + rose-pearl silk ribbon)
            new VitaWaveTheme(
                    4, "Crimson", 0xFFA81D38,
                    0.145f, 0.016f, 0.042f,
                    0.375f, 0.052f, 0.115f,
                    0.195f, 0.024f, 0.058f,
                    0.225f, 0.065f, 0.095f,
                    0.410f, 0.095f, 0.160f,
                    0.855f, 0.480f, 0.560f,
                    1.000f, 0.945f, 0.960f,
                    0.960f, 0.660f, 0.730f
            ),
            // 5. Sunset (Deep warm amber-bronze velvet + champagne-gold silk ribbon)
            new VitaWaveTheme(
                    5, "Sunset", 0xFFB85A14,
                    0.165f, 0.055f, 0.012f,
                    0.415f, 0.165f, 0.032f,
                    0.220f, 0.078f, 0.018f,
                    0.240f, 0.135f, 0.045f,
                    0.445f, 0.210f, 0.075f,
                    0.900f, 0.660f, 0.420f,
                    1.000f, 0.970f, 0.920f,
                    0.970f, 0.780f, 0.560f
            ),
            // 6. Rose (Deep plum-magenta velvet + sakura-white silk ribbon)
            new VitaWaveTheme(
                    6, "Rose", 0xFFAD2870,
                    0.155f, 0.022f, 0.105f,
                    0.390f, 0.085f, 0.255f,
                    0.205f, 0.035f, 0.140f,
                    0.225f, 0.085f, 0.175f,
                    0.425f, 0.140f, 0.305f,
                    0.875f, 0.540f, 0.730f,
                    1.000f, 0.950f, 0.980f,
                    0.960f, 0.700f, 0.855f
            ),
            // 7. Obsidian (Sleek dark PlayStation graphite + luminous pure silver silk)
            new VitaWaveTheme(
                    7, "Obsidian", 0xFF2D3542,
                    0.024f, 0.030f, 0.042f,
                    0.090f, 0.108f, 0.142f,
                    0.038f, 0.046f, 0.064f,
                    0.080f, 0.095f, 0.125f,
                    0.145f, 0.168f, 0.210f,
                    0.560f, 0.610f, 0.690f,
                    0.975f, 0.985f, 1.000f,
                    0.720f, 0.770f, 0.850f
            )
    };

    public static VitaWaveTheme byId(int id) {
        if (id < 0 || id >= PRESETS.length) {
            return PRESETS[0];
        }
        return PRESETS[id];
    }

    public static void fillPresetTheme(VitaWaveTheme t, float[] out24) {
        out24[0]  = t.skyBotR;  out24[1]  = t.skyBotG;  out24[2]  = t.skyBotB;
        out24[3]  = t.skyMidR;  out24[4]  = t.skyMidG;  out24[5]  = t.skyMidB;
        out24[6]  = t.skyTopR;  out24[7]  = t.skyTopG;  out24[8]  = t.skyTopB;
        out24[9]  = t.bloomR;   out24[10] = t.bloomG;   out24[11] = t.bloomB;
        out24[12] = t.waveDeepR;out24[13] = t.waveDeepG;out24[14] = t.waveDeepB;
        out24[15] = t.waveBodyR;out24[16] = t.waveBodyG;out24[17] = t.waveBodyB;
        out24[18] = t.waveEdgeR;out24[19] = t.waveEdgeG;out24[20] = t.waveEdgeB;
        out24[21] = t.frameR;   out24[22] = t.frameG;   out24[23] = t.frameB;
    }

    /**
     * Synthesizes a complete 8-color PS Vita velvet backdrop + pearlescent silk wave palette (24 floats)
     * from any user-picked 24-bit RGB color (pure Java, zero allocations, JVM unit-testable).
     */
    public static void buildCustomThemeFromArgb(int argb, float[] out24) {
        float r = ((argb >> 16) & 0xFF) / 255.0f;
        float g = ((argb >> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;

        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;
        float v = max;
        float s = (max > 1e-4f) ? (delta / max) : 0.0f;
        float h = 0.0f;
        if (delta > 1e-4f) {
            if (max == r) {
                h = 60.0f * (((g - b) / delta) % 6.0f);
            } else if (max == g) {
                h = 60.0f * (((b - r) / delta) + 2.0f);
            } else {
                h = 60.0f * (((r - g) / delta) + 4.0f);
            }
            if (h < 0.0f) h += 360.0f;
        }

        // Deep velvet gradient + glowing chiffon silk body + crisp pearlescent highlight crease
        writeHsvToRgb(h, clamp01(s * 1.05f), clamp(0.032f + v * 0.145f, 0.020f, 0.210f), out24, 0);  // skyBot
        writeHsvToRgb(h, clamp01(s * 1.02f), clamp(0.105f + v * 0.375f, 0.075f, 0.510f), out24, 3);  // skyMid
        writeHsvToRgb(h, clamp01(s * 1.05f), clamp(0.048f + v * 0.195f, 0.030f, 0.275f), out24, 6);  // skyTop
        writeHsvToRgb(h, clamp01(s * 0.85f), clamp(0.085f + v * 0.220f, 0.065f, 0.330f), out24, 9);  // bloom
        writeHsvToRgb(h, clamp01(s * 0.96f), clamp(0.145f + v * 0.410f, 0.110f, 0.580f), out24, 12); // waveDeep
        writeHsvToRgb(h, clamp(s * 0.56f, 0f, 0.72f), clamp(0.540f + v * 0.400f, 0.480f, 0.955f), out24, 15); // waveBody
        writeHsvToRgb(h, clamp(s * 0.10f, 0f, 0.14f), clamp(0.945f + v * 0.055f, 0.935f, 1.000f), out24, 18); // waveEdge
        writeHsvToRgb(h, clamp(s * 0.42f, 0f, 0.60f), clamp(0.680f + v * 0.290f, 0.640f, 0.985f), out24, 21); // frame
    }

    private static void writeHsvToRgb(float hDeg, float s, float v, float[] out, int off) {
        float c = v * s;
        float hh = ((hDeg % 360.0f) + 360.0f) % 360.0f / 60.0f;
        float x = c * (1.0f - Math.abs((hh % 2.0f) - 1.0f));
        float m = v - c;
        float r, g, b;
        if (hh < 1f)      { r = c; g = x; b = 0f; }
        else if (hh < 2f) { r = x; g = c; b = 0f; }
        else if (hh < 3f) { r = 0f; g = c; b = x; }
        else if (hh < 4f) { r = 0f; g = x; b = c; }
        else if (hh < 5f) { r = x; g = 0f; b = c; }
        else              { r = c; g = 0f; b = x; }
        out[off]     = clamp01(r + m);
        out[off + 1] = clamp01(g + m);
        out[off + 2] = clamp01(b + m);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }
}
