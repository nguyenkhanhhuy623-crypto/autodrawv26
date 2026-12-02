package com.myautodraw;

import android.graphics.Bitmap;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class AiCloudAdvisor {

  private static final String PRIMARY_MODEL = "gemini-2.5-flash";
  private static final String FALLBACK_MODEL = "gemini-2.0-flash-lite";
  private static final String API_BASE = "https://generativelanguage.googleapis.com/v1beta/models/";

  public static String askGemini(String apiKey, Bitmap previewBmp, String userPrompt, AiImageEngine.AiReport localReport) {
    if (apiKey == null || apiKey.trim().isEmpty()) {
      return buildOfflineReply(userPrompt, localReport);
    }

    JSONObject body;
    try {
      body = buildRequestBody(previewBmp, userPrompt, localReport);
    } catch (Exception e) {
      String nl = String.valueOf((char) 10);
      return "Lỗi xây dựng request (" + e.getClass().getSimpleName() + ")." + nl + nl + buildOfflineReply(userPrompt, localReport);
    }

    String primaryResult = callModel(apiKey, PRIMARY_MODEL, body);
    if (primaryResult != null) {
      return primaryResult;
    }

    String fallbackResult = callModel(apiKey, FALLBACK_MODEL, body);
    if (fallbackResult != null) {
      return fallbackResult;
    }

    String nl = String.valueOf((char) 10);
    return "Không gọi được cả " + PRIMARY_MODEL + " lẫn " + FALLBACK_MODEL + "." + nl + nl + buildOfflineReply(userPrompt, localReport);
  }

  private static JSONObject buildRequestBody(Bitmap previewBmp, String userPrompt, AiImageEngine.AiReport localReport) throws Exception {
    JSONArray parts = new JSONArray();
    String sysPrompt = "Bạn là Trợ lý AI tích hợp trong ứng dụng vẽ tự động MyAutoDraw Pro v22 AI Ultra trên Android (dùng cho app Builda). "
        + "App hỗ trợ tối đa 128 màu, lưới 800px, AI khử mờ đa tầng, AI tự quét phát hiện vùng lệch để vẽ sửa đa vòng. "
        + "App có phong cách Màu nước (Watercolor) và Sơn dầu (Oil Paint), Floyd-Steinberg Dithering, Color Harmony, Vẽ lũy tiến và định vị chọn màu Crosshair H-S-V. "
        + "Hãy trả lời ngắn gọn, cụ thể bằng tiếng Việt về số màu, độ sắc nét (0-255), cỡ bút Builda (px), tốc độ nét (ms), "
        + "thời gian vẽ ước tính, preset gợi ý và cách sửa lỗi. ";
    if (localReport != null) sysPrompt += "Thông số máy đã đo: " + localReport.summary + ". ";
    String q = (userPrompt == null || userPrompt.trim().isEmpty())
        ? "Phân tích bức ảnh này và gợi ý thiết lập vẽ đẹp nhất trên Builda."
        : userPrompt.trim();

    JSONObject textPart = new JSONObject();
    textPart.put("text", sysPrompt + "Câu hỏi người dùng: " + q);
    parts.put(textPart);

    if (previewBmp != null) {
      int maxS = 512;
      float sc = Math.min(1f, (float) maxS / Math.max(previewBmp.getWidth(), previewBmp.getHeight()));
      int tw = Math.max(32, Math.round(previewBmp.getWidth() * sc));
      int th = Math.max(32, Math.round(previewBmp.getHeight() * sc));
      Bitmap small = Bitmap.createScaledBitmap(previewBmp, tw, th, true);
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      small.compress(Bitmap.CompressFormat.JPEG, 78, baos);
      if (small != previewBmp) small.recycle();
      String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

      JSONObject inlineData = new JSONObject();
      inlineData.put("mime_type", "image/jpeg");
      inlineData.put("data", b64);
      JSONObject imgPart = new JSONObject();
      imgPart.put("inline_data", inlineData);
      parts.put(imgPart);
    }

    JSONObject content = new JSONObject();
    content.put("parts", parts);
    JSONArray contents = new JSONArray();
    contents.put(content);
    JSONObject body = new JSONObject();
    body.put("contents", contents);
    return body;
  }

  private static String callModel(String apiKey, String modelName, JSONObject body) {
    HttpURLConnection conn = null;
    try {
      String endpoint = API_BASE + modelName + ":generateContent";
      URL url = new URL(endpoint);
      conn = (HttpURLConnection) url.openConnection();
      conn.setRequestMethod("POST");
      conn.setConnectTimeout(15000);
      conn.setReadTimeout(25000);
      conn.setDoOutput(true);
      conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
      conn.setRequestProperty("x-goog-api-key", apiKey.trim());

      try (OutputStream os = conn.getOutputStream()) {
        os.write(body.toString().getBytes(StandardCharsets.UTF_8));
      }

      int code = conn.getResponseCode();
      if (code == 429 || code == 503 || code == 404) {
        return null;
      }

      InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
      String resp = readAll(is);
      if (code >= 200 && code < 300) {
        JSONObject root = new JSONObject(resp);
        JSONArray cands = root.optJSONArray("candidates");
        if (cands != null && cands.length() > 0) {
          JSONObject ct = cands.getJSONObject(0).optJSONObject("content");
          if (ct != null) {
            JSONArray rParts = ct.optJSONArray("parts");
            if (rParts != null && rParts.length() > 0) {
              return rParts.getJSONObject(0).optString("text", "AI không trả về nội dung.");
            }
          }
        }
        return "Không đọc được phản hồi từ Gemini AI (" + modelName + ").";
      }
      return "Lỗi kết nối Gemini " + modelName + " (" + code + "): Kiểm tra lại API Key hoặc mạng Internet.";
    } catch (Exception e) {
      return null;
    } finally {
      if (conn != null) conn.disconnect();
    }
  }

  private static String readAll(InputStream is) throws IOException {
    if (is == null) return "";
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
      String line;
      while ((line = br.readLine()) != null) sb.append(line);
    }
    return sb.toString();
  }

  public static String buildOfflineReply(String q, AiImageEngine.AiReport r) {
    String nl = String.valueOf((char) 10);
    StringBuilder sb = new StringBuilder();
    sb.append("[AI Offline v22 AI Ultra Autonomous]").append(nl);
    if (r != null) sb.append(r.detailedAdvice).append(nl).append(nl);
    String lower = q == null ? "" : q.toLowerCase();
    if (lower.contains("lâu") || lower.contains("nhanh") || lower.contains("chậm")) {
      sb.append("• Mẹo tăng tốc: Giảm Độ sắc nét xuống 125–155, chọn 18–24 màu và Thời gian mỗi nét 20–24ms.").append(nl);
      sb.append("• Mẹo lũy tiến: Bật [Vẽ lũy tiến] và [Bỏ qua thanh trùng] trong Setup Màu để tối ưu tốc độ đổi màu.");
    } else if (lower.contains("mờ") || lower.contains("nét") || lower.contains("chi tiết")) {
      sb.append("• Mẹo siêu nét: Kéo Độ sắc nét lên 210–255, bật [AI Khử mờ đa tầng] và để cỡ bút Builda 2–3px.").append(nl);
      sb.append("• Mẹo dithering: Bật [Dithering] để các vùng chuyển màu mượt hơn khi ít màu.");
    } else if (lower.contains("màu") || lower.contains("auto") || lower.contains("setup") || lower.contains("định vị")) {
      sb.append("• Mẹo đổi màu: Tăng số màu lên 36–96 màu (hỗ trợ tối đa 128 màu). Ở chế độ Màu:Tự động, bấm [⚙ Định vị] trên menu nổi để kéo tâm ngắm Crosshair vào nút Bảng Màu và 2 đầu MIN/MAX của H, S, V rồi bấm [Test màu].").append(nl);
      sb.append("• Mẹo hài hòa màu: Kéo thanh [Color Harmony] 25–50% nếu muốn bảng màu đồng bộ hơn.");
    } else if (lower.contains("chấm trắng") || lower.contains("hở")) {
      sb.append("• Mẹo hết chấm trắng: Tắt Bỏ nền trắng nếu ảnh có nền màu, và bật [AI Tự quét & vẽ sửa] để AI tự vá lỗ trống.");
    } else if (lower.contains("watercolor") || lower.contains("màu nước") || lower.contains("nước")) {
      sb.append("• Mẹo màu nước: Chọn phong cách [Màu nước] để nét vẽ có hiệu ứng loang màu nước tự nhiên.").append(nl);
      sb.append("• Kết hợp Dithering + Màu nước để tạo chuyển sắc gradient mềm mại.");
    } else if (lower.contains("oil") || lower.contains("sơn dầu") || lower.contains("dầu")) {
      sb.append("• Mẹo sơn dầu: Chọn phong cách [Sơn dầu] để mảng màu dày dặn theo bộ lọc Kuwahara.").append(nl);
      sb.append("• Để cỡ bút 3–5px và tốc độ nét 28–36ms để mảng sơn dầu mịn nhất.");
    } else if (lower.contains("preset") || lower.contains("cài sẵn") || lower.contains("mẫu")) {
      sb.append("• Mẹo Preset: Chọn nhanh [⚡ Nhanh], [⚖️ Cân bằng] hoặc [💎 Siêu nét], hoặc bấm [💾 Hồ sơ riêng] để lưu preset cá nhân.");
    } else {
      sb.append("• Bấm [✨ AI Tự tối ưu] để áp dụng ngay thông số chuẩn nhất, hoặc bật [AI Tự quét & vẽ sửa] để AI tự vá lỗi đa vòng.").append(nl);
      sb.append("• Chọn [Màu:Tự động] → [⚙ Định vị] để căn tâm ngắm Crosshair chính xác lên nút Bảng màu & 3 thanh H-S-V trên Builda.");
    }
    return sb.toString();
  }
}
