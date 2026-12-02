package com.myautodraw;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.*;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityEvent;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class AutoDrawService extends AccessibilityService {
  private static final int CROSS_SIZE = 168;
  private static final int CROSS_HALF = CROSS_SIZE / 2;

  private static AutoDrawService inst;
  private static volatile boolean allOff = false;
  private WindowManager wm;
  private int overlayType = LayoutParams.TYPE_APPLICATION_OVERLAY;
  private View panel, preview, postDrawView;
  private View setupView, crosshairView, crossHudView;
  private LayoutParams pPanel, pBox, pCalibGuide, pPost, pSetup, pCrosshair, pCrossHud;
  private TextView txtStatus, txtCode, txtProgress;
  private TextView txtCrossBadge, txtCrossHint, txtCrossCoord;
  private LinearLayout manualBar, autoBar;
  private BoxView boxV;
  private CalibGuideView calibGuideV;
  private Button btnHsv, btnAiRepairToggle, btnPause;
  private Button btnHudTestColor, btnHudBack;

  // Setup row status views
  private TextView tvSetupColorBtn, tvSetupBrushBtn, tvSetupH, tvSetupS, tvSetupV;
  private TextView tvSetupWaitLbl, tvSetupStepLbl;
  private SeekBar sbSetupWait, sbSetupStep;
  private Button btnSetupTouchMode, btnSetupSkipUnchanged, btnSetupBrushClear, btnSetupTestOpen;

  private boolean markersOn = true;
  private volatile boolean drawing = false;
  private volatile boolean paused = false;
  private volatile boolean waitingManualPick = false;
  private int runId = 0, testTapGen = 0, drawnCount = 0, totalStrokes = 0, repairPassCount = 0;
  private int lastAutoH = -1, lastAutoS = -1, lastAutoV = -1;
  private long lastUiMs = 0L, drawStartMs = 0L;
  private float lastOx = 0f, lastOy = 0f, lastDw = 0f, lastDh = 0f;
  private List<ColorLayer> resumeLayers;
  private int resumeLi = 0, resumeSi = 0, resumePass = 0;
  private float resumeOx = 0f, resumeOy = 0f, resumeDw = 0f, resumeDh = 0f;
  private boolean resumeIsRepair = false;
  private boolean resumeColorSelected = false;
  private Runnable onGo, onSkip, activeWatchdog;
  private int sw = 1080, sh = 2400;
  private int setupX = 48, setupY = 120;
  private int targetX = 460, targetY = 900; // Top-left of crosshairView
  private int calibratingMode = -1; // 0=H, 1=S, 2=V, 3=ColorBtn, 4=BrushBtn
  private int calibrationStep = 0;  // 0=Min/Btn, 1=Max
  private boolean wizardActive = false;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ExecutorService aiWorker = Executors.newSingleThreadExecutor();

  private interface CanvasShotCallback { void onCaptured(Bitmap crop); }

  public static boolean isRunning() { return inst != null; }
  public static void ensureOverlaysVisible() { if (inst != null && !allOff) inst.ui.post(() -> inst.restoreAll()); }

  /** TẮT: dừng vẽ + gỡ ngay mọi menu nổi, KHUNG VẼ, crosshair và bảng hậu kiểm. */
  public static boolean turnOffAll() {
    if (inst == null) return false;
    inst.ui.post(() -> inst.doTurnOffAll());
    return true;
  }

  /** Bật lại menu nổi + khung vẽ sau khi đã tắt. */
  public static boolean bringBackAll() {
    if (inst == null) return false;
    inst.ui.post(() -> { allOff = false; inst.restoreAll(); });
    return true;
  }

  public static boolean isAllOff() { return allOff; }
  public static void syncMode() { if (inst != null) inst.ui.post(() -> { if (!inst.drawing) { inst.markersOn = true; inst.updMode(); inst.applyVis(); } }); }
  public static void openSetupFromActivity() {
    if (inst != null) inst.ui.post(() -> {
      inst.restoreAll();
      DrawRepository.setAutoHsvBuilda(true);
      inst.updMode();
      inst.applyVis();
      inst.openColorSetupOverlay();
    });
  }

  public void restoreAll() {
    if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    try {
      allOff = false;
      if (panel == null) { initOverlays(); return; }
      panel.setVisibility(View.VISIBLE); markersOn = true; updMode(); applyVis(); setPT(false);
    } catch (Exception ignored) {}
  }

  /**
   * Tắt ngay mọi thứ đang hiển thị trên màn hình:
   * dừng vẽ + gỡ menu nổi + KHUNG VẼ + lớp hướng dẫn + crosshair/HUD + bảng hậu kiểm.
   */
  private void doTurnOffAll() {
    try {
      runId++; testTapGen++;
      drawing = false; paused = false; waitingManualPick = false;
      onGo = null; onSkip = null;
      try { hidePick(); } catch (Exception ignored) {}
      try { dismissPostDrawPopup(); } catch (Exception ignored) {}
      try { dismissSetupOverlay(); } catch (Exception ignored) {}
      try { dismissCrosshairOverlay(); } catch (Exception ignored) {}
      try { setPT(false); } catch (Exception ignored) {}
      try { setKeepScreen(false); } catch (Exception ignored) {}
      clearViews(); // gỡ panel + KHUNG VẼ + lớp hướng dẫn
      allOff = true;
      Toast.makeText(this, "Đã tắt hết menu & khung vẽ.", Toast.LENGTH_SHORT).show();
    } catch (Exception ignored) {}
  }

  @Override protected void onServiceConnected() {
    super.onServiceConnected();
    if (!KeyActivity.isUnlocked(this)) {
      // Chưa nhập key trong app thì không cho chạy trợ năng
      Toast.makeText(this, "Hãy mở MyAutoDraw Pro và nhập key trước!", Toast.LENGTH_LONG).show();
      disableSelf();
      return;
    }
    inst = this;
    ui.post(this::initOverlays);
  }

  private void setCutoutShortEdges(LayoutParams p) {
    if (p != null && Build.VERSION.SDK_INT >= 28) {
      p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    }
  }

  private void updateRealScreenSize() {
    try {
      if (Build.VERSION.SDK_INT >= 30 && wm != null) {
        Rect b = wm.getMaximumWindowMetrics().getBounds();
        if (b.width() > 0 && b.height() > 0) { sw = b.width(); sh = b.height(); return; }
      }
      DisplayMetrics dm = new DisplayMetrics();
      if (wm != null && wm.getDefaultDisplay() != null) {
        wm.getDefaultDisplay().getRealMetrics(dm);
        if (dm.widthPixels > 0 && dm.heightPixels > 0) { sw = dm.widthPixels; sh = dm.heightPixels; return; }
      }
    } catch (Exception ignored) {}
    DisplayMetrics dm = getResources().getDisplayMetrics();
    sw = dm.widthPixels; sh = dm.heightPixels;
  }

  private void loadSavedPositions() {
    SharedPreferences sp = getSharedPreferences("myautodraw_pos_v22", MODE_PRIVATE);
    if (!sp.getBoolean("saved", false)) {
      SharedPreferences legacy = getSharedPreferences("myautodraw_pos_v21", MODE_PRIVATE);
      if (legacy.getBoolean("saved", false)) sp = legacy;
    }
    if (sp.getBoolean("saved", false)) {
      DrawRepository.boxX = sp.getInt("bx", 120); DrawRepository.boxY = sp.getInt("by", 340);
      DrawRepository.boxW = Math.max(160, sp.getInt("bw", 540)); DrawRepository.boxH = Math.max(160, sp.getInt("bh", 540));
      DrawRepository.colorBtnX = sp.getInt("cx", (int)(sw * 0.72f)); DrawRepository.colorBtnY = sp.getInt("cy", (int)(sh * 0.85f));
      DrawRepository.brushBtnX = sp.getInt("brx", (int)(sw * 0.16f)); DrawRepository.brushBtnY = sp.getInt("bry", (int)(sh * 0.85f));
      DrawRepository.colorBtnSet = sp.getBoolean("cset", false);
      DrawRepository.brushBtnSet = sp.getBoolean("brset", false);

      DrawRepository.hueStartX = sp.getInt("hsx", (int)(sw * 0.36f)); DrawRepository.hueStartY = sp.getInt("hsy", (int)(sh * 0.49f));
      DrawRepository.hueEndX = sp.getInt("hex", (int)(sw * 0.78f)); DrawRepository.hueEndY = sp.getInt("hey", (int)(sh * 0.49f));
      DrawRepository.hueSet = sp.getBoolean("hset", false);

      DrawRepository.satStartX = sp.getInt("ssx", (int)(sw * 0.36f)); DrawRepository.satStartY = sp.getInt("ssy", (int)(sh * 0.535f));
      DrawRepository.satEndX = sp.getInt("sex", (int)(sw * 0.78f)); DrawRepository.satEndY = sp.getInt("sey", (int)(sh * 0.535f));
      DrawRepository.satSet = sp.getBoolean("sset", false);

      DrawRepository.valStartX = sp.getInt("vsx", (int)(sw * 0.36f)); DrawRepository.valStartY = sp.getInt("vsy", (int)(sh * 0.58f));
      DrawRepository.valEndX = sp.getInt("vex", (int)(sw * 0.78f)); DrawRepository.valEndY = sp.getInt("vey", (int)(sh * 0.58f));
      DrawRepository.valSet = sp.getBoolean("vset", false);

      DrawRepository.setAutoColorTouchMode(sp.getInt("ac_touch", 0));
      DrawRepository.setAutoColorSkipUnchanged(sp.getBoolean("ac_skip", true));
      long wMs = sp.getLong("ac_wait", 950L);
      long sMs = sp.getLong("ac_step", 180L);
      long cMs = sp.getLong("ac_close", 500L);
      if (!sp.getBoolean("v22_color_fix2", false)) {
        if (wMs == 520L) wMs = 950L;
        if (sMs == 130L) sMs = 180L;
        if (cMs == 340L) cMs = 500L;
        sp.edit().putBoolean("v22_color_fix2", true)
            .putLong("ac_wait", wMs).putLong("ac_step", sMs).putLong("ac_close", cMs).apply();
      }
      DrawRepository.setHsvWaitMs(wMs);
      DrawRepository.setHsvSliderStepMs(sMs);
      DrawRepository.setHsvCloseWaitMs(cMs);
      DrawRepository.hasSavedPositions = true;
    } else if (!DrawRepository.hasSavedPositions) {
      resetFrameDefaultPositions();
      DrawRepository.colorBtnX = (int)(sw * 0.72f); DrawRepository.colorBtnY = (int)(sh * 0.85f);
      DrawRepository.brushBtnX = (int)(sw * 0.16f); DrawRepository.brushBtnY = (int)(sh * 0.85f);
    }
  }

  private void savePositions() {
    try {
      getSharedPreferences("myautodraw_pos_v22", MODE_PRIVATE).edit()
          .putBoolean("saved", true)
          .putBoolean("v22_color_fix2", true)
          .putInt("bx", DrawRepository.boxX).putInt("by", DrawRepository.boxY)
          .putInt("bw", DrawRepository.boxW).putInt("bh", DrawRepository.boxH)
          .putInt("cx", DrawRepository.colorBtnX).putInt("cy", DrawRepository.colorBtnY)
          .putInt("brx", DrawRepository.brushBtnX).putInt("bry", DrawRepository.brushBtnY)
          .putBoolean("cset", DrawRepository.colorBtnSet)
          .putBoolean("brset", DrawRepository.brushBtnSet)
          .putInt("hsx", DrawRepository.hueStartX).putInt("hsy", DrawRepository.hueStartY)
          .putInt("hex", DrawRepository.hueEndX).putInt("hey", DrawRepository.hueEndY)
          .putBoolean("hset", DrawRepository.hueSet)
          .putInt("ssx", DrawRepository.satStartX).putInt("ssy", DrawRepository.satStartY)
          .putInt("sex", DrawRepository.satEndX).putInt("sey", DrawRepository.satEndY)
          .putBoolean("sset", DrawRepository.satSet)
          .putInt("vsx", DrawRepository.valStartX).putInt("vsy", DrawRepository.valStartY)
          .putInt("vex", DrawRepository.valEndX).putInt("vey", DrawRepository.valEndY)
          .putBoolean("vset", DrawRepository.valSet)
          .putInt("ac_touch", DrawRepository.getAutoColorTouchMode())
          .putBoolean("ac_skip", DrawRepository.isAutoColorSkipUnchanged())
          .putLong("ac_wait", DrawRepository.getHsvWaitMs())
          .putLong("ac_step", DrawRepository.getHsvSliderStepMs())
          .putLong("ac_close", DrawRepository.getHsvCloseWaitMs())
          .apply();
    } catch (Exception ignored) {}
  }

  private void resetFrameDefaultPositions() {
    DrawRepository.boxW = (int)(sw * 0.72f); DrawRepository.boxH = DrawRepository.boxW;
    DrawRepository.boxX = (sw - DrawRepository.boxW) / 2; DrawRepository.boxY = (int)(sh * 0.24f);
    DrawRepository.hasSavedPositions = true;
    savePositions();
  }

  private void initOverlays() {
    if (panel != null) return;
    try {
      wm = (WindowManager) getSystemService(WINDOW_SERVICE);
      updateRealScreenSize();
      loadSavedPositions();
      int t = Build.VERSION.SDK_INT >= 26 ? LayoutParams.TYPE_APPLICATION_OVERLAY : LayoutParams.TYPE_PHONE;
      if (!Settings.canDrawOverlays(this) && Build.VERSION.SDK_INT >= 22) t = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
      Context ctx = new ContextThemeWrapper(this, R.style.AppTheme);

      boxV = new BoxView(ctx);
      pBox = lp(DrawRepository.boxW, DrawRepository.boxH, DrawRepository.boxX, DrawRepository.boxY, t);
      try { wm.addView(boxV, pBox); } catch (Exception e) {
        if (Build.VERSION.SDK_INT >= 22) {
          t = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
          pBox = lp(DrawRepository.boxW, DrawRepository.boxH, DrawRepository.boxX, DrawRepository.boxY, t);
          wm.addView(boxV, pBox);
        } else throw e;
      }
      overlayType = t;

      // Guide layer: strictly FLAG_NOT_TOUCHABLE so it NEVER blocks Builda buttons or automated taps
      calibGuideV = new CalibGuideView(ctx);
      pCalibGuide = new LayoutParams(
          LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, t,
          LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCHABLE
              | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS,
          PixelFormat.TRANSLUCENT);
      pCalibGuide.gravity = Gravity.TOP | Gravity.START;
      setCutoutShortEdges(pCalibGuide);
      wm.addView(calibGuideV, pCalibGuide);

      panel = LayoutInflater.from(ctx).inflate(R.layout.overlay_panel, null);
      pPanel = lp(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 36, 90, t);
      wm.addView(panel, pPanel);
      UiFx.applyToTree(panel);   // v26: nút nảy nhẹ khi chạm
      UiFx.enter(panel);         // v26: panel hiện mượt

      TextView drag = panel.findViewById(R.id.btnDragHandle);
      Button bTog = panel.findViewById(R.id.btnToggleMarkers), bGo = panel.findViewById(R.id.btnStartDraw);
      Button bStop = panel.findViewById(R.id.btnStopDraw), bCont = panel.findViewById(R.id.btnContinueDraw), bSkip = panel.findViewById(R.id.btnSkipColor);
      Button bTurnOff = panel.findViewById(R.id.btnTurnOff);
      Button bTest = panel.findViewById(R.id.btnTestAutoColor), bReset = panel.findViewById(R.id.btnResetMarkers);
      Button bSetupColor = panel.findViewById(R.id.btnSetupAutoColor);
      btnPause = panel.findViewById(R.id.btnPauseDraw);
      btnAiRepairToggle = panel.findViewById(R.id.btnAiRepairToggle);
      txtStatus = panel.findViewById(R.id.txtOverlayStatus);
      txtProgress = panel.findViewById(R.id.txtOverlayProgress);
      manualBar = panel.findViewById(R.id.layoutManualPickBar);
      autoBar = panel.findViewById(R.id.layoutAutoCalibBar);
      txtCode = panel.findViewById(R.id.txtPickColorCode); btnHsv = panel.findViewById(R.id.btnColorModeSwitch);
      preview = panel.findViewById(R.id.viewColorPreview);

      drag.setOnTouchListener(new View.OnTouchListener() {
        int ix, iy; float tx, ty;
        public boolean onTouch(View v, MotionEvent e) {
          if (e.getAction() == MotionEvent.ACTION_DOWN) { ix = pPanel.x; iy = pPanel.y; tx = e.getRawX(); ty = e.getRawY(); return true; }
          if (e.getAction() == MotionEvent.ACTION_MOVE) { pPanel.x = ix + (int)(e.getRawX() - tx); pPanel.y = iy + (int)(e.getRawY() - ty); wm.updateViewLayout(panel, pPanel); return true; }
          return false;
        }
      });

      updMode(); applyVis();

      bTog.setOnClickListener(v -> { if (!drawing) { markersOn = !markersOn; applyVis(); } });
      btnHsv.setOnClickListener(v -> { if (!drawing) { DrawRepository.setAutoHsvBuilda(!DrawRepository.isAutoHsvBuilda()); markersOn = true; updMode(); applyVis(); } });
      btnAiRepairToggle.setOnClickListener(v -> {
        if (drawing) return;
        DrawRepository.setAiAutoRepair(!DrawRepository.isAiAutoRepair());
        DrawRepository.markConfigUpdatedByAi();
        updMode();
      });
      if (bSetupColor != null) {
        bSetupColor.setOnClickListener(v -> {
          if (drawing) return;
          openColorSetupOverlay();
        });
      }
      bReset.setOnClickListener(v -> {
        if (drawing) return;
        updateRealScreenSize(); resetFrameDefaultPositions();
        pBox.x = DrawRepository.boxX; pBox.y = DrawRepository.boxY; pBox.width = DrawRepository.boxW; pBox.height = DrawRepository.boxH;
        try { wm.updateViewLayout(boxV, pBox); } catch (Exception ignored) {}
        markersOn = true; applyVis();
        Toast.makeText(this, "Đã căn lại Khung vẽ!", Toast.LENGTH_SHORT).show();
      });
      bTest.setOnClickListener(v -> runColorTestFromUi());
      bGo.setOnClickListener(v -> {
        if (drawing) return;
        dismissPostDrawPopup();
        List<ColorLayer> ls = DrawRepository.getEnabledLayers();
        if (ls == null || ls.isEmpty()) { Toast.makeText(this, "Chưa có ảnh! Mở app chọn ảnh trước.", Toast.LENGTH_SHORT).show(); return; }
        if (DrawRepository.isAutoHsvBuilda() && !DrawRepository.isColorCalibrated()) {
          Toast.makeText(this, "Chưa định vị màu! Hãy bấm [Định vị nhanh] để đặt Nút Màu & thanh H-S-V.", Toast.LENGTH_LONG).show();
          openColorSetupOverlay();
          return;
        }
        startDraw(ls, false, 0);
      });
      if (btnPause != null) {
        btnPause.setOnClickListener(v -> togglePauseResume());
      }
      bCont.setOnClickListener(v -> {
        Runnable r = onGo;
        if (r == null) return;
        onGo = null; onSkip = null;
        waitingManualPick = false; paused = false;
        hidePick(); drawing = true; setPT(true); setKeepScreen(true); updMode();
        txtStatus.setText("Đang vẽ tiếp...");
        ui.postDelayed(r, 200L);
      });
      bSkip.setOnClickListener(v -> {
        Runnable s = onSkip;
        if (s == null) return;
        onGo = null; onSkip = null;
        waitingManualPick = false; paused = false;
        hidePick(); drawing = true; setPT(true); setKeepScreen(true); updMode();
        txtStatus.setText("Bỏ qua màu...");
        ui.postDelayed(s, 200L);
      });
      if (bTurnOff != null) {
        bTurnOff.setOnClickListener(v -> doTurnOffAll());
      }
      bStop.setOnClickListener(v -> {
        runId++; clearWatchdog();
        drawing = false; paused = false; waitingManualPick = false;
        onGo = null; onSkip = null;
        hidePick(); dismissPostDrawPopup(); setPT(false); setKeepScreen(false); updMode(); applyVis();
        if (txtStatus != null) txtStatus.setText("Đã dừng (" + drawnCount + "/" + totalStrokes + " nét).");
      });
    } catch (Exception e) { clearViews(); Toast.makeText(this, "Lỗi menu nổi: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
  }

  private void runColorTestFromUi() {
    if (drawing) return;
    if (!DrawRepository.hasColorButtonOnly()) {
      Toast.makeText(this, "Chưa đặt Nút Bảng Màu! Hãy định vị trước.", Toast.LENGTH_LONG).show();
      openColorSetupOverlay();
      return;
    }
    dismissSetupOverlay();
    dismissCrosshairOverlay();
    updateRealScreenSize();
    List<ColorLayer> ls = DrawRepository.getEnabledLayers();
    ColorLayer testL = (ls != null && !ls.isEmpty()) ? ls.get(0) : new ColorLayer(Color.rgb(255, 32, 85));
    int rid = ++runId;
    drawing = true; paused = false; waitingManualPick = false;
    lastAutoH = -1; lastAutoS = -1; lastAutoV = -1;
    setPT(true); updMode();
    if (txtStatus != null) {
      txtStatus.setText(DrawRepository.isColorCalibrated()
          ? ("Đang test chọn màu " + testL.getHexString() + " (" + testL.getHsvString() + ")...")
          : "Đang test mở & đóng Nút Bảng Màu...");
    }
    // Chờ 220ms để ngón tay nhấc khỏi nút + Overlay ẩn hoàn toàn trước khi bắn click Vip V8
    ui.postDelayed(() -> {
      if (!drawing || paused || rid != runId) return;
      selectAutoColor(rid, testL, true, () -> {
        drawing = false; clearWatchdog();
        ui.post(() -> {
          setPT(false); updMode(); applyVis();
          String msg = DrawRepository.isColorCalibrated()
              ? ("✓ Test xong " + testL.getHexString() + "! Đúng màu thì bấm Vẽ.")
              : "✓ Đã test mở/đóng Nút Bảng Màu! Hãy định vị tiếp H-S-V.";
          if (txtStatus != null) txtStatus.setText(msg);
          Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        });
      });
    }, 220L);
  }

  // ==================== SETUP & CONTINUOUS CROSSHAIR WIZARD ====================

  private void openColorSetupOverlay() {
    if (wm == null) return;
    dismissCrosshairOverlay();
    if (setupView == null) buildSetupOverlay();
    refreshSetupStatusViews();
    try {
      if (setupView.getParent() == null) {
        int maxW = Math.min(Math.round(sw * 0.90f), 820);
        int maxH = Math.min(Math.round(sh * 0.82f), 1750);
        pSetup = lp(maxW, LayoutParams.WRAP_CONTENT, Math.max(16, (sw - maxW) / 2), Math.max(80, Math.min(setupY, sh - 300)), overlayType);
        pSetup.height = LayoutParams.WRAP_CONTENT;
        setCutoutShortEdges(pSetup);
        wm.addView(setupView, pSetup);
        setupView.post(() -> {
          if (setupView != null && setupView.getParent() != null && setupView.getHeight() > maxH) {
            pSetup.height = maxH;
            try { wm.updateViewLayout(setupView, pSetup); } catch (Exception ignored) {}
          }
        });
      } else {
        wm.updateViewLayout(setupView, pSetup);
      }
    } catch (Exception e) {
      Toast.makeText(this, "Không mở được Setup Màu: " + e.getMessage(), Toast.LENGTH_SHORT).show();
    }
  }

  private void dismissSetupOverlay() {
    if (wm != null && setupView != null && setupView.getParent() != null) {
      try { wm.removeView(setupView); } catch (Exception ignored) {}
    }
  }

  private void buildSetupOverlay() {
    Context ctx = new ContextThemeWrapper(this, R.style.AppTheme);
    ScrollView scroll = new ScrollView(ctx);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(0xF50B1220);
    bg.setCornerRadius(24f);
    bg.setStroke(3, 0xFF38BDF8);
    scroll.setBackground(bg);

    LinearLayout root = new LinearLayout(ctx);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(24, 18, 24, 20);

    // Header (Draggable)
    LinearLayout header = new LinearLayout(ctx);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = new TextView(ctx);
    title.setText("✥ ĐỊNH VỊ MÀU BUILDA (VIP V8)");
    title.setTextColor(0xFF38BDF8);
    title.setTextSize(14f);
    title.setTypeface(null, Typeface.BOLD);
    header.addView(title, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

    Button btnClose = makeSmallBtn(ctx, "✕", 0xFF475569);
    btnClose.setOnClickListener(v -> dismissSetupOverlay());
    header.addView(btnClose);
    root.addView(header);

    header.setOnTouchListener(new View.OnTouchListener() {
      int ix, iy; float tx, ty;
      public boolean onTouch(View v, MotionEvent e) {
        if (pSetup == null) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN) { ix = pSetup.x; iy = pSetup.y; tx = e.getRawX(); ty = e.getRawY(); return true; }
        if (e.getAction() == MotionEvent.ACTION_MOVE) {
          pSetup.x = ix + (int)(e.getRawX() - tx); pSetup.y = iy + (int)(e.getRawY() - ty);
          setupX = pSetup.x; setupY = pSetup.y;
          try { wm.updateViewLayout(setupView, pSetup); } catch (Exception ignored) {}
          return true;
        }
        return false;
      }
    });

    TextView guide = new TextView(ctx);
    guide.setText("Mẹo nhanh: Bấm nút xanh dương bên dưới để định vị liên tục từ Nút Màu → Thanh H → S → V.");
    guide.setTextColor(0xFFCBD5E1);
    guide.setTextSize(11f);
    guide.setPadding(0, 6, 0, 10);
    root.addView(guide);

    Button btnWizard = makeSmallBtn(ctx, "🎯 ĐỊNH VỊ NHANH TỪNG BƯỚC (1 → 4)", 0xFF0284C7);
    btnWizard.setTextSize(12f);
    btnWizard.setTypeface(null, Typeface.BOLD);
    btnWizard.setOnClickListener(v -> startFullCalibrationWizard());
    LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 86);
    wp.setMargins(0, 0, 0, 10);
    root.addView(btnWizard, wp);

    // 4 Core Calibration Rows + 1 Optional Brush Row
    tvSetupColorBtn = new TextView(ctx);
    btnSetupTestOpen = makeSmallBtn(ctx, "Thử bấm", 0xFFD97706);
    btnSetupTestOpen.setOnClickListener(v -> testColorButton(true));
    root.addView(makeCalibRow(ctx, "1. Nút MỞ BẢNG MÀU", tvSetupColorBtn, 3, btnSetupTestOpen));

    tvSetupH = new TextView(ctx);
    root.addView(makeCalibRow(ctx, "2. Thanh H (0 → 360)", tvSetupH, 0, null));

    tvSetupS = new TextView(ctx);
    root.addView(makeCalibRow(ctx, "3. Thanh S (0 → 100)", tvSetupS, 1, null));

    tvSetupV = new TextView(ctx);
    root.addView(makeCalibRow(ctx, "4. Thanh V (0 → 100)", tvSetupV, 2, null));

    View div = new View(ctx);
    div.setBackgroundColor(0xFF334155);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 2);
    dlp.setMargins(0, 6, 0, 6);
    root.addView(div, dlp);

    tvSetupBrushBtn = new TextView(ctx);
    btnSetupBrushClear = makeSmallBtn(ctx, "Bỏ", 0xFF64748B);
    btnSetupBrushClear.setOnClickListener(v -> {
      DrawRepository.brushBtnSet = false;
      savePositions();
      refreshSetupStatusViews();
      applyVis();
      Toast.makeText(this, "Sẽ bấm lại Nút Bảng Màu để đóng (chuẩn Vip V8).", Toast.LENGTH_SHORT).show();
    });
    root.addView(makeCalibRow(ctx, "5. Nút BÚT đóng bảng (Tùy chọn)", tvSetupBrushBtn, 4, btnSetupBrushClear));

    // Optimization Settings Section
    View div2 = new View(ctx);
    div2.setBackgroundColor(0xFF334155);
    LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 2);
    dlp2.setMargins(0, 8, 0, 8);
    root.addView(div2, dlp2);

    TextView optTitle = new TextView(ctx);
    optTitle.setText("⚡ Chế độ chạm & độ trễ bảng màu Builda:");
    optTitle.setTextColor(0xFFFBBF24);
    optTitle.setTextSize(11.5f);
    optTitle.setTypeface(null, Typeface.BOLD);
    root.addView(optTitle);

    LinearLayout optBtns = new LinearLayout(ctx);
    optBtns.setOrientation(LinearLayout.HORIZONTAL);
    optBtns.setPadding(0, 8, 0, 6);

    btnSetupTouchMode = makeSmallBtn(ctx, "", 0xFF7C3AED);
    btnSetupTouchMode.setOnClickListener(v -> {
      DrawRepository.setAutoColorTouchMode(DrawRepository.getAutoColorTouchMode() == 0 ? 1 : 0);
      savePositions();
      refreshSetupStatusViews();
    });

    btnSetupSkipUnchanged = makeSmallBtn(ctx, "", 0xFF059669);
    btnSetupSkipUnchanged.setOnClickListener(v -> {
      DrawRepository.setAutoColorSkipUnchanged(!DrawRepository.isAutoColorSkipUnchanged());
      savePositions();
      refreshSetupStatusViews();
    });

    LinearLayout.LayoutParams ob1 = new LinearLayout.LayoutParams(0, 76, 1f);
    ob1.setMargins(0, 0, 6, 0);
    optBtns.addView(btnSetupTouchMode, ob1);
    optBtns.addView(btnSetupSkipUnchanged, new LinearLayout.LayoutParams(0, 76, 1f));
    root.addView(optBtns);

    // Quick Timing Presets
    LinearLayout timingPresets = new LinearLayout(ctx);
    timingPresets.setOrientation(LinearLayout.HORIZONTAL);
    timingPresets.setPadding(0, 2, 0, 8);
    Button pVip = makeSmallBtn(ctx, "Ổn định (1200ms)", 0xFF1E3A8A);
    Button pBal = makeSmallBtn(ctx, "Cân bằng (950ms)", 0xFF0F766E);
    Button pFast = makeSmallBtn(ctx, "Nhanh (550ms)", 0xFF475569);
    pVip.setOnClickListener(v -> applyTimingPreset(1200L, 240L, 700L));
    pBal.setOnClickListener(v -> applyTimingPreset(950L, 180L, 500L));
    pFast.setOnClickListener(v -> applyTimingPreset(550L, 120L, 320L));
    LinearLayout.LayoutParams tp1 = new LinearLayout.LayoutParams(0, 64, 1f); tp1.setMargins(0, 0, 4, 0);
    LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, 64, 1f); tp2.setMargins(0, 0, 4, 0);
    timingPresets.addView(pVip, tp1);
    timingPresets.addView(pBal, tp2);
    timingPresets.addView(pFast, new LinearLayout.LayoutParams(0, 64, 1f));
    root.addView(timingPresets);

    // Timing Sliders
    tvSetupWaitLbl = new TextView(ctx);
    tvSetupWaitLbl.setTextColor(0xFFE2E8F0);
    tvSetupWaitLbl.setTextSize(10.5f);
    root.addView(tvSetupWaitLbl);
    sbSetupWait = new SeekBar(ctx);
    sbSetupWait.setMax(1800);
    sbSetupWait.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int p, boolean u) {
        if (!u) return;
        long val = 200L + p;
        DrawRepository.setHsvWaitMs(val);
        tvSetupWaitLbl.setText("Độ trễ mở bảng màu: " + val + "ms");
      }
      public void onStartTrackingTouch(SeekBar s) {}
      public void onStopTrackingTouch(SeekBar s) { savePositions(); }
    });
    root.addView(sbSetupWait);

    tvSetupStepLbl = new TextView(ctx);
    tvSetupStepLbl.setTextColor(0xFFE2E8F0);
    tvSetupStepLbl.setTextSize(10.5f);
    root.addView(tvSetupStepLbl);
    sbSetupStep = new SeekBar(ctx);
    sbSetupStep.setMax(550);
    sbSetupStep.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int p, boolean u) {
        if (!u) return;
        long val = 50L + p;
        DrawRepository.setHsvSliderStepMs(val);
        tvSetupStepLbl.setText("Nghỉ giữa các thanh H-S-V: " + val + "ms");
      }
      public void onStartTrackingTouch(SeekBar s) {}
      public void onStopTrackingTouch(SeekBar s) { savePositions(); }
    });
    root.addView(sbSetupStep);

    // Bottom Actions
    LinearLayout bottomRow = new LinearLayout(ctx);
    bottomRow.setOrientation(LinearLayout.HORIZONTAL);
    bottomRow.setPadding(0, 12, 0, 0);

    Button btnTest = makeSmallBtn(ctx, "🧪 Test trọn bộ màu", 0xFFD97706);
    btnTest.setOnClickListener(v -> runColorTestFromUi());

    Button btnDone = makeSmallBtn(ctx, "✓ XONG (LƯU)", 0xFF10B981);
    btnDone.setOnClickListener(v -> {
      savePositions();
      dismissSetupOverlay();
      markersOn = true;
      updMode();
      applyVis();
      DrawRepository.markConfigUpdatedByAi();
      Toast.makeText(this, "Đã lưu cấu hình chọn màu!", Toast.LENGTH_SHORT).show();
    });

    LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(0, 84, 1f);
    bp1.setMargins(0, 0, 8, 0);
    bottomRow.addView(btnTest, bp1);
    bottomRow.addView(btnDone, new LinearLayout.LayoutParams(0, 84, 1f));
    root.addView(bottomRow);

    scroll.addView(root);
    setupView = scroll;
  }

  private void applyTimingPreset(long waitOpen, long step, long closeWait) {
    DrawRepository.setHsvWaitMs(waitOpen);
    DrawRepository.setHsvSliderStepMs(step);
    DrawRepository.setHsvCloseWaitMs(closeWait);
    savePositions();
    refreshSetupStatusViews();
    Toast.makeText(this, "Đã đặt độ trễ: mở " + waitOpen + "ms • thanh " + step + "ms", Toast.LENGTH_SHORT).show();
  }

  private LinearLayout makeCalibRow(Context ctx, String label, TextView statusTv, final int mode, Button extraBtn) {
    LinearLayout row = new LinearLayout(ctx);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, 6, 0, 6);

    LinearLayout left = new LinearLayout(ctx);
    left.setOrientation(LinearLayout.VERTICAL);
    TextView tvTitle = new TextView(ctx);
    tvTitle.setText(label);
    tvTitle.setTextColor(Color.WHITE);
    tvTitle.setTextSize(12f);
    tvTitle.setTypeface(null, Typeface.BOLD);
    statusTv.setTextSize(10f);
    left.addView(tvTitle);
    left.addView(statusTv);

    row.addView(left, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
    if (extraBtn != null) {
      LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 70);
      ep.setMargins(0, 0, 6, 0);
      row.addView(extraBtn, ep);
    }
    Button btn = makeSmallBtn(ctx, "Ngắm 🎯", 0xFF2563EB);
    btn.setOnClickListener(v -> startCalibrationMode(mode, false));
    row.addView(btn, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 70));
    return row;
  }

  private Button makeSmallBtn(Context ctx, String text, int color) {
    Button b = new Button(ctx);
    b.setText(text);
    b.setTextColor(Color.WHITE);
    b.setTextSize(10.5f);
    b.setAllCaps(false);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setPadding(16, 4, 16, 4);
    GradientDrawable gd = new GradientDrawable();
    gd.setColor(color);
    gd.setCornerRadius(12f);
    b.setBackground(gd);
    return b;
  }

  private void refreshSetupStatusViews() {
    if (tvSetupColorBtn == null) return;
    tvSetupColorBtn.setText(DrawRepository.colorBtnSet
        ? ("✓ Đã đặt (" + DrawRepository.colorBtnX + ", " + DrawRepository.colorBtnY + ")")
        : "Chưa đặt (Bắt buộc)");
    tvSetupColorBtn.setTextColor(DrawRepository.colorBtnSet ? 0xFF34D399 : 0xFFF87171);
    if (btnSetupTestOpen != null) btnSetupTestOpen.setVisibility(DrawRepository.colorBtnSet ? View.VISIBLE : View.GONE);

    tvSetupBrushBtn.setText(DrawRepository.brushBtnSet
        ? ("✓ Đã đặt (" + DrawRepository.brushBtnX + ", " + DrawRepository.brushBtnY + ")")
        : "Đang dùng lại Nút Bảng Màu (Vip V8)");
    tvSetupBrushBtn.setTextColor(DrawRepository.brushBtnSet ? 0xFF34D399 : 0xFF94A3B8);
    if (btnSetupBrushClear != null) btnSetupBrushClear.setVisibility(DrawRepository.brushBtnSet ? View.VISIBLE : View.GONE);

    tvSetupH.setText(DrawRepository.hueSet
        ? ("✓ (" + DrawRepository.hueStartX + "," + DrawRepository.hueStartY + ") → (" + DrawRepository.hueEndX + "," + DrawRepository.hueEndY + ")")
        : "Chưa đặt (Trái 0 → Phải 360)");
    tvSetupH.setTextColor(DrawRepository.hueSet ? 0xFF34D399 : 0xFFFBBF24);

    tvSetupS.setText(DrawRepository.satSet
        ? ("✓ (" + DrawRepository.satStartX + "," + DrawRepository.satStartY + ") → (" + DrawRepository.satEndX + "," + DrawRepository.satEndY + ")")
        : "Chưa đặt (Trái 0 → Phải 100)");
    tvSetupS.setTextColor(DrawRepository.satSet ? 0xFF34D399 : 0xFFFBBF24);

    tvSetupV.setText(DrawRepository.valSet
        ? ("✓ (" + DrawRepository.valStartX + "," + DrawRepository.valStartY + ") → (" + DrawRepository.valEndX + "," + DrawRepository.valEndY + ")")
        : "Chưa đặt (Trái 0 → Phải 100)");
    tvSetupV.setTextColor(DrawRepository.valSet ? 0xFF34D399 : 0xFFFBBF24);

    if (btnSetupTouchMode != null) {
      btnSetupTouchMode.setText(DrawRepository.getAutoColorTouchMode() == 0
          ? "Chạm: Chuẩn Vip V8 (1ms)"
          : "Chạm: Chắc ăn (Vuốt nhẹ)");
    }
    if (btnSetupSkipUnchanged != null) {
      btnSetupSkipUnchanged.setText(DrawRepository.isAutoColorSkipUnchanged()
          ? "Bỏ thanh trùng: BẬT"
          : "Bỏ thanh trùng: TẮT");
    }
    if (tvSetupWaitLbl != null) {
      tvSetupWaitLbl.setText("Độ trễ mở bảng màu: " + DrawRepository.getHsvWaitMs() + "ms");
    }
    if (sbSetupWait != null) {
      sbSetupWait.setProgress((int) Math.max(0L, Math.min(1800L, DrawRepository.getHsvWaitMs() - 200L)));
    }
    if (tvSetupStepLbl != null) {
      tvSetupStepLbl.setText("Nghỉ giữa các thanh H-S-V: " + DrawRepository.getHsvSliderStepMs() + "ms");
    }
    if (sbSetupStep != null) {
      sbSetupStep.setProgress((int) Math.max(0L, Math.min(550L, DrawRepository.getHsvSliderStepMs() - 50L)));
    }
  }

  private void startFullCalibrationWizard() {
    startCalibrationMode(3, true);
  }

  private void startCalibrationMode(int mode, boolean wizard) {
    wizardActive = wizard;
    calibratingMode = mode;
    calibrationStep = 0;
    dismissSetupOverlay();
    updateRealScreenSize();
    if (crosshairView == null || crossHudView == null) buildCrosshairOverlay();

    // Ẩn menu & khung vẽ để nhìn rõ Builda 100% khi định vị
    if (panel != null) panel.setVisibility(View.GONE);
    if (boxV != null) boxV.setVisibility(View.GONE);
    if (calibGuideV != null) {
      calibGuideV.setVisibility(DrawRepository.isAutoHsvBuilda() ? View.VISIBLE : View.GONE);
      calibGuideV.setAlpha(0.45f);
      calibGuideV.invalidate();
    }

    int aimX, aimY;
    if (mode == 3) {
      aimX = DrawRepository.colorBtnX; aimY = DrawRepository.colorBtnY;
    } else if (mode == 4) {
      aimX = DrawRepository.brushBtnX; aimY = DrawRepository.brushBtnY;
    } else if (mode == 0) {
      aimX = DrawRepository.hueStartX; aimY = DrawRepository.hueStartY;
    } else if (mode == 1) {
      aimX = DrawRepository.satStartX; aimY = DrawRepository.satStartY;
    } else {
      aimX = DrawRepository.valStartX; aimY = DrawRepository.valStartY;
    }

    showCrosshairWindowsAt(aimX, aimY);
  }

  private void showCrosshairWindowsAt(int aimX, int aimY) {
    int cxClamped = Math.max(4, Math.min(sw - 4, aimX));
    int cyClamped = Math.max(4, Math.min(sh - 4, aimY));
    targetX = cxClamped - CROSS_HALF;
    targetY = cyClamped - CROSS_HALF;

    try {
      // 1. Add HUD first so Crosshair sits ON TOP of HUD if they ever cross
      int hudW = Math.min(Math.round(sw * 0.88f), 780);
      int hudX = Math.max(12, (sw - hudW) / 2);
      int hudY = (cyClamped > sh * 0.45f) ? Math.max(96, (int)(sh * 0.08f)) : Math.min(sh - 420, (int)(sh * 0.66f));
      if (crossHudView.getParent() == null) {
        pCrossHud = new LayoutParams(
            hudW, LayoutParams.WRAP_CONTENT, overlayType,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        pCrossHud.gravity = Gravity.TOP | Gravity.START;
        pCrossHud.x = hudX; pCrossHud.y = hudY;
        setCutoutShortEdges(pCrossHud);
        wm.addView(crossHudView, pCrossHud);
      } else {
        pCrossHud.x = hudX; pCrossHud.y = hudY;
        wm.updateViewLayout(crossHudView, pCrossHud);
      }

      // 2. Add Crosshair standalone with FLAG_LAYOUT_NO_LIMITS so center can reach EVERY pixel (including left Brush btn!)
      if (crosshairView.getParent() == null) {
        pCrosshair = new LayoutParams(
            CROSS_SIZE, CROSS_SIZE, overlayType,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        pCrosshair.gravity = Gravity.TOP | Gravity.START;
        pCrosshair.x = targetX; pCrosshair.y = targetY;
        setCutoutShortEdges(pCrosshair);
        wm.addView(crosshairView, pCrosshair);
      } else {
        pCrosshair.x = targetX; pCrosshair.y = targetY;
        wm.updateViewLayout(crosshairView, pCrosshair);
      }

      crosshairView.setVisibility(View.VISIBLE);
      crossHudView.setVisibility(View.VISIBLE);
      updateCrosshairText();
      ui.post(this::updateCrossHudCoord);
    } catch (Exception e) {
      Toast.makeText(this, "Lỗi Crosshair: " + e.getMessage(), Toast.LENGTH_SHORT).show();
    }
  }

  private void placeCrosshairCenterAt(int aimX, int aimY) {
    int cxClamped = Math.max(4, Math.min(sw - 4, aimX));
    int cyClamped = Math.max(4, Math.min(sh - 4, aimY));
    targetX = cxClamped - CROSS_HALF;
    targetY = cyClamped - CROSS_HALF;
    if (pCrosshair != null && crosshairView != null && crosshairView.getParent() != null) {
      pCrosshair.x = targetX;
      pCrosshair.y = targetY;
      try { wm.updateViewLayout(crosshairView, pCrosshair); } catch (Exception ignored) {}
    }
    if (pCrossHud != null && crossHudView != null && crossHudView.getParent() != null) {
      int idealHudY = (cyClamped > sh * 0.45f) ? Math.max(96, (int)(sh * 0.08f)) : Math.min(sh - 420, (int)(sh * 0.66f));
      if (Math.abs(pCrossHud.y - idealHudY) > sh * 0.25f) {
        pCrossHud.y = idealHudY;
        try { wm.updateViewLayout(crossHudView, pCrossHud); } catch (Exception ignored) {}
      }
    }
    ui.post(this::updateCrossHudCoord);
  }

  private void dismissCrosshairOverlay() {
    if (wm != null) {
      if (crosshairView != null && crosshairView.getParent() != null) {
        try { wm.removeView(crosshairView); } catch (Exception ignored) {}
      }
      if (crossHudView != null && crossHudView.getParent() != null) {
        try { wm.removeView(crossHudView); } catch (Exception ignored) {}
      }
    }
    if (panel != null && !drawing) panel.setVisibility(View.VISIBLE);
    applyVis();
    if (calibGuideV != null) calibGuideV.setAlpha(1f);
  }

  private void buildCrosshairOverlay() {
    Context ctx = new ContextThemeWrapper(this, R.style.AppTheme);

    // Window 1: Tâm ngắm độc lập hoàn toàn (có thể kéo tới mọi góc màn hình)
    CrossView cv = new CrossView(ctx);
    cv.setOnTouchListener(new View.OnTouchListener() {
      int ix, iy; float tx, ty;
      public boolean onTouch(View v, MotionEvent e) {
        if (pCrosshair == null) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
          ix = pCrosshair.x; iy = pCrosshair.y; tx = e.getRawX(); ty = e.getRawY(); return true;
        }
        if (e.getAction() == MotionEvent.ACTION_MOVE) {
          int nx = ix + (int)(e.getRawX() - tx);
          int ny = iy + (int)(e.getRawY() - ty);
          nx = Math.max(-CROSS_HALF + 2, Math.min(sw - CROSS_HALF - 2, nx));
          ny = Math.max(-CROSS_HALF + 2, Math.min(sh - CROSS_HALF - 2, ny));
          pCrosshair.x = nx; pCrosshair.y = ny;
          targetX = nx; targetY = ny;
          try { wm.updateViewLayout(crosshairView, pCrosshair); } catch (Exception ignored) {}
          updateCrossHudCoord();
          return true;
        }
        if (e.getAction() == MotionEvent.ACTION_UP) {
          updateCrossHudCoord();
          return true;
        }
        return false;
      }
    });
    crosshairView = cv;

    // Window 2: Bảng điều khiển tách rời, tự né tâm ngắm và có thể kéo đi mọi nơi
    LinearLayout hud = new LinearLayout(ctx);
    hud.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(0xEB0B1220);
    bg.setCornerRadius(20f);
    bg.setStroke(2, 0xFF38BDF8);
    hud.setBackground(bg);
    hud.setPadding(18, 14, 18, 14);

    LinearLayout topRow = new LinearLayout(ctx);
    topRow.setOrientation(LinearLayout.HORIZONTAL);
    topRow.setGravity(Gravity.CENTER_VERTICAL);

    txtCrossBadge = new TextView(ctx);
    txtCrossBadge.setTextColor(0xFFFBBF24);
    txtCrossBadge.setTextSize(12.5f);
    txtCrossBadge.setTypeface(null, Typeface.BOLD);
    topRow.addView(txtCrossBadge, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

    txtCrossCoord = new TextView(ctx);
    txtCrossCoord.setTextColor(0xFF94A3B8);
    txtCrossCoord.setTextSize(10.5f);
    topRow.addView(txtCrossCoord);
    hud.addView(topRow);

    txtCrossHint = new TextView(ctx);
    txtCrossHint.setTextColor(Color.WHITE);
    txtCrossHint.setTextSize(11.5f);
    txtCrossHint.setPadding(0, 6, 0, 8);
    hud.addView(txtCrossHint);

    btnHudTestColor = makeSmallBtn(ctx, "🪄 Bấm thử Nút Bảng Màu (Mở/Đóng)", 0xFF7C3AED);
    btnHudTestColor.setTextSize(11f);
    btnHudTestColor.setOnClickListener(v -> testColorButton(false));
    LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 66);
    testLp.setMargins(0, 0, 0, 8);
    hud.addView(btnHudTestColor, testLp);

    LinearLayout ctrlRow = new LinearLayout(ctx);
    ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
    ctrlRow.setGravity(Gravity.CENTER_VERTICAL);

    btnHudBack = makeSmallBtn(ctx, "↶ Lùi", 0xFF475569);
    btnHudBack.setOnClickListener(v -> stepBackCalibration());

    Button btnOk = makeSmallBtn(ctx, "✓ LƯU ĐIỂM NÀY", 0xFF10B981);
    btnOk.setTextSize(11.5f);
    btnOk.setTypeface(null, Typeface.BOLD);
    btnOk.setOnClickListener(v -> confirmCalibration());

    Button btnCancel = makeSmallBtn(ctx, "✕ Hủy", 0xFFEF4444);
    btnCancel.setOnClickListener(v -> {
      wizardActive = false;
      dismissCrosshairOverlay();
      openColorSetupOverlay();
    });

    LinearLayout.LayoutParams bBackLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 72); bBackLp.setMargins(0, 0, 6, 0);
    LinearLayout.LayoutParams bOkLp = new LinearLayout.LayoutParams(0, 72, 1f); bOkLp.setMargins(0, 0, 6, 0);
    ctrlRow.addView(btnHudBack, bBackLp);
    ctrlRow.addView(btnOk, bOkLp);
    ctrlRow.addView(btnCancel, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 72));
    hud.addView(ctrlRow);

    LinearLayout nudgeRow = new LinearLayout(ctx);
    nudgeRow.setOrientation(LinearLayout.HORIZONTAL);
    nudgeRow.setGravity(Gravity.CENTER_VERTICAL);
    nudgeRow.setPadding(0, 8, 0, 0);

    TextView nudgeLbl = new TextView(ctx);
    nudgeLbl.setText("Chỉnh từng chút (3px): ");
    nudgeLbl.setTextColor(0xFF94A3B8);
    nudgeLbl.setTextSize(10f);
    nudgeRow.addView(nudgeLbl);

    nudgeRow.addView(makeNudgeBtn(ctx, "◀", -3, 0));
    nudgeRow.addView(makeNudgeBtn(ctx, "▲", 0, -3));
    nudgeRow.addView(makeNudgeBtn(ctx, "▼", 0, 3));
    nudgeRow.addView(makeNudgeBtn(ctx, "▶", 3, 0));
    hud.addView(nudgeRow);

    hud.setOnTouchListener(new View.OnTouchListener() {
      int ix, iy; float tx, ty;
      public boolean onTouch(View v, MotionEvent e) {
        if (pCrossHud == null) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN) { ix = pCrossHud.x; iy = pCrossHud.y; tx = e.getRawX(); ty = e.getRawY(); return true; }
        if (e.getAction() == MotionEvent.ACTION_MOVE) {
          pCrossHud.x = Math.max(0, Math.min(sw - 220, ix + (int)(e.getRawX() - tx)));
          pCrossHud.y = Math.max(0, Math.min(sh - 180, iy + (int)(e.getRawY() - ty)));
          try { wm.updateViewLayout(crossHudView, pCrossHud); } catch (Exception ignored) {}
          return true;
        }
        return false;
      }
    });

    crossHudView = hud;
  }

  private Button makeNudgeBtn(Context ctx, String label, int dx, int dy) {
    Button b = makeSmallBtn(ctx, label, 0xFF1E293B);
    b.setTextSize(11f);
    b.setPadding(10, 2, 10, 2);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(62, 56);
    lp.setMargins(4, 0, 4, 0);
    b.setLayoutParams(lp);
    b.setOnClickListener(v -> {
      if (pCrosshair == null || crosshairView == null) return;
      pCrosshair.x = Math.max(-CROSS_HALF + 2, Math.min(sw - CROSS_HALF - 2, pCrosshair.x + dx));
      pCrosshair.y = Math.max(-CROSS_HALF + 2, Math.min(sh - CROSS_HALF - 2, pCrosshair.y + dy));
      targetX = pCrosshair.x; targetY = pCrosshair.y;
      try { wm.updateViewLayout(crosshairView, pCrosshair); } catch (Exception ignored) {}
      updateCrossHudCoord();
    });
    return b;
  }

  private void updateCrossHudCoord() {
    if (txtCrossCoord == null || crosshairView == null) return;
    int cx, cy;
    if (crosshairView.getWidth() > 0) {
      int[] loc = new int[2];
      crosshairView.getLocationOnScreen(loc);
      cx = loc[0] + crosshairView.getWidth() / 2;
      cy = loc[1] + crosshairView.getHeight() / 2;
    } else {
      cx = targetX + CROSS_HALF;
      cy = targetY + CROSS_HALF;
    }
    txtCrossCoord.setText("Tâm: (" + cx + ", " + cy + ")");
  }

  private void updateCrosshairText() {
    if (txtCrossBadge == null || txtCrossHint == null) return;
    String badge, hint;
    if (calibratingMode == 3) {
      badge = wizardActive ? "BƯỚC 1/4 • NÚT MỞ BẢNG MÀU" : "CHỈNH • NÚT MỞ BẢNG MÀU";
      hint = "Đóng bảng màu Builda, kéo tâm tròn vào giữa icon Cầu Vồng (Màu) rồi bấm LƯU.";
    } else if (calibratingMode == 4) {
      badge = "TÙY CHỌN • NÚT BÚT VẼ";
      hint = "Kéo tâm tròn vào chính giữa icon Bút Vẽ (góc dưới-trái) rồi bấm LƯU.";
    } else {
      int wizIdx = (calibratingMode == 0) ? 2 : (calibratingMode == 1 ? 3 : 4);
      String bar = (calibratingMode == 0) ? "H (Màu sắc)" : (calibratingMode == 1 ? "S (Độ đậm)" : "V (Độ sáng)");
      String endLbl = (calibrationStep == 0) ? "ĐẦU TRÁI (0)" : (calibratingMode == 0 ? "ĐẦU PHẢI (360)" : "ĐẦU PHẢI (100)");
      badge = (wizardActive ? ("BƯỚC " + wizIdx + "/4 • ") : "CHỈNH • ") + "THANH " + bar + " — " + endLbl;
      hint = (calibrationStep == 0)
          ? ("Hãy MỞ bảng màu Builda! Kéo tâm vào sát ĐẦU TRÁI (số 0) của thanh " + bar + ".")
          : ("Giữ bảng màu đang MỞ! Kéo tâm vào ĐẦU PHẢI của thanh " + bar + " (vạch cuối cùng).");
    }
    txtCrossBadge.setText(badge);
    txtCrossHint.setText(hint);
    if (btnHudTestColor != null) {
      boolean showTest = DrawRepository.colorBtnSet && calibratingMode != 3;
      btnHudTestColor.setVisibility(showTest ? View.VISIBLE : View.GONE);
    }
    if (btnHudBack != null) {
      boolean canBack = (calibratingMode != 3 && calibrationStep == 1) || (wizardActive && calibratingMode != 3);
      btnHudBack.setVisibility(canBack ? View.VISIBLE : View.GONE);
    }
  }

  private void stepBackCalibration() {
    if (calibratingMode == 0 && calibrationStep == 1) {
      calibrationStep = 0;
      placeCrosshairCenterAt(DrawRepository.hueStartX, DrawRepository.hueStartY);
    } else if (calibratingMode == 1 && calibrationStep == 1) {
      calibrationStep = 0;
      placeCrosshairCenterAt(DrawRepository.satStartX, DrawRepository.satStartY);
    } else if (calibratingMode == 2 && calibrationStep == 1) {
      calibrationStep = 0;
      placeCrosshairCenterAt(DrawRepository.valStartX, DrawRepository.valStartY);
    } else if (wizardActive) {
      if (calibratingMode == 0) {
        calibratingMode = 3; calibrationStep = 0;
        placeCrosshairCenterAt(DrawRepository.colorBtnX, DrawRepository.colorBtnY);
      } else if (calibratingMode == 1) {
        calibratingMode = 0; calibrationStep = 1;
        placeCrosshairCenterAt(DrawRepository.hueEndX, DrawRepository.hueEndY);
      } else if (calibratingMode == 2) {
        calibratingMode = 1; calibrationStep = 1;
        placeCrosshairCenterAt(DrawRepository.satEndX, DrawRepository.satEndY);
      }
    }
    updateCrosshairText();
  }

  private void confirmCalibration() {
    if (crosshairView == null) return;
    int[] loc = new int[2];
    crosshairView.getLocationOnScreen(loc);
    int w = crosshairView.getWidth() > 0 ? crosshairView.getWidth() : CROSS_SIZE;
    int h = crosshairView.getHeight() > 0 ? crosshairView.getHeight() : CROSS_SIZE;
    int exactX = Math.max(1, Math.min(sw - 1, loc[0] + w / 2));
    int exactY = Math.max(1, Math.min(sh - 1, loc[1] + h / 2));
    handleCalibStep(exactX, exactY);
  }

  private void handleCalibStep(int x, int y) {
    if (calibratingMode == 3) {
      DrawRepository.colorBtnX = x; DrawRepository.colorBtnY = y;
      DrawRepository.colorBtnSet = true;
      savePositions();
      if (calibGuideV != null) calibGuideV.invalidate();
      if (wizardActive) {
        calibratingMode = 0; calibrationStep = 0;
        int nextX = DrawRepository.hueSet ? DrawRepository.hueStartX : (int)(sw * 0.36f);
        int nextY = DrawRepository.hueSet ? DrawRepository.hueStartY : (int)(sh * 0.49f);
        placeCrosshairCenterAt(nextX, nextY);
        updateCrosshairText();
        Toast.makeText(this, "✓ Đã lưu Nút Màu (" + x + "," + y + ")! Mở bảng màu rồi ngắm thanh H.", Toast.LENGTH_LONG).show();
      } else {
        Toast.makeText(this, "✓ Đã lưu Nút Bảng Màu (" + x + ", " + y + ")!", Toast.LENGTH_SHORT).show();
        finishCalibration();
      }
      return;
    }
    if (calibratingMode == 4) {
      DrawRepository.brushBtnX = x; DrawRepository.brushBtnY = y;
      DrawRepository.brushBtnSet = true;
      Toast.makeText(this, "✓ Đã lưu Nút Bút (" + x + ", " + y + ")!", Toast.LENGTH_SHORT).show();
      finishCalibration();
      return;
    }
    if (calibrationStep == 0) {
      if (calibratingMode == 0) {
        DrawRepository.hueStartX = x; DrawRepository.hueStartY = y;
        calibrationStep = 1;
        int endX = (DrawRepository.hueSet && DrawRepository.hueEndX > x + 40) ? DrawRepository.hueEndX : Math.min(sw - 40, x + Math.round(sw * 0.42f));
        placeCrosshairCenterAt(endX, y);
      } else if (calibratingMode == 1) {
        DrawRepository.satStartX = x; DrawRepository.satStartY = y;
        calibrationStep = 1;
        int wH = DrawRepository.hueSet ? (DrawRepository.hueEndX - DrawRepository.hueStartX) : Math.round(sw * 0.42f);
        int endX = (wH > 40) ? Math.min(sw - 20, x + wH) : DrawRepository.satEndX;
        placeCrosshairCenterAt(endX, y);
      } else {
        DrawRepository.valStartX = x; DrawRepository.valStartY = y;
        calibrationStep = 1;
        int wS = DrawRepository.satSet ? (DrawRepository.satEndX - DrawRepository.satStartX) : Math.round(sw * 0.42f);
        int endX = (wS > 40) ? Math.min(sw - 20, x + wS) : DrawRepository.valEndX;
        placeCrosshairCenterAt(endX, y);
      }
      Toast.makeText(this, "✓ Lưu đầu TRÁI → chỉnh lại đầu PHẢI rồi bấm Lưu!", Toast.LENGTH_SHORT).show();
      updateCrosshairText();
      return;
    }

    // calibrationStep == 1 (MAX / right end)
    if (calibratingMode == 0) {
      DrawRepository.hueEndX = x; DrawRepository.hueEndY = y; DrawRepository.hueSet = true;
      savePositions();
      if (calibGuideV != null) calibGuideV.invalidate();
      if (wizardActive) {
        calibratingMode = 1; calibrationStep = 0;
        int dy = (DrawRepository.satSet && DrawRepository.satStartY > DrawRepository.hueStartY + 15)
            ? (DrawRepository.satStartY - DrawRepository.hueStartY)
            : Math.max(40, Math.round(sh * 0.044f));
        int nextX = DrawRepository.satSet ? DrawRepository.satStartX : DrawRepository.hueStartX;
        int nextY = Math.min(sh - 40, DrawRepository.hueStartY + dy);
        placeCrosshairCenterAt(nextX, nextY);
        updateCrosshairText();
        Toast.makeText(this, "✓ Xong thanh H! Tiếp tục đầu TRÁI thanh S.", Toast.LENGTH_SHORT).show();
        return;
      }
    } else if (calibratingMode == 1) {
      DrawRepository.satEndX = x; DrawRepository.satEndY = y; DrawRepository.satSet = true;
      savePositions();
      if (calibGuideV != null) calibGuideV.invalidate();
      if (wizardActive) {
        calibratingMode = 2; calibrationStep = 0;
        int dy = (DrawRepository.hueSet && DrawRepository.satStartY > DrawRepository.hueStartY + 15)
            ? (DrawRepository.satStartY - DrawRepository.hueStartY)
            : Math.max(40, Math.round(sh * 0.044f));
        int nextX = DrawRepository.valSet ? DrawRepository.valStartX : DrawRepository.satStartX;
        int nextY = Math.min(sh - 40, DrawRepository.satStartY + dy);
        placeCrosshairCenterAt(nextX, nextY);
        updateCrosshairText();
        Toast.makeText(this, "✓ Xong thanh S! Cuối cùng: đầu TRÁI thanh V.", Toast.LENGTH_SHORT).show();
        return;
      }
    } else {
      DrawRepository.valEndX = x; DrawRepository.valEndY = y; DrawRepository.valSet = true;
    }

    if (wizardActive) {
      Toast.makeText(this, "🎉 Hoàn tất định vị 1→4! Hãy bấm [Test trọn bộ màu] để kiểm tra.", Toast.LENGTH_LONG).show();
    } else {
      Toast.makeText(this, "✓ Đã lưu xong thanh trượt!", Toast.LENGTH_SHORT).show();
    }
    finishCalibration();
  }

  private void finishCalibration() {
    wizardActive = false;
    savePositions();
    DrawRepository.markConfigUpdatedByAi();
    dismissCrosshairOverlay();
    openColorSetupOverlay();
  }

  private void testColorButton(boolean fromSetup) {
    if (!DrawRepository.colorBtnSet) {
      Toast.makeText(this, "Chưa đặt tọa độ Nút Bảng Màu!", Toast.LENGTH_SHORT).show();
      return;
    }
    final int btnX = DrawRepository.colorBtnX;
    final int btnY = DrawRepository.colorBtnY;
    final int g = ++testTapGen;

    if (fromSetup) {
      dismissSetupOverlay();
      if (panel != null) panel.setVisibility(View.GONE);
      if (boxV != null) boxV.setVisibility(View.GONE);
      if (calibGuideV != null) calibGuideV.setVisibility(View.GONE);
    } else {
      if (crosshairView != null) crosshairView.setVisibility(View.GONE);
      if (crossHudView != null) crossHudView.setVisibility(View.GONE);
      if (calibGuideV != null) calibGuideV.setVisibility(View.GONE);
    }

    ui.postDelayed(() -> {
      if (g != testTapGen) return;
      tapTestSingleWithRetry(g, btnX, btnY, 0, () -> ui.postDelayed(() -> {
        if (g != testTapGen) return;
        if (fromSetup) {
          if (panel != null) panel.setVisibility(View.VISIBLE);
          applyVis();
          openColorSetupOverlay();
          Toast.makeText(this, "Đã chạm Nút Màu (" + btnX + ", " + btnY + ")! Bảng màu Builda đã mở chưa?", Toast.LENGTH_SHORT).show();
        } else {
          if (crosshairView != null) crosshairView.setVisibility(View.VISIBLE);
          if (crossHudView != null) crossHudView.setVisibility(View.VISIBLE);
          if (calibGuideV != null) { calibGuideV.setVisibility(View.VISIBLE); calibGuideV.setAlpha(0.45f); }
          Toast.makeText(this, "Đã bấm Nút Màu (" + btnX + ", " + btnY + ")!", Toast.LENGTH_SHORT).show();
        }
      }, 650L));
    }, 200L);
  }

  private void tapTestSingleWithRetry(int g, float x, float y, int attempt, Runnable onDone) {
    if (g != testTapGen || Build.VERSION.SDK_INT < 24) { if (onDone != null) onDone.run(); return; }
    Path p = new Path();
    p.moveTo(cx(x), cy(y));
    long dur = (attempt >= 2) ? 20L : 1L;
    AtomicBoolean settled = new AtomicBoolean(false);
    final Runnable[] wdRef = new Runnable[1];
    Runnable finishOk = () -> {
      if (wdRef[0] != null) ui.removeCallbacks(wdRef[0]);
      if (g == testTapGen && onDone != null) onDone.run();
    };
    Runnable retryOrFinish = () -> {
      if (wdRef[0] != null) ui.removeCallbacks(wdRef[0]);
      if (g != testTapGen) return;
      if (attempt < 4) {
        ui.postDelayed(() -> tapTestSingleWithRetry(g, x, y, attempt + 1, onDone), 120L + attempt * 60L);
      } else {
        Toast.makeText(this, "⚠️ Không gửi được chạm! Kiểm tra Trợ năng.", Toast.LENGTH_SHORT).show();
        if (onDone != null) onDone.run();
      }
    };
    wdRef[0] = () -> {
      if (settled.compareAndSet(false, true)) finishOk.run();
    };
    ui.postDelayed(wdRef[0], 1200L);
    try {
      boolean ok = dispatchGesture(
          new Builder().addStroke(new StrokeDescription(p, 0, dur)).build(),
          new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) {
              if (settled.compareAndSet(false, true)) finishOk.run();
            }
            @Override public void onCancelled(GestureDescription gd) {
              if (settled.compareAndSet(false, true)) retryOrFinish.run();
            }
          }, ui);
      if (!ok && settled.compareAndSet(false, true)) retryOrFinish.run();
    } catch (Exception e) {
      if (settled.compareAndSet(false, true)) retryOrFinish.run();
    }
  }

  // ==================== PAUSE / RESUME & OVERLAY VISIBILITY ====================

  private void togglePauseResume() {
    if (!drawing || waitingManualPick) return;
    if (!paused) {
      paused = true;
      runId++;
      clearWatchdog();
      setPT(false);
      updMode();
      int pct = totalStrokes > 0 ? Math.min(100, Math.round(drawnCount * 100f / totalStrokes)) : 0;
      if (txtStatus != null) txtStatus.setText("⏸ Đã tạm dừng (" + drawnCount + "/" + totalStrokes + " • " + pct + "%). Bấm ▶ để vẽ tiếp.");
    } else {
      if (resumeLayers == null || resumeLi >= resumeLayers.size()) {
        paused = false;
        updMode();
        return;
      }
      paused = false;
      int rid = ++runId;
      repairPassCount = resumePass;
      setPT(true);
      setKeepScreen(true);
      updMode();
      if (txtStatus != null) txtStatus.setText("▶ Đang vẽ tiếp từ nét " + (resumeSi + 1) + "...");
      ui.postDelayed(() -> {
        if (!drawing || paused || rid != runId) return;
        if (resumeColorSelected) {
          drawStroke(rid, resumeLayers, resumeLi, resumeSi, 0, resumeOx, resumeOy, resumeDw, resumeDh, resumeIsRepair);
        } else {
          runLayer(rid, resumeLayers, resumeLi, resumeOx, resumeOy, resumeDw, resumeDh, resumeIsRepair);
        }
      }, 200L);
    }
  }

  private void clearViews() {
    clearWatchdog();
    testTapGen++;
    dismissPostDrawPopup();
    dismissSetupOverlay();
    dismissCrosshairOverlay();
    for (View v : new View[]{panel, boxV, calibGuideV}) {
      if (wm != null && v != null) try { wm.removeView(v); } catch (Exception ignored) {}
    }
    panel = null; boxV = null; calibGuideV = null;
    setupView = null; crosshairView = null; crossHudView = null;
  }

  private void clearWatchdog() { if (activeWatchdog != null) { ui.removeCallbacks(activeWatchdog); activeWatchdog = null; } }

  private void updMode() {
    if (btnHsv == null || txtStatus == null) return;
    boolean auto = DrawRepository.isAutoHsvBuilda();
    btnHsv.setText(auto ? "Màu:Tự động" : "Màu:Tay");
    if (btnAiRepairToggle != null) {
      btnAiRepairToggle.setText(DrawRepository.isAiAutoRepair() ? "AI Sửa:Bật" : "AI Sửa:Tắt");
    }
    if (btnPause != null) {
      btnPause.setText(paused ? "▶" : "⏸");
      boolean canPause = drawing && !waitingManualPick;
      btnPause.setEnabled(canPause);
      btnPause.setAlpha(canPause ? 1f : 0.45f);
    }
    if (autoBar != null) autoBar.setVisibility((auto && !drawing) ? View.VISIBLE : View.GONE);
    if (!drawing) {
      if (auto) {
        txtStatus.setText(DrawRepository.isAllSlidersCalibrated()
            ? "Tự động ✓: Đã định vị đủ H-S-V. Đóng bảng màu Builda rồi bấm Vẽ."
            : "Tự động: Bấm [⚙ Định vị] → [Định vị nhanh 1→4] trên màn hình Builda.");
      } else {
        txtStatus.setText("Thủ công: Đặt [Khung vẽ] lên giấy vẽ rồi bấm Vẽ.");
      }
    }
  }

  private void applyVis() {
    if (boxV == null) return;
    boxV.setVisibility(markersOn ? View.VISIBLE : View.GONE);
    boolean autoVis = !drawing && markersOn && DrawRepository.isAutoHsvBuilda();
    if (calibGuideV != null) {
      calibGuideV.setVisibility(autoVis ? View.VISIBLE : View.GONE);
      if (autoVis) {
        calibGuideV.setAlpha(1f);
        calibGuideV.invalidate();
      }
    }
  }

  private void setAllOverlaysVisibility(int vis) {
    if (panel != null) panel.setVisibility(vis);
    if (boxV != null) boxV.setVisibility(vis == View.VISIBLE ? (markersOn ? View.VISIBLE : View.GONE) : vis);
    boolean autoVis = (vis == View.VISIBLE && !drawing && markersOn && DrawRepository.isAutoHsvBuilda());
    if (calibGuideV != null) calibGuideV.setVisibility(autoVis ? View.VISIBLE : vis);
    if (vis != View.VISIBLE) {
      dismissSetupOverlay();
      dismissCrosshairOverlay();
    }
  }

  private void hidePick() { if (manualBar != null) manualBar.setVisibility(View.GONE); }
  private LayoutParams lp(int w, int h, int x, int y, int t) { LayoutParams p = new LayoutParams(w, h, t, LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT); p.gravity = Gravity.TOP | Gravity.START; p.x = x; p.y = y; return p; }
  private void setPT(boolean pt) {
    uPT(boxV, pBox, pt, 0.12f);
    if (calibGuideV != null) {
      calibGuideV.setVisibility((!pt && markersOn && DrawRepository.isAutoHsvBuilda()) ? View.VISIBLE : View.GONE);
    }
  }
  private void uPT(View v, LayoutParams p, boolean pt, float a) { if (v == null || p == null) return; if (pt) { p.flags |= LayoutParams.FLAG_NOT_TOUCHABLE; v.setAlpha(a); } else { p.flags &= ~LayoutParams.FLAG_NOT_TOUCHABLE; v.setAlpha(1f); } try { wm.updateViewLayout(v, p); } catch (Exception ignored) {} }
  private void setKeepScreen(boolean on) { if (panel == null || pPanel == null) return; if (on) pPanel.flags |= LayoutParams.FLAG_KEEP_SCREEN_ON; else pPanel.flags &= ~LayoutParams.FLAG_KEEP_SCREEN_ON; try { wm.updateViewLayout(panel, pPanel); } catch (Exception ignored) {} }

  // ==================== DRAWING PIPELINE ====================

  private void startDraw(List<ColorLayer> ls, boolean isRepairPass) {
    startDraw(ls, isRepairPass, isRepairPass ? Math.max(1, repairPassCount) : 0);
  }

  private void startDraw(List<ColorLayer> ls, boolean isRepairPass, int passNum) {
    updateRealScreenSize();
    int sum = 0; for (ColorLayer cl : ls) if (cl.strokes != null) sum += cl.strokes.size();
    if (sum == 0) { abortStart("Không có nét vẽ nào để vẽ."); return; }
    dismissSetupOverlay();
    dismissCrosshairOverlay();
    if (!markersOn) { markersOn = true; applyVis(); }

    int rid = ++runId;
    clearWatchdog();
    drawnCount = 0; totalStrokes = sum;
    drawing = true; paused = false; waitingManualPick = false;
    repairPassCount = passNum;
    lastAutoH = -1; lastAutoS = -1; lastAutoV = -1;
    drawStartMs = SystemClock.uptimeMillis();
    setPT(true); setKeepScreen(true); updMode();
    if (txtStatus != null) txtStatus.setText("⏳ Chuẩn bị vẽ " + sum + " nét...");

    // Chờ 220ms để người dùng nhấc tay + BoxView cập nhật layout + FLAG_NOT_TOUCHABLE hoàn tất
    ui.postDelayed(() -> {
      if (!drawing || paused || rid != runId) return;
      float w = (boxV != null && boxV.getWidth() > 0) ? boxV.getWidth() : DrawRepository.boxW;
      float h = (boxV != null && boxV.getHeight() > 0) ? boxV.getHeight() : DrawRepository.boxH;
      float r = DrawRepository.getAspectRatio();
      if (w <= 0 || h <= 0) { abortStart("Không đọc được kích thước khung vẽ. Hãy căn khung rồi thử lại."); return; }
      int[] loc = new int[2];
      if (boxV != null && boxV.getWidth() > 0) {
        boxV.getLocationOnScreen(loc);
      } else {
        loc[0] = DrawRepository.boxX;
        loc[1] = DrawRepository.boxY;
      }
      float dw = w, dh = w / r; if (dh > h) { dh = h; dw = h * r; }
      lastOx = loc[0] + (w - dw) / 2f; lastOy = loc[1] + (h - dh) / 2f; lastDw = dw; lastDh = dh;
      // v26: gộp hàng quét theo độ dày bút thật => nét đều, không chồng đậm
      List<ColorLayer> dls = respaceForBrush(ls, lastDw, lastDh);
      int recount = 0; for (ColorLayer cl : dls) recount += cl.strokes.size();
      if (recount == 0) { abortStart("Không có nét vẽ nào sau khi tối ưu nét."); return; }
      totalStrokes = recount;
      resumeLayers = dls; resumeLi = 0; resumeSi = 0;
      resumeOx = lastOx; resumeOy = lastOy; resumeDw = lastDw; resumeDh = lastDh;
      resumeIsRepair = isRepairPass; resumePass = passNum; resumeColorSelected = false;
      updateProgressBarUi(0);
      runLayer(rid, dls, 0, lastOx, lastOy, lastDw, lastDh, isRepairPass);
    }, 220L);
  }

  /**
   * v26: chuyển các hàng quét 1px thành nét theo ĐỘ DÀY BÚT thật của Builda.
   * - Các hàng nằm trong cùng 1 độ dày bút được gộp thành 1 nét ở giữa dải
   *   (không còn nét chồng lên nhau => hết đậm, hết sọc).
   * - Hai đầu nét được co vào nửa độ dày bút (bút vuông nới rộng ra ngoài đường vẽ).
   * - Vẫn giữ nguyên hình dạng: các đoạn cách nhau <= 1 độ dày bút được nối lại.
   */
  static List<ColorLayer> respaceForBrush(List<ColorLayer> src, float dw, float dh) {
    int gh = Math.max(1, DrawRepository.getGridH());
    float brush = DrawRepository.getBrushPx();
    float cellPx = dh / gh;
    int k = Math.max(1, Math.round(brush / Math.max(0.05f, cellPx)));
    float wpx = Math.max(1f, dw);
    float tol = brush / wpx;              // khoảng hở (chuẩn hoá) được nối lại
    float inset = (brush * 0.5f) / wpx;   // nửa độ dày bút (chuẩn hoá)
    List<ColorLayer> out = new ArrayList<>(src.size());
    for (ColorLayer l : src) {
      if (l == null || !l.enabled) continue;
      ColorLayer c = new ColorLayer(l.color);
      c.enabled = true;
      c.priority = l.priority;
      c.strokes = bandRows(l.strokes, gh, k, tol, inset);
      if (!c.strokes.isEmpty()) out.add(c);
    }
    return out;
  }

  static List<List<PointF>> bandRows(List<List<PointF>> rows, int gh, int k, float tol, float inset) {
    TreeMap<Integer, List<float[]>> bands = new TreeMap<>();
    if (rows == null) return new ArrayList<>();
    for (List<PointF> st : rows) {
      if (st == null || st.size() < 2) continue;
      PointF a = st.get(0), b = st.get(st.size() - 1);
      int r = Math.max(0, Math.round(a.y * gh - 0.5f));
      float x0 = Math.min(a.x, b.x), x1 = Math.max(a.x, b.x);
      bands.computeIfAbsent(r / k, z -> new ArrayList<>()).add(new float[]{x0, x1});
    }
    List<List<PointF>> out = new ArrayList<>();
    for (Map.Entry<Integer, List<float[]>> e : bands.entrySet()) {
      int band = e.getKey();
      float y = (band * k + (k - 1) * 0.5f + 0.5f) / gh;   // tâm dải hàng
      List<float[]> iv = e.getValue();
      iv.sort((p, q) -> Float.compare(p[0], q[0]));
      List<float[]> m = new ArrayList<>();
      for (float[] v : iv) {
        if (!m.isEmpty() && v[0] <= m.get(m.size() - 1)[1] + tol) {
          float[] last = m.get(m.size() - 1);
          last[1] = Math.max(last[1], v[1]);
        } else {
          m.add(new float[]{v[0], v[1]});
        }
      }
      boolean rev = (band % 2 == 1);   // quét zig-zag để bớt thời gian nhấc bút
      for (int i = 0; i < m.size(); i++) {
        float[] v = m.get(rev ? m.size() - 1 - i : i);
        float x0 = v[0], x1 = v[1];
        if (x1 - x0 > 2f * inset) { x0 += inset; x1 -= inset; }
        List<PointF> line = new ArrayList<>(2);
        if (rev) { line.add(new PointF(x1, y)); line.add(new PointF(x0, y)); }
        else { line.add(new PointF(x0, y)); line.add(new PointF(x1, y)); }
        out.add(line);
      }
    }
    return out;
  }

  private void abortStart(String msg) {
    clearWatchdog();
    drawing = false; paused = false; waitingManualPick = false;
    setPT(false); setKeepScreen(false); updMode(); applyVis();
    if (txtStatus != null) txtStatus.setText(msg);
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
  }

  private void runLayer(int rid, List<ColorLayer> ls, int idx, float ox, float oy, float dw, float dh, boolean isRepairPass) {
    if (!drawing || paused || rid != runId) return;
    if (idx >= ls.size()) {
      clearWatchdog();
      int maxPasses = DrawRepository.getMaxRepairPasses();
      if (DrawRepository.isAiAutoRepair() && Build.VERSION.SDK_INT >= 30
          && DrawRepository.getReferenceBitmap() != null && repairPassCount < maxPasses) {
        int nextPass = repairPassCount + 1;
        boolean strict = isRepairPass || nextPass > 1;
        ui.post(() -> {
          hidePick();
          if (txtStatus != null) txtStatus.setText("🤖 AI vòng " + nextPass + "/" + maxPasses + ": đang quét ảnh vừa vẽ để kiểm tra vùng lỗi...");
        });
        verifyCanvasAndRepair(rid, ox, oy, dw, dh, strict, null, nextPass);
        return;
      }
      updateProgressBarUi(100);
      finishSessionAndAskUser(isRepairPass ? "AI đã hoàn tất vẽ sửa đa vòng!" : "Đã vẽ xong " + drawnCount + "/" + totalStrokes + " nét!");
      return;
    }
    ColorLayer l = ls.get(idx);
    resumeLayers = ls; resumeLi = idx; resumeSi = 0;
    resumeOx = ox; resumeOy = oy; resumeDw = dw; resumeDh = dh;
    resumeIsRepair = isRepairPass; resumePass = repairPassCount; resumeColorSelected = false;
    String tag = isRepairPass ? ("[AI Sửa V" + Math.max(1, repairPassCount) + "] Màu ") : "Màu ";
    Runnable go = () -> { resumeColorSelected = true; drawStroke(rid, ls, idx, 0, 0, ox, oy, dw, dh, isRepairPass); };
    Runnable sk = () -> runLayer(rid, ls, idx + 1, ox, oy, dw, dh, isRepairPass);
    if (DrawRepository.isAutoHsvBuilda()) {
      waitingManualPick = false;
      ui.post(() -> {
        updMode();
        if (txtStatus != null) txtStatus.setText(tag + (idx + 1) + "/" + ls.size() + ": " + l.getHexString() + " (" + l.getHsvString() + ")");
      });
      selectAutoColor(rid, l, idx == 0, go);
    } else {
      waitingManualPick = true;
      onGo = go; onSkip = sk;
      String nl = String.valueOf((char) 10);
      ui.post(() -> {
        updMode();
        setPT(true); preview.setBackgroundColor(l.color);
        txtCode.setText(l.getHexString() + nl + "H:" + l.hue + " S:" + l.saturation + " V:" + l.value);
        manualBar.setVisibility(View.VISIBLE);
        txtStatus.setText(tag + (idx + 1) + "/" + ls.size() + " (" + l.getHexString() + ") rồi bấm [Vẽ tiếp ▶]");
      });
    }
  }

  // ==================== OPTIMIZED VIP V8 COLOR SELECTION ====================

  private void selectAutoColor(int rid, ColorLayer l, boolean forceFull, Runnable done) {
    if (!drawing || paused || rid != runId) return;
    if (!DrawRepository.colorBtnSet) {
      pauseOnBlock(null, null);
      return;
    }

    boolean skipOpt = DrawRepository.isAutoColorSkipUnchanged() && !forceFull && lastAutoH >= 0;
    boolean needV = DrawRepository.valSet && (forceFull || !skipOpt || l.value != lastAutoV);
    boolean needS = DrawRepository.satSet && (forceFull || (l.value > 0 && (!skipOpt || l.saturation != lastAutoS || lastAutoV == 0)));
    boolean needH = DrawRepository.hueSet && (forceFull || (l.value > 0 && l.saturation > 0 && (!skipOpt || l.hue != lastAutoH || lastAutoS == 0 || lastAutoV == 0)));

    boolean hasAnySlider = DrawRepository.hueSet || DrawRepository.satSet || DrawRepository.valSet;
    if (hasAnySlider && !needH && !needS && !needV) {
      lastAutoH = l.hue; lastAutoS = l.saturation; lastAutoV = l.value;
      ui.post(done);
      return;
    }

    final float openX = DrawRepository.colorBtnX;
    final float openY = DrawRepository.colorBtnY;
    final float closeX = DrawRepository.brushBtnSet ? DrawRepository.brushBtnX : DrawRepository.colorBtnX;
    final float closeY = DrawRepository.brushBtnSet ? DrawRepository.brushBtnY : DrawRepository.colorBtnY;

    final long waitOpen = DrawRepository.getHsvWaitMs();
    final long stepWait = DrawRepository.getHsvSliderStepMs();
    final long waitClose = DrawRepository.getHsvCloseWaitMs();

    Runnable finishClose = () -> ui.postDelayed(() -> {
      if (!drawing || paused || rid != runId) return;
      if (txtStatus != null) txtStatus.setText("🎨 Đóng bảng màu (" + l.getHexString() + ") → bắt đầu vẽ...");
      tapExact(rid, closeX, closeY, () -> ui.postDelayed(() -> {
        if (!drawing || paused || rid != runId) return;
        lastAutoH = l.hue; lastAutoS = l.saturation; lastAutoV = l.value;
        done.run();
      }, waitClose));
    }, stepWait);

    Runnable doVal = () -> {
      if (!drawing || paused || rid != runId) return;
      if (needV) {
        applyCalibratedSlider(rid, 2, l.value, finishClose);
      } else {
        finishClose.run();
      }
    };

    Runnable doSat = () -> {
      if (!drawing || paused || rid != runId) return;
      if (needS) {
        applyCalibratedSlider(rid, 1, l.saturation, () -> ui.postDelayed(doVal, stepWait));
      } else {
        doVal.run();
      }
    };

    Runnable doHue = () -> {
      if (!drawing || paused || rid != runId) return;
      if (txtStatus != null && (needH || needS || needV)) {
        txtStatus.setText("🎨 Chỉnh H:" + l.hue + " S:" + l.saturation + " V:" + l.value + "...");
      }
      if (needH) {
        applyCalibratedSlider(rid, 0, l.hue, () -> ui.postDelayed(doSat, stepWait));
      } else {
        doSat.run();
      }
    };

    if (txtStatus != null) txtStatus.setText("🎨 Mở bảng màu Builda (" + (int) openX + "," + (int) openY + ")...");
    tapExact(rid, openX, openY, () -> ui.postDelayed(doHue, waitOpen));
  }

  private void applyCalibratedSlider(int rid, int which, float value, Runnable nextStep) {
    if (!drawing || paused || rid != runId) return;
    PointF pt = DrawRepository.getSliderPoint(which, value);
    if (DrawRepository.getAutoColorTouchMode() == 0) {
      // Kiểu Vip V8: chạm tĩnh 1ms chính xác ngay vị trí thanh trượt
      tapExact(rid, pt.x, pt.y, nextStep);
    } else {
      // Kiểu Chắc ăn: chạm tĩnh rồi vi vuốt nhẹ 4px -> điểm đích để ép Slider cập nhật
      PointF mid = DrawRepository.getSliderPoint(which, which == 0 ? 180f : 50f);
      float dx = mid.x - pt.x, dy = mid.y - pt.y;
      float d = (float) Math.hypot(dx, dy);
      float ox = d > 1f ? pt.x + (dx / d) * 4.0f : pt.x + 4.0f;
      float oy = d > 1f ? pt.y + (dy / d) * 4.0f : pt.y;
      tapExact(rid, pt.x, pt.y, () -> ui.postDelayed(() -> {
        if (!drawing || paused || rid != runId) return;
        Path p = new Path();
        p.moveTo(cx(ox), cy(oy));
        p.lineTo(cx(pt.x), cy(pt.y));
        if (!gest(rid, p, 45L, nextStep, () -> pauseOnBlock(null, null))) pauseOnBlock(null, null);
      }, 45L));
    }
  }

  private void tapExact(int rid, float x, float y, Runnable done) {
    tapWithRetry(rid, x, y, 0, done);
  }

  private void tapWithRetry(int rid, float x, float y, int attempt, Runnable done) {
    if (!drawing || paused || rid != runId) return;
    float x0 = cx(x), y0 = cy(y);
    Path p = new Path();
    p.moveTo(x0, y0);
    // Dùng click tĩnh 1ms chuẩn Vip V8; nếu ROM chặn ở lần đầu, tự tăng lên 22ms khi retry
    long clickDur = (attempt >= 2) ? 22L : 1L;
    Runnable onRetry = () -> {
      if (!drawing || paused || rid != runId) return;
      if (attempt < 5) {
        ui.postDelayed(() -> tapWithRetry(rid, x, y, attempt + 1, done), 110L + attempt * 70L);
      } else {
        pauseOnBlock(null, null);
      }
    };
    if (!gest(rid, p, clickDur, done, onRetry)) {
      onRetry.run();
    }
  }

  // ==================== AI AUTO-REPAIR (MULTI-PASS) ====================

  private void verifyCanvasAndRepair(int rid, float ox, float oy, float dw, float dh,
                                     boolean strictMode, String customBanner, int passNum) {
    captureCanvasForAi(rid, ox, oy, dw, dh, crop -> {
      if (rid != runId) { if (crop != null) crop.recycle(); return; }
      if (crop == null) {
        if (strictMode) {
          List<ColorLayer> fallback = DrawRepository.getEnabledLayers();
          if (fallback != null && !fallback.isEmpty()) {
            ui.post(() -> startDraw(fallback, true, passNum));
            return;
          }
        }
        finishSessionAndAskUser(customBanner != null ? customBanner : "Đã vẽ xong " + drawnCount + "/" + totalStrokes + " nét!");
        return;
      }
      aiWorker.execute(() -> {
        Bitmap ref = DrawRepository.getReferenceBitmap();
        List<ColorLayer> origLayers = DrawRepository.getEnabledLayers();
        AiImageEngine.RepairPlan plan;
        try {
          plan = AiImageEngine.buildVisualRepairLayers(crop, ref, origLayers, DrawRepository.getBleedExtra(), strictMode);
        } catch (Throwable t) {
          plan = new AiImageEngine.RepairPlan(100f, 0, 0, new java.util.ArrayList<>());
        }
        crop.recycle();
        final AiImageEngine.RepairPlan fplan = plan;
        ui.post(() -> {
          if (rid != runId) return;
          float threshold = strictMode ? 97.0f : 94.5f;
          if (fplan.matchPercent < threshold && !fplan.repairLayers.isEmpty()) {
            String msg = String.format(Locale.US, "🤖 AI Vòng %d/%d (khớp %.1f%%) — đang tự vẽ sửa %d lớp lệch!",
                passNum, Math.max(passNum, DrawRepository.getMaxRepairPasses()), fplan.matchPercent, fplan.repairLayers.size());
            if (txtStatus != null) txtStatus.setText(msg);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            startDraw(fplan.repairLayers, true, passNum);
          } else {
            updateProgressBarUi(100);
            String okMsg = String.format(Locale.US, "🤖 AI kiểm tra khớp %.1f%% với ảnh gốc!", fplan.matchPercent);
            finishSessionAndAskUser(customBanner != null ? (customBanner + " " + okMsg) : okMsg);
          }
        });
      });
    });
  }

  @SuppressLint("NewApi")
  private void captureCanvasForAi(int rid, float ox, float oy, float dw, float dh, CanvasShotCallback cb) {
    if (Build.VERSION.SDK_INT < 30) { cb.onCaptured(null); return; }
    ui.post(() -> {
      setAllOverlaysVisibility(View.INVISIBLE);
      ui.postDelayed(() -> {
        if (rid != runId) { setAllOverlaysVisibility(View.VISIBLE); cb.onCaptured(null); return; }
        try {
          takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult result) {
              setAllOverlaysVisibility(View.VISIBLE);
              Bitmap crop = null;
              HardwareBuffer hb = null;
              Bitmap hwBmp = null;
              Bitmap full = null;
              try {
                hb = result.getHardwareBuffer();
                hwBmp = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                if (hwBmp != null) {
                  full = hwBmp.copy(Bitmap.Config.ARGB_8888, false);
                  if (full != null) {
                    int x = Math.max(0, Math.min(full.getWidth() - 2, Math.round(ox)));
                    int y = Math.max(0, Math.min(full.getHeight() - 2, Math.round(oy)));
                    int cw = Math.max(2, Math.min(full.getWidth() - x, Math.round(dw)));
                    int ch = Math.max(2, Math.min(full.getHeight() - y, Math.round(dh)));
                    crop = Bitmap.createBitmap(full, x, y, cw, ch);
                  }
                }
              } catch (Exception ignored) {
              } finally {
                if (full != null) full.recycle();
                if (hwBmp != null) hwBmp.recycle();
                if (hb != null) try { hb.close(); } catch (Exception ignored) {}
              }
              cb.onCaptured(crop);
            }
            @Override public void onFailure(int errorCode) {
              setAllOverlaysVisibility(View.VISIBLE);
              cb.onCaptured(null);
            }
          });
        } catch (Exception e) {
          setAllOverlaysVisibility(View.VISIBLE);
          cb.onCaptured(null);
        }
      }, 220L);
    });
  }

  private void finishSessionAndAskUser(String summaryText) {
    clearWatchdog();
    drawing = false; paused = false; waitingManualPick = false;
    ui.post(() -> {
      hidePick(); setPT(false); setKeepScreen(false); updMode(); applyVis();
      if (txtStatus != null) txtStatus.setText(summaryText);
      showPostDrawPopup(summaryText);
    });
  }

  private void showPostDrawPopup(String subtitle) {
    dismissPostDrawPopup();
    if (wm == null) return;
    try {
      Context ctx = new ContextThemeWrapper(this, R.style.AppTheme);
      postDrawView = LayoutInflater.from(ctx).inflate(R.layout.overlay_post_draw, null);
      pPost = new LayoutParams(
          LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, overlayType,
          LayoutParams.FLAG_NOT_TOUCH_MODAL | LayoutParams.FLAG_LAYOUT_IN_SCREEN,
          PixelFormat.TRANSLUCENT);
      pPost.gravity = Gravity.CENTER;
      pPost.softInputMode = LayoutParams.SOFT_INPUT_ADJUST_PAN;
      wm.addView(postDrawView, pPost);

      TextView tvSub = postDrawView.findViewById(R.id.txtPostDrawSub);
      if (subtitle != null && !subtitle.isEmpty()) tvSub.setText(subtitle + "\nBạn có cần điều chỉnh gì nữa không?");

      Button b1 = postDrawView.findViewById(R.id.btnFixOpt1);
      Button b2 = postDrawView.findViewById(R.id.btnFixOpt2);
      Button b3 = postDrawView.findViewById(R.id.btnFixOpt3);
      Button b4 = postDrawView.findViewById(R.id.btnFixOpt4);
      Button b5 = postDrawView.findViewById(R.id.btnFixOpt5);
      Button b6 = postDrawView.findViewById(R.id.btnFixOpt6);
      Button bOff = postDrawView.findViewById(R.id.btnPostTurnOff);
      LinearLayout customBox = postDrawView.findViewById(R.id.layoutCustomIssueBox);
      EditText etCustom = postDrawView.findViewById(R.id.etCustomIssue);
      Button bSubmitCustom = postDrawView.findViewById(R.id.btnSubmitCustomFix);

      b1.setOnClickListener(v -> {
        dismissPostDrawPopup();
        DrawRepository.setDetailLevel(Math.min(255, DrawRepository.getDetailLevel() + 50));
        DrawRepository.setAiEnhance(true);
        DrawRepository.setBleedExtra(0.48f);
        DrawRepository.markConfigUpdatedByAi();
        reprocessAndRepairFromOverlay("🤖 AI đang nâng nét lên " + DrawRepository.getDetailLevel() + "/255 & sửa vùng mờ...", true);
      });

      b2.setOnClickListener(v -> {
        dismissPostDrawPopup();
        DrawRepository.setColorCount(Math.min(128, DrawRepository.getColorCount() + 20));
        DrawRepository.setAiStyle(AiImageEngine.STYLE_VIVID);
        DrawRepository.setIgnoreWhite(false);
        DrawRepository.setHsvWaitMs(Math.min(1800L, DrawRepository.getHsvWaitMs() + 180L));
        DrawRepository.markConfigUpdatedByAi();
        reprocessAndRepairFromOverlay("🤖 AI tăng lên " + DrawRepository.getColorCount() + " màu Rực rỡ & bù vùng thiếu màu...", true);
      });

      b3.setOnClickListener(v -> {
        dismissPostDrawPopup();
        DrawRepository.setStrokeDurationMs(Math.max(36L, DrawRepository.getStrokeDurationMs() + 12L));
        DrawRepository.setStrokeGapMs(Math.max(34L, DrawRepository.getStrokeGapMs() + 14L));
        DrawRepository.markConfigUpdatedByAi();
        if (txtStatus != null) txtStatus.setText("🤖 Bật chế độ An toàn (" + DrawRepository.getStrokeDurationMs() + "ms) & vẽ bù phần còn thiếu...");
        int rid = ++runId;
        drawing = true; paused = false; waitingManualPick = false; setPT(true); setKeepScreen(true); updMode();
        if (Build.VERSION.SDK_INT >= 30 && DrawRepository.getReferenceBitmap() != null && lastDw > 10f && lastDh > 10f) {
          verifyCanvasAndRepair(rid, lastOx, lastOy, lastDw, lastDh, true, null, 1);
        } else {
          List<ColorLayer> ls = DrawRepository.getEnabledLayers();
          if (ls != null && !ls.isEmpty()) startDraw(ls, true, 1);
          else finishSessionAndAskUser("Chưa có ảnh để vẽ bù.");
        }
      });

      if (bOff != null) {
        bOff.setOnClickListener(v -> doTurnOffAll());
      }

      b4.setOnClickListener(v -> {
        customBox.setVisibility(customBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        if (customBox.getVisibility() == View.VISIBLE) etCustom.requestFocus();
      });

      bSubmitCustom.setOnClickListener(v -> {
        String issueText = etCustom.getText().toString().trim();
        if (issueText.isEmpty()) {
          Toast.makeText(this, "Hãy nhập tình trạng lỗi để AI tự sửa nhé!", Toast.LENGTH_SHORT).show();
          return;
        }
        dismissPostDrawPopup();
        AiImageEngine.CustomFixResult fix = AiImageEngine.diagnoseAndApplyUserIssue(issueText);
        Toast.makeText(this, fix.explanation, Toast.LENGTH_LONG).show();
        if (fix.needsReprocess) {
          reprocessAndRepairFromOverlay(fix.explanation, fix.preferVisualRepair);
        } else {
          int rid = ++runId;
          drawing = true; paused = false; waitingManualPick = false; setPT(true); setKeepScreen(true); updMode();
          if (fix.preferVisualRepair && Build.VERSION.SDK_INT >= 30 && DrawRepository.getReferenceBitmap() != null && lastDw > 10f) {
            verifyCanvasAndRepair(rid, lastOx, lastOy, lastDw, lastDh, true, fix.explanation, 1);
          } else {
            List<ColorLayer> ls = DrawRepository.getEnabledLayers();
            if (ls != null && !ls.isEmpty()) startDraw(ls, true, 1);
          }
        }
      });

      b5.setOnClickListener(v -> {
        dismissPostDrawPopup();
        Toast.makeText(this, "Hoàn tất bức vẽ! ✨", Toast.LENGTH_SHORT).show();
      });

      if (b6 != null) {
        b6.setOnClickListener(v -> {
          dismissPostDrawPopup();
          redrawFromScratchWithCurrentSettings();
        });
      }
    } catch (Exception e) {
      dismissPostDrawPopup();
    }
  }

  private void redrawFromScratchWithCurrentSettings() {
    final Bitmap src = DrawRepository.getSourceBitmap();
    if (src == null) {
      List<ColorLayer> ls = DrawRepository.getEnabledLayers();
      if (ls != null && !ls.isEmpty()) startDraw(ls, false, 0);
      else Toast.makeText(this, "Chưa có ảnh! Hãy mở app chọn ảnh trước.", Toast.LENGTH_SHORT).show();
      return;
    }
    if (txtStatus != null) txtStatus.setText("🔄 Đang xử lý lại ảnh với cài đặt mới...");
    final int rid = ++runId;
    drawing = true; paused = false; waitingManualPick = false; setPT(true); setKeepScreen(true); updMode();
    aiWorker.execute(() -> {
      final ImageProcessor.ProcessResult res;
      try {
        res = ImageProcessor.process(
            src, DrawRepository.getDrawMode(), DrawRepository.getDetailLevel(),
            DrawRepository.getColorCount(), DrawRepository.isIgnoreWhite(),
            DrawRepository.isAiRemoveBg(), DrawRepository.isAiEnhance(),
            DrawRepository.getAiStyle(), DrawRepository.getBleedExtra(),
            DrawRepository.isDitherEnabled(), DrawRepository.isProgressiveDrawing(),
            DrawRepository.getColorHarmonyStrength());
      } catch (Throwable t) {
        ui.post(() -> { if (rid == runId) finishSessionAndAskUser("Lỗi xử lý ảnh khi vẽ lại. Hãy giảm số màu/độ nét rồi thử lại."); });
        return;
      }
      DrawRepository.setLayers(res.layers, (float) src.getWidth() / src.getHeight(), res.gridW, res.gridH, res.referenceBitmap);
      ui.post(() -> {
        if (rid != runId) return;
        List<ColorLayer> ls = DrawRepository.getEnabledLayers();
        if (ls != null && !ls.isEmpty()) startDraw(ls, false, 0);
        else finishSessionAndAskUser("Không có nét vẽ nào được tạo.");
      });
    });
  }

  private void reprocessAndRepairFromOverlay(String statusMsg, boolean preferVisualRepair) {
    final Bitmap src = DrawRepository.getSourceBitmap();
    if (src == null) {
      Toast.makeText(this, "Không tìm thấy ảnh gốc trong bộ nhớ, hãy mở app chọn lại ảnh.", Toast.LENGTH_SHORT).show();
      return;
    }
    if (txtStatus != null) txtStatus.setText(statusMsg);
    Toast.makeText(this, statusMsg, Toast.LENGTH_SHORT).show();
    final int rid = ++runId;
    drawing = true; paused = false; waitingManualPick = false; setPT(true); setKeepScreen(true); updMode();
    aiWorker.execute(() -> {
      final ImageProcessor.ProcessResult res;
      try {
        res = ImageProcessor.process(
            src, DrawRepository.getDrawMode(), DrawRepository.getDetailLevel(),
            DrawRepository.getColorCount(), DrawRepository.isIgnoreWhite(),
            DrawRepository.isAiRemoveBg(), DrawRepository.isAiEnhance(),
            DrawRepository.getAiStyle(), DrawRepository.getBleedExtra(),
            DrawRepository.isDitherEnabled(), DrawRepository.isProgressiveDrawing(),
            DrawRepository.getColorHarmonyStrength());
      } catch (Throwable t) {
        ui.post(() -> { if (rid == runId) finishSessionAndAskUser("Lỗi xử lý ảnh khi vẽ sửa (thiếu bộ nhớ?). Hãy giảm số màu/độ nét rồi thử lại."); });
        return;
      }
      DrawRepository.setLayers(res.layers, (float) src.getWidth() / src.getHeight(), res.gridW, res.gridH, res.referenceBitmap);
      ui.post(() -> {
        if (rid != runId) return;
        if (preferVisualRepair && Build.VERSION.SDK_INT >= 30 && lastDw > 10f && lastDh > 10f) {
          verifyCanvasAndRepair(rid, lastOx, lastOy, lastDw, lastDh, true, null, 1);
        } else {
          List<ColorLayer> ls = DrawRepository.getEnabledLayers();
          if (ls != null && !ls.isEmpty()) startDraw(ls, true, 1);
          else finishSessionAndAskUser("Không có nét vẽ nào được tạo.");
        }
      });
    });
  }

  private void dismissPostDrawPopup() {
    if (wm != null && postDrawView != null) {
      try { wm.removeView(postDrawView); } catch (Exception ignored) {}
    }
    postDrawView = null;
  }

  private float cx(float x) { return Math.max(4f, Math.min(sw - 4f, x)); }
  private float cy(float y) { return Math.max(4f, Math.min(sh - 4f, y)); }

  private boolean gest(int rid, Path p, long d, Runnable okCb, Runnable canCb) {
    if (!drawing || paused || rid != runId || Build.VERSION.SDK_INT < 24) return false;
    clearWatchdog();
    AtomicBoolean settled = new AtomicBoolean(false);
    Runnable wd = () -> {
      if (settled.compareAndSet(false, true) && drawing && !paused && rid == runId && canCb != null) canCb.run();
    };
    activeWatchdog = wd;
    long dur = Math.max(1L, d);
    ui.postDelayed(wd, Math.max(1100L, dur + 2200L));
    try {
      boolean dispatched = dispatchGesture(new Builder().addStroke(new StrokeDescription(p, 0, dur)).build(),
          new GestureResultCallback() {
            public void onCompleted(GestureDescription g) {
              if (settled.compareAndSet(false, true)) { clearWatchdog(); if (drawing && !paused && rid == runId && okCb != null) okCb.run(); }
            }
            public void onCancelled(GestureDescription g) {
              if (settled.compareAndSet(false, true)) { clearWatchdog(); if (drawing && !paused && rid == runId && canCb != null) canCb.run(); }
            }
          }, ui);
      if (!dispatched && settled.compareAndSet(false, true)) { clearWatchdog(); return false; }
      return dispatched;
    } catch (Exception e) {
      if (settled.compareAndSet(false, true)) clearWatchdog();
      return false;
    }
  }

  private void pauseOnBlock(Runnable resumeStroke, Runnable skipLayer) {
    clearWatchdog(); drawing = false; paused = false;
    ui.post(() -> {
      setPT(false); setKeepScreen(false); applyVis();
      if (resumeStroke != null) {
        waitingManualPick = true;
        onGo = resumeStroke; onSkip = skipLayer;
        updMode();
        if (manualBar != null) manualBar.setVisibility(View.VISIBLE);
        if (txtStatus != null) txtStatus.setText("Tạm dừng (" + drawnCount + "/" + totalStrokes + " nét) — bấm [Vẽ tiếp ▶] để vẽ nốt.");
      } else {
        waitingManualPick = false;
        updMode();
        hidePick();
        String msg = "⚠️ Lỗi chạm Trợ năng! Hãy tắt/bật lại dịch vụ Trợ năng rồi thử lại.";
        if (txtStatus != null) txtStatus.setText(msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
      }
    });
  }

  private void updateProgressBarUi(int pct) {
    if (txtProgress == null) return;
    long elapsed = Math.max(1L, SystemClock.uptimeMillis() - drawStartMs);
    long remStrokes = Math.max(0, totalStrokes - drawnCount);
    long avgPerStroke = (drawnCount >= 5) ? Math.max(20L, elapsed / drawnCount) : (DrawRepository.getStrokeDurationMs() + DrawRepository.getStrokeGapMs());
    String eta = formatEta(remStrokes * avgPerStroke);
    txtProgress.setText(pct + "% • " + drawnCount + "/" + totalStrokes + " • ETA ~" + eta);
  }

  private static String formatEta(long etaMs) {
    long sec = Math.max(0L, etaMs / 1000L);
    if (sec < 60L) return sec + "s";
    long m = sec / 60L, s = sec % 60L;
    if (m < 60L) return m + "m" + s + "s";
    return (m / 60L) + "h" + (m % 60L) + "m";
  }

  private void drawStroke(int rid, List<ColorLayer> ls, int li, int si, int rt, float ox, float oy, float dw, float dh, boolean isRepairPass) {
    resumeLayers = ls; resumeLi = li; resumeSi = si;
    resumeOx = ox; resumeOy = oy; resumeDw = dw; resumeDh = dh;
    resumeIsRepair = isRepairPass; resumePass = repairPassCount; resumeColorSelected = true;
    if (!drawing || paused || rid != runId) return;

    List<List<PointF>> sts = ls.get(li).strokes;
    if (si >= sts.size()) { ui.postDelayed(() -> runLayer(rid, ls, li + 1, ox, oy, dw, dh, isRepairPass), 180L); return; }

    long now = SystemClock.uptimeMillis();
    if (now - lastUiMs > 360L) {
      lastUiMs = now;
      int tot = sts.size();
      int pct = totalStrokes > 0 ? Math.min(100, Math.round(drawnCount * 100f / totalStrokes)) : 0;
      long elapsed = Math.max(1L, now - drawStartMs);
      long remStrokes = Math.max(0, totalStrokes - drawnCount);
      long avgPerStroke = (drawnCount >= 5) ? Math.max(20L, elapsed / drawnCount) : (DrawRepository.getStrokeDurationMs() + DrawRepository.getStrokeGapMs());
      String eta = formatEta(remStrokes * avgPerStroke);
      String pfx = isRepairPass ? ("[AI Sửa V" + Math.max(1, repairPassCount) + "] ") : "";
      ui.post(() -> {
        if (drawing && !paused) {
          if (txtStatus != null) {
            txtStatus.setText(pfx + "Màu " + (li + 1) + "/" + ls.size() + " — nét " + (si + 1) + "/" + tot + " (" + pct + "%) — ETA ~" + eta);
          }
          if (txtProgress != null) {
            txtProgress.setText(pct + "% • " + drawnCount + "/" + totalStrokes + " • ETA ~" + eta);
          }
        }
      });
    }

    List<PointF> st = sts.get(si);
    if (st.isEmpty()) { drawnCount++; ui.post(() -> drawStroke(rid, ls, li, si + 1, 0, ox, oy, dw, dh, isRepairPass)); return; }

    Path path = new Path();
    float px = cx(ox + st.get(0).x * dw), py = cy(oy + st.get(0).y * dh), len = 0f;
    float prevDx = 0f, prevDy = 0f, prevSeg = 0f;
    int segs = 0, sharpTurns = 0;
    path.moveTo(px, py);
    for (int i = 1; i < st.size(); i++) {
      float nx = cx(ox + st.get(i).x * dw), ny = cy(oy + st.get(i).y * dh);
      float dx = nx - px, dy = ny - py;
      float segLen = (float) Math.hypot(dx, dy);
      if (segLen >= 0.4f) {
        if (prevSeg >= 0.4f) {
          float dot = (prevDx * dx + prevDy * dy) / (prevSeg * segLen);
          if (dot < 0.70f) sharpTurns++;
        }
        len += segLen;
        path.lineTo(nx, ny);
        prevDx = dx; prevDy = dy; prevSeg = segLen;
        px = nx; py = ny; segs++;
      }
    }
    if (len < 1.8f) {
      float ex = cx(px + 1.8f);
      if (Math.abs(ex - px) < 1f) ex = cx(px - 1.8f);
      path.lineTo(ex, py); len = Math.abs(ex - px); segs++;
    }

    long base = DrawRepository.getStrokeDurationMs();
    long cornerPad = Math.min(320L, segs * 14L + sharpTurns * 16L);
    long dur = (len <= 2.4f) ? Math.max(46L, base + 14L)
        : (long) Math.max((float) (base + cornerPad), Math.min(12000f, base + cornerPad + len * (base / 42f)));
    long gap = DrawRepository.getStrokeGapMs(); // Turbo: 0 = nét sau gọi ngay, không độ trễ

    Runnable retryOrPause = () -> {
      if (!drawing || paused || rid != runId) return;
      if (rt < 24) {
        long exp = 60L * (1L << Math.min(4, rt / 4));
        long wait = Math.min(950L, exp + rt * 15L);
        ui.postDelayed(() -> drawStroke(rid, ls, li, si, rt + 1, ox, oy, dw, dh, isRepairPass), wait);
      } else {
        pauseOnBlock(() -> drawStroke(rid, ls, li, si, 0, ox, oy, dw, dh, isRepairPass), () -> runLayer(rid, ls, li + 1, ox, oy, dw, dh, isRepairPass));
      }
    };
    boolean ok = gest(rid, path, dur, () -> {
      drawnCount++;
      if (gap <= 0L) {
        // Turbo: sang vòng lặp kế tiếp ngay (trễ ~0) thay vì postDelayed
        ui.post(() -> drawStroke(rid, ls, li, si + 1, 0, ox, oy, dw, dh, isRepairPass));
      } else {
        ui.postDelayed(() -> drawStroke(rid, ls, li, si + 1, 0, ox, oy, dw, dh, isRepairPass), gap);
      }
    }, retryOrPause);
    if (!ok) retryOrPause.run();
  }

  private Paint mp(int col, float w, boolean s) { Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(col); if (s) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); } else if (w > 0) { p.setTextSize(w); p.setFakeBoldText(true); } return p; }
  @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
  @Override public void onInterrupt() { runId++; clearWatchdog(); drawing = false; paused = false; }
  @Override public void onDestroy() { inst = null; runId++; clearWatchdog(); super.onDestroy(); drawing = false; paused = false; clearViews(); aiWorker.shutdownNow(); }

  // ==================== CUSTOM OVERLAY VIEWS ====================

  private class BoxView extends View {
    final Paint bp, cp, tp; float lx, ly; boolean res = false;
    BoxView(Context c) {
      super(c);
      bp = mp(0xFF38BDF8, 5f, true);
      cp = mp(0xFF10B981, 0f, false);
      tp = mp(0xFF38BDF8, 26f, false);
    }
    protected void onDraw(Canvas c) {
      int w = getWidth(), h = getHeight();
      c.drawColor(0x1438BDF8);
      c.drawRect(2, 2, w - 2, h - 2, bp);
      c.drawText("KHUNG VẼ • AutoDraw v26", 14, 34, tp);
      c.drawCircle(w - 22, h - 22, 22, cp);
    }
    public boolean onTouchEvent(MotionEvent e) {
      if (drawing) return false;
      if (e.getAction() == MotionEvent.ACTION_DOWN) { lx = e.getRawX(); ly = e.getRawY(); res = (e.getX() > getWidth() - 70 && e.getY() > getHeight() - 70); return true; }
      if (e.getAction() == MotionEvent.ACTION_MOVE) {
        int dx = (int)(e.getRawX() - lx), dy = (int)(e.getRawY() - ly); lx = e.getRawX(); ly = e.getRawY();
        if (res) { pBox.width = Math.max(160, pBox.width + dx); pBox.height = Math.max(160, pBox.height + dy); }
        else { pBox.x += dx; pBox.y += dy; }
        DrawRepository.boxX = pBox.x; DrawRepository.boxY = pBox.y; DrawRepository.boxW = pBox.width; DrawRepository.boxH = pBox.height;
        wm.updateViewLayout(this, pBox); return true;
      }
      if (e.getAction() == MotionEvent.ACTION_UP) { savePositions(); return true; }
      return super.onTouchEvent(e);
    }
  }

  private class CalibGuideView extends View {
    final Paint lineP, dotP, ringP, lblP, btnRingP;
    CalibGuideView(Context c) {
      super(c);
      lineP = mp(0xFFFBBF24, 4f, true);
      dotP = mp(0xFF10B981, 0f, false);
      ringP = mp(Color.WHITE, 2.5f, true);
      btnRingP = mp(0xFFEC4899, 4f, true);
      lblP = mp(0xFFFBBF24, 21f, false);
      lblP.setTextAlign(Paint.Align.CENTER);
      lblP.setShadowLayer(4f, 0f, 0f, Color.BLACK);
    }
    protected void onDraw(Canvas c) {
      int[] myLoc = new int[2];
      getLocationOnScreen(myLoc);
      c.save();
      c.translate(-myLoc[0], -myLoc[1]);
      if (DrawRepository.colorBtnSet) {
        btnRingP.setColor(0xFFEC4899);
        c.drawCircle(DrawRepository.colorBtnX, DrawRepository.colorBtnY, 20f, btnRingP);
        c.drawCircle(DrawRepository.colorBtnX, DrawRepository.colorBtnY, 5f, dotP);
        lblP.setColor(0xFFF472B6);
        c.drawText("Màu", DrawRepository.colorBtnX, DrawRepository.colorBtnY - 26f, lblP);
      }
      if (DrawRepository.brushBtnSet) {
        btnRingP.setColor(0xFF3B82F6);
        c.drawCircle(DrawRepository.brushBtnX, DrawRepository.brushBtnY, 20f, btnRingP);
        lblP.setColor(0xFF60A5FA);
        c.drawText("Bút", DrawRepository.brushBtnX, DrawRepository.brushBtnY - 26f, lblP);
      }
      if (DrawRepository.hueSet) drawSliderBar(c, "H", DrawRepository.hueStartX, DrawRepository.hueStartY, DrawRepository.hueEndX, DrawRepository.hueEndY, 0xFFEF4444);
      if (DrawRepository.satSet) drawSliderBar(c, "S", DrawRepository.satStartX, DrawRepository.satStartY, DrawRepository.satEndX, DrawRepository.satEndY, 0xFF38BDF8);
      if (DrawRepository.valSet) drawSliderBar(c, "V", DrawRepository.valStartX, DrawRepository.valStartY, DrawRepository.valEndX, DrawRepository.valEndY, 0xFFFBBF24);
      c.restore();
    }
    private void drawSliderBar(Canvas c, String label, int sx, int sy, int ex, int ey, int col) {
      lineP.setColor(col);
      c.drawLine(sx, sy, ex, ey, lineP);
      dotP.setColor(col);
      c.drawCircle(sx, sy, 8f, dotP);
      c.drawCircle(sx, sy, 8f, ringP);
      c.drawCircle(ex, ey, 8f, dotP);
      c.drawCircle(ex, ey, 8f, ringP);
      lblP.setColor(col);
      c.drawText(label, sx - 24f, sy + 7f, lblP);
    }
  }

  private class CrossView extends View {
    final Paint p, gripP;
    CrossView(Context c) {
      super(c);
      p = new Paint(Paint.ANTI_ALIAS_FLAG);
      p.setStyle(Paint.Style.STROKE);
      gripP = new Paint(Paint.ANTI_ALIAS_FLAG);
      gripP.setStyle(Paint.Style.STROKE);
      gripP.setColor(0x5538BDF8);
      gripP.setStrokeWidth(14f);
    }
    protected void onDraw(Canvas c) {
      float cx = getWidth() / 2f, cy = getHeight() / 2f, gap = 14f;
      // Vòng cầm ngoài mờ để kéo bằng ngón tay mà không che mục tiêu ở tâm
      c.drawCircle(cx, cy, Math.min(cx, cy) - 10f, gripP);
      p.setColor(0xFF22D3EE); p.setStrokeWidth(2.5f);
      c.drawCircle(cx, cy, 34f, p);
      // Chữ thập mảnh chừa khoảng trống ở tâm để nhìn rõ điểm đích
      p.setColor(0xFFEF4444); p.setStrokeWidth(2.8f);
      c.drawLine(cx, 6f, cx, cy - gap, p);
      c.drawLine(cx, cy + gap, cx, getHeight() - 6f, p);
      c.drawLine(6f, cy, cx - gap, cy, p);
      c.drawLine(cx + gap, cy, getWidth() - 6f, cy, p);
      // Điểm tâm vàng siêu nét
      p.setColor(0xFFFACC15); p.setStrokeWidth(5.5f);
      c.drawPoint(cx, cy, p);
    }
  }
}
