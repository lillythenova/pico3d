package com.example.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import androidx.core.content.res.ResourcesCompat;

import com.example.R;

/**
 * Pure-OLED (#000000) StandBy-inspired AOD Renderer.
 *
 * Draws the expressive pastel halftone-textured rounded digital clock (coral-pink, rose-mauve,
 * silver spherical colon, butter-yellow, periwinkle-lavender) paired with rounded halftone media
 * controls (Prev, Play/Pause, Next, dark scrubber bar, 0:00 / -0:00, speaker, and status line)
 * into a single on-demand GL texture.
 *
 * Zero VRAM when not in AOD mode (allocated lazily on enter, deleted on exit) and 0 FPS between
 * minute/media updates for true LTPO 1Hz OLED power savings.
 */
public final class StandByAodRenderer {

    // Shared normalized coordinates (landscape side-by-side matching StandBy, portrait stacked fallback)
    public static final float LAND_PREV_X = 0.658f;
    public static final float LAND_PLAY_X = 0.765f;
    public static final float LAND_NEXT_X = 0.872f;
    public static final float LAND_CTRL_Y = 0.505f;
    public static final float LAND_VOL_X = 0.592f;
    public static final float LAND_VOL_Y = 0.778f;

    public static final float PORT_PREV_X = 0.240f;
    public static final float PORT_PLAY_X = 0.500f;
    public static final float PORT_NEXT_X = 0.760f;
    public static final float PORT_CTRL_Y = 0.615f;
    public static final float PORT_VOL_X = 0.165f;
    public static final float PORT_VOL_Y = 0.775f;

    private static final int TEX_LONG_EDGE = 1280;
    private static final int TEX_SHORT_EDGE = 640;

    // Expressive pastel StandBy palette (digit 0..3)
    private static final int[] DIGIT_COLORS = new int[]{
            0xFFEEA3A9, // Soft coral-pink (H1)
            0xFFE2A2C1, // Soft rose-mauve (H2)
            0xFFE8DC74, // Pastel butter-yellow (M1)
            0xFFABA3DF  // Pastel periwinkle-lavender (M2)
    };
    private static final int[] DIGIT_GLOWS = new int[]{
            0x60F49AA2,
            0x60E69AC0,
            0x58ECE06A,
            0x60AAA0E6
    };
    private static final float[] DIGIT_TILTS_DEG = new float[]{
            -1.0f, 0.0f, 2.8f, -1.2f
    };

    private int textureId = 0;
    private int texW = 0;
    private int texH = 0;
    private Typeface typeface = Typeface.DEFAULT;
    private Bitmap halftoneTile;
    private BitmapShader halftoneShader;

    private String lastKey = null;

    public void init(Context context) {
        try {
            Typeface tf = ResourcesCompat.getFont(context, R.font.space_grotesk);
            if (tf != null) typeface = tf;
        } catch (Throwable ignored) {
            typeface = Typeface.DEFAULT;
        }
        buildHalftoneTile();
    }

    public int getTextureId() {
        return textureId;
    }

    public int getGpuBytes() {
        return (textureId != 0) ? (texW * texH * 4) : 0;
    }

    public void releaseGl() {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
            textureId = 0;
            texW = 0;
            texH = 0;
            lastKey = null;
        }
    }

    /** Ensures the single StandBy AOD texture is up-to-date on the GL thread (0 work on unchanged state!). */
    public int ensureUpdatedTexture(
            int viewportW,
            int viewportH,
            String clockText,
            String statusLabel,
            boolean isPlaying,
            boolean isMuted,
            int minuteShiftIdx
    ) {
        boolean landscape = viewportW >= viewportH;
        float asp = (float) Math.max(1, viewportW) / (float) Math.max(1, viewportH);
        int targetW = landscape ? TEX_LONG_EDGE : Math.max(360, Math.round(TEX_LONG_EDGE * asp));
        int targetH = landscape ? Math.max(360, Math.round(TEX_LONG_EDGE / asp)) : TEX_LONG_EDGE;
        String safeClock = (clockText != null && !clockText.isEmpty()) ? clockText : "00:00";
        String safeStatus = (statusLabel != null && !statusLabel.isEmpty()) ? statusLabel : "MEDIA";

        String key = targetW + "x" + targetH + "|" + safeClock + "|" + safeStatus
                + "|" + isPlaying + "|" + isMuted + "|" + minuteShiftIdx;
        if (textureId != 0 && key.equals(lastKey)) {
            return textureId;
        }
        lastKey = key;

        if (halftoneShader == null) {
            buildHalftoneTile();
        }

        Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.BLACK);

        // Gentle deterministic minute-based OLED burn-in shift (±2.0%)
        float shiftX = (float) Math.sin(minuteShiftIdx * 0.61f) * targetW * 0.018f;
        float shiftY = (float) Math.cos(minuteShiftIdx * 0.43f) * targetH * 0.022f;

        canvas.save();
        canvas.translate(shiftX, shiftY);
        if (landscape) {
            drawLandscapeLayout(canvas, targetW, targetH, safeClock, safeStatus, isPlaying, isMuted);
        } else {
            drawPortraitLayout(canvas, targetW, targetH, safeClock, safeStatus, isPlaying, isMuted);
        }
        canvas.restore();

        boolean needAlloc = (textureId == 0 || texW != targetW || texH != targetH);
        if (textureId == 0) {
            int[] ids = new int[1];
            GLES20.glGenTextures(1, ids, 0);
            textureId = ids[0];
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        if (needAlloc) {
            texW = targetW;
            texH = targetH;
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp);
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        bmp.recycle();
        return textureId;
    }

    private void drawLandscapeLayout(
            Canvas canvas, int w, int h,
            String clockText, String statusLabel, boolean isPlaying, boolean isMuted
    ) {
        // Left half: huge playful 4-digit pastel halftone clock (centered at x=0.315, y=0.495)
        float clockCenterX = w * 0.315f;
        float clockCenterY = h * 0.495f;
        float digitH = h * 0.345f;
        drawExpressiveClock(canvas, clockCenterX, clockCenterY, digitH, clockText);

        // Right half: monochrome halftone transport buttons + scrubber + timestamps + speaker + status
        float ctrlY = h * LAND_CTRL_Y;
        float iconR = h * 0.044f;
        drawTransportButtons(canvas, w * LAND_PREV_X, w * LAND_PLAY_X, w * LAND_NEXT_X, ctrlY, iconR, isPlaying);

        float barLeft = w * 0.570f;
        float barRight = w * 0.955f;
        float barY = h * 0.650f;
        float barH = h * 0.015f;
        drawScrubberAndFooter(
                canvas, barLeft, barRight, barY, barH,
                w * LAND_VOL_X, h * LAND_VOL_Y, w * LAND_PLAY_X,
                h * 0.029f, statusLabel, isPlaying, isMuted
        );
    }

    private void drawPortraitLayout(
            Canvas canvas, int w, int h,
            String clockText, String statusLabel, boolean isPlaying, boolean isMuted
    ) {
        float clockCenterX = w * 0.50f;
        float clockCenterY = h * 0.34f;
        float digitH = w * 0.36f;
        drawExpressiveClock(canvas, clockCenterX, clockCenterY, digitH, clockText);

        float ctrlY = h * PORT_CTRL_Y;
        float iconR = w * 0.056f;
        drawTransportButtons(canvas, w * PORT_PREV_X, w * PORT_PLAY_X, w * PORT_NEXT_X, ctrlY, iconR, isPlaying);

        float barLeft = w * 0.12f;
        float barRight = w * 0.88f;
        float barY = h * 0.705f;
        float barH = h * 0.0085f;
        drawScrubberAndFooter(
                canvas, barLeft, barRight, barY, barH,
                w * PORT_VOL_X, h * PORT_VOL_Y, w * PORT_PLAY_X,
                w * 0.036f, statusLabel, isPlaying, isMuted
        );
    }

    private void drawExpressiveClock(Canvas canvas, float cx, float cy, float digitH, String clockText) {
        // Parse up to 4 digits around ':' (supports both "18:25" and "9:05")
        String cleaned = clockText.replace(" ", "");
        int colonIdx = cleaned.indexOf(':');
        String hrs = (colonIdx > 0) ? cleaned.substring(0, colonIdx) : "00";
        String mins = (colonIdx >= 0 && colonIdx + 1 < cleaned.length()) ? cleaned.substring(colonIdx + 1) : "00";
        if (mins.length() == 1) mins = "0" + mins;

        int hLen = Math.min(2, hrs.length());
        int mLen = Math.min(2, mins.length());
        float digitW = digitH * 0.48f;
        float strokeW = digitH * 0.118f;
        float digitGap = digitW * 0.30f;
        float colonGap = digitW * 0.24f; // Snug playful overlap like StandBy!

        float totalW = (hLen + mLen) * digitW + Math.max(0, hLen - 1) * digitGap
                + Math.max(0, mLen - 1) * digitGap + colonGap;
        float cursorX = cx - totalW * 0.5f;

        // Draw digits into a clean offscreen layer so halftone SRC_ATOP applies cleanly to strokes!
        float pad = digitH * 0.35f;
        int layer = canvas.saveLayer(
                cx - totalW * 0.5f - pad, cy - digitH * 0.5f - pad,
                cx + totalW * 0.5f + pad, cy + digitH * 0.5f + pad,
                null
        );

        // Pass 1: Soft pastel outer halo glow behind each digit
        Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStrokeWidth(strokeW * 1.45f);
        glowPaint.setMaskFilter(new BlurMaskFilter(strokeW * 0.85f, BlurMaskFilter.Blur.NORMAL));

        Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeWidth(strokeW);

        Path digitPath = new Path();
        float colonCenterX = cx;

        // Draw hours (digits 0..hLen-1)
        for (int i = 0; i < hLen; i++) {
            int colorSlot = (hLen == 1) ? 1 : i;
            float dcx = cursorX + digitW * 0.5f;
            buildRoundedDigitPath(hrs.charAt(i), digitW, digitH, digitPath);
            drawStyledDigit(canvas, digitPath, dcx, cy, DIGIT_TILTS_DEG[colorSlot], DIGIT_COLORS[colorSlot], DIGIT_GLOWS[colorSlot], glowPaint, strokePaint);
            cursorX += digitW + (i + 1 < hLen ? digitGap : 0f);
        }

        colonCenterX = cursorX + colonGap * 0.5f;
        cursorX += colonGap;

        // Draw minutes (digits 2..3)
        float m1CenterX = cursorX + digitW * 0.5f;
        for (int i = 0; i < mLen; i++) {
            int colorSlot = 2 + i;
            float dcx = cursorX + digitW * 0.5f;
            buildRoundedDigitPath(mins.charAt(i), digitW, digitH, digitPath);
            drawStyledDigit(canvas, digitPath, dcx, cy, DIGIT_TILTS_DEG[colorSlot], DIGIT_COLORS[colorSlot], DIGIT_GLOWS[colorSlot], glowPaint, strokePaint);
            cursorX += digitW + (i + 1 < mLen ? digitGap : 0f);
        }

        // Draw chunky spherical 3D silver colon dots nestled cleanly between hours & minutes
        float dotR = digitH * 0.088f;
        float dotX = colonCenterX - digitW * 0.04f;
        float dotOffsetY = digitH * 0.21f;
        drawColonSphere(canvas, dotX, cy - dotOffsetY, dotR);
        drawColonSphere(canvas, dotX, cy + dotOffsetY, dotR);

        // Apply subtle tactile halftone dot-mesh over all digits & colon spheres!
        if (halftoneShader != null) {
            Paint texPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            texPaint.setShader(halftoneShader);
            texPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
            canvas.drawRect(
                    cx - totalW * 0.5f - pad, cy - digitH * 0.5f - pad,
                    cx + totalW * 0.5f + pad, cy + digitH * 0.5f + pad,
                    texPaint
            );
        }
        canvas.restoreToCount(layer);

        // Crisp subtle top re-stroke of M1 edge over colon dot just like StandBy's layered overlap!
        if (mLen > 0) {
            buildRoundedDigitPath(mins.charAt(0), digitW, digitH, digitPath);
            int subLayer = canvas.saveLayer(
                    m1CenterX - digitW, cy - digitH * 0.75f,
                    m1CenterX + digitW, cy + digitH * 0.75f,
                    null
            );
            canvas.save();
            canvas.translate(m1CenterX, cy);
            canvas.rotate(DIGIT_TILTS_DEG[2]);
            strokePaint.setColor(DIGIT_COLORS[2]);
            canvas.drawPath(digitPath, strokePaint);
            canvas.restore();
            if (halftoneShader != null) {
                Paint texPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                texPaint.setShader(halftoneShader);
                texPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
                canvas.drawRect(m1CenterX - digitW, cy - digitH * 0.75f, m1CenterX + digitW, cy + digitH * 0.75f, texPaint);
            }
            canvas.restoreToCount(subLayer);
        }
    }

    private void drawStyledDigit(
            Canvas canvas, Path path, float cx, float cy, float tiltDeg,
            int fillColor, int glowColor, Paint glowPaint, Paint strokePaint
    ) {
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(tiltDeg);
        glowPaint.setColor(glowColor);
        canvas.drawPath(path, glowPaint);
        strokePaint.setColor(fillColor);
        canvas.drawPath(path, strokePaint);
        canvas.restore();
    }

    private void drawColonSphere(Canvas canvas, float x, float y, float r) {
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(0x99000000);
        shadow.setMaskFilter(new BlurMaskFilter(r * 0.45f, BlurMaskFilter.Blur.NORMAL));
        canvas.drawCircle(x, y + r * 0.12f, r * 1.04f, shadow);

        Paint sphere = new Paint(Paint.ANTI_ALIAS_FLAG);
        sphere.setShader(new LinearGradient(
                x - r, y - r, x + r, y + r,
                0xFFE0E2E6, 0xFF9EA2A8,
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(x, y, r, sphere);
    }

    private void drawTransportButtons(
            Canvas canvas, float prevX, float playX, float nextX, float cy, float r, boolean isPlaying
    ) {
        float pad = r * 2.2f;
        int layer = canvas.saveLayer(prevX - pad, cy - pad, nextX + pad, cy + pad, null);

        Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        iconPaint.setStyle(Paint.Style.FILL);
        iconPaint.setColor(0xFFC8CACF);
        iconPaint.setPathEffect(new CornerPathEffect(r * 0.24f));

        // 1. Previous (<<): twin rounded left-pointing triangles
        drawTriangle(canvas, iconPaint, prevX - r * 0.34f, cy, r * 0.84f, true);
        drawTriangle(canvas, iconPaint, prevX + r * 0.48f, cy, r * 0.84f, true);

        // 2. Play (>) or Pause (||)
        iconPaint.setColor(0xFFD2D4D9);
        if (isPlaying) {
            iconPaint.setPathEffect(null);
            float barW = r * 0.44f;
            float barH = r * 1.95f;
            float gap = r * 0.30f;
            float corner = barW * 0.42f;
            canvas.drawRoundRect(new RectF(playX - gap - barW, cy - barH * 0.5f, playX - gap, cy + barH * 0.5f), corner, corner, iconPaint);
            canvas.drawRoundRect(new RectF(playX + gap, cy - barH * 0.5f, playX + gap + barW, cy + barH * 0.5f), corner, corner, iconPaint);
        } else {
            iconPaint.setPathEffect(new CornerPathEffect(r * 0.28f));
            drawTriangle(canvas, iconPaint, playX + r * 0.08f, cy, r * 1.18f, false);
        }

        // 3. Next (>>): twin rounded right-pointing triangles
        iconPaint.setColor(0xFFC8CACF);
        iconPaint.setPathEffect(new CornerPathEffect(r * 0.24f));
        drawTriangle(canvas, iconPaint, nextX - r * 0.48f, cy, r * 0.84f, false);
        drawTriangle(canvas, iconPaint, nextX + r * 0.34f, cy, r * 0.84f, false);

        // Apply identical subtle halftone knit dot texture to transport icons!
        if (halftoneShader != null) {
            Paint texPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            texPaint.setShader(halftoneShader);
            texPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
            canvas.drawRect(prevX - pad, cy - pad, nextX + pad, cy + pad, texPaint);
        }
        canvas.restoreToCount(layer);
    }

    private static void drawTriangle(Canvas canvas, Paint paint, float cx, float cy, float r, boolean pointLeft) {
        Path p = new Path();
        if (pointLeft) {
            p.moveTo(cx - r * 0.92f, cy);
            p.lineTo(cx + r * 0.72f, cy - r * 0.88f);
            p.lineTo(cx + r * 0.72f, cy + r * 0.88f);
        } else {
            p.moveTo(cx + r * 0.92f, cy);
            p.lineTo(cx - r * 0.72f, cy - r * 0.88f);
            p.lineTo(cx - r * 0.72f, cy + r * 0.88f);
        }
        p.close();
        canvas.drawPath(p, paint);
    }

    private void drawScrubberAndFooter(
            Canvas canvas,
            float barLeft, float barRight, float barY, float barH,
            float volX, float volY, float statusCenterX,
            float textSize, String statusLabel, boolean isPlaying, boolean isMuted
    ) {
        // Sleek dark-grey rounded scrubber track
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setColor(0xFF25272B);
        float rr = barH * 0.5f;
        canvas.drawRoundRect(new RectF(barLeft, barY - rr, barRight, barY + rr), rr, rr, track);
        if (isPlaying) {
            track.setColor(0xFF6B6F78);
            float activeRight = barLeft + (barRight - barLeft) * 0.34f;
            canvas.drawRoundRect(new RectF(barLeft, barY - rr, activeRight, barY + rr), rr, rr, track);
        }

        // Left & right timestamps matching StandBy
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setTypeface(Typeface.create(typeface, Typeface.NORMAL));
        tp.setColor(0xFF8B8E96);
        tp.setTextSize(textSize);
        float timeY = barY + barH * 0.5f + textSize * 1.45f;
        tp.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("0:00", barLeft, timeY, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("-0:00", barRight, timeY, tp);

        // Minimalist bottom-left speaker icon
        drawSpeakerIcon(canvas, volX, volY, textSize * 0.62f, isMuted);

        // Bottom status chevron + tracked uppercase label ("^  MEDIA · 39%" or "^  NOW PLAYING · 39%")
        tp.setColor(0xFF7E828A);
        tp.setTextSize(textSize * 0.90f);
        tp.setLetterSpacing(0.06f);
        tp.setTextAlign(Paint.Align.CENTER);
        float labelX = statusCenterX + textSize * 0.35f;
        float textBaseline = volY + textSize * 0.32f;
        canvas.drawText(statusLabel, labelX, textBaseline, tp);

        // Subtle small upward chevron to the left of status text
        float txtHalfW = tp.measureText(statusLabel) * 0.5f;
        float chevX = labelX - txtHalfW - textSize * 0.72f;
        float chevR = textSize * 0.24f;
        Paint chev = new Paint(Paint.ANTI_ALIAS_FLAG);
        chev.setStyle(Paint.Style.STROKE);
        chev.setStrokeWidth(Math.max(1.8f, textSize * 0.095f));
        chev.setStrokeCap(Paint.Cap.ROUND);
        chev.setStrokeJoin(Paint.Join.ROUND);
        chev.setColor(0xFF7E828A);
        Path cp = new Path();
        cp.moveTo(chevX - chevR, volY + chevR * 0.35f);
        cp.lineTo(chevX, volY - chevR * 0.55f);
        cp.lineTo(chevX + chevR, volY + chevR * 0.35f);
        canvas.drawPath(cp, chev);
    }

    private static void drawSpeakerIcon(Canvas canvas, float cx, float cy, float s, boolean muted) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(muted ? 0xFF555860 : 0xFF7E828A);
        p.setStyle(Paint.Style.FILL);
        Path body = new Path();
        body.moveTo(cx - s * 0.85f, cy - s * 0.38f);
        body.lineTo(cx - s * 0.32f, cy - s * 0.38f);
        body.lineTo(cx + s * 0.30f, cy - s * 0.92f);
        body.lineTo(cx + s * 0.30f, cy + s * 0.92f);
        body.lineTo(cx - s * 0.32f, cy + s * 0.38f);
        body.lineTo(cx - s * 0.85f, cy + s * 0.38f);
        body.close();
        canvas.drawPath(body, p);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setColor(muted ? 0xFF555860 : 0xFF7E828A);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1.8f, s * 0.18f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        if (muted) {
            canvas.drawLine(cx + s * 0.55f, cy - s * 0.42f, cx + s * 1.15f, cy + s * 0.42f, stroke);
            canvas.drawLine(cx + s * 1.15f, cy - s * 0.42f, cx + s * 0.55f, cy + s * 0.42f, stroke);
        } else {
            canvas.drawArc(new RectF(cx + s * 0.10f, cy - s * 0.55f, cx + s * 0.85f, cy + s * 0.55f), -42f, 84f, false, stroke);
        }
    }

    /**
     * Clean, tall, rounded monoline geometric numerals matching StandBy's expressive clock font.
     * Coordinates are centered around (0, 0) inside [-w/2..+w/2, -h/2..+h/2].
     */
    private static void buildRoundedDigitPath(char ch, float w, float h, Path p) {
        p.reset();
        float l = -w * 0.48f;
        float r =  w * 0.48f;
        float t = -h * 0.48f;
        float b =  h * 0.48f;
        float m =  0f;
        float rx = w * 0.48f;

        switch (ch) {
            case '0':
                p.addRoundRect(new RectF(l, t, r, b), rx, rx, Path.Direction.CW);
                break;
            case '1':
                p.moveTo(l + w * 0.10f, t + h * 0.14f);
                p.lineTo(r * 0.36f, t);
                p.lineTo(r * 0.36f, b);
                break;
            case '2':
                p.moveTo(l + w * 0.04f, t + h * 0.19f);
                p.cubicTo(l + w * 0.08f, t - h * 0.04f, r + w * 0.04f, t - h * 0.04f, r, t + h * 0.21f);
                p.cubicTo(r, t + h * 0.42f, l + w * 0.16f, b - h * 0.20f, l, b);
                p.lineTo(r, b);
                break;
            case '3':
                p.moveTo(l + w * 0.06f, t + h * 0.13f);
                p.cubicTo(l + w * 0.14f, t - h * 0.03f, r, t - h * 0.03f, r, t + h * 0.22f);
                p.cubicTo(r, m - h * 0.02f, l + w * 0.34f, m, l + w * 0.28f, m);
                p.cubicTo(l + w * 0.34f, m, r + w * 0.03f, m + h * 0.03f, r + w * 0.03f, b - h * 0.23f);
                p.cubicTo(r + w * 0.03f, b + h * 0.04f, l + w * 0.10f, b + h * 0.04f, l, b - h * 0.13f);
                break;
            case '4':
                p.moveTo(r * 0.46f, b);
                p.lineTo(r * 0.46f, t);
                p.lineTo(l, m + h * 0.14f);
                p.lineTo(r, m + h * 0.14f);
                break;
            case '5':
                p.moveTo(r - w * 0.04f, t);
                p.lineTo(l + w * 0.06f, t);
                p.lineTo(l + w * 0.02f, m - h * 0.04f);
                p.cubicTo(l + w * 0.22f, m - h * 0.15f, r + w * 0.04f, m - h * 0.10f, r + w * 0.02f, b - h * 0.24f);
                p.cubicTo(r, b + h * 0.04f, l + w * 0.08f, b + h * 0.04f, l, b - h * 0.12f);
                break;
            case '6':
                p.moveTo(r - w * 0.08f, t + h * 0.04f);
                p.cubicTo(l + w * 0.04f, t + h * 0.16f, l, m, l, b - h * 0.24f);
                p.addOval(new RectF(l, m - h * 0.04f, r, b), Path.Direction.CW);
                break;
            case '7':
                p.moveTo(l, t);
                p.lineTo(r, t);
                p.lineTo(l + w * 0.26f, b);
                break;
            case '8':
                p.addOval(new RectF(l + w * 0.06f, t, r - w * 0.06f, m - h * 0.02f), Path.Direction.CW);
                p.addOval(new RectF(l, m - h * 0.02f, r, b), Path.Direction.CW);
                break;
            case '9':
                p.addOval(new RectF(l, t, r, m + h * 0.04f), Path.Direction.CW);
                p.moveTo(r, t + h * 0.26f);
                p.cubicTo(r, m + h * 0.16f, r - w * 0.14f, b - h * 0.08f, l + w * 0.12f, b);
                break;
            default:
                p.addRoundRect(new RectF(l, t, r, b), rx, rx, Path.Direction.CW);
                break;
        }
    }

    private void buildHalftoneTile() {
        int s = 6;
        halftoneTile = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(halftoneTile);
        c.drawColor(Color.TRANSPARENT);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(0x46000000); // Crisp ~27% diagonal woven dot mesh matching StandBy!
        c.drawCircle(1.5f, 1.5f, 1.05f, dot);
        c.drawCircle(4.5f, 4.5f, 1.05f, dot);
        halftoneShader = new BitmapShader(halftoneTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
    }
}
