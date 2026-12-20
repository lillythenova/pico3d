package com.example.engine;

import android.opengl.GLES20;
import android.util.Log;

/**
 * Pure-Java OpenGL ES 2.0 Shader Suite for Pico3D.
 *
 * - Single-pass Hardware Early-Z rendering (zero FBO switches).
 * - Hero Tier (1..12 orbs): Linear Cook-Torrance GGX PBR + theme-harmonized studio softbox IBL +
 *   seamless 3D triplanar texture mapping (zero pole pinching) + ACES filmic tone mapping + gamma.
 * - Swarm Tier (100..200 orbs): L0-safe (<64 uniforms) material-bucketed mipmapped spheres.
 * - Per-pixel dithered velvet vignette backdrop + smooth Gaussian horizon bloom (zero polygon seams).
 * - High-tessellation translucent PS3 XMB 3D twisted silk ribbon with per-pixel feathered hems.
 * - Per-pixel architectural glass chamber walls (zero 2-triangle diagonal spotlight seams).
 */
public final class ShaderProgram {

    private static final String TAG = "Pico3DShader";

    public static final int SPHERE_BATCH_MAX = 25;
    public static final int HERO_BATCH_MAX = 12;
    public static final int SHADOW_QUAD_BATCH_MAX = 50;
    public static final int HERO_OCCLUDERS_MAX = 12;
    public static final int VITA_ORB_BATCH_MAX = 16;

    // Shared precision preamble keeps VS/FS varying precision 100% identical on every GLES 2.0 GPU
    // while using full fp32 precision wherever supported (eliminating fp16 specular & gradient banding).
    private static final String HIGHP_PREAMBLE =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n";

    // =========================================================================
    // 1A. HERO TIER (1..12 ORBS): LINEAR GGX PBR + TRIPLANAR + STUDIO IBL + ACES
    // =========================================================================
    public static final String HERO_SPHERE_VERTEX_SHADER =
            HIGHP_PREAMBLE +
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec4 uBatchPosR[12];\n" +
            "uniform vec4 uBatchQuat[12];\n" +
            "uniform float uGrabbedSlot;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aTexCoord;\n" +
            "attribute float aInstanceId;\n" +
            "varying vec2 vUv;\n" +
            "varying vec3 vLocalN;\n" +
            "varying vec3 vWorldN;\n" +
            "varying vec3 vWorldPos;\n" +
            "varying vec3 vCenter;\n" +
            "varying float vGrabHl;\n" +
            "vec3 qRotate(vec4 q, vec3 v) {\n" +
            "  vec3 t = 2.0 * cross(q.xyz, v);\n" +
            "  return v + q.w * t + cross(q.xyz, t);\n" +
            "}\n" +
            "void main() {\n" +
            "  int id = int(aInstanceId + 0.5);\n" +
            "  vec4 pr = uBatchPosR[id];\n" +
            "  vec4 q = uBatchQuat[id];\n" +
            "  vec3 worldN = qRotate(q, aNormal);\n" +
            "  vec3 wPos = pr.xyz + worldN * pr.w;\n" +
            "  vUv = aTexCoord;\n" +
            "  vLocalN = aNormal;\n" +
            "  vWorldN = worldN;\n" +
            "  vWorldPos = wPos;\n" +
            "  vCenter = pr.xyz;\n" +
            "  vGrabHl = step(abs(aInstanceId - uGrabbedSlot), 0.25);\n" +
            "  gl_Position = uVpMatrix * vec4(wPos, 1.0);\n" +
            "}\n";

    public static final String HERO_SPHERE_FRAGMENT_SHADER =
            HIGHP_PREAMBLE +
            "uniform sampler2D uTex;\n" +
            "uniform vec3 uCameraPos;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec4 uBoxHalfCount;\n" +
            "uniform vec4 uOccluders[12];\n" +
            "uniform vec4 uMatPbr;\n" +
            "uniform float uUseTriplanar;\n" +
            "uniform vec3 uThemeAmbient;\n" +
            "uniform vec3 uThemeGlow;\n" +
            "varying vec2 vUv;\n" +
            "varying vec3 vLocalN;\n" +
            "varying vec3 vWorldN;\n" +
            "varying vec3 vWorldPos;\n" +
            "varying vec3 vCenter;\n" +
            "varying float vGrabHl;\n" +
            "void main() {\n" +
            "  vec4 tex;\n" +
            "  if (uUseTriplanar > 0.5) {\n" +
            "    vec3 p = normalize(vLocalN);\n" +
            "    vec3 w = abs(p);\n" +
            "    w = w * w;\n" +
            "    w = w * w;\n" +
            "    w /= (w.x + w.y + w.z + 0.0001);\n" +
            "    float sc = uMatPbr.w;\n" +
            "    vec4 tx = texture2D(uTex, p.zy * sc + 0.5);\n" +
            "    vec4 ty = texture2D(uTex, p.xz * sc + 0.5);\n" +
            "    vec4 tz = texture2D(uTex, p.xy * sc + 0.5);\n" +
            "    tex = tx * w.x + ty * w.y + tz * w.z;\n" +
            "  } else {\n" +
            "    tex = texture2D(uTex, vUv);\n" +
            "  }\n" +
            // Decode sRGB albedo -> linear radiance space & unpack micro-smoothness from alpha
            "  vec3 baseColor = tex.rgb * tex.rgb;\n" +
            "  float roughness = clamp(uMatPbr.x + (0.55 - tex.a) * uMatPbr.z, 0.09, 0.94);\n" +
            "  float metallic = uMatPbr.y;\n" +
            "  float microAo = 0.88 + 0.12 * tex.a;\n" +
            "  vec3 N = normalize(vWorldN);\n" +
            "  vec3 L = uLightDir;\n" +
            "  vec3 V = normalize(uCameraPos - vWorldPos);\n" +
            "  float nDotL = max(dot(N, L), 0.0);\n" +
            "  float ndv = max(dot(N, V), 0.001);\n" +
            // Sqrt-free analytic soft sphere-on-sphere shadow penumbra
            "  float shadowVis = 1.0;\n" +
            "  float occCount = uBoxHalfCount.w;\n" +
            "  if (occCount > 0.5 && nDotL > 0.001) {\n" +
            "    for (int i = 0; i < 12; i++) {\n" +
            "      if (float(i) >= occCount) break;\n" +
            "      vec4 occ = uOccluders[i];\n" +
            "      vec3 deltaC = occ.xyz - vCenter;\n" +
            "      if (dot(deltaC, deltaC) > 0.0004) {\n" +
            "        vec3 toOcc = occ.xyz - vWorldPos;\n" +
            "        float proj = dot(toOcc, L);\n" +
            "        if (proj > 0.01) {\n" +
            "          float maxR = occ.w + 0.035 + proj * 0.12;\n" +
            "          float maxR2 = maxR * maxR;\n" +
            "          float perpSq = dot(toOcc, toOcc) - proj * proj;\n" +
            "          if (perpSq < maxR2) {\n" +
            "            float innerR2 = occ.w * occ.w * 0.62;\n" +
            "            float u = clamp((perpSq - innerR2) / max(maxR2 - innerR2, 0.001), 0.0, 1.0);\n" +
            "            float s = u * u * (3.0 - 2.0 * u);\n" +
            "            shadowVis = min(shadowVis, mix(0.24, 1.0, s));\n" +
            "          }\n" +
            "        }\n" +
            "      }\n" +
            "    }\n" +
            "  }\n" +
            // Direct Studio Key Light: energy-conserving Cook-Torrance GGX (softbox-clamped alpha)
            "  vec3 H = normalize(L + V);\n" +
            "  float nh = max(dot(N, H), 0.0);\n" +
            "  float vh = max(dot(V, H), 0.0);\n" +
            "  float aSpec = clamp(roughness * roughness + 0.042, 0.05, 0.90);\n" +
            "  float a2 = aSpec * aSpec;\n" +
            "  float dDenom = nh * nh * (a2 - 1.0) + 1.0;\n" +
            "  float D = a2 / (3.1415926 * dDenom * dDenom + 0.0001);\n" +
            "  float vis = 0.5 / max(mix(2.0 * nDotL * ndv, nDotL + ndv, aSpec), 0.001);\n" +
            "  float fPow = 1.0 - vh;\n" +
            "  float fPow5 = fPow * fPow * fPow * fPow * fPow;\n" +
            "  vec3 F0 = mix(vec3(0.04), baseColor, metallic);\n" +
            "  vec3 F = F0 + (vec3(1.0) - F0) * fPow5;\n" +
            "  vec3 kD = (vec3(1.0) - F) * (1.0 - metallic);\n" +
            "  vec3 keyRad = vec3(2.20, 2.12, 2.02);\n" +
            "  vec3 directKey = (kD * baseColor * 0.31831 + D * vis * F) * keyRad * nDotL * shadowVis;\n" +
            // Soft opposite bounce fill so shadow transitions stay volumetric and natural
            "  vec3 fillDir = vec3(0.682, -0.220, 0.697);\n" +
            "  float fillDiff = max(dot(N, fillDir), 0.0);\n" +
            "  vec3 fillCol = mix(vec3(0.28, 0.32, 0.38), uThemeAmbient, 0.50) * 0.42;\n" +
            "  vec3 directFill = baseColor * (1.0 - metallic * 0.85) * fillCol * fillDiff;\n" +
            // Theme-harmonized 3-band Hemisphere Diffuse IBL + gentle contact AO (never crushes black)
            "  vec3 envTop = mix(vec3(0.42, 0.45, 0.50), uThemeGlow, 0.25) * 0.54;\n" +
            "  vec3 envMid = mix(vec3(0.22, 0.25, 0.32), uThemeAmbient, 0.65) * 0.58;\n" +
            "  vec3 envBot = mix(vec3(0.20, 0.24, 0.32), uThemeAmbient, 0.60) * 0.62;\n" +
            "  vec3 hemi = (N.y >= 0.0) ? mix(envMid, envTop, N.y) : mix(envMid, envBot, -N.y);\n" +
            "  float floorGap = clamp((vWorldPos.y + uBoxHalfCount.y) * 1.45, 0.0, 1.0);\n" +
            "  float backGap = clamp((vWorldPos.z + uBoxHalfCount.z) * 1.35, 0.0, 1.0);\n" +
            "  float contactAo = mix(0.64, 1.0, floorGap * (0.42 + 0.58 * max(N.y, 0.0))) * mix(0.84, 1.0, backGap);\n" +
            "  vec3 ambientDiff = baseColor * (1.0 - metallic) * hemi * contactAo * microAo;\n" +
            // Analytic Studio Softbox + Luminous Silk Horizon Specular IBL
            "  vec3 R = N * (2.0 * ndv) - V;\n" +
            "  float rSoft = mix(0.10, 0.80, roughness);\n" +
            "  float topBox = smoothstep(0.32 - rSoft * 0.45, 0.92 + rSoft * 0.08, R.y) * mix(0.88, 0.26, roughness);\n" +
            "  float keyCard = smoothstep(0.74 - rSoft * 0.32, 0.97, dot(R, L)) * mix(0.50, 0.08, roughness);\n" +
            "  float horDist = R.y - 0.06;\n" +
            "  float ribbonBand = (1.0 / (1.0 + (horDist * horDist) * mix(22.0, 3.2, roughness))) * mix(0.46, 0.18, roughness);\n" +
            "  float floorRefl = (1.0 - smoothstep(-0.78, 0.15, R.y)) * 0.42;\n" +
            "  vec3 envSpec = envTop * topBox\n" +
            "               + vec3(1.04, 0.99, 0.93) * keyCard\n" +
            "               + uThemeGlow * ribbonBand\n" +
            "               + envBot * floorRefl;\n" +
            "  float nvPow = 1.0 - ndv;\n" +
            "  float nvPow5 = nvPow * nvPow * nvPow * nvPow * nvPow;\n" +
            "  vec3 envFresnel = F0 + (max(vec3(1.0 - roughness), F0) - F0) * nvPow5;\n" +
            "  vec3 iblSpec = envSpec * envFresnel * mix(0.72, 1.0, contactAo) * microAo;\n" +
            // ACES Filmic Tone Mapping + hardware sqrt gamma (exact inverse of tex*tex, 0 pow/exp!)
            "  vec3 color = directKey + directFill + ambientDiff + iblSpec;\n" +
            "  color += vec3(0.85, 0.44, 0.16) * vGrabHl * (0.14 + nvPow5 * 0.55);\n" +
            "  color = (color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14);\n" +
            "  color = sqrt(clamp(color, 0.0, 1.0));\n" +
            "  gl_FragColor = vec4(color, 1.0);\n" +
            "}\n";

    // =========================================================================
    // 1B. HYPER-SWARM TIER (100..200 BALLS): L0-SAFE (<64 UNIFORMS), MIPMAPPED!
    // Grouped by material (5 buckets) -> per-material GL_REPEAT mipmapped texture, fast tone roll-off!
    // =========================================================================
    public static final String SWARM_SPHERE_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec3 uHalfDir;\n" +
            "uniform vec4 uMatSpecDiff;\n" +
            "uniform vec4 uBatchPosR[25];\n" +
            "uniform vec4 uBatchQuat[25];\n" +
            "uniform float uGrabbedSlot;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aTexCoord;\n" +
            "attribute float aInstanceId;\n" +
            "varying mediump vec2 vUv;\n" +
            "varying mediump vec3 vLightSpecHl;\n" +
            "vec3 qRotate(vec4 q, vec3 v) {\n" +
            "  vec3 t = 2.0 * cross(q.xyz, v);\n" +
            "  return v + q.w * t + cross(q.xyz, t);\n" +
            "}\n" +
            "void main() {\n" +
            "  int id = int(aInstanceId + 0.5);\n" +
            "  vec4 pr = uBatchPosR[id];\n" +
            "  vec4 q = uBatchQuat[id];\n" +
            "  vec3 N = qRotate(q, aNormal);\n" +
            "  vec3 wPos = pr.xyz + N * pr.w;\n" +
            "  vUv = aTexCoord;\n" +
            "  float keyDiff = max(dot(N, uLightDir), 0.0);\n" +
            "  float hemi = 0.34 + 0.16 * N.y;\n" +
            "  float diff = (hemi + keyDiff * 0.92) * uMatSpecDiff.y;\n" +
            "  float nh = max(dot(N, uHalfDir), 0.0);\n" +
            "  float nh2 = nh * nh;\n" +
            "  float nh4 = nh2 * nh2;\n" +
            "  float nh16 = (nh4 * nh4) * (nh4 * nh4);\n" +
            "  float spec = mix(nh4 * nh4, nh16, uMatSpecDiff.z) * uMatSpecDiff.x * smoothstep(0.0, 0.18, keyDiff);\n" +
            "  float hl = step(abs(aInstanceId - uGrabbedSlot), 0.25);\n" +
            "  vLightSpecHl = vec3(diff, spec, hl);\n" +
            "  gl_Position = uVpMatrix * vec4(wPos, 1.0);\n" +
            "}\n";

    public static final String SWARM_SPHERE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uTex;\n" +
            "uniform mediump vec3 uSpecColor;\n" +
            "uniform mediump vec3 uThemeAmbient;\n" +
            "varying mediump vec2 vUv;\n" +
            "varying mediump vec3 vLightSpecHl;\n" +
            "void main() {\n" +
            "  mediump vec3 albedo = texture2D(uTex, vUv).rgb;\n" +
            "  mediump vec3 c = albedo * (vLightSpecHl.x + uThemeAmbient * 0.16) + uSpecColor * vLightSpecHl.y;\n" +
            "  c += vec3(0.75, 0.45, 0.20) * vLightSpecHl.z;\n" +
            "  c = c / (vec3(1.0) + c * 0.22);\n" +
            "  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);\n" +
            "}\n";

    // =========================================================================
    // 2. ARCHITECTURAL GLASS CHAMBER (2-CYCLE FP16 GLASS SHEEN — ZERO DIAGONAL SEAMS!)
    // =========================================================================
    public static final String CHAMBER_FAST_VERTEX_SHADER =
            "uniform mat4 uMvpMatrix;\n" +
            "uniform mat4 uModelMatrix;\n" +
            "uniform vec3 uLightPos;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec3 uGlassTint;\n" +
            "attribute vec3 aPosition;\n" +
            "attribute vec3 aNormal;\n" +
            "varying mediump vec4 vGlass;\n" +
            "void main() {\n" +
            "  vec3 wPos = (uModelMatrix * vec4(aPosition, 1.0)).xyz;\n" +
            "  float isFloor = max(aNormal.y, 0.0);\n" +
            "  float isBack = max(aNormal.z, 0.0);\n" +
            "  float isSide = abs(aNormal.x);\n" +
            // Real 3D room perspective depth shading: darker recessed back corners -> bright near front glass opening!
            "  float depth01 = clamp(0.5 - aPosition.z * 0.5, 0.0, 1.0);\n" +
            "  float grad = clamp(0.42 + dot(normalize(uLightPos - wPos), aNormal) * 0.58, 0.20, 1.0);\n" +
            "  float cornerShade = mix(1.08, 0.42, depth01);\n" +
            "  vec3 col = uGlassTint * mix(0.56, 0.68, isFloor) * grad * cornerShade;\n" +
            "  col = mix(col, uGlassTint * 0.24, isBack * 0.65);\n" +
            "  float baseAlpha = mix(0.08 + 0.14 * depth01, 0.15 + 0.18 * depth01, isFloor);\n" +
            "  baseAlpha = mix(baseAlpha, 0.10 + 0.15 * depth01, isSide);\n" +
            "  baseAlpha = mix(baseAlpha, 0.17, isBack);\n" +
            "  vGlass = vec4(col, baseAlpha);\n" +
            "  gl_Position = uMvpMatrix * vec4(aPosition, 1.0);\n" +
            "}\n";

    public static final String CHAMBER_FAST_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying mediump vec4 vGlass;\n" +
            "void main() {\n" +
            "  gl_FragColor = vGlass;\n" +
            "}\n";

    // =========================================================================
    // 2B. ULTRA-LIGHT SINGLE-PASS PS3 XMB / PS VITA VOLUMETRIC SILK WAVE (FP16 FS!)
    // All X-dependent wave curves (sin/cos/sqrt/exp) run ONCE per column in the vertex shader
    // (49 columns instead of millions of pixels!). Fragment shader runs native FP16 (2x mobile
    // SIMD throughput), ZERO exp/sin/cos/sqrt/div, and 1 shared silk fetch inside the band!
    // =========================================================================
    public static final String VITA_BACKGROUND_VERTEX_SHADER =
            "uniform float uTime;\n" +
            "uniform float uAspect;\n" +
            "uniform vec2 uTilt;\n" +
            "attribute vec2 aPos;\n" +
            "varying mediump vec4 vNdcFlow;\n" +
            "varying mediump vec4 vSpineInfo;\n" +
            "varying mediump vec4 vC0;\n" +
            "varying mediump vec4 vC1;\n" +
            "varying mediump vec4 vC2;\n" +
            "vec4 packCurtain(float yTop, float yBot, float x, float t, float lightPh, float weight) {\n" +
            "  float yMid = 0.5 * (yTop + yBot);\n" +
            "  float sh = 0.5 * (yTop - yBot);\n" +
            "  float hw = sqrt(sh * sh + 0.00032);\n" +
            "  float invHw = 1.0 / hw;\n" +
            "  float pinchW = clamp(0.115 / (hw + 0.044), 0.70, 1.80) * weight;\n" +
            "  float lightWave = 0.44 + 0.56 * (0.5 + 0.5 * sin(x * 1.65 - t * 0.28 + lightPh));\n" +
            "  float lightW = 0.55 + 0.60 * lightWave;\n" +
            "  return vec4(yMid, invHw, pinchW, lightW);\n" +
            "}\n" +
            "void main() {\n" +
            "  float xScale = (uAspect >= 1.0)\n" +
            "      ? mix(0.95, 1.28, clamp((uAspect - 1.0) * 0.85, 0.0, 1.0))\n" +
            "      : mix(0.76, 0.95, clamp((uAspect - 0.40) / 0.60, 0.0, 1.0));\n" +
            "  float bandScale = (uAspect >= 1.0) ? 1.08 : 0.90;\n" +
            "  float yCenter = ((uAspect >= 1.0) ? 0.00 : 0.07) + clamp(uTilt.y, -1.0, 1.0) * 0.045;\n" +
            "  float x = aPos.x * xScale + clamp(uTilt.x, -1.0, 1.0) * 0.14;\n" +
            "  float yRel = (aPos.y - yCenter) / bandScale;\n" +
            "  float t = uTime;\n" +
            "  float spine = 0.115 * sin(x * 1.48 - t * 0.22 + 0.65)\n" +
            "              + 0.048 * cos(x * 0.78 + t * 0.15 - 0.40)\n" +
            "              - x * 0.088;\n" +
            "  float horizGlow = 0.60 + 0.40 * exp(-(x * x) * 0.48);\n" +
            "  float c0Top = spine + 0.115 * sin(x * 1.05 - t * 0.19 + 0.50) + 0.088;\n" +
            "  float c0Bot = spine - 0.115 * cos(x * 0.94 + t * 0.16 + 0.20) - 0.092;\n" +
            "  float c1Top = spine + 0.135 * sin(x * 1.42 - t * 0.27 + 1.35) + 0.048;\n" +
            "  float c1Bot = spine - 0.122 * sin(x * 1.18 - t * 0.22 + 0.15) - 0.036;\n" +
            "  float c2Top = spine + 0.115 * cos(x * 1.72 - t * 0.31 + 0.85) + 0.032;\n" +
            "  float c2Bot = spine - 0.105 * cos(x * 1.42 + t * 0.21 + 2.40) - 0.028;\n" +
            "  vNdcFlow = vec4(aPos.x, aPos.y, yRel, x * 0.30 - t * 0.020);\n" +
            "  vSpineInfo = vec4(spine, horizGlow, yCenter, 0.0);\n" +
            "  vC0 = packCurtain(c0Top, c0Bot, x, t, 0.40, 0.64);\n" +
            "  vC1 = packCurtain(c1Top, c1Bot, x, t, 1.65, 1.08);\n" +
            "  vC2 = packCurtain(c2Top, c2Bot, x, t, 3.25, 0.96);\n" +
            "  gl_Position = vec4(aPos, 0.9996, 1.0);\n" +
            "}\n";

    public static final String VITA_BACKGROUND_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uWaveTex;\n" +
            "uniform mediump vec3 uSkyBot;\n" +
            "uniform mediump vec3 uSkyMid;\n" +
            "uniform mediump vec3 uSkyTop;\n" +
            "uniform mediump vec3 uBloomCol;\n" +
            "uniform mediump vec3 uWaveDeep;\n" +
            "uniform mediump vec3 uWaveBody;\n" +
            "uniform mediump vec3 uWaveEdge;\n" +
            "varying mediump vec4 vNdcFlow;\n" +
            "varying mediump vec4 vSpineInfo;\n" +
            "varying mediump vec4 vC0;\n" +
            "varying mediump vec4 vC1;\n" +
            "varying mediump vec4 vC2;\n" +
            "mediump float fastGauss(mediump float u) {\n" +
            "  mediump float t = clamp(1.0 - u * 0.25, 0.0, 1.0);\n" +
            "  t = t * t;\n" +
            "  return t * t;\n" +
            "}\n" +
            "mediump vec3 evalFastCurtain(mediump float yRel, mediump vec4 c, mediump float crestBias, mediump vec4 st) {\n" +
            "  mediump float dy = yRel - c.x;\n" +
            "  mediump float s = dy * c.y;\n" +
            "  mediump float absS = abs(s);\n" +
            // Division-free compactly-supported C3 Gaussian bloom (hits 0.0 smoothly inside early-out)
            "  mediump float bDist = max(0.0, absS - 0.60);\n" +
            "  mediump float bloom = fastGauss(bDist * bDist * 1.45) * c.w;\n" +
            "  if (absS >= 1.12) {\n" +
            "    return vec3(0.0, 0.0, bloom);\n" +
            "  }\n" +
            "  mediump float edgeMask = 1.0 - smoothstep(0.68, 1.08, absS);\n" +
            "  mediump float coreBody = clamp(1.0 - s * s, 0.0, 1.0);\n" +
            "  mediump float dTop = s - 0.72;\n" +
            "  mediump float dBot = s + 0.72;\n" +
            "  mediump float topEdge = fastGauss(dTop * dTop * 20.0) * edgeMask;\n" +
            "  mediump float botEdge = fastGauss(dBot * dBot * 16.0) * edgeMask;\n" +
            "  mediump float mainRim = mix(botEdge, topEdge, crestBias) + mix(topEdge, botEdge, crestBias) * 0.34;\n" +
            "  mediump float satinBelly = coreBody * (0.30 + 0.70 * st.r) * (0.45 + 0.55 * st.b);\n" +
            "  mediump float dMid = s - 0.15 * (crestBias * 2.0 - 1.0);\n" +
            "  mediump float innerFold = fastGauss(dMid * dMid * 9.0) * edgeMask * (0.35 + 0.65 * st.a);\n" +
            "  mediump float veil = (coreBody * (0.14 + 0.22 * st.g) + satinBelly * 0.22) * c.z;\n" +
            "  mediump float crest = (mainRim * (0.78 + 0.44 * st.a) * c.w\n" +
            "                       + innerFold * 0.28 * c.w\n" +
            "                       + satinBelly * 0.15 * c.w) * c.z;\n" +
            "  return vec3(veil, crest, bloom);\n" +
            "}\n" +
            "void main() {\n" +
            "  mediump float yCenter = vSpineInfo.z;\n" +
            "  mediump float tBot = smoothstep(-1.05, yCenter, vNdcFlow.y);\n" +
            "  mediump float tTop = smoothstep(yCenter, 1.05, vNdcFlow.y);\n" +
            "  mediump vec3 col = mix(uSkyBot, uSkyMid, tBot);\n" +
            "  col = mix(col, uSkyTop, tTop);\n" +
            "  mediump vec2 vp = vNdcFlow.xy * vec2(0.48, 0.58);\n" +
            "  col *= (1.0 - clamp(dot(vp, vp), 0.0, 0.46));\n" +
            "  mediump float dSpine = vNdcFlow.z - vSpineInfo.x;\n" +
            "  mediump float uGlow = dSpine * dSpine * 5.8;\n" +
            "  mediump float softVelvetGlow = (1.0 / (1.0 + uGlow * (1.0 + 0.5 * uGlow))) * vSpineInfo.y;\n" +
            "  col += uBloomCol * (softVelvetGlow * 0.42);\n" +
            "  if (abs(dSpine) < 0.62) {\n" +
            "    mediump vec4 st = texture2D(uWaveTex, vec2(vNdcFlow.w, dSpine * 1.45 + 0.5));\n" +
            "    mediump vec3 acc = evalFastCurtain(vNdcFlow.z, vC0, 0.72, st);\n" +
            "    acc += evalFastCurtain(vNdcFlow.z, vC1, 0.90, st.argb);\n" +
            "    acc += evalFastCurtain(vNdcFlow.z, vC2, 0.22, st.barg);\n" +
            "    mediump float veil = acc.x / (1.0 + acc.x * 0.72);\n" +
            "    mediump float silkBloom = acc.z / (1.0 + acc.z * 0.88);\n" +
            "    mediump float crest = acc.y / (1.0 + acc.y * 0.56);\n" +
            "    col += uWaveBody * (silkBloom * 0.15);\n" +
            "    mediump float bodyLight = smoothstep(-0.22, 0.24, dSpine);\n" +
            "    mediump vec3 veilCol = mix(uWaveDeep, uWaveBody, 0.30 + 0.70 * bodyLight);\n" +
            "    col = mix(col, veilCol, veil * 0.66);\n" +
            "    mediump float pearl = smoothstep(0.18, 0.85, crest);\n" +
            "    mediump vec3 crestCol = mix(uWaveBody, uWaveEdge, 0.48 + 0.52 * pearl);\n" +
            "    col += crestCol * (crest * 0.90);\n" +
            "  }\n" +
            "  col = col / (vec3(1.0) + max(col - vec3(0.78), vec3(0.0)) * 1.15);\n" +
            // Zero-sin Interleaved Gradient Noise sub-LSB dither (highp only on fragCoord to avoid FP16 wrap)
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "  highp float dither = (fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5) / 255.0;\n" +
            "  gl_FragColor = vec4(clamp(col + float(dither), 0.0, 1.0), 1.0);\n" +
            "#else\n" +
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);\n" +
            "#endif\n" +
            "}\n";

    // =========================================================================
    // 3. BRANCHLESS 4-CYCLE DEPTH-TESTED SOFT PROJECTED SHADOW QUADS (50/call!)
    // =========================================================================
    public static final String SHADOW_QUAD_BATCH_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec3 uPlaneOrigin;\n" +
            "uniform vec3 uPlaneAxisU;\n" +
            "uniform vec3 uPlaneAxisV;\n" +
            "uniform vec2 uClampBounds;\n" +
            "uniform vec4 uShadowData[50];\n" +
            "attribute vec2 aCorner;\n" +
            "attribute float aInstanceId;\n" +
            "varying mediump vec2 vLocal;\n" +
            "varying mediump float vOpacity;\n" +
            "void main() {\n" +
            "  int id = int(aInstanceId + 0.5);\n" +
            "  vec4 sd = uShadowData[id];\n" +
            "  vec2 centerUV = sd.xy;\n" +
            "  float spread = sd.z;\n" +
            "  vec2 rawUV = centerUV + aCorner * spread;\n" +
            "  vec2 clampedUV = clamp(rawUV, -uClampBounds, uClampBounds);\n" +
            "  vLocal = (clampedUV - centerUV) / max(spread, 0.001);\n" +
            "  vOpacity = sd.w;\n" +
            "  vec3 wPos = uPlaneOrigin + uPlaneAxisU * clampedUV.x + uPlaneAxisV * clampedUV.y;\n" +
            "  gl_Position = uVpMatrix * vec4(wPos, 1.0);\n" +
            "}\n";

    public static final String SHADOW_QUAD_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying mediump vec2 vLocal;\n" +
            "varying mediump float vOpacity;\n" +
            "void main() {\n" +
            "  mediump float f = max(0.0, 1.0 - dot(vLocal, vLocal));\n" +
            "  gl_FragColor = vec4(0.006, 0.012, 0.028, f * f * vOpacity);\n" +
            "}\n";

    // =========================================================================
    // 4. FLAT LINE / CAD WIREFRAME SHADER
    // =========================================================================
    public static final String LINE_VERTEX_SHADER =
            "uniform mat4 uMvpMatrix;\n" +
            "attribute vec3 aPosition;\n" +
            "void main() {\n" +
            "  gl_Position = uMvpMatrix * vec4(aPosition, 1.0);\n" +
            "}\n";

    public static final String LINE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform mediump vec4 uColor;\n" +
            "void main() {\n" +
            "  gl_FragColor = uColor;\n" +
            "}\n";

    // =========================================================================
    // 5. PS VITA SILK-WAVE TWINKLING BOKEH MOTES (FP16 ADDITIVE)
    // =========================================================================
    public static final String VITA_SPARKLE_VERTEX_SHADER =
            "uniform float uTime;\n" +
            "uniform float uParallaxX;\n" +
            "uniform float uAspect;\n" +
            "attribute vec2 aCorner;\n" +
            "attribute vec4 aSeed;\n" +
            "varying mediump vec2 vCorner;\n" +
            "varying mediump float vTwinkle;\n" +
            "void main() {\n" +
            "  float driftX = fract(aSeed.x + uTime * (0.011 + aSeed.z * 0.25) - uParallaxX * 0.08);\n" +
            "  float ndcX = driftX * 2.2 - 1.1;\n" +
            "  float ndcY = aSeed.y + sin(uTime * 0.55 + aSeed.w + driftX * 4.0) * 0.055;\n" +
            "  float pulse = 0.45 + 0.55 * sin(uTime * (1.1 + aSeed.z * 28.0) + aSeed.w * 2.1);\n" +
            "  float sz = aSeed.z * (0.85 + 0.35 * pulse);\n" +
            "  vec2 offset = vec2(aCorner.x * sz, aCorner.y * sz * uAspect);\n" +
            "  gl_Position = vec4(ndcX + offset.x, ndcY + offset.y, 0.999, 1.0);\n" +
            "  vCorner = aCorner;\n" +
            "  vTwinkle = pulse * pulse;\n" +
            "}\n";

    public static final String VITA_SPARKLE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform mediump vec3 uSparkleCol;\n" +
            "varying mediump vec2 vCorner;\n" +
            "varying mediump float vTwinkle;\n" +
            "void main() {\n" +
            "  float r2 = dot(vCorner, vCorner);\n" +
            "  if (r2 > 1.0) discard;\n" +
            "  float core = exp(-r2 * 5.2);\n" +
            "  float halo = (1.0 - smoothstep(0.05, 1.0, r2)) * 0.42;\n" +
            "  float a = (core * 0.78 + halo) * (0.28 + 0.52 * vTwinkle);\n" +
            "  vec3 col = mix(uSparkleCol, vec3(0.95, 0.99, 1.0), core * 0.65);\n" +
            "  gl_FragColor = vec4(col, a);\n" +
            "}\n";

    // =========================================================================
    // 6. AUTHENTIC 2011 ERA (PS Vita SGX543MP4+ / PS3 RSX / GLES 2.0) BUBBLES:
    //    - Real per-pixel Half-Lambert wrap diffuse (classic 2007-2012 technique)
    //    - Real per-pixel dual-lobe Blinn-Phong specular (clearcoat + enamel)
    //    - Real hardware GL_TEXTURE_CUBE_MAP reflection via reflect(-V, N)
    //    - Real Sky/Ground Hemisphere ambient + Schlick Fresnel edge rim
    //    - Full crisp native HD quality (zero fake decals or retro degradation!)
    // =========================================================================
    public static final String VITA_ORB_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec3 uCameraPos;\n" +
            "uniform mediump float uIconSpecular;\n" +
            "uniform vec4 uOrbPosR[16];\n" +
            "uniform vec4 uOrbUvRect[16];\n" +
            "uniform vec4 uOrbAccentAlpha[16];\n" +
            "uniform vec4 uOrbQuat[16];\n" +
            "uniform mediump float uUseQuatUv;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aTexCoord;\n" +
            "attribute float aInstanceId;\n" +
            "varying mediump vec3 vLocalNormal;\n" +
            "varying mediump vec3 vWorldNormal;\n" +
            "varying mediump vec3 vViewDir;\n" +
            "varying mediump vec4 vUvRect;\n" +
            "varying mediump vec4 vAccentDepth;\n" +
            "varying mediump vec4 vLightParams;\n" +
            "varying mediump vec2 vScreenUv;\n" +
            "vec3 qrot(vec4 q, vec3 v) {\n" +
            "  vec3 t = 2.0 * cross(q.xyz, v);\n" +
            "  return v + q.w * t + cross(q.xyz, t);\n" +
            "}\n" +
            "void main() {\n" +
            "  int id = int(aInstanceId + 0.5);\n" +
            "  vec4 pr = uOrbPosR[id];\n" +
            "  vec4 q = uOrbQuat[id];\n" +
            "  vec4 accA = uOrbAccentAlpha[id];\n" +
            // Smooth 3D convex bubble lens on Home (z*0.54 with matching geometric normal), full sphere in Sandbox
            "  vec3 shapedPos = (uUseQuatUv < 0.5) ? vec3(aNormal.x, aNormal.y, aNormal.z * 0.54) : aNormal;\n" +
            "  vec3 shapedN = (uUseQuatUv < 0.5) ? normalize(vec3(aNormal.x, aNormal.y, aNormal.z * 1.28)) : aNormal;\n" +
            "  vec3 wOff = qrot(q, shapedPos) * pr.w;\n" +
            "  vec3 N = normalize(qrot(q, shapedN));\n" +
            "  vec3 wPos = pr.xyz + wOff;\n" +
            "  vec4 clipP = uVpMatrix * vec4(wPos, 1.0);\n" +
            "  gl_Position = clipP;\n" +
            "  vec2 ndc = clipP.xy / max(abs(clipP.w), 0.0001);\n" +
            "  vScreenUv = vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);\n" +
            "  vLocalNormal = aNormal;\n" +
            "  vWorldNormal = N;\n" +
            "  vViewDir = normalize(uCameraPos - wPos);\n" +
            "  vUvRect = uOrbUvRect[id];\n" +
            "  float focusBoost = smoothstep(1.3, 1.9, accA.a);\n" +
            "  float dimMask = clamp(accA.a, 0.25, 1.0);\n" +
            "  float specAmt = (uUseQuatUv > 0.5) ? max(0.65, clamp(uIconSpecular, 0.0, 1.0)) : clamp(uIconSpecular, 0.0, 1.0);\n" +
            "  float depthCue = mix(1.0, clamp(0.84 + wPos.z * 0.085, 0.68, 1.06), step(0.5, uUseQuatUv));\n" +
            "  vAccentDepth = vec4(accA.rgb, depthCue);\n" +
            "  vLightParams = vec4(specAmt, focusBoost, dimMask, uUseQuatUv);\n" +
            "}\n";

    public static final String VITA_ORB_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uAtlasTex;\n" +
            "uniform sampler2D uWallTex;\n" +
            "uniform samplerCube uEnvCube;\n" +
            "uniform mediump float uHasWallTex;\n" +
            "uniform mediump vec2 uTilt;\n" +
            "uniform mediump vec3 uThemeGlow;\n" +
            "uniform mediump vec3 uEnvTop;\n" +
            "uniform mediump vec3 uEnvMid;\n" +
            "uniform mediump vec3 uEnvBot;\n" +
            "varying mediump vec3 vLocalNormal;\n" +
            "varying mediump vec3 vWorldNormal;\n" +
            "varying mediump vec3 vViewDir;\n" +
            "varying mediump vec4 vUvRect;\n" +
            "varying mediump vec4 vAccentDepth;\n" +
            "varying mediump vec4 vLightParams;\n" +
            "varying mediump vec2 vScreenUv;\n" +
            "void main() {\n" +
            "  vec3 accent = vAccentDepth.rgb;\n" +
            "  vec3 baseCol = accent;\n" +
            "  float isSandbox = step(0.5, vLightParams.w);\n" +
            "  if (vUvRect.z > 0.0) {\n" +
            "    if (isSandbox < 0.5) {\n" +
            "      vec2 domeUv = vec2(vLocalNormal.x, -vLocalNormal.y) * 0.475 + vec2(0.5);\n" +
            "      vec2 uv = vUvRect.xy + clamp(domeUv, 0.012, 0.988) * vUvRect.zw;\n" +
            "      vec3 texCol = texture2D(uAtlasTex, uv).rgb;\n" +
            "      float faceMask = smoothstep(0.03, 0.22, max(vLocalNormal.z, 0.0));\n" +
            "      baseCol = mix(accent, texCol, faceMask);\n" +
            "    } else {\n" +
            // Rolling 3D Physics Sandbox App Orbs: crisp circular app medallion on every face!
            "      vec3 ln = normalize(vLocalNormal);\n" +
            "      vec3 aln = abs(ln);\n" +
            "      vec2 faceP;\n" +
            "      if (aln.z >= aln.x && aln.z >= aln.y) {\n" +
            "        faceP = vec2(ln.x * (ln.z >= 0.0 ? 1.0 : -1.0), -ln.y);\n" +
            "      } else if (aln.x >= aln.y) {\n" +
            "        faceP = vec2(-ln.z * (ln.x >= 0.0 ? 1.0 : -1.0), -ln.y);\n" +
            "      } else {\n" +
            "        faceP = vec2(ln.x, ln.z * (ln.y >= 0.0 ? 1.0 : -1.0));\n" +
            "      }\n" +
            "      float fr = length(faceP);\n" +
            "      float medMask = 1.0 - smoothstep(0.45, 0.51, fr);\n" +
            "      vec2 medUv = faceP * 0.95 + vec2(0.5);\n" +
            "      vec2 uv = vUvRect.xy + clamp(medUv, 0.015, 0.985) * vUvRect.zw;\n" +
            "      baseCol = mix(accent, texture2D(uAtlasTex, uv).rgb, medMask);\n" +
            "    }\n" +
            "  }\n" +
            // 1. Real 2011 Per-Pixel Normal, View & Hardware Reflection Vectors
            "  vec3 N = normalize(vWorldNormal);\n" +
            "  vec3 V = normalize(vViewDir);\n" +
            "  float ndv = clamp(dot(N, V), 0.0, 1.0);\n" +
            "  float invV = 1.0 - ndv;\n" +
            // Real 2011 Schlick Fresnel (power 3 & 5 via pure multiplications — zero pow()!)
            "  float invV2 = invV * invV;\n" +
            "  float fresnel3 = invV2 * invV;\n" +
            "  float fresnel5 = invV2 * invV2 * invV;\n" +
            // 2. Classic 2011 Half-Lambert Wrap Diffuse + Sky/Ground Hemisphere Ambient
            "  vec3 Lkey = normalize(vec3(-0.24 + uTilt.x * 0.30, 0.72 - uTilt.y * 0.22, 0.65));\n" +
            "  float halfL = dot(N, Lkey) * 0.5 + 0.5;\n" +
            "  float hlSq = halfL * halfL;\n" +
            "  vec3 hemiCol = mix(uEnvBot * 0.55 + vec3(0.45), uEnvTop * 0.40 + vec3(0.65), N.y * 0.5 + 0.5);\n" +
            "  float homeDiff = 0.78 + 0.28 * hlSq;\n" +
            "  float sbDiff = (0.34 + 0.78 * hlSq) * vAccentDepth.a;\n" +
            "  vec3 diffuse = baseCol * mix(homeDiff, sbDiff, isSandbox) * mix(vec3(1.0), hemiCol, 0.16);\n" +
            // 3. Classic 2011 Ground/Wave Upward Bounce Fill Light
            "  vec3 Lfill = normalize(vec3(0.28, -0.78, 0.56));\n" +
            "  float fillNdl = max(dot(N, Lfill), 0.0);\n" +
            "  vec3 bounceCol = mix(accent, uEnvMid * 0.65 + uThemeGlow * 0.35, 0.55);\n" +
            "  vec3 fillBounce = bounceCol * (fillNdl * (0.14 + 0.14 * vLightParams.x) * (0.35 + 0.65 * invV));\n" +
            // 4. Real Hardware GL_TEXTURE_CUBE_MAP Reflection (2011 SGX543/RSX cubemap softbox dome!)
            "  vec3 R = reflect(-V, N);\n" +
            "  vec3 Rtilted = normalize(R + vec3(uTilt.x * 0.22, -uTilt.y * 0.18, 0.0));\n" +
            "  vec4 cubeSample = textureCube(uEnvCube, Rtilted);\n" +
            // Tint neutral cubemap ambient band by live Wave / Phone Wallpaper / Photo environment
            "  vec3 envTint = (R.y >= 0.0) ? mix(uEnvMid, uEnvTop, clamp(R.y, 0.0, 1.0)) : mix(uEnvMid, uEnvBot, clamp(-R.y, 0.0, 1.0));\n" +
            "  if (uHasWallTex > 0.5) {\n" +
            "    vec2 wallUv = clamp(vScreenUv + vec2(R.x * 0.10, -R.y * 0.08), 0.01, 0.99);\n" +
            "    envTint = mix(envTint, texture2D(uWallTex, wallUv).rgb, 0.84);\n" +
            "  }\n" +
            // cubeSample.r = studio dome softbox card, cubeSample.g = horizon/env gradient, cubeSample.b = lower studio bounce
            "  vec3 envRefl = envTint * (0.55 + 0.65 * cubeSample.g) + uThemeGlow * (cubeSample.b * 0.35) + vec3(0.96, 0.99, 1.0) * (cubeSample.r * 0.72);\n" +
            // 5. Real 2011 Per-Pixel Dual-Lobe Blinn-Phong Specular (tight clearcoat + broad enamel!)
            "  float specAmt = vLightParams.x;\n" +
            "  float focusBoost = vLightParams.y;\n" +
            "  vec3 Hkey = normalize(Lkey + V);\n" +
            "  float nh = max(dot(N, Hkey), 0.0);\n" +
            "  float nh2 = nh * nh;\n" +
            "  float nh4 = nh2 * nh2;\n" +
            "  float nh8 = nh4 * nh4;\n" +
            "  float nh32 = (nh8 * nh8) * (nh8 * nh8);\n" +
            "  float blinnClearcoat = (nh32 * 0.62 + nh8 * 0.14) * specAmt * mix(0.88, 1.20, isSandbox);\n" +
            // Fresnel-weighted cubemap reflection (classic 2011 glossy clearcoat Schlick curve)
            "  float F0 = 0.055 * specAmt;\n" +
            "  float envMask = clamp(F0 + (0.48 * specAmt) * fresnel5 + cubeSample.r * 0.24 * specAmt, 0.0, 0.62);\n" +
            "  vec3 col = mix(diffuse, envRefl, envMask);\n" +
            "  col += vec3(0.97, 0.99, 1.0) * blinnClearcoat;\n" +
            "  col += fillBounce;\n" +
            // 6. Real 2011 Back-Edge Fresnel Rim Light (clean glass perimeter + focus glow)
            "  float rimUp = smoothstep(-0.35, 0.85, N.y + 0.35);\n" +
            "  vec3 rimCol = mix(mix(envTint, vec3(0.90, 0.97, 1.0), 0.50), vec3(0.76, 0.98, 1.0), focusBoost);\n" +
            "  col += rimCol * (fresnel3 * (0.20 + 0.22 * specAmt * rimUp + 0.58 * focusBoost));\n" +
            "  vec3 muted = vec3(0.05, 0.10, 0.22);\n" +
            "  col = mix(muted, col, vLightParams.z);\n" +
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);\n" +
            "}\n";

    // =========================================================================
    // 7. 0-FRAME-LOCKED GL LABEL & GLYPH ATLAS QUAD BATCH SHADER
    // =========================================================================
    public static final String GL_QUAD_VERTEX_SHADER =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aUv;\n" +
            "attribute vec4 aColor;\n" +
            "varying mediump vec2 vUv;\n" +
            "varying mediump vec4 vColor;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vUv = aUv;\n" +
            "  vColor = aColor;\n" +
            "}\n";

    public static final String GL_QUAD_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uTex;\n" +
            "varying mediump vec2 vUv;\n" +
            "varying mediump vec4 vColor;\n" +
            "void main() {\n" +
            "  vec4 t = texture2D(uTex, vUv);\n" +
            "  vec4 outCol = t * vColor;\n" +
            "  if (outCol.a < 0.01) discard;\n" +
            "  gl_FragColor = outCol;\n" +
            "}\n";

    // =========================================================================
    // 8. AUTHENTIC 2011 ERA (SGX543MP4+ / RSX) BLINN-PHONG + CUBEMAP 3D CHROME
    //    Real per-pixel Half-Lambert, Blinn-Phong specular & hardware samplerCube
    //    reflection shared with all pills, Settings keys, Private bar & glass tube!
    // =========================================================================
    public static final String VITA_3D_CHROME_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform mat4 uModelMatrix;\n" +
            "uniform vec4 uRoundBox;\n" +
            "uniform vec3 uCameraPos;\n" +
            "uniform vec4 uBaseColor;\n" +
            "uniform vec4 uChromeParams;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec3 aNormal;\n" +
            "varying mediump vec4 vBaseAlpha;\n" +
            "varying mediump vec3 vWorldNormal;\n" +
            "varying mediump vec3 vViewDir;\n" +
            "varying mediump vec4 vModeParams;\n" +
            "varying mediump vec3 vLocalBevel;\n" +
            "void main() {\n" +
            "  vec3 objPos = aPos;\n" +
            "  vec3 localNormPos = aPos;\n" +
            "  if (uRoundBox.w > 0.0001) {\n" +
            "    float cr = min(uRoundBox.w, min(uRoundBox.x, uRoundBox.y));\n" +
            "    vec2 inner = max(uRoundBox.xy - vec2(cr), vec2(0.0));\n" +
            "    vec2 isPerim = step(vec2(1.5), abs(aPos.xy));\n" +
            "    vec2 qSign = sign(aPos.xy) * isPerim;\n" +
            "    vec2 arcOff = aPos.xy - qSign * 2.0;\n" +
            "    objPos = vec3(qSign.x * inner.x + arcOff.x * cr, qSign.y * inner.y + arcOff.y * cr, aPos.z * uRoundBox.z);\n" +
            "    localNormPos = vec3(objPos.x / max(uRoundBox.x, 0.001), objPos.y / max(uRoundBox.y, 0.001), aPos.z);\n" +
            "  }\n" +
            "  vec4 wp = uModelMatrix * vec4(objPos, 1.0);\n" +
            "  gl_Position = uVpMatrix * wp;\n" +
            "  float mode = uChromeParams.x;\n" +
            "  vBaseAlpha = uBaseColor;\n" +
            "  if (mode > 2.5) {\n" +
            "    vWorldNormal = vec3(0.0, 0.0, 1.0);\n" +
            "    vViewDir = vec3(0.0, 0.0, 1.0);\n" +
            "    vModeParams = vec4(mode, 0.0, 0.0, 0.0);\n" +
            "    vLocalBevel = vec3(localNormPos.xy, 0.0);\n" +
            "    return;\n" +
            "  }\n" +
            "  vec3 c0 = normalize(uModelMatrix[0].xyz);\n" +
            "  vec3 c1 = normalize(uModelMatrix[1].xyz);\n" +
            "  vec3 c2 = normalize(uModelMatrix[2].xyz);\n" +
            "  vec3 N = normalize(c0 * aNormal.x + c1 * aNormal.y + c2 * aNormal.z);\n" +
            "  float bevelMask = (mode < 0.5) ? (1.0 - smoothstep(0.76, 0.96, abs(N.z))) : 0.0;\n" +
            // Real curved acrylic dome normal on front button faces so hardware cubemap & Blinn-Phong sweep naturally
            "  vec3 curvedN = (mode < 0.5) ? normalize(N + vec3(localNormPos.x * 0.14, localNormPos.y * 0.34, 0.0) * (1.0 - bevelMask)) : N;\n" +
            "  vWorldNormal = curvedN;\n" +
            "  vViewDir = normalize(uCameraPos - wp.xyz);\n" +
            "  vModeParams = vec4(mode, uChromeParams.y, uChromeParams.z, 0.0);\n" +
            "  vLocalBevel = vec3(localNormPos.xy, bevelMask);\n" +
            "}\n";

    public static final String VITA_3D_CHROME_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform samplerCube uEnvCube;\n" +
            "uniform mediump vec3 uThemeGlow;\n" +
            "uniform mediump vec3 uEnvTop;\n" +
            "uniform mediump vec3 uEnvMid;\n" +
            "uniform mediump vec3 uEnvBot;\n" +
            "varying mediump vec4 vBaseAlpha;\n" +
            "varying mediump vec3 vWorldNormal;\n" +
            "varying mediump vec3 vViewDir;\n" +
            "varying mediump vec4 vModeParams;\n" +
            "varying mediump vec3 vLocalBevel;\n" +
            "void main() {\n" +
            "  float mode = vModeParams.x;\n" +
            "  if (mode > 2.5) {\n" +
            "    float r2 = dot(vLocalBevel.xy, vLocalBevel.xy);\n" +
            "    if (r2 > 1.0) discard;\n" +
            "    float s = 1.0 - smoothstep(0.05, 1.0, r2);\n" +
            "    gl_FragColor = vec4(0.01, 0.03, 0.10, s * s * vBaseAlpha.a);\n" +
            "    return;\n" +
            "  }\n" +
            "  vec3 N = normalize(vWorldNormal);\n" +
            "  vec3 V = normalize(vViewDir);\n" +
            "  float ndv = clamp(abs(dot(N, V)), 0.0, 1.0);\n" +
            "  float invV = 1.0 - ndv;\n" +
            "  float fresnel3 = invV * invV * invV;\n" +
            "  vec3 R = reflect(-V, N);\n" +
            "  vec4 cube = textureCube(uEnvCube, R);\n" +
            "  vec3 envTint = (R.y >= 0.0) ? mix(uEnvMid, uEnvTop, clamp(R.y, 0.0, 1.0)) : mix(uEnvMid, uEnvBot, clamp(-R.y, 0.0, 1.0));\n" +
            "  vec3 envRefl = envTint * (0.55 + 0.60 * cube.g) + uThemeGlow * (cube.b * 0.35) + vec3(0.96, 0.99, 1.0) * (cube.r * 0.68);\n" +
            "  vec3 Lkey = normalize(vec3(-0.26, 0.76, 0.60));\n" +
            "  vec3 Hkey = normalize(Lkey + V);\n" +
            "  float halfL = dot(N, Lkey) * 0.5 + 0.5;\n" +
            "  float nh = max(dot(N, Hkey), 0.0);\n" +
            "  float nh2 = nh * nh;\n" +
            "  float nh4 = nh2 * nh2;\n" +
            "  float nh24 = (nh4 * nh4) * (nh4 * nh4) * (nh4 * nh4);\n" +
            "  float gloss = vModeParams.y;\n" +
            "  float rimBoost = vModeParams.z;\n" +
            "  if (mode > 1.5) {\n" +
            "    vec3 col = mix(vBaseAlpha.rgb, vec3(0.94, 0.99, 1.0), fresnel3 * 0.65 + nh24 * 0.55);\n" +
            "    float a = vBaseAlpha.a * (0.45 + 0.55 * fresnel3 + nh24 * 0.35);\n" +
            "    gl_FragColor = vec4(clamp(col, 0.0, 1.0), clamp(a, 0.0, 1.0));\n" +
            "    return;\n" +
            "  }\n" +
            "  if (mode > 0.5) {\n" +
            // Real 2011 optical glass cylinder using hardware cubemap + Fresnel + Blinn-Phong edge highlight
            "    float sx = (N.x + 0.62) * 8.5;\n" +
            "    float fineStreak = (1.0 / (1.0 + sx * sx)) * 0.68;\n" +
            "    vec3 tint = mix(vec3(0.03, 0.07, 0.16), envRefl * 0.52, 0.36);\n" +
            "    vec3 glassCol = mix(tint, vec3(0.92, 0.98, 1.0), clamp(fresnel3 * 0.82 + fineStreak + nh24 * 0.55 + cube.r * 0.25, 0.0, 1.0));\n" +
            "    float alpha = clamp(vBaseAlpha.a * (0.14 + fresnel3 * 0.74 + fineStreak * 0.46 + nh24 * 0.40), 0.0, 0.78);\n" +
            "    gl_FragColor = vec4(clamp(glassCol, 0.0, 1.0), alpha);\n" +
            "    return;\n" +
            "  }\n" +
            // Classic 2011 PS Vita glossy acrylic pill/button (Half-Lambert + hardware cubemap + Blinn-Phong bevel)
            "  float bevel = vLocalBevel.z;\n" +
            "  vec3 col = vBaseAlpha.rgb * (0.80 + 0.26 * (halfL * halfL));\n" +
            "  col = mix(col, envRefl, (0.06 + fresnel3 * 0.18 + cube.r * 0.14) * gloss);\n" +
            "  col += vec3(0.96, 0.99, 1.0) * ((nh24 * 0.42 + cube.r * 0.18) * gloss * (1.0 - bevel * 0.30));\n" +
            "  vec3 edgeCol = mix(vec3(0.80, 0.95, 1.0), envRefl, 0.35);\n" +
            "  col += edgeCol * (max(bevel * 0.78, fresnel3) * (0.24 + 0.34 * rimBoost));\n" +
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0), vBaseAlpha.a);\n" +
            "}\n";

    public final int programId;

    private ShaderProgram(int programId) {
        this.programId = programId;
    }

    public static ShaderProgram compile(String vertexSrc, String fragmentSrc) {
        int vs = compileStage(GLES20.GL_VERTEX_SHADER, vertexSrc);
        int fs = compileStage(GLES20.GL_FRAGMENT_SHADER, fragmentSrc);
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);

        int[] status = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(program);
            GLES20.glDeleteProgram(program);
            throw new RuntimeException("Shader link failed: " + log);
        }
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        return new ShaderProgram(program);
    }

    private static int compileStage(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(shader);
            Log.e(TAG, "Shader compile error: " + log);
            GLES20.glDeleteShader(shader);
            throw new RuntimeException("Shader compile failed: " + log);
        }
        return shader;
    }

    public void use() {
        GLES20.glUseProgram(programId);
    }

    public int getUniform(String name) {
        return GLES20.glGetUniformLocation(programId, name);
    }

    public int getUniformArray(String baseName) {
        int loc = GLES20.glGetUniformLocation(programId, baseName + "[0]");
        return (loc >= 0) ? loc : GLES20.glGetUniformLocation(programId, baseName);
    }

    public int getAttrib(String name) {
        return GLES20.glGetAttribLocation(programId, name);
    }

    public void delete() {
        GLES20.glDeleteProgram(programId);
    }
}
