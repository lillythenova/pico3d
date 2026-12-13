package com.example.engine;

import android.opengl.GLES20;
import android.util.Log;

/**
 * Hardware Early-Z Pure-Java OpenGL ES 2.0 Shader Suite for Pico3D.
 *
 * Engineered for maximum FPS & minimal battery across both flagship 120Hz phones and modest GPUs:
 * - ZERO FBO switches! Single tile-GPU render pass.
 * - 100% Hardware Early-Z / HSR / LRZ: Opaque batched 3D sphere VBOs drawn front-to-back with
 *   GL_DEPTH_TEST + GL_CULL_FACE, ZERO discard, and ZERO GL_BLEND!
 * - ZERO atan() / acos() / sqrt() / quaternion math in ANY fragment shader!
 * - Chamber walls drawn AFTER spheres with a 15-cycle zero-loop shader (Early-Z rejects all
 *   pixels hidden behind spheres!), followed by depth-tested soft projected shadow quads!
 */
public final class ShaderProgram {

    private static final String TAG = "Pico3DShader";

    public static final int SPHERE_BATCH_MAX = 25;
    public static final int HERO_BATCH_MAX = 12;
    public static final int SHADOW_QUAD_BATCH_MAX = 50;
    public static final int HERO_OCCLUDERS_MAX = 12;

    // =========================================================================
    // 1A. HERO TIER (1..12 ORBS): OPAQUE BATCHED 3D MESH + SQRT-FREE SHADOWS
    // =========================================================================
    public static final String HERO_SPHERE_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec4 uBatchPosR[12];\n" +
            "uniform vec4 uBatchQuat[12];\n" +
            "uniform vec4 uBatchMat[12];\n" +
            "uniform float uGrabbedSlot;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aTexCoord;\n" +
            "attribute float aInstanceId;\n" +
            "varying mediump vec2 vAtlasUv;\n" +
            "varying mediump vec3 vWorldN;\n" +
            "varying mediump vec3 vWorldPos;\n" +
            "varying mediump vec3 vCenter;\n" +
            "varying mediump vec4 vMatProps;\n" +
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
            "  vec4 mat = uBatchMat[id];\n" +
            "  vAtlasUv = mat.xy + vec2(0.0016 + aTexCoord.x * 0.2468, 0.0032 + aTexCoord.y * 0.4936);\n" +
            "  vWorldN = worldN;\n" +
            "  vWorldPos = wPos;\n" +
            "  vCenter = pr.xyz;\n" +
            "  float gloss = floor(mat.w) * 0.01;\n" +
            "  float metallic = fract(mat.w);\n" +
            "  float hl = step(abs(aInstanceId - uGrabbedSlot), 0.25);\n" +
            "  vMatProps = vec4(mat.z, gloss, metallic, hl);\n" +
            "  gl_Position = uVpMatrix * vec4(wPos, 1.0);\n" +
            "}\n";

    public static final String HERO_SPHERE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uAtlas;\n" +
            "uniform vec3 uCameraPos;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec4 uBoxHalfCount;\n" +
            "uniform vec4 uOccluders[12];\n" +
            "varying mediump vec2 vAtlasUv;\n" +
            "varying mediump vec3 vWorldN;\n" +
            "varying mediump vec3 vWorldPos;\n" +
            "varying mediump vec3 vCenter;\n" +
            "varying mediump vec4 vMatProps;\n" +
            "void main() {\n" +
            "  vec3 albedo = texture2D(uAtlas, vAtlasUv).rgb;\n" +
            "  vec3 N = normalize(vWorldN);\n" +
            "  vec3 L = uLightDir;\n" +
            "  vec3 V = normalize(uCameraPos - vWorldPos);\n" +
            "  float nDotL = dot(N, L);\n" +
            "  float keyDiff = max(nDotL, 0.0);\n" +
            // Sqrt-free analytic soft sphere-on-sphere shadow penumbra (pure squared-distance cone!)
            "  float shadowVis = 1.0;\n" +
            "  float occCount = uBoxHalfCount.w;\n" +
            "  if (occCount > 0.5 && keyDiff > 0.001) {\n" +
            "    for (int i = 0; i < 12; i++) {\n" +
            "      if (float(i) >= occCount) break;\n" +
            "      vec4 occ = uOccluders[i];\n" +
            "      vec3 deltaC = occ.xyz - vCenter;\n" +
            "      if (dot(deltaC, deltaC) > 0.0004) {\n" +
            "        vec3 toOcc = occ.xyz - vWorldPos;\n" +
            "        float proj = dot(toOcc, L);\n" +
            "        if (proj > 0.01) {\n" +
            "          float maxR = occ.w + 0.03 + proj * 0.11;\n" +
            "          float maxR2 = maxR * maxR;\n" +
            "          float perpSq = dot(toOcc, toOcc) - proj * proj;\n" +
            "          if (perpSq < maxR2) {\n" +
            "            float innerR2 = occ.w * occ.w * 0.65;\n" +
            "            float u = clamp((perpSq - innerR2) / max(maxR2 - innerR2, 0.001), 0.0, 1.0);\n" +
            "            float s = u * u * (3.0 - 2.0 * u);\n" +
            "            shadowVis = min(shadowVis, mix(0.20, 1.0, s));\n" +
            "          }\n" +
            "        }\n" +
            "      }\n" +
            "    }\n" +
            "  }\n" +
            "  float rimDiff = max(dot(N, vec3(0.756, 0.252, -0.605)), 0.0);\n" +
            "  vec3 H = normalize(L + V);\n" +
            "  float nh = max(dot(N, H), 0.0);\n" +
            "  float nh2 = nh * nh;\n" +
            "  float nh4 = nh2 * nh2;\n" +
            "  float nh8 = nh4 * nh4;\n" +
            "  float nh16 = nh8 * nh8;\n" +
            "  float nh64 = nh16 * nh16 * nh16 * nh16;\n" +
            "  float spec = mix(nh8, nh64, vMatProps.y) * vMatProps.x * shadowVis * step(0.0, nDotL);\n" +
            "  float ndv = max(dot(N, V), 0.0);\n" +
            "  vec3 R = N * (2.0 * ndv) - V;\n" +
            "  float envBand = smoothstep(0.35, 0.92, R.y) * 0.24 + smoothstep(0.55, 0.96, dot(R, L)) * 0.18;\n" +
            "  float fresnel = 1.0 - ndv;\n" +
            "  float fresnel3 = fresnel * fresnel * fresnel;\n" +
            "  vec3 hemi = mix(vec3(0.06, 0.075, 0.11), vec3(0.24, 0.28, 0.34), N.y * 0.5 + 0.5);\n" +
            "  float floorGap = clamp((vWorldPos.y + uBoxHalfCount.y) * 1.4, 0.0, 1.0);\n" +
            "  float backGap = clamp((vWorldPos.z + uBoxHalfCount.z) * 1.3, 0.0, 1.0);\n" +
            "  float contactAo = mix(0.54, 1.0, floorGap * (0.45 + 0.55 * max(N.y, 0.0))) * mix(0.76, 1.0, backGap);\n" +
            "  vec3 specTint = mix(vec3(1.0, 0.96, 0.91), albedo * 1.25 + vec3(0.15), vMatProps.z);\n" +
            "  vec3 diffColor = albedo * (1.0 - vMatProps.z * 0.45);\n" +
            "  vec3 color = diffColor * (hemi * contactAo + vec3(1.04, 0.99, 0.93) * keyDiff * shadowVis * 0.94 + vec3(0.20, 0.34, 0.46) * rimDiff * 0.32);\n" +
            "  color += specTint * (spec + envBand * vMatProps.x * (0.35 + 0.65 * vMatProps.z));\n" +
            "  color += mix(vec3(0.26, 0.52, 0.68), specTint, vMatProps.z) * fresnel3 * (0.32 + 0.25 * shadowVis);\n" +
            "  color += vec3(0.95, 0.58, 0.28) * vMatProps.w * (0.20 + fresnel3 * 0.72);\n" +
            "  gl_FragColor = vec4(color, 1.0);\n" +
            "}\n";

    // =========================================================================
    // 1B. HYPER-SWARM TIER (100..200 BALLS): L0-SAFE (<64 UNIFORMS), ZERO NESTED INDEXING!
    // Grouped by material (5 buckets) -> scalar material uniforms, 59 vec4s total, 3-cycle FS!
    // =========================================================================
    public static final String SWARM_SPHERE_VERTEX_SHADER =
            "uniform mat4 uVpMatrix;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec3 uHalfDir;\n" +
            "uniform vec4 uMatTileSpec;\n" +
            "uniform vec4 uBatchPosR[25];\n" +
            "uniform vec4 uBatchQuat[25];\n" +
            "uniform float uGrabbedSlot;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aTexCoord;\n" +
            "attribute float aInstanceId;\n" +
            "varying mediump vec2 vAtlasUv;\n" +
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
            "  vAtlasUv = uMatTileSpec.xy + vec2(0.0016 + aTexCoord.x * 0.2468, 0.0032 + aTexCoord.y * 0.4936);\n" +
            "  float keyDiff = max(dot(N, uLightDir), 0.0);\n" +
            "  float hemi = 0.22 + 0.14 * N.y;\n" +
            "  float diff = (hemi + keyDiff * 0.96) * uMatTileSpec.w;\n" +
            "  float nh = max(dot(N, uHalfDir), 0.0);\n" +
            "  float nh2 = nh * nh;\n" +
            "  float nh4 = nh2 * nh2;\n" +
            "  float spec = (nh4 * nh4) * uMatTileSpec.z * keyDiff;\n" +
            "  float hl = step(abs(aInstanceId - uGrabbedSlot), 0.25);\n" +
            "  vLightSpecHl = vec3(diff, spec, hl);\n" +
            "  gl_Position = uVpMatrix * vec4(wPos, 1.0);\n" +
            "}\n";

    public static final String SWARM_SPHERE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uAtlas;\n" +
            "uniform mediump vec3 uSpecColor;\n" +
            "varying mediump vec2 vAtlasUv;\n" +
            "varying mediump vec3 vLightSpecHl;\n" +
            "void main() {\n" +
            "  mediump vec3 albedo = texture2D(uAtlas, vAtlasUv).rgb;\n" +
            "  mediump vec3 c = albedo * vLightSpecHl.x + uSpecColor * vLightSpecHl.y;\n" +
            "  c += vec3(0.75, 0.45, 0.20) * vLightSpecHl.z;\n" +
            "  gl_FragColor = vec4(c, 1.0);\n" +
            "}\n";

    // =========================================================================
    // 2. CRYSTAL-CLEAR ARCHITECTURAL GLASS CHAMBER (1-INSTRUCTION FRAGMENT PASS!)
    // Subtle theme-harmonized glass floor sheen & whisper-thin side panes (grid removed!).
    // =========================================================================
    public static final String CHAMBER_FAST_VERTEX_SHADER =
            "uniform mat4 uMvpMatrix;\n" +
            "uniform mat4 uModelMatrix;\n" +
            "uniform vec3 uLightPos;\n" +
            "uniform vec3 uLightDir;\n" +
            "uniform vec3 uGlassTint;\n" +
            "attribute vec3 aPosition;\n" +
            "attribute vec3 aNormal;\n" +
            "varying mediump vec4 vWallColor;\n" +
            "void main() {\n" +
            "  vec3 wPos = (uModelMatrix * vec4(aPosition, 1.0)).xyz;\n" +
            "  vec3 toLight = uLightPos - wPos;\n" +
            "  float distSqL = dot(toLight, toLight);\n" +
            "  vec3 L = toLight * inversesqrt(max(distSqL, 0.0001));\n" +
            "  float nDotL = max(dot(aNormal, L), 0.0);\n" +
            "  float atten = 1.0 / (1.0 + 0.030 * distSqL);\n" +
            "  float spot = smoothstep(0.18, 0.88, dot(L, uLightDir));\n" +
            "  float isFloor = max(aNormal.y, 0.0);\n" +
            "  vec3 baseWall = mix(uGlassTint * 0.72, uGlassTint * 0.44, isFloor);\n" +
            "  vec3 lit = baseWall * (0.45 + vec3(0.94, 0.98, 1.04) * nDotL * atten * (0.45 + 0.70 * spot));\n" +
            "  float alpha = mix(0.045, 0.14, isFloor);\n" +
            "  vWallColor = vec4(lit, alpha);\n" +
            "  gl_Position = uMvpMatrix * vec4(aPosition, 1.0);\n" +
            "}\n";

    public static final String CHAMBER_FAST_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying mediump vec4 vWallColor;\n" +
            "void main() {\n" +
            "  gl_FragColor = vWallColor;\n" +
            "}\n";

    // =========================================================================
    // 2B. PLAYSTATION XMB DARK-VELVET VIGNETTE BACKDROP (1-INSTRUCTION FS!)
    // Zero per-pixel math across 100% of screen: hardware-interpolated 3x5 vignette.
    // =========================================================================
    public static final String VITA_BACKDROP_VERTEX_SHADER =
            "uniform vec3 uSkyBot;\n" +
            "uniform vec3 uSkyMid;\n" +
            "uniform vec3 uSkyTop;\n" +
            "uniform vec3 uBloomCol;\n" +
            "attribute vec2 aPos;\n" +
            "attribute vec4 aWeights;\n" +
            "varying mediump vec3 vSkyCol;\n" +
            "void main() {\n" +
            "  vSkyCol = uSkyBot * aWeights.x + uSkyMid * aWeights.y + uSkyTop * aWeights.z + uBloomCol * aWeights.w;\n" +
            "  gl_Position = vec4(aPos, 0.9998, 1.0);\n" +
            "}\n";

    public static final String VITA_BACKDROP_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying mediump vec3 vSkyCol;\n" +
            "void main() {\n" +
            "  gl_FragColor = vec4(vSkyCol, 1.0);\n" +
            "}\n";

    // =========================================================================
    // 2C. AUTHENTIC PLAYSTATION XMB 3D TWISTED SILK RIBBON SHADER (ZERO-SQRT VS & FS!)
    // Recreates the exact horizontal gossamer twisted silk ribbon from PS3 XMB:
    // - 3 braided 3D twisted silk strands sharing one graceful horizontal S-curve spine (~22% height)
    // - Analytic helical cross-section (dy = halfH*sin(theta), signedNdv = cos(theta)) ->
    //   ZERO sqrt/normalize/cross in BOTH vertex and fragment shaders!
    // - Linear interpolation of signedNdv = cos(theta) crosses 0.0 at sub-pixel precision along
    //   every physical 3D silk fold -> razor-fine glowing white creases + smoky sheer chiffon veils!
    // - Premultiplied optical silk output (GL_ONE, GL_ONE_MINUS_SRC_ALPHA) + Hardware Early-Z!
    // =========================================================================
    public static final String VITA_WAVE_VERTEX_SHADER =
            "uniform float uTime;\n" +
            "uniform vec2 uTilt;\n" +
            "uniform float uXFreq;\n" +
            "attribute vec3 aParam;\n" +
            // vRibbon = (signedNdv, lipFade, upperLight, layerBoost)
            "varying mediump vec4 vRibbon;\n" +
            "void main() {\n" +
            "  float u = aParam.x;\n" +
            "  float v = aParam.y;\n" +
            "  float L = aParam.z;\n" +
            "  float ux = u * uXFreq;\n" +
            // Shared graceful PS3 XMB horizontal S-curve spine (arches softly center, swoops right)
            "  float ySpine = 0.09\n" +
            "               + 0.080 * sin(ux * 1.42 - uTime * 0.30 + 0.55)\n" +
            "               + 0.040 * cos(ux * 0.88 + uTime * 0.20 - 0.35)\n" +
            "               - u * 0.052 + uTilt.y * 0.055;\n" +
            // Per-strand 3D silk twist, curl arc, breathing thickness & gentle braid offset
            // L=0: outer smoky chiffon veil | L=1: primary folded hero silk | L=2: fine braided crease
            "  float halfH;\n" +
            "  float twist;\n" +
            "  float curlSpan;\n" +
            "  float yOff;\n" +
            "  float layerBoost;\n" +
            "  if (L < 0.5) {\n" +
            "    halfH = 0.138 * (0.76 + 0.24 * cos(ux * 1.08 - uTime * 0.24));\n" +
            "    twist = ux * 1.05 - uTime * 0.24 + 0.32 + uTilt.x * 0.26;\n" +
            "    curlSpan = 1.62;\n" +
            "    yOff = -0.016 * sin(ux * 1.25 + uTime * 0.17);\n" +
            "    layerBoost = 0.66;\n" +
            "  } else if (L < 1.5) {\n" +
            "    halfH = 0.106 * (0.72 + 0.28 * cos(ux * 1.38 - uTime * 0.32 + 1.15));\n" +
            "    twist = ux * 1.58 - uTime * 0.34 + 1.88 + uTilt.x * 0.38;\n" +
            "    curlSpan = 2.08;\n" +
            "    yOff = 0.016 * cos(ux * 1.55 - uTime * 0.26);\n" +
            "    layerBoost = 1.00;\n" +
            "  } else {\n" +
            "    halfH = 0.076 * (0.70 + 0.30 * sin(ux * 1.68 + uTime * 0.27));\n" +
            "    twist = ux * 2.12 + uTime * 0.28 + 3.65 - uTilt.x * 0.32;\n" +
            "    curlSpan = 1.92;\n" +
            "    yOff = 0.022 * sin(ux * 1.90 - uTime * 0.38 + 0.85);\n" +
            "    layerBoost = 0.88;\n" +
            "  }\n" +
            // 3D folded silk cross-section: where cos(theta) crosses 0, cloth turns edge-on to camera!
            "  float theta = twist + v * curlSpan;\n" +
            "  float sT = sin(theta);\n" +
            "  float cT = cos(theta);\n" +
            "  float y = ySpine + yOff + halfH * sT;\n" +
            "  float x = u + uTilt.x * (0.018 + L * 0.012);\n" +
            // Smooth cloth-hem feather at v = +/-1 while keeping physical 3D fold crests razor-crisp
            "  float lipFade = clamp((1.0 - abs(v)) * 4.4, 0.0, 1.0);\n" +
            "  float upperLight = clamp(0.64 + 0.36 * sT, 0.28, 1.0);\n" +
            "  vRibbon = vec4(cT, lipFade, upperLight, layerBoost);\n" +
            "  gl_Position = vec4(x, y, 0.9992 - L * 0.0002, 1.0);\n" +
            "}\n";

    public static final String VITA_WAVE_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform mediump vec3 uWaveDeep;\n" +
            "uniform mediump vec3 uWaveBody;\n" +
            "uniform mediump vec3 uWaveEdge;\n" +
            "varying mediump vec4 vRibbon;\n" +
            "void main() {\n" +
            "  mediump float absNdv = abs(vRibbon.x);\n" +
            "  mediump float f1 = clamp(1.0 - absNdv, 0.0, 1.0);\n" +
            "  mediump float f2 = f1 * f1;\n" +
            "  mediump float f4 = f2 * f2;\n" +
            // Razor-fine luminous XMB fold crease ((1 - |N·V|)^6) + soft silky optical aura
            "  mediump float razorRim = f4 * f2;\n" +
            "  mediump float softHalo = f4 * 0.36;\n" +
            "  mediump float fade = vRibbon.y * vRibbon.w;\n" +
            // Whisper-sheer smoky translucent chiffon core swelling into bright pearlescent white folds
            "  mediump float veilAlpha = (0.048 + f2 * 0.165) * fade;\n" +
            "  mediump float rimGlow = (razorRim * 0.90 + softHalo) * vRibbon.z * fade;\n" +
            "  mediump vec3 veilCol = mix(uWaveDeep, uWaveBody, 0.32 + 0.68 * vRibbon.z);\n" +
            "  mediump vec3 premulRgb = veilCol * veilAlpha + uWaveEdge * rimGlow;\n" +
            "  mediump float outAlpha = min(0.88, veilAlpha + rimGlow * 0.36);\n" +
            "  gl_FragColor = vec4(premulRgb, outAlpha);\n" +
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
            "  float f = max(0.0, 1.0 - dot(vLocal, vLocal));\n" +
            "  gl_FragColor = vec4(0.006, 0.014, 0.036, f * f * vOpacity);\n" +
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
            "uniform vec4 uColor;\n" +
            "void main() {\n" +
            "  gl_FragColor = uColor;\n" +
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
