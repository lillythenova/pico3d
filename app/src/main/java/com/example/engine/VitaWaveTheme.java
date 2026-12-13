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
}
