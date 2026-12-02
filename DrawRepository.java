package com.myautodraw;

import android.graphics.Bitmap;
import android.graphics.PointF;
import java.util.ArrayList;
import java.util.List;

public class DrawRepository {
    private static List<ColorLayer> colorLayers = new ArrayList<>();
    private static Bitmap sourceBitmap = null;
    private static Bitmap referenceBitmap = null;
    // v26: nét ngắn & không nghỉ giữa các nét => vẽ nhanh, không delay
    private static long strokeDurationMs = 18L;
    private static long strokeGapMs = 0L;
    // v26: độ dày bút của Builda (px màn hình). Dùng để gộp các hàng quét
    // nằm trong cùng 1 độ dày bút -> nét không chồng lên nhau (không bị đậm / sọc)
    private static float brushPx = 3.0f;
    private static long hsvWaitMs = 950L;
    private static long hsvSliderStepMs = 180L;
    private static long hsvCloseWaitMs = 500L;
    private static float bleedExtra = 0.42f;
    private static float aspectRatio = 1.0f;
    private static int gridW = 280, gridH = 280;

    // Trạng thái cấu hình dùng chung giữa MainActivity và AI trên Overlay
    private static int drawMode = ImageProcessor.MODE_COLOR;
    private static int colorCount = 28;
    private static int detailLevel = 175;
    private static boolean ignoreWhite = false;
    private static boolean aiRemoveBg = false;
    private static boolean aiEnhance = true;
    private static boolean aiAutoRepair = true;
    private static int aiStyle = AiImageEngine.STYLE_ORIGINAL;
    private static boolean autoHsvBuilda = false;
    private static boolean configUpdatedByAi = false;

    // v22 AI Ultra fields
    private static int maxRepairPasses = 3;
    private static boolean ditherEnabled = false;
    private static int drawPreset = 1; // 0=Fast, 1=Balanced, 2=UltraSharp
    private static boolean progressiveDrawing = true;
    private static float colorHarmonyStrength = 0.0f; // 0.0-1.0

    // Auto Color Calibration (Vip V8 Crosshair Style + Optimized)
    public static int boxX = 120, boxY = 340, boxW = 540, boxH = 540;
    public static int hsvX = 240, hsvY = 720, hsvW = 460, hsvH = 260;
    public static int colorBtnX = 740, colorBtnY = 1850;
    public static int brushBtnX = 130, brushBtnY = 1850;
    public static boolean colorBtnSet = false;
    public static boolean brushBtnSet = false;

    public static int hueStartX = 280, hueStartY = 760, hueEndX = 700, hueEndY = 760;
    public static boolean hueSet = false;
    public static int satStartX = 280, satStartY = 830, satEndX = 700, satEndY = 830;
    public static boolean satSet = false;
    public static int valStartX = 280, valStartY = 900, valEndX = 700, valEndY = 900;
    public static boolean valSet = false;

    // 0 = Tap thẳng (Nhanh, giống Vip V8), 1 = Tap + Vi vuốt xác nhận (Chắc ăn)
    private static int autoColorTouchMode = 0;
    private static boolean autoColorSkipUnchanged = true;
    public static boolean hasSavedPositions = false;

    public static synchronized void setLayers(List<ColorLayer> layers, float ratio, int w, int h, Bitmap refBmp) {
        colorLayers = layers != null ? layers : new ArrayList<>();
        aspectRatio = ratio > 0 ? ratio : 1.0f;
        gridW = Math.max(24, w);
        gridH = Math.max(24, h);
        if (refBmp != null) referenceBitmap = refBmp;
    }

    public static synchronized void setLayers(List<ColorLayer> layers, float ratio, int w, int h) {
        setLayers(layers, ratio, w, h, referenceBitmap);
    }

    public static synchronized void setSourceBitmap(Bitmap bmp) { sourceBitmap = bmp; }
    public static synchronized Bitmap getSourceBitmap() { return sourceBitmap; }
    public static synchronized Bitmap getReferenceBitmap() { return referenceBitmap; }

    public static synchronized List<ColorLayer> getLayers() { return colorLayers; }

    public static synchronized List<ColorLayer> getEnabledLayers() {
        List<ColorLayer> active = new ArrayList<>();
        for (ColorLayer layer : colorLayers) {
            if (layer.enabled && layer.strokes != null && !layer.strokes.isEmpty()) active.add(layer);
        }
        return active;
    }

    public static float getAspectRatio() { return aspectRatio; }
    public static int getGridW() { return gridW; }
    public static int getGridH() { return gridH; }
    public static long getStrokeDurationMs() { return strokeDurationMs; }
    public static void setStrokeDurationMs(long ms) { strokeDurationMs = Math.max(12L, Math.min(100L, ms)); }
    public static long getStrokeGapMs() { return strokeGapMs; }
    public static void setStrokeGapMs(long ms) { strokeGapMs = Math.max(0L, Math.min(120L, ms)); }
    public static float getBrushPx() { return brushPx; }
    public static void setBrushPx(float px) { brushPx = Math.max(1f, Math.min(12f, px)); }

    public static long getHsvWaitMs() { return hsvWaitMs; }
    public static void setHsvWaitMs(long ms) { hsvWaitMs = Math.max(200L, Math.min(2000L, ms)); }
    public static long getHsvSliderStepMs() { return hsvSliderStepMs; }
    public static void setHsvSliderStepMs(long ms) { hsvSliderStepMs = Math.max(50L, Math.min(600L, ms)); }
    public static long getHsvCloseWaitMs() { return hsvCloseWaitMs; }
    public static void setHsvCloseWaitMs(long ms) { hsvCloseWaitMs = Math.max(120L, Math.min(1500L, ms)); }

    public static int getAutoColorTouchMode() { return autoColorTouchMode; }
    public static void setAutoColorTouchMode(int mode) { autoColorTouchMode = (mode == 1) ? 1 : 0; }
    public static boolean isAutoColorSkipUnchanged() { return autoColorSkipUnchanged; }
    public static void setAutoColorSkipUnchanged(boolean skip) { autoColorSkipUnchanged = skip; }

    public static boolean hasColorButtonOnly() {
        return colorBtnSet;
    }

    public static boolean isColorCalibrated() {
        return colorBtnSet && (hueSet || satSet || valSet);
    }

    public static boolean isAllSlidersCalibrated() {
        return colorBtnSet && hueSet && satSet && valSet;
    }

    public static PointF getSliderPoint(int which, float value) {
        int sx, sy, ex, ey;
        float max;
        if (which == 0) {
            sx = hueStartX; sy = hueStartY; ex = hueEndX; ey = hueEndY; max = 360f;
        } else if (which == 1) {
            sx = satStartX; sy = satStartY; ex = satEndX; ey = satEndY; max = 100f;
        } else {
            sx = valStartX; sy = valStartY; ex = valEndX; ey = valEndY; max = 100f;
        }
        float v = Math.max(0f, Math.min(max, value));
        float ratio = v / max;
        return new PointF(sx + (ex - sx) * ratio, sy + (ey - sy) * ratio);
    }

    public static float getBleedExtra() { return bleedExtra; }
    public static void setBleedExtra(float b) { bleedExtra = Math.max(0.25f, Math.min(0.72f, b)); }

    public static int getDrawMode() { return drawMode; }
    public static void setDrawMode(int m) { drawMode = m; }
    public static int getColorCount() { return colorCount; }
    public static void setColorCount(int c) { colorCount = Math.max(2, Math.min(128, c)); }
    public static int getDetailLevel() { return detailLevel; }
    public static void setDetailLevel(int d) { detailLevel = Math.max(0, Math.min(255, d)); }
    public static boolean isIgnoreWhite() { return ignoreWhite; }
    public static void setIgnoreWhite(boolean b) { ignoreWhite = b; }
    public static boolean isAiRemoveBg() { return aiRemoveBg; }
    public static void setAiRemoveBg(boolean b) { aiRemoveBg = b; }
    public static boolean isAiEnhance() { return aiEnhance; }
    public static void setAiEnhance(boolean b) { aiEnhance = b; }
    public static boolean isAiAutoRepair() { return aiAutoRepair; }
    public static void setAiAutoRepair(boolean b) { aiAutoRepair = b; }
    public static int getAiStyle() { return aiStyle; }
    public static void setAiStyle(int s) { aiStyle = s; }
    public static boolean isAutoHsvBuilda() { return autoHsvBuilda; }
    public static void setAutoHsvBuilda(boolean enabled) { autoHsvBuilda = enabled; }
    public static boolean consumeAiConfigUpdated() {
        boolean v = configUpdatedByAi;
        configUpdatedByAi = false;
        return v;
    }
    public static void markConfigUpdatedByAi() { configUpdatedByAi = true; }

    // --- v22 AI Ultra: maxRepairPasses ---
    public static int getMaxRepairPasses() { return maxRepairPasses; }
    public static void setMaxRepairPasses(int passes) { maxRepairPasses = Math.max(0, Math.min(10, passes)); }

    // --- v22 AI Ultra: ditherEnabled ---
    public static boolean isDitherEnabled() { return ditherEnabled; }
    public static void setDitherEnabled(boolean enabled) { ditherEnabled = enabled; }

    // --- v22 AI Ultra: drawPreset (0=Fast, 1=Balanced, 2=UltraSharp) ---
    public static int getDrawPreset() { return drawPreset; }
    public static void setDrawPreset(int preset) { drawPreset = Math.max(0, Math.min(2, preset)); }

    // --- v22 AI Ultra: progressiveDrawing ---
    public static boolean isProgressiveDrawing() { return progressiveDrawing; }
    public static void setProgressiveDrawing(boolean enabled) { progressiveDrawing = enabled; }

    // --- v22 AI Ultra: colorHarmonyStrength (0.0-1.0) ---
    public static float getColorHarmonyStrength() { return colorHarmonyStrength; }
    public static void setColorHarmonyStrength(float strength) {
        colorHarmonyStrength = Math.max(0.0f, Math.min(1.0f, strength));
    }

    public static void applyPreset(int preset) {
        preset = Math.max(0, Math.min(2, preset));
        drawPreset = preset;
        switch (preset) {
            case 0: // ⚡ Fast TURBO - siêu tốc mà vẫn đẹp
                setColorCount(16);
                setDetailLevel(100);   // lưới vẽ nhỏ hơn -> ~26% ít nét hơn
                setStrokeDurationMs(14L);
                setStrokeGapMs(0L);      // KHÔNG nghỉ giữa các nét (bỏ cả trễ postDelayed)
                setBleedExtra(0.72f);   // nét đậm hơn -> ít nét hơn, vẫn sắc nét
                setDitherEnabled(false);
                setAiAutoRepair(false);  // tắt vòng AI sửa lại (tiết kiệm thời gian lớn nhất)
                setMaxRepairPasses(0);
                setHsvWaitMs(380L);      // đổi màu H-S-V nhanh hơn
                setHsvSliderStepMs(80L);
                setHsvCloseWaitMs(220L);
                break;
            case 1: // ⚖️ Balanced
                setColorCount(32);
                setDetailLevel(190);
                setStrokeDurationMs(22L);
                setStrokeGapMs(8L);
                setDitherEnabled(false);
                setHsvWaitMs(620L);
                setHsvSliderStepMs(130L);
                setHsvCloseWaitMs(340L);
                break;
            case 2: // UltraSharp
                setColorCount(64);
                setDetailLevel(240);
                setStrokeDurationMs(32L);
                setDitherEnabled(true);
                break;
        }
    }

    public static synchronized long estimateTotalDrawTimeMs() {
        return ImageProcessor.estimateDrawTime(getEnabledLayers(), strokeDurationMs);
    }
}
