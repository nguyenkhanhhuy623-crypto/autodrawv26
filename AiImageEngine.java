package com.myautodraw;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PointF;
import java.util.*;

public class AiImageEngine {
  public static final int STYLE_ORIGINAL = 0;
  public static final int STYLE_ANIME = 1;
  public static final int STYLE_SKETCH = 2;
  public static final int STYLE_VIVID = 3;
  public static final int STYLE_WATERCOLOR = 4;
  public static final int STYLE_OIL = 5;

  public static class AiReport {
    public final String imageType;
    public final int recommendedColors;
    public final int recommendedDetail;
    public final long recommendedSpeedMs;
    public final boolean isBlurrySource;
    public final boolean recommendedAiRemoveBg;
    public final boolean recommendedIgnoreWhite;
    public final int recommendedStyle;
    public final String recommendedBrushPx;
    public final int estimatedDrawTimeSec;
    public final String summary;
    public final String detailedAdvice;

    public AiReport(String type, int colors, int detail, long speedMs, boolean blurry,
                    boolean aiRmBg, boolean igWhite, int style, String brush, String sum, String advice) {
      this(type, colors, detail, speedMs, blurry, aiRmBg, igWhite, style, brush,
          estimateSecHeuristic(colors, detail, speedMs), sum, advice);
    }

    public AiReport(String type, int colors, int detail, long speedMs, boolean blurry,
                    boolean aiRmBg, boolean igWhite, int style, String brush, int estSec,
                    String sum, String advice) {
      imageType = type;
      recommendedColors = colors;
      recommendedDetail = detail;
      recommendedSpeedMs = speedMs;
      isBlurrySource = blurry;
      recommendedAiRemoveBg = aiRmBg;
      recommendedIgnoreWhite = igWhite;
      recommendedStyle = style;
      recommendedBrushPx = brush;
      estimatedDrawTimeSec = Math.max(0, estSec);
      summary = sum;
      detailedAdvice = advice;
    }

    private static int estimateSecHeuristic(int colors, int detail, long speedMs) {
      double side = 160.0 + (detail / 255.0) * 400.0;
      double estStrokes = side * (1.2 + colors * 0.08);
      long ms = Math.round(estStrokes * (speedMs + 22L) + colors * 900L);
      return (int) Math.max(1L, ms / 1000L);
    }
  }

  public static class RepairPlan {
    public final float matchPercent;
    public final int mismatchedPixels;
    public final int totalCheckedPixels;
    public final List<ColorLayer> repairLayers;

    public RepairPlan(float matchPct, int misPx, int totalPx, List<ColorLayer> layers) {
      matchPercent = matchPct;
      mismatchedPixels = misPx;
      totalCheckedPixels = totalPx;
      repairLayers = layers;
    }
  }

  public static class CustomFixResult {
    public final String explanation;
    public final boolean needsReprocess;
    public final boolean preferVisualRepair;

    public CustomFixResult(String exp, boolean reproc, boolean visRepair) {
      explanation = exp;
      needsReprocess = reproc;
      preferVisualRepair = visRepair;
    }
  }

  public static AiReport analyze(Bitmap src) {
    if (src == null) {
      return new AiReport("Chưa có ảnh", 32, 190, 26L, false, false, false, STYLE_ORIGINAL, "2–4px", 0,
          "Hãy chọn ảnh để AI phân tích.", "Chọn một bức ảnh từ thư viện để AI tự tính thông số vẽ chuẩn nhất.");
    }
    int sw = Math.max(1, src.getWidth()), sh = Math.max(1, src.getHeight());
    float sc = 144f / Math.max(sw, sh);
    int w = Math.max(16, Math.round(sw * sc));
    int h = Math.max(16, Math.round(sh * sc));
    Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
    int n = w * h;
    int[] px = new int[n];
    small.getPixels(px, 0, w, 0, 0, w, h);
    if (small != src) small.recycle();

    boolean[] buckets = new boolean[4096];
    int uniqueBuckets = 0, darkPx = 0, satSum = 0;
    int borderCount = 0, pureWhiteBorder = 0;
    long bR = 0, bG = 0, bB = 0;
    List<Integer> borderPixels = new ArrayList<>();

    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int p = px[y * w + x];
        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        int bk = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
        if (!buckets[bk]) { buckets[bk] = true; uniqueBuckets++; }
        int l = (r * 299 + g * 587 + b * 114) / 1000;
        if (l < 65) darkPx++;
        satSum += Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));

        if (x == 0 || y == 0 || x == w - 1 || y == h - 1) {
          borderCount++;
          bR += r; bG += g; bB += b;
          borderPixels.add(p);
          if (Math.min(r, Math.min(g, b)) > 246 && (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b))) <= 8) {
            pureWhiteBorder++;
          }
        }
      }
    }

    int avgBR = borderCount > 0 ? (int) (bR / borderCount) : 255;
    int avgBG = borderCount > 0 ? (int) (bG / borderCount) : 255;
    int avgBB = borderCount > 0 ? (int) (bB / borderCount) : 255;
    int uniformBorder = 0;
    for (int p : borderPixels) {
      int dr = Math.abs(Color.red(p) - avgBR);
      int dg = Math.abs(Color.green(p) - avgBG);
      int db = Math.abs(Color.blue(p) - avgBB);
      if (dr + dg + db < 42) uniformBorder++;
    }

    int strongEdges = 0, softGradients = 0;
    double gradSum = 0, lapVarSum = 0;
    int innerCnt = Math.max(1, (w - 2) * (h - 2));
    for (int y = 1; y < h - 1; y++) {
      for (int x = 1; x < w - 1; x++) {
        int idx = y * w + x;
        int l0 = lum(px[idx]);
        int lx = lum(px[idx + 1]), ly = lum(px[idx + w]);
        double gr = Math.hypot(lx - l0, ly - l0);
        gradSum += gr;
        if (gr > 26) strongEdges++;
        else if (gr > 3.5 && gr <= 18.0) softGradients++;
        int lap = Math.abs(4 * l0 - lx - lum(px[idx - 1]) - ly - lum(px[idx - w]));
        lapVarSum += lap;
      }
    }

    float darkRatio = (float) darkPx / n;
    float edgeRatio = (float) strongEdges / innerCnt;
    float softGradRatio = (float) softGradients / innerCnt;
    float whiteBorderRatio = borderCount > 0 ? (float) pureWhiteBorder / borderCount : 0f;
    float uniformBorderRatio = borderCount > 0 ? (float) uniformBorder / borderCount : 0f;
    float avgSat = (float) satSum / n;
    float meanGrad = (float) (gradSum / innerCnt);
    float meanLap = (float) (lapVarSum / innerCnt);
    float aspect = Math.max((float) sw / sh, (float) sh / sw);
    boolean isBlurry = (meanGrad < 11.5f || meanLap < 14.0f || Math.max(sw, sh) < 520);

    String type;
    int recColors, recDetail, recStyle;
    long recSpeed;
    String recBrush;

    if (uniqueBuckets < 55 && edgeRatio > 0.06f) {
      type = "Logo / Chữ / Hình vẽ tối giản";
      recColors = Math.max(8, Math.min(20, uniqueBuckets / 2 + 6));
      recDetail = 200;
      recSpeed = 24L;
      recStyle = STYLE_ORIGINAL;
      recBrush = "2–3px";
    } else if (darkRatio > 0.06f && (uniqueBuckets < 360 || edgeRatio > 0.09f)) {
      type = "Tranh Anime / Chibi / Nhân vật";
      recColors = (uniqueBuckets > 240) ? 42 : 28;
      recDetail = (aspect > 1.35f) ? 225 : 200;
      recSpeed = 26L;
      recStyle = isBlurry ? STYLE_ANIME : STYLE_ORIGINAL;
      recBrush = "2–3px";
    } else if (softGradRatio > 0.34f && uniqueBuckets >= 180 && uniqueBuckets < 480 && edgeRatio < 0.09f && avgSat >= 24f) {
      type = "Tranh Màu nước / Chuyển sắc mềm";
      recColors = Math.min(72, Math.max(36, uniqueBuckets / 7));
      recDetail = 210;
      recSpeed = 26L;
      recStyle = STYLE_WATERCOLOR;
      recBrush = "3–4px";
    } else if (uniqueBuckets >= 360) {
      type = "Ảnh chụp thực tế / Chi tiết 4K–8K";
      recColors = Math.min(128, Math.max(44, uniqueBuckets / 6));
      recDetail = 225;
      recSpeed = 28L;
      recStyle = (avgSat < 32f) ? STYLE_VIVID : STYLE_ORIGINAL;
      recBrush = "2–4px";
    } else {
      type = "Tranh minh họa / Nghệ thuật";
      recColors = 34;
      recDetail = 195;
      recSpeed = 26L;
      recStyle = STYLE_ORIGINAL;
      recBrush = "2–4px";
    }

    boolean recIgnoreWhite = whiteBorderRatio >= 0.74f;
    boolean recAiRmBg = !recIgnoreWhite && uniformBorderRatio >= 0.80f;
    int estSec = AiReport.estimateSecHeuristic(recColors, recDetail, recSpeed);

    String blurTag = isBlurry ? " • Ảnh mẫu MỜ (AI khử mờ đa tầng)" : " • Ảnh mẫu nét tốt";
    String sum = "AI: " + type + blurTag + " | Gợi ý " + recColors + " màu, nét " + recDetail + ", bút " + recBrush;
    String nl = String.valueOf((char) 10);
    StringBuilder adv = new StringBuilder();
    adv.append("• Phân loại ảnh: ").append(type).append(nl);
    adv.append("• Ảnh mẫu gốc: ").append(sw).append("x").append(sh).append("px | Độ phong phú: ").append(uniqueBuckets).append(" cụm màu").append(nl);
    adv.append("• Đánh giá độ mờ: ").append(isBlurry ? "Ảnh hơi mờ/nhòe — AI sẽ tự tăng sắc nét đa tầng (Edge-Preserving)." : "Ảnh gốc rõ nét.").append(nl);
    adv.append("• Thông số AI tự chỉnh: ").append(recColors).append(" màu | Độ nét: ").append(recDetail).append("/255 | Tốc độ: ").append(recSpeed).append("ms").append(nl);
    adv.append("• Thời gian vẽ ước tính: ~").append(formatDurationSec(estSec)).append(nl);
    adv.append("• Cỡ bút Builda khuyên dùng: ").append(recBrush).append(" (bút nét cứng, không mờ viền)").append(nl);
    if (recStyle == STYLE_WATERCOLOR) {
      adv.append("• Gợi ý phong cách: Màu nước (Watercolor) + Dithering để giữ chuyển sắc mượt.").append(nl);
    }
    if (recIgnoreWhite) {
      adv.append("• Phát hiện nền trắng viền ngoài (").append(Math.round(whiteBorderRatio * 100)).append("%) -> nên bật Bỏ nền trắng.");
    } else if (recAiRmBg) {
      adv.append("• Phát hiện nền đồng nhất quanh viền -> có thể bật [AI Tách nền] nếu chỉ vẽ nhân vật.");
    } else {
      adv.append("• Ảnh có nền chi tiết/hào quang -> giữ nguyên nền để tranh đầy đủ nhất.");
    }

    return new AiReport(type, recColors, recDetail, recSpeed, isBlurry, recAiRmBg, recIgnoreWhite, recStyle, recBrush, estSec, sum, adv.toString());
  }

  private static String formatDurationSec(int totalSec) {
    if (totalSec < 60) return totalSec + "s";
    int m = totalSec / 60, s = totalSec % 60;
    return m + "m " + s + "s";
  }

  public static Bitmap applyAiPipeline(Bitmap src, boolean aiRemoveBg, boolean aiEnhance, int style) {
    return applyAiPipeline(src, aiRemoveBg, aiEnhance, style, DrawRepository.getColorHarmonyStrength());
  }

  public static Bitmap applyAiPipeline(Bitmap src, boolean aiRemoveBg, boolean aiEnhance, int style, float colorHarmonyStrength) {
    if (src == null) return null;
    if (!aiRemoveBg && !aiEnhance && style == STYLE_ORIGINAL && colorHarmonyStrength <= 0.01f) return src;
    int w = src.getWidth(), h = src.getHeight();
    int n = w * h;
    int[] px = new int[n];
    src.getPixels(px, 0, w, 0, 0, w, h);

    if (aiEnhance) {
      px = applyAutoDeblurAndVibrance(px, w, h);
    }
    if (style == STYLE_ANIME) {
      px = applyAnimeCelShade(px, w, h);
    } else if (style == STYLE_VIVID) {
      px = applyVividHd(px, w, h);
    } else if (style == STYLE_SKETCH) {
      px = applyPencilSketch(px, w, h);
    } else if (style == STYLE_WATERCOLOR) {
      px = applyWatercolorStyle(px, w, h);
    } else if (style == STYLE_OIL) {
      px = applyOilPaintStyle(px, w, h);
    }
    if (colorHarmonyStrength > 0.01f) {
      px = applyColorHarmony(px, w, h, colorHarmonyStrength);
    }
    if (aiRemoveBg) {
      px = applySmartBgRemoval(px, w, h);
    }

    Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    out.setPixels(px, 0, w, 0, 0, w, h);
    return out;
  }

  private static int[] applyAutoDeblurAndVibrance(int[] px, int w, int h) {
    int n = w * h;
    int[] hist = new int[256];
    int valid = 0;
    double gradSum = 0.0;
    int gradCnt = 0;
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int i = y * w + x, p = px[i];
        if (Color.alpha(p) < 128) continue;
        int l = lum(p);
        hist[l]++; valid++;
        if (x < w - 1 && y < h - 1) {
          gradSum += Math.hypot(lum(px[i + 1]) - l, lum(px[i + w]) - l);
          gradCnt++;
        }
      }
    }
    if (valid < 16) return px;

    double meanGrad = gradCnt > 0 ? gradSum / gradCnt : 14.0;
    float deblurStrength = (float) (0.48 + 0.92 * Math.max(0.0, Math.min(1.0, (15.5 - meanGrad) / 10.5)));

    int lo = 0, hi = 255, acc = 0;
    int loCut = Math.max(1, (int) (valid * 0.015f));
    int hiCut = Math.max(loCut + 1, (int) (valid * 0.985f));
    for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= loCut) { lo = i; break; } }
    acc = 0;
    for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= hiCut) { hi = i; break; } }
    boolean doStretch = (hi - lo) >= 35 && (lo > 8 || hi < 246);
    float gain = doStretch ? Math.min(1.38f, 250f / Math.max(1, hi - lo)) : 1.0f;

    int[] balanced = new int[n];
    for (int i = 0; i < n; i++) {
      int p = px[i], a = Color.alpha(p);
      if (a < 16) { balanced[i] = p; continue; }
      float r = Color.red(p), g = Color.green(p), b = Color.blue(p);
      if (doStretch) { r = (r - lo) * gain; g = (g - lo) * gain; b = (b - lo) * gain; }
      float maxC = Math.max(r, Math.max(g, b)), minC = Math.min(r, Math.min(g, b));
      float sat = maxC > 1f ? (maxC - minC) / maxC : 0f;
      float boost = 0.18f * (1f - sat);
      float avg = (r + g + b) / 3f;
      r = avg + (r - avg) * (1f + boost);
      g = avg + (g - avg) * (1f + boost);
      b = avg + (b - avg) * (1f + boost);
      balanced[i] = Color.argb(a, clampByte(Math.round(r)), clampByte(Math.round(g)), clampByte(Math.round(b)));
    }

    int[] pass1 = new int[n];
    int[] wt = {1, 2, 1, 2, 4, 2, 1, 2, 1};
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, orig = balanced[idx], a = Color.alpha(orig);
        if (x == 0 || y == 0 || x == w - 1 || y == h - 1 || a < 16) { pass1[idx] = orig; continue; }
        int r0 = Color.red(orig), g0 = Color.green(orig), b0 = Color.blue(orig);
        int rb = 0, gb = 0, bb = 0, k = 0;
        int minR = 255, maxR = 0, minG = 255, maxG = 0, minB = 255, maxB = 0;
        for (int dy = -1; dy <= 1; dy++) {
          for (int dx = -1; dx <= 1; dx++) {
            int p = balanced[(y + dy) * w + (x + dx)], ww = wt[k++];
            int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
            rb += pr * ww; gb += pg * ww; bb += pb * ww;
            if (pr < minR) minR = pr; if (pr > maxR) maxR = pr;
            if (pg < minG) minG = pg; if (pg > maxG) maxG = pg;
            if (pb < minB) minB = pb; if (pb > maxB) maxB = pb;
          }
        }
        int localRange = Math.max(maxR - minR, Math.max(maxG - minG, maxB - minB));
        float edgeDamp = (localRange > 95) ? 0.68f : 1.0f;
        float str1 = deblurStrength * 0.78f * edgeDamp;
        int nr = clampRange(Math.round(r0 + str1 * (r0 - rb / 16f)), Math.max(0, minR - 10), Math.min(255, maxR + 10));
        int ng = clampRange(Math.round(g0 + str1 * (g0 - gb / 16f)), Math.max(0, minG - 10), Math.min(255, maxG + 10));
        int nb = clampRange(Math.round(b0 + str1 * (b0 - bb / 16f)), Math.max(0, minB - 10), Math.min(255, maxB + 10));
        pass1[idx] = Color.argb(a, nr, ng, nb);
      }
    }

    if (meanGrad >= 18.0 || w < 10 || h < 10) return pass1;
    float str2 = Math.min(0.45f, deblurStrength * 0.34f);
    int[] out = new int[n];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, orig = pass1[idx], a = Color.alpha(orig);
        if (x < 2 || y < 2 || x >= w - 2 || y >= h - 2 || a < 16) { out[idx] = orig; continue; }
        int r0 = Color.red(orig), g0 = Color.green(orig), b0 = Color.blue(orig);
        int sr = 0, sg = 0, sb = 0, cnt = 0;
        int minR = r0, maxR = r0, minG = g0, maxG = g0, minB = b0, maxB = b0;
        for (int dy = -2; dy <= 2; dy += 2) {
          for (int dx = -2; dx <= 2; dx += 2) {
            int p = pass1[(y + dy) * w + (x + dx)];
            int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
            sr += pr; sg += pg; sb += pb; cnt++;
            if (pr < minR) minR = pr; if (pr > maxR) maxR = pr;
            if (pg < minG) minG = pg; if (pg > maxG) maxG = pg;
            if (pb < minB) minB = pb; if (pb > maxB) maxB = pb;
          }
        }
        int nr = clampRange(Math.round(r0 + str2 * (r0 - sr / (float) cnt)), Math.max(0, minR - 12), Math.min(255, maxR + 12));
        int ng = clampRange(Math.round(g0 + str2 * (g0 - sg / (float) cnt)), Math.max(0, minG - 12), Math.min(255, maxG + 12));
        int nb = clampRange(Math.round(b0 + str2 * (b0 - sb / (float) cnt)), Math.max(0, minB - 12), Math.min(255, maxB + 12));
        out[idx] = Color.argb(a, nr, ng, nb);
      }
    }
    return out;
  }

  public static int[] applyWatercolorStyle(int[] px, int w, int h) {
    int n = w * h;
    int[] smooth = new int[n];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, orig = px[idx], a = Color.alpha(orig);
        if (a < 16) { smooth[idx] = orig; continue; }
        int r0 = Color.red(orig), g0 = Color.green(orig), b0 = Color.blue(orig);
        float sr = r0 * 2f, sg = g0 * 2f, sb = b0 * 2f, swt = 2f;
        for (int dy = -2; dy <= 2; dy++) {
          int ny = y + dy;
          if (ny < 0 || ny >= h) continue;
          for (int dx = -2; dx <= 2; dx++) {
            int nx = x + dx;
            if (nx < 0 || nx >= w || (dx == 0 && dy == 0)) continue;
            int p = px[ny * w + nx];
            if (Color.alpha(p) < 16) continue;
            int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
            int cd = Math.abs(pr - r0) + Math.abs(pg - g0) + Math.abs(pb - b0);
            if (cd < 64) {
              float spatial = 1f / (1f + 0.35f * (dx * dx + dy * dy));
              float range = 1f - (cd / 68f);
              float wt = spatial * range;
              sr += pr * wt; sg += pg * wt; sb += pb * wt; swt += wt;
            }
          }
        }
        smooth[idx] = Color.argb(a, clampByte(Math.round(sr / swt)), clampByte(Math.round(sg / swt)), clampByte(Math.round(sb / swt)));
      }
    }

    int[] out = new int[n];
    float[] hsv = new float[3];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, p = smooth[idx], a = Color.alpha(p);
        if (a < 16) { out[idx] = p; continue; }

        float edgeShade = 1.0f;
        if (x > 0 && y > 0 && x < w - 1 && y < h - 1) {
          int l0 = lum(p);
          double gr = Math.hypot(lum(smooth[idx + 1]) - lum(smooth[idx - 1]), lum(smooth[idx + w]) - lum(smooth[idx - w]));
          if (gr > 26 && l0 < 225) edgeShade = 0.89f;
        }

        Color.colorToHSV(p, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.15f);
        float paperWave = (float) (Math.sin(x * 0.28) * Math.cos(y * 0.28)) * 0.018f;
        hsv[2] = Math.max(0f, Math.min(1f, hsv[2] * edgeShade + paperWave));
        out[idx] = Color.HSVToColor(a, hsv);
      }
    }
    return out;
  }

  public static int[] applyOilPaintStyle(int[] px, int w, int h) {
    int n = w * h;
    int[] out = new int[n];
    int[] qDx = {-1, 1, -1, 1};
    int[] qDy = {-1, -1, 1, 1};
    float[] hsv = new float[3];

    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, orig = px[idx], a = Color.alpha(orig);
        if (a < 16 || x < 2 || y < 2 || x >= w - 2 || y >= h - 2) {
          out[idx] = orig;
          continue;
        }
        int bestR = Color.red(orig), bestG = Color.green(orig), bestB = Color.blue(orig);
        double minVar = Double.MAX_VALUE;

        for (int q = 0; q < 4; q++) {
          int sx = (qDx[q] < 0) ? x - 2 : x;
          int sy = (qDy[q] < 0) ? y - 2 : y;
          int sr = 0, sg = 0, sb = 0, sl = 0, sl2 = 0, cnt = 0;
          for (int dy = 0; dy < 3; dy++) {
            int rowOff = (sy + dy) * w + sx;
            for (int dx = 0; dx < 3; dx++) {
              int p = px[rowOff + dx];
              int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
              int pl = (pr * 299 + pg * 587 + pb * 114) / 1000;
              sr += pr; sg += pg; sb += pb;
              sl += pl; sl2 += pl * pl;
              cnt++;
            }
          }
          if (cnt > 0) {
            double meanL = (double) sl / cnt;
            double var = (double) sl2 / cnt - meanL * meanL;
            if (var < minVar) {
              minVar = var;
              bestR = sr / cnt;
              bestG = sg / cnt;
              bestB = sb / cnt;
            }
          }
        }

        int col = Color.argb(a, clampByte(bestR), clampByte(bestG), clampByte(bestB));
        Color.colorToHSV(col, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.30f);
        hsv[2] = Math.max(0f, Math.min(1f, (float) (0.5 + (hsv[2] - 0.5) * 1.14)));
        out[idx] = Color.HSVToColor(a, hsv);
      }
    }
    return out;
  }

  public static int[] applyColorHarmony(int[] px, int w, int h, float strength) {
    if (px == null || strength <= 0.01f) return px;
    float sNorm = Math.max(0f, Math.min(1f, strength));
    int n = Math.min(px.length, w * h);
    float[] hueHist = new float[36];
    float[] hsv = new float[3];
    int satSamples = 0;

    for (int i = 0; i < n; i++) {
      int p = px[i];
      if (Color.alpha(p) < 128) continue;
      Color.colorToHSV(p, hsv);
      if (hsv[1] > 0.18f && hsv[2] > 0.14f) {
        int bin = ((int) (hsv[0] / 10f)) % 36;
        hueHist[bin] += hsv[1] * hsv[2];
        satSamples++;
      }
    }
    if (satSamples < 8) return px;

    int domBin = 0;
    float maxWeight = -1f;
    for (int b = 0; b < 36; b++) {
      if (hueHist[b] > maxWeight) { maxWeight = hueHist[b]; domBin = b; }
    }
    float domHue = domBin * 10f + 5f;
    float[] anchors = {
        domHue,
        (domHue + 30f) % 360f,
        (domHue + 330f) % 360f,
        (domHue + 120f) % 360f,
        (domHue + 240f) % 360f,
        (domHue + 180f) % 360f
    };

    int[] out = new int[px.length];
    for (int i = 0; i < px.length; i++) {
      int p = px[i], a = Color.alpha(p);
      if (a < 16) { out[i] = p; continue; }
      Color.colorToHSV(p, hsv);
      if (hsv[1] < 0.12f || hsv[2] < 0.10f) { out[i] = p; continue; }

      float h0 = hsv[0];
      float bestDiff = 360f;
      for (float anc : anchors) {
        float diff = anc - h0;
        if (diff > 180f) diff -= 360f;
        if (diff < -180f) diff += 360f;
        if (Math.abs(diff) < Math.abs(bestDiff)) bestDiff = diff;
      }

      float pull = sNorm * 0.58f * Math.min(1f, hsv[1] * 1.4f);
      float newH = (h0 + bestDiff * pull + 360f) % 360f;
      hsv[0] = newH;
      hsv[1] = Math.min(1f, hsv[1] * (1f + 0.10f * sNorm));
      out[i] = Color.HSVToColor(a, hsv);
    }
    return out;
  }

  public static int[] applyFloydSteinbergDither(int[] px, int w, int h, int[][] palette) {
    if (px == null || palette == null || palette.length == 0) return px;
    int n = w * h;
    float[] errR = new float[n];
    float[] errG = new float[n];
    float[] errB = new float[n];
    int[] out = new int[n];

    for (int y = 0; y < h; y++) {
      boolean rev = (y & 1) == 1;
      for (int step = 0; step < w; step++) {
        int x = rev ? (w - 1 - step) : step;
        int idx = y * w + x;
        int p = px[idx], a = Color.alpha(p);
        if (a < 128) { out[idx] = p; continue; }

        int r = clampByte(Math.round(Color.red(p) + clampErr(errR[idx])));
        int g = clampByte(Math.round(Color.green(p) + clampErr(errG[idx])));
        int b = clampByte(Math.round(Color.blue(p) + clampErr(errB[idx])));

        int best = nearestPerceptual(r, g, b, palette);
        int nr = palette[best][0], ng = palette[best][1], nb = palette[best][2];
        out[idx] = Color.argb(a, nr, ng, nb);

        float dr = (r - nr) * 0.65f;
        float dg = (g - ng) * 0.65f;
        float db = (b - nb) * 0.65f;
        int dir = rev ? -1 : 1;
        diffuseError(errR, errG, errB, w, h, x + dir, y, dr, dg, db, 7f / 16f);
        diffuseError(errR, errG, errB, w, h, x - dir, y + 1, dr, dg, db, 3f / 16f);
        diffuseError(errR, errG, errB, w, h, x, y + 1, dr, dg, db, 5f / 16f);
        diffuseError(errR, errG, errB, w, h, x + dir, y + 1, dr, dg, db, 1f / 16f);
      }
    }
    return out;
  }

  public static int[] ditherToLabels(int[] r, int[] g, int[] b, boolean[] valid, int w, int h, int[][] cent) {
    int n = w * h;
    int[] labels = new int[n];
    Arrays.fill(labels, -1);
    if (cent == null || cent.length == 0) return labels;

    float[] errR = new float[n];
    float[] errG = new float[n];
    float[] errB = new float[n];

    for (int y = 0; y < h; y++) {
      boolean rev = (y & 1) == 1;
      for (int step = 0; step < w; step++) {
        int x = rev ? (w - 1 - step) : step;
        int idx = y * w + x;
        if (!valid[idx]) continue;

        int cr = clampByte(Math.round(r[idx] + clampErr(errR[idx])));
        int cg = clampByte(Math.round(g[idx] + clampErr(errG[idx])));
        int cb = clampByte(Math.round(b[idx] + clampErr(errB[idx])));

        int best = nearestPerceptual(cr, cg, cb, cent);
        labels[idx] = best;

        float dr = (cr - cent[best][0]) * 0.62f;
        float dg = (cg - cent[best][1]) * 0.62f;
        float db = (cb - cent[best][2]) * 0.62f;
        if (Math.abs(dr) + Math.abs(dg) + Math.abs(db) < 9f) continue;

        int dir = rev ? -1 : 1;
        diffuseErrorValid(errR, errG, errB, valid, w, h, x + dir, y, dr, dg, db, 7f / 16f);
        diffuseErrorValid(errR, errG, errB, valid, w, h, x - dir, y + 1, dr, dg, db, 3f / 16f);
        diffuseErrorValid(errR, errG, errB, valid, w, h, x, y + 1, dr, dg, db, 5f / 16f);
        diffuseErrorValid(errR, errG, errB, valid, w, h, x + dir, y + 1, dr, dg, db, 1f / 16f);
      }
    }
    return labels;
  }

  private static float clampErr(float e) {
    return Math.max(-42f, Math.min(42f, e));
  }

  private static void diffuseError(float[] errR, float[] errG, float[] errB, int w, int h,
                                   int nx, int ny, float dr, float dg, float db, float weight) {
    if (nx < 0 || nx >= w || ny < 0 || ny >= h) return;
    int ni = ny * w + nx;
    errR[ni] += dr * weight;
    errG[ni] += dg * weight;
    errB[ni] += db * weight;
  }

  private static void diffuseErrorValid(float[] errR, float[] errG, float[] errB, boolean[] valid, int w, int h,
                                        int nx, int ny, float dr, float dg, float db, float weight) {
    if (nx < 0 || nx >= w || ny < 0 || ny >= h) return;
    int ni = ny * w + nx;
    if (!valid[ni]) return;
    errR[ni] += dr * weight;
    errG[ni] += dg * weight;
    errB[ni] += db * weight;
  }

  private static int nearestPerceptual(int r, int g, int b, int[][] cent) {
    int best = 0;
    long minD = Long.MAX_VALUE;
    for (int i = 0; i < cent.length; i++) {
      long d = perceptualDist(r, g, b, cent[i][0], cent[i][1], cent[i][2]);
      if (d < minD) { minD = d; best = i; }
    }
    return best;
  }

  public static RepairPlan buildVisualRepairLayers(Bitmap drawnCanvasCrop, Bitmap refBmp,
                                                   List<ColorLayer> origLayers, float bleed, boolean strictMode) {
    if (drawnCanvasCrop == null || refBmp == null || origLayers == null || origLayers.isEmpty()) {
      return new RepairPlan(100f, 0, 0, new ArrayList<>());
    }
    int w = refBmp.getWidth(), h = refBmp.getHeight();
    if (w < 8 || h < 8) return new RepairPlan(100f, 0, 0, new ArrayList<>());

    Bitmap scaledCanvas = Bitmap.createScaledBitmap(drawnCanvasCrop, w, h, true);
    int n = w * h;
    int[] refPx = new int[n], canPx = new int[n];
    refBmp.getPixels(refPx, 0, w, 0, 0, w, h);
    scaledCanvas.getPixels(canPx, 0, w, 0, 0, w, h);
    if (scaledCanvas != drawnCanvasCrop) scaledCanvas.recycle();

    int nLayers = origLayers.size();
    int[] lR = new int[nLayers], lG = new int[nLayers], lB = new int[nLayers];
    for (int i = 0; i < nLayers; i++) {
      int c = origLayers.get(i).color;
      lR[i] = Color.red(c); lG[i] = Color.green(c); lB[i] = Color.blue(c);
    }

    long errThresh = strictMode ? 2400L : 4600L;
    int[] bestLayerMap = new int[n];
    Arrays.fill(bestLayerMap, -1);
    int[] layerMisCount = new int[nLayers];
    int totalChecked = 0, mismatched = 0;

    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x;
        int rp = refPx[idx];
        if (Color.alpha(rp) < 128) continue;
        totalChecked++;

        int rr = Color.red(rp), rg = Color.green(rp), rb = Color.blue(rp);
        int cp = canPx[idx];
        int cr = Color.red(cp), cg = Color.green(cp), cb = Color.blue(cp);

        long d = perceptualDist(rr, rg, rb, cr, cg, cb);
        if (d > errThresh) {
          mismatched++;
          int bestL = 0; long minD = Long.MAX_VALUE;
          for (int i = 0; i < nLayers; i++) {
            if (!origLayers.get(i).enabled) continue;
            long ld = perceptualDist(rr, rg, rb, lR[i], lG[i], lB[i]);
            if (ld < minD) { minD = ld; bestL = i; }
          }
          bestLayerMap[idx] = bestL;
          layerMisCount[bestL]++;
        }
      }
    }

    float matchPct = totalChecked > 0 ? Math.max(0f, Math.min(100f, 100f * (totalChecked - mismatched) / (float) totalChecked)) : 100f;
    List<ColorLayer> repairLayers = new ArrayList<>();
    int minLayerMis = Math.max(6, totalChecked / 2500);

    for (int i = 0; i < nLayers; i++) {
      if (!origLayers.get(i).enabled || layerMisCount[i] < minLayerMis) continue;
      boolean[][] expanded = new boolean[h][w];
      for (int y = 0; y < h; y++) {
        for (int x = 0; x < w; x++) {
          if (bestLayerMap[y * w + x] != i) continue;
          expanded[y][x] = true;
          if (x > 0 && Color.alpha(refPx[y * w + x - 1]) >= 128) expanded[y][x - 1] = true;
          if (x + 1 < w && Color.alpha(refPx[y * w + x + 1]) >= 128) expanded[y][x + 1] = true;
        }
      }
      List<List<PointF>> strokes = ImageProcessor.scanStraightExact1Px(expanded, w, h, bleed);
      if (!strokes.isEmpty()) {
        ColorLayer rl = new ColorLayer(origLayers.get(i).color);
        rl.strokes = strokes;
        int pts = 0;
        for (List<PointF> st : strokes) pts += st.size();
        rl.pointCount = pts;
        repairLayers.add(rl);
      }
    }

    return new RepairPlan(matchPct, mismatched, totalChecked, repairLayers);
  }

  public static CustomFixResult diagnoseAndApplyUserIssue(String rawText) {
    String q = rawText == null ? "" : rawText.toLowerCase(Locale.ROOT).trim();
    List<String> actions = new ArrayList<>();
    boolean needReproc = false;
    boolean visRepair = true;

    if (q.contains("chấm trắng") || q.contains("lỗ trắng") || q.contains("hở") || q.contains("rỗ") || q.contains("trống")) {
      DrawRepository.setBleedExtra(0.58f);
      DrawRepository.setStrokeDurationMs(Math.max(32L, DrawRepository.getStrokeDurationMs() + 6L));
      DrawRepository.setIgnoreWhite(false);
      needReproc = true;
      actions.add("tăng độ phủ kín khe (+0.58px), tắt bỏ nền trắng và tăng độ bám bút");
    }
    if (q.contains("mờ") || q.contains("nét") || q.contains("chi tiết") || q.contains("không giống") || q.contains("ko giống") || q.contains("mắt")) {
      DrawRepository.setDetailLevel(Math.min(255, DrawRepository.getDetailLevel() + 50));
      DrawRepository.setAiEnhance(true);
      needReproc = true;
      actions.add("nâng độ sắc nét lên " + DrawRepository.getDetailLevel() + "/255 và bật AI Khử mờ đa tầng");
    }
    if (q.contains("thiếu màu") || q.contains("nhạt") || q.contains("màu") || q.contains("sai màu") || q.contains("lệch màu")) {
      DrawRepository.setColorCount(Math.min(128, DrawRepository.getColorCount() + 20));
      DrawRepository.setAiStyle(STYLE_VIVID);
      DrawRepository.setHsvWaitMs(Math.min(1800L, DrawRepository.getHsvWaitMs() + 220L));
      DrawRepository.setAutoColorTouchMode(1);
      needReproc = true;
      actions.add("tăng lên " + DrawRepository.getColorCount() + " màu, bật Rực rỡ, chế độ chạm chắc chắn & tăng độ trễ bảng màu");
    }
    if (q.contains("chuyển màu") || q.contains("mượt") || q.contains("bệt") || q.contains("loang")) {
      DrawRepository.setDitherEnabled(true);
      needReproc = true;
      actions.add("bật Floyd-Steinberg Dithering để chuyển màu mượt mà");
    }
    if (q.contains("hài hòa")) {
      DrawRepository.setColorHarmonyStrength(0.45f);
      needReproc = true;
      actions.add("bật AI Hài hòa màu (45%)");
    }
    if (q.contains("chưa xong") || q.contains("đứt") || q.contains("thiếu nét") || q.contains("bỏ sót") || q.contains("nhanh quá")) {
      DrawRepository.setStrokeDurationMs(Math.min(70L, DrawRepository.getStrokeDurationMs() + 12L));
      DrawRepository.setStrokeGapMs(Math.min(80L, DrawRepository.getStrokeGapMs() + 14L));
      actions.add("bật chế độ vẽ An toàn (" + DrawRepository.getStrokeDurationMs() + "ms/nét) để không bỏ sót nét");
    }
    if (q.contains("chậm") || q.contains("lâu")) {
      DrawRepository.setDetailLevel(Math.max(115, DrawRepository.getDetailLevel() - 45));
      DrawRepository.setStrokeDurationMs(Math.max(18L, DrawRepository.getStrokeDurationMs() - 6L));
      DrawRepository.setDitherEnabled(false);
      needReproc = true;
      visRepair = false;
      actions.add("tối ưu tốc độ vẽ nhanh hơn (" + DrawRepository.getStrokeDurationMs() + "ms, nét " + DrawRepository.getDetailLevel() + ")");
    }
    if (q.contains("nền") || q.contains("tách nền")) {
      boolean wantRemove = q.contains("xóa nền") || q.contains("bỏ nền") || q.contains("tách nền");
      DrawRepository.setAiRemoveBg(wantRemove);
      DrawRepository.setIgnoreWhite(false);
      needReproc = true;
      actions.add(wantRemove ? "bật AI Tách nền thông minh" : "tắt lọc nền để giữ đầy đủ hậu cảnh");
    }

    if (actions.isEmpty()) {
      DrawRepository.setDetailLevel(Math.min(255, DrawRepository.getDetailLevel() + 35));
      DrawRepository.setColorCount(Math.min(128, DrawRepository.getColorCount() + 14));
      DrawRepository.setStrokeDurationMs(Math.max(32L, DrawRepository.getStrokeDurationMs() + 6L));
      DrawRepository.setBleedExtra(0.52f);
      DrawRepository.setAiEnhance(true);
      needReproc = true;
      actions.add("tăng độ nét (" + DrawRepository.getDetailLevel() + "), tăng " + DrawRepository.getColorCount() + " màu, tăng phủ kín và bật AI sửa đa vòng");
    }

    DrawRepository.markConfigUpdatedByAi();
    StringBuilder sb = new StringBuilder("🤖 AI v22 đã tự chỉnh: ");
    for (int i = 0; i < actions.size(); i++) {
      if (i > 0) sb.append("; ");
      sb.append(actions.get(i));
    }
    sb.append(".");
    return new CustomFixResult(sb.toString(), needReproc, visRepair);
  }

  private static int[] applyAnimeCelShade(int[] px, int w, int h) {
    int n = w * h;
    int[] smooth = new int[n];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int idx = y * w + x, orig = px[idx], a = Color.alpha(orig);
        if (x == 0 || y == 0 || x == w - 1 || y == h - 1 || a < 16) { smooth[idx] = orig; continue; }
        int r0 = Color.red(orig), g0 = Color.green(orig), b0 = Color.blue(orig);
        float sr = r0 * 3f, sg = g0 * 3f, sb = b0 * 3f, swt = 3f;
        for (int dy = -1; dy <= 1; dy++) {
          for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dy == 0) continue;
            int p = px[(y + dy) * w + (x + dx)];
            int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
            int d = Math.abs(pr - r0) + Math.abs(pg - g0) + Math.abs(pb - b0);
            if (d < 46) { float wt = 1f - d / 50f; sr += pr * wt; sg += pg * wt; sb += pb * wt; swt += wt; }
          }
        }
        smooth[idx] = Color.argb(a, clampByte(Math.round(sr / swt)), clampByte(Math.round(sg / swt)), clampByte(Math.round(sb / swt)));
      }
    }
    int[] out = smooth.clone();
    for (int y = 1; y < h - 1; y++) {
      for (int x = 1; x < w - 1; x++) {
        int idx = y * w + x, p = smooth[idx], a = Color.alpha(p);
        if (a < 16) continue;
        int l0 = lum(p);
        double gr = Math.hypot(lum(smooth[idx + 1]) - lum(smooth[idx - 1]), lum(smooth[idx + w]) - lum(smooth[idx - w]));
        if (gr > 34 && l0 < 120) {
          out[idx] = Color.argb(a, clampByte(Math.round(Color.red(p) * 0.74f)), clampByte(Math.round(Color.green(p) * 0.74f)), clampByte(Math.round(Color.blue(p) * 0.74f)));
        }
      }
    }
    return out;
  }

  private static int[] applyVividHd(int[] px, int w, int h) {
    int n = w * h;
    int[] out = new int[n];
    float[] hsv = new float[3];
    for (int i = 0; i < n; i++) {
      int p = px[i], a = Color.alpha(p);
      if (a < 16) { out[i] = p; continue; }
      Color.colorToHSV(p, hsv);
      hsv[1] = Math.min(1f, hsv[1] * 1.25f);
      float v = hsv[2];
      hsv[2] = Math.max(0f, Math.min(1f, (float) (0.5 + (v - 0.5) * 1.15)));
      out[i] = Color.HSVToColor(a, hsv);
    }
    return out;
  }

  private static int[] applyPencilSketch(int[] px, int w, int h) {
    int n = w * h;
    int[] gray = new int[n];
    for (int i = 0; i < n; i++) gray[i] = Color.alpha(px[i]) < 128 ? 255 : lum(px[i]);
    int[] blur = new int[n];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int sum = 0, cnt = 0;
        for (int dy = -2; dy <= 2; dy++) {
          int ny = y + dy; if (ny < 0 || ny >= h) continue;
          for (int dx = -2; dx <= 2; dx++) {
            int nx = x + dx; if (nx < 0 || nx >= w) continue;
            sum += gray[ny * w + nx]; cnt++;
          }
        }
        blur[y * w + x] = cnt > 0 ? sum / cnt : gray[y * w + x];
      }
    }
    int[] out = new int[n];
    for (int i = 0; i < n; i++) {
      int a = Color.alpha(px[i]);
      if (a < 16) { out[i] = px[i]; continue; }
      int dodge = Math.min(255, (gray[i] * 255) / Math.max(1, blur[i]));
      int v = clampByte(Math.round((dodge - 210) * 2.4f + 225));
      if (gray[i] < 48) v = Math.min(v, gray[i] + 20);
      out[i] = Color.argb(a, v, v, v);
    }
    return out;
  }

  private static int[] applySmartBgRemoval(int[] px, int w, int h) {
    int n = w * h;
    List<Integer> border = new ArrayList<>();
    for (int x = 0; x < w; x++) { border.add(px[x]); border.add(px[(h - 1) * w + x]); }
    for (int y = 1; y < h - 1; y++) { border.add(px[y * w]); border.add(px[y * w + w - 1]); }
    if (border.isEmpty()) return px;

    int k = Math.min(3, border.size());
    int[][] bgCent = new int[k][3];
    for (int c = 0; c < k; c++) {
      int p = border.get((c * border.size()) / k);
      bgCent[c][0] = Color.red(p); bgCent[c][1] = Color.green(p); bgCent[c][2] = Color.blue(p);
    }
    for (int it = 0; it < 6; it++) {
      long[] sr = new long[k], sg = new long[k], sb = new long[k];
      int[] cnt = new int[k];
      for (int p : border) {
        if (Color.alpha(p) < 128) continue;
        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        int best = 0, minD = Integer.MAX_VALUE;
        for (int c = 0; c < k; c++) {
          int d = colorDistSq(r, g, b, bgCent[c][0], bgCent[c][1], bgCent[c][2]);
          if (d < minD) { minD = d; best = c; }
        }
        sr[best] += r; sg[best] += g; sb[best] += b; cnt[best]++;
      }
      for (int c = 0; c < k; c++) {
        if (cnt[c] > 0) { bgCent[c][0] = (int)(sr[c]/cnt[c]); bgCent[c][1] = (int)(sg[c]/cnt[c]); bgCent[c][2] = (int)(sb[c]/cnt[c]); }
      }
    }

    boolean[] barrier = new boolean[n];
    for (int y = 1; y < h - 1; y++) {
      for (int x = 1; x < w - 1; x++) {
        int i = y * w + x;
        int c0 = px[i], cx = px[i + 1], cy = px[i + w];
        int d1 = Math.abs(Color.red(c0) - Color.red(cx)) + Math.abs(Color.green(c0) - Color.green(cx)) + Math.abs(Color.blue(c0) - Color.blue(cx));
        int d2 = Math.abs(Color.red(c0) - Color.red(cy)) + Math.abs(Color.green(c0) - Color.green(cy)) + Math.abs(Color.blue(c0) - Color.blue(cy));
        if (d1 + d2 > 68) barrier[i] = true;
      }
    }

    boolean[] isBg = new boolean[n];
    int[] q = new int[n];
    int head = 0, tail = 0;
    int threshSq = 46 * 46;
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        if (x != 0 && x != w - 1 && y != 0 && y != h - 1) continue;
        int i = y * w + x;
        if (!isBg[i] && matchesBg(px[i], bgCent, threshSq)) { isBg[i] = true; q[tail++] = i; }
      }
    }

    int[] nx4 = {1, -1, 0, 0}, ny4 = {0, 0, 1, -1};
    while (head < tail) {
      int cur = q[head++], cx = cur % w, cy = cur / w;
      if (barrier[cur]) continue;
      for (int d = 0; d < 4; d++) {
        int x = cx + nx4[d], y = cy + ny4[d];
        if (x < 0 || x >= w || y < 0 || y >= h) continue;
        int ni = y * w + x;
        if (isBg[ni]) continue;
        int stepDiff = colorDistSq(Color.red(px[cur]), Color.green(px[cur]), Color.blue(px[cur]),
            Color.red(px[ni]), Color.green(px[ni]), Color.blue(px[ni]));
        if (matchesBg(px[ni], bgCent, threshSq) && stepDiff < 38 * 38) { isBg[ni] = true; q[tail++] = ni; }
      }
    }
    if (tail > n * 0.88f) return px;

    int[] out = px.clone();
    for (int i = 0; i < n; i++) if (isBg[i]) out[i] = Color.TRANSPARENT;
    return out;
  }

  private static boolean matchesBg(int p, int[][] bgCent, int threshSq) {
    if (Color.alpha(p) < 128) return true;
    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
    for (int[] c : bgCent) if (colorDistSq(r, g, b, c[0], c[1], c[2]) <= threshSq) return true;
    return false;
  }

  private static int colorDistSq(int r1, int g1, int b1, int r2, int g2, int b2) {
    int dr = r1 - r2, dg = g1 - g2, db = b1 - b2;
    return dr * dr + dg * dg + db * db;
  }

  private static long perceptualDist(int r1, int g1, int b1, int r2, int g2, int b2) {
    long rm = (r1 + r2) / 2L, dr = r1 - r2, dg = g1 - g2, db = b1 - b2;
    return (((512 + rm) * dr * dr) >> 8) + 4 * dg * dg + (((767 - rm) * db * db) >> 8);
  }

  private static int lum(int c) { return (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000; }
  private static int clampByte(int v) { return Math.max(0, Math.min(255, v)); }
  private static int clampRange(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
