package com.myautodraw;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {
    private ImageView imgPreview, imgBackground;
    private TextView txtInfo, txtColorCountLabel, txtThreshLabel, txtSpeedLabel, txtColorHarmonyLabel;
    private TextView txtAiReport, txtEstimatedTime, txtAutoColorCalibStatus;
    private TextView txtSelectedColorHex, txtHueVal, txtSatVal, txtValVal;
    private View viewSelectedColorBox;
    private ProgressBar progressProcessing;
    private SeekBar seekColorCount, seekThresh, seekSpeed, seekColorHarmony, seekHue, seekSat, seekVal;
    private RadioGroup rgMode, rgColorPickMode, rgAiStyle;
    private RadioButton rbColor, rbEdge, rbThreshold, rbPickManual, rbPickAuto;
    private RadioButton rbStyleOrig, rbStyleAnime, rbStyleSketch, rbStyleVivid, rbStyleWatercolor, rbStyleOil;
    private CheckBox cbIgnoreWhite, cbDither, cbProgressiveDraw, cbLayerEnabled, cbAiEnhance, cbAiRemoveBg, cbAiAutoRepair;
    private LinearLayout layoutColorSwatches, layoutAutoColorStatus;
    private Button btnLoad, btnPerm, btnService, btnToggleAllColors, btnAiAutoOptimize, btnAiAssistant, btnGuide;
    private Button btnTurnOff, btnBringBack;
    private Button btnPresetFast, btnPresetBalanced, btnPresetUltra, btnCustomPresets, btnComparePreview, btnOpenColorSetup;
    private volatile Bitmap originalBitmap;
    private volatile Bitmap lastPreviewBitmap;
    private volatile AiImageEngine.AiReport lastAiReport;
    private ColorLayer selectedLayer;
    private boolean updatingHsvUi = false;
    private boolean suppressReprocess = false;
    private boolean showingOriginalCompare = false;
    private final AtomicInteger taskGen = new AtomicInteger(0);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService aiNetExecutor = Executors.newSingleThreadExecutor();

    /** Mã request cho trình chọn ảnh (thay cho ActivityResult API của AndroidX). */
    private static final int REQ_PICK_IMAGE = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!KeyActivity.isUnlocked(this)) {
            startActivity(new android.content.Intent(this, KeyActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        UiFx.applyToTree(findViewById(android.R.id.content)); // v26: hiệu ứng nhấn nút
        imgPreview = findViewById(R.id.imgPreview);
        imgBackground = findViewById(R.id.imgBackground);
        btnComparePreview = findViewById(R.id.btnComparePreview);
        progressProcessing = findViewById(R.id.progressProcessing);
        txtInfo = findViewById(R.id.txtInfo);
        txtAiReport = findViewById(R.id.txtAiReport);
        txtEstimatedTime = findViewById(R.id.txtEstimatedTime);
        txtAutoColorCalibStatus = findViewById(R.id.txtAutoColorCalibStatus);
        layoutAutoColorStatus = findViewById(R.id.layoutAutoColorStatus);
        btnOpenColorSetup = findViewById(R.id.btnOpenColorSetup);
        txtColorCountLabel = findViewById(R.id.txtColorCountLabel);
        txtThreshLabel = findViewById(R.id.txtThreshLabel);
        txtSpeedLabel = findViewById(R.id.txtSpeedLabel);
        txtColorHarmonyLabel = findViewById(R.id.txtColorHarmonyLabel);
        txtSelectedColorHex = findViewById(R.id.txtSelectedColorHex);
        txtHueVal = findViewById(R.id.txtHueVal);
        txtSatVal = findViewById(R.id.txtSatVal);
        txtValVal = findViewById(R.id.txtValVal);
        viewSelectedColorBox = findViewById(R.id.viewSelectedColorBox);
        seekColorCount = findViewById(R.id.seekColorCount);
        seekThresh = findViewById(R.id.seekThresh);
        seekSpeed = findViewById(R.id.seekSpeed);
        seekColorHarmony = findViewById(R.id.seekColorHarmony);
        seekHue = findViewById(R.id.seekHue);
        seekSat = findViewById(R.id.seekSat);
        seekVal = findViewById(R.id.seekVal);
        rgMode = findViewById(R.id.rgMode);
        rbColor = findViewById(R.id.rbColor);
        rbEdge = findViewById(R.id.rbEdge);
        rbThreshold = findViewById(R.id.rbThreshold);
        rgColorPickMode = findViewById(R.id.rgColorPickMode);
        rbPickManual = findViewById(R.id.rbPickManual);
        rbPickAuto = findViewById(R.id.rbPickAuto);
        rgAiStyle = findViewById(R.id.rgAiStyle);
        rbStyleOrig = findViewById(R.id.rbStyleOrig);
        rbStyleAnime = findViewById(R.id.rbStyleAnime);
        rbStyleSketch = findViewById(R.id.rbStyleSketch);
        rbStyleVivid = findViewById(R.id.rbStyleVivid);
        rbStyleWatercolor = findViewById(R.id.rbStyleWatercolor);
        rbStyleOil = findViewById(R.id.rbStyleOil);
        cbIgnoreWhite = findViewById(R.id.cbIgnoreWhite);
        cbDither = findViewById(R.id.cbDither);
        cbProgressiveDraw = findViewById(R.id.cbProgressiveDraw);
        cbLayerEnabled = findViewById(R.id.cbLayerEnabled);
        cbAiEnhance = findViewById(R.id.cbAiEnhance);
        cbAiRemoveBg = findViewById(R.id.cbAiRemoveBg);
        cbAiAutoRepair = findViewById(R.id.cbAiAutoRepair);
        layoutColorSwatches = findViewById(R.id.layoutColorSwatches);
        btnToggleAllColors = findViewById(R.id.btnToggleAllColors);
        btnAiAutoOptimize = findViewById(R.id.btnAiAutoOptimize);
        btnAiAssistant = findViewById(R.id.btnAiAssistant);
        btnPresetFast = findViewById(R.id.btnPresetFast);
        btnPresetBalanced = findViewById(R.id.btnPresetBalanced);
        btnPresetUltra = findViewById(R.id.btnPresetUltra);
        btnCustomPresets = findViewById(R.id.btnCustomPresets);
        btnGuide = findViewById(R.id.btnGuide);
        btnLoad = findViewById(R.id.btnLoad);
        btnPerm = findViewById(R.id.btnPerm);
        btnService = findViewById(R.id.btnService);
        btnTurnOff = findViewById(R.id.btnTurnOff);
        btnBringBack = findViewById(R.id.btnBringBack);

        pushUiToRepository();
        updateSliderLabels();

        if (DrawRepository.isAutoHsvBuilda()) rbPickAuto.setChecked(true);
        else rbPickManual.setChecked(true);
        refreshAutoColorStatusCard();

        rgColorPickMode.setOnCheckedChangeListener((g, id) -> {
            DrawRepository.setAutoHsvBuilda(id == R.id.rbPickAuto);
            AutoDrawService.syncMode();
            refreshAutoColorStatusCard();
            updateEstimatedTimeDisplay();
        });

        btnOpenColorSetup.setOnClickListener(v -> {
            if (!AutoDrawService.isRunning()) {
                Toast.makeText(this, "Hãy bật [3. Dịch vụ AutoDraw AI (Trợ năng)] trước để mở Setup Crosshair!", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                return;
            }
            DrawRepository.setAutoHsvBuilda(true);
            rbPickAuto.setChecked(true);
            AutoDrawService.openSetupFromActivity();
            Toast.makeText(this, "Đã mở Setup Chọn Màu trên màn hình! Hãy chuyển sang Builda để định vị.", Toast.LENGTH_LONG).show();
        });

        btnGuide.setOnClickListener(v -> openFullGuideDialog());
        btnAiAutoOptimize.setOnClickListener(v -> runAiAutoOptimize());
        btnAiAssistant.setOnClickListener(v -> openAiAssistantDialog());
        btnCustomPresets.setOnClickListener(v -> openCustomPresetsDialog());

        btnPresetFast.setOnClickListener(v -> applyQuickPreset(0, "⚡ Preset Nhanh siêu tốc: 16 màu, không nghỉ giữa nét, tắt vòng AI sửa lại!"));
        btnPresetBalanced.setOnClickListener(v -> applyQuickPreset(1, "⚖️ Đã áp dụng Preset Cân bằng (32 màu, nét 190)!"));
        btnPresetUltra.setOnClickListener(v -> applyQuickPreset(2, "💎 Đã áp dụng Preset Siêu nét (64 màu, Dithering)!"));

        btnComparePreview.setOnClickListener(v -> toggleBeforeAfterPreview());
        imgPreview.setOnClickListener(v -> openZoomPreviewDialog());

        cbAiEnhance.setOnCheckedChangeListener((b, c) -> { DrawRepository.setAiEnhance(c); if (!suppressReprocess) reprocessImage(); });
        cbAiRemoveBg.setOnCheckedChangeListener((b, c) -> { DrawRepository.setAiRemoveBg(c); if (!suppressReprocess) reprocessImage(); });
        cbAiAutoRepair.setOnCheckedChangeListener((b, c) -> { DrawRepository.setAiAutoRepair(c); AutoDrawService.syncMode(); });
        cbDither.setOnCheckedChangeListener((b, c) -> { DrawRepository.setDitherEnabled(c); if (!suppressReprocess) reprocessImage(); });
        cbProgressiveDraw.setOnCheckedChangeListener((b, c) -> { DrawRepository.setProgressiveDrawing(c); if (!suppressReprocess) reprocessImage(); });
        rgAiStyle.setOnCheckedChangeListener((g, id) -> { DrawRepository.setAiStyle(getSelectedAiStyle()); if (!suppressReprocess) reprocessImage(); });

        btnToggleAllColors.setOnClickListener(v -> {
            List<ColorLayer> layers = DrawRepository.getLayers();
            if (layers == null || layers.isEmpty()) return;
            boolean anyDisabled = false;
            for (ColorLayer l : layers) if (!l.enabled) { anyDisabled = true; break; }
            for (ColorLayer l : layers) l.enabled = anyDisabled;
            refreshSelectedColorDisplay();
            refreshSwatchesUi();
            refreshPreviewOnly();
            updateEstimatedTimeDisplay();
        });

        btnLoad.setOnClickListener(v -> pickImage());
        btnPerm.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } else {
                AutoDrawService.ensureOverlaysVisible();
                Toast.makeText(this, "Đã cấp quyền Overlay!", Toast.LENGTH_SHORT).show();
            }
        });
        btnService.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Nên bật thêm quyền Overlay để menu nổi ổn định nhất!", Toast.LENGTH_SHORT).show();
            }
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        btnTurnOff.setOnClickListener(v -> {
            boolean ok = AutoDrawService.turnOffAll();
            Toast.makeText(this, ok
                    ? "Đã tắt hết menu nổi & khung vẽ!"
                    : "Dịch vụ đang không chạy — không có menu nào để tắt.", Toast.LENGTH_LONG).show();
        });
        btnBringBack.setOnClickListener(v -> {
            boolean ok = AutoDrawService.bringBackAll();
            Toast.makeText(this, ok
                    ? "Đã bật lại menu nổi & khung vẽ."
                    : "Hãy bật Dịch vụ AutoDraw AI (Trợ năng) trước nhé.", Toast.LENGTH_LONG).show();
        });

        seekColorCount.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                DrawRepository.setColorCount(p + 2);
                txtColorCountLabel.setText("Số lượng màu tách (tối đa 128 màu / 800px): " + (p + 2) + " màu");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { if (!suppressReprocess) reprocessImage(); }
        });
        seekThresh.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                DrawRepository.setDetailLevel(p);
                txtThreshLabel.setText("Độ sắc nét / Chi tiết ảnh (lên tới 800px): " + p);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { if (!suppressReprocess) reprocessImage(); }
        });
        seekSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                long ms = Math.max(12L, p);
                DrawRepository.setStrokeDurationMs(ms);
                txtSpeedLabel.setText("Thời gian vẽ mỗi nét: " + ms + "ms");
                updateEstimatedTimeDisplay();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        seekColorHarmony.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                DrawRepository.setColorHarmonyStrength(p / 100f);
                txtColorHarmonyLabel.setText("Độ hài hòa màu sắc (Color Harmony): " + p + "%");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { if (!suppressReprocess) reprocessImage(); }
        });

        SeekBar.OnSeekBarChangeListener hsvListener = new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                if (updatingHsvUi || selectedLayer == null) return;
                selectedLayer.updateFromHsv(seekHue.getProgress(), seekSat.getProgress(), seekVal.getProgress());
                refreshSelectedColorDisplay();
                refreshSwatchesUi();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { refreshPreviewOnly(); }
        };
        seekHue.setOnSeekBarChangeListener(hsvListener);
        seekSat.setOnSeekBarChangeListener(hsvListener);
        seekVal.setOnSeekBarChangeListener(hsvListener);

        cbLayerEnabled.setOnCheckedChangeListener((b, isChecked) -> {
            if (updatingHsvUi || selectedLayer == null) return;
            selectedLayer.enabled = isChecked;
            refreshSwatchesUi();
            refreshPreviewOnly();
            updateEstimatedTimeDisplay();
        });
        rgMode.setOnCheckedChangeListener((g, id) -> {
            int m = rbColor.isChecked() ? ImageProcessor.MODE_COLOR : (rbEdge.isChecked() ? ImageProcessor.MODE_EDGE : ImageProcessor.MODE_THRESHOLD);
            DrawRepository.setDrawMode(m);
            if (!suppressReprocess) reprocessImage();
        });
        cbIgnoreWhite.setOnCheckedChangeListener((b, c) -> { DrawRepository.setIgnoreWhite(c); if (!suppressReprocess) reprocessImage(); });
    }

    private void refreshAutoColorStatusCard() {
        if (layoutAutoColorStatus == null || txtAutoColorCalibStatus == null) return;
        boolean auto = DrawRepository.isAutoHsvBuilda();
        layoutAutoColorStatus.setVisibility(auto ? View.VISIBLE : View.GONE);
        if (!auto) return;
        if (DrawRepository.isAllSlidersCalibrated()) {
            String modeTag = DrawRepository.getAutoColorTouchMode() == 0 ? "Vip V8 (1ms)" : "Chắc ăn (Vuốt nhẹ)";
            txtAutoColorCalibStatus.setText("✓ Đã định vị đủ Nút Màu & H-S-V (" + modeTag + " • trễ " + DrawRepository.getHsvWaitMs() + "ms)");
            txtAutoColorCalibStatus.setTextColor(Color.parseColor("#34D399"));
        } else if (DrawRepository.isColorCalibrated()) {
            txtAutoColorCalibStatus.setText("◐ Đã định vị một phần — mở Setup để hoàn tất đủ H, S, V.");
            txtAutoColorCalibStatus.setTextColor(Color.parseColor("#38BDF8"));
        } else {
            txtAutoColorCalibStatus.setText("⚠️ Chưa định vị H-S-V: Bấm nút bên dưới → [ĐỊNH VỊ NHANH 1→4] trên màn hình Builda.");
            txtAutoColorCalibStatus.setTextColor(Color.parseColor("#FBBF24"));
        }
    }

    private void applyQuickPreset(int preset, String toastMsg) {
        DrawRepository.applyPreset(preset);
        syncUiFromRepository();
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        if (originalBitmap != null) reprocessImage();
    }

    private void toggleBeforeAfterPreview() {
        if (originalBitmap == null || lastPreviewBitmap == null) return;
        showingOriginalCompare = !showingOriginalCompare;
        if (showingOriginalCompare) {
            imgPreview.setImageBitmap(originalBitmap);
            btnComparePreview.setText("🎨 Xem bản vẽ");
        } else {
            imgPreview.setImageBitmap(lastPreviewBitmap);
            btnComparePreview.setText("👁 Ảnh gốc");
        }
    }

    private void openZoomPreviewDialog() {
        if (originalBitmap == null && lastPreviewBitmap == null) {
            Toast.makeText(this, "Hãy chọn ảnh trước để phóng to xem chi tiết!", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#090E1A"));
        root.setPadding(16, 16, 16, 16);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);

        final boolean[] showOrig = {showingOriginalCompare};
        final int[] zoomLevel = {1};

        Button btnSwap = new Button(this);
        btnSwap.setText(showOrig[0] ? "Đang xem: Ảnh gốc" : "Đang xem: Tách màu v22");
        btnSwap.setTextSize(11f);
        btnSwap.setAllCaps(false);

        Button btnZoom = new Button(this);
        btnZoom.setText("Phóng: 1x");
        btnZoom.setTextSize(11f);
        btnZoom.setAllCaps(false);

        bar.addView(btnSwap, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f));
        bar.addView(btnZoom, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));
        root.addView(bar);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        ScrollView sv = new ScrollView(this);
        ImageView zoomImg = new ImageView(this);
        zoomImg.setAdjustViewBounds(true);
        zoomImg.setScaleType(ImageView.ScaleType.FIT_CENTER);

        int baseW = Math.round(getResources().getDisplayMetrics().widthPixels * 0.84f);
        int baseH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f);
        zoomImg.setLayoutParams(new FrameLayout.LayoutParams(baseW, baseH));
        zoomImg.setImageBitmap(showOrig[0] ? originalBitmap : (lastPreviewBitmap != null ? lastPreviewBitmap : originalBitmap));

        sv.addView(zoomImg);
        hsv.addView(sv);
        root.addView(hsv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, baseH));

        btnSwap.setOnClickListener(v -> {
            if (originalBitmap == null || lastPreviewBitmap == null) return;
            showOrig[0] = !showOrig[0];
            zoomImg.setImageBitmap(showOrig[0] ? originalBitmap : lastPreviewBitmap);
            btnSwap.setText(showOrig[0] ? "Đang xem: Ảnh gốc" : "Đang xem: Tách màu v22");
        });

        btnZoom.setOnClickListener(v -> {
            zoomLevel[0] = (zoomLevel[0] == 1) ? 2 : (zoomLevel[0] == 2 ? 3 : 1);
            btnZoom.setText("Phóng: " + zoomLevel[0] + "x");
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) zoomImg.getLayoutParams();
            lp.width = baseW * zoomLevel[0];
            lp.height = baseH * zoomLevel[0];
            zoomImg.setLayoutParams(lp);
        });

        new AlertDialog.Builder(this)
                .setTitle("🔍 So sánh & Phóng to chi tiết")
                .setView(root)
                .setPositiveButton("Đóng", null)
                .show();
    }

    private void openCustomPresetsDialog() {
        SharedPreferences prefs = getSharedPreferences("myautodraw_presets_v22", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(30, 20, 30, 12);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText etName = new EditText(this);
        etName.setHint("Tên preset (vd: Anime 48 màu)");
        etName.setTextSize(13f);
        Button btnSave = new Button(this);
        btnSave.setText("💾 Lưu");
        btnSave.setTextSize(12f);
        addRow.addView(etName, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        addRow.addView(btnSave);
        root.addView(addRow);

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 460));

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("💾 Hồ sơ Preset cá nhân (v22)")
                .setView(root)
                .setNegativeButton("Đóng", null)
                .create();

        Runnable reloadList = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                JSONArray arr;
                try {
                    arr = new JSONArray(prefs.getString("presets_json", "[]"));
                } catch (Exception e) {
                    arr = new JSONArray();
                }
                if (arr.length() == 0) {
                    TextView empty = new TextView(MainActivity.this);
                    empty.setText("Chưa có preset đã lưu. Nhập tên rồi bấm [💾 Lưu] để lưu cấu hình hiện tại.");
                    empty.setPadding(4, 16, 4, 8);
                    empty.setTextSize(12f);
                    listBox.addView(empty);
                    return;
                }
                final JSONArray finalArr = arr;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    final int idx = i;
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, 8, 0, 8);
                    TextView tv = new TextView(MainActivity.this);
                    tv.setText(obj.optString("name", "Preset " + (i + 1)) + "\n"
                            + obj.optInt("colorCount", 32) + " màu • nét " + obj.optInt("detailLevel", 190)
                            + " • " + obj.optLong("strokeDurationMs", 26L) + "ms");
                    tv.setTextSize(12f);
                    Button bLoad = new Button(MainActivity.this);
                    bLoad.setText("Áp dụng");
                    bLoad.setTextSize(11f);
                    bLoad.setAllCaps(false);
                    Button bDel = new Button(MainActivity.this);
                    bDel.setText("Xóa");
                    bDel.setTextSize(11f);
                    bDel.setAllCaps(false);

                    bLoad.setOnClickListener(v -> {
                        applyPresetJson(obj);
                        dlg.dismiss();
                    });
                    bDel.setOnClickListener(v -> {
                        JSONArray next = new JSONArray();
                        for (int j = 0; j < finalArr.length(); j++) {
                            if (j != idx) next.put(finalArr.opt(j));
                        }
                        prefs.edit().putString("presets_json", next.toString()).apply();
                        run();
                    });

                    row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(bLoad);
                    row.addView(bDel);
                    listBox.addView(row);
                }
            }
        };

        btnSave.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty()) name = "Preset " + DrawRepository.getColorCount() + "m";
            try {
                JSONArray arr = new JSONArray(prefs.getString("presets_json", "[]"));
                JSONObject item = new JSONObject();
                item.put("name", name);
                item.put("drawMode", DrawRepository.getDrawMode());
                item.put("colorCount", DrawRepository.getColorCount());
                item.put("detailLevel", DrawRepository.getDetailLevel());
                item.put("strokeDurationMs", DrawRepository.getStrokeDurationMs());
                item.put("ignoreWhite", DrawRepository.isIgnoreWhite());
                item.put("aiRemoveBg", DrawRepository.isAiRemoveBg());
                item.put("aiEnhance", DrawRepository.isAiEnhance());
                item.put("aiAutoRepair", DrawRepository.isAiAutoRepair());
                item.put("aiStyle", DrawRepository.getAiStyle());
                item.put("ditherEnabled", DrawRepository.isDitherEnabled());
                item.put("progressiveDrawing", DrawRepository.isProgressiveDrawing());
                item.put("colorHarmonyStrength", (double) DrawRepository.getColorHarmonyStrength());
                item.put("autoHsvBuilda", DrawRepository.isAutoHsvBuilda());
                arr.put(item);
                prefs.edit().putString("presets_json", arr.toString()).apply();
                etName.setText("");
                Toast.makeText(this, "Đã lưu preset \"" + name + "\"!", Toast.LENGTH_SHORT).show();
                reloadList.run();
            } catch (Exception e) {
                Toast.makeText(this, "Lỗi lưu preset: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        reloadList.run();
        dlg.show();
    }

    private void applyPresetJson(JSONObject obj) {
        DrawRepository.setDrawMode(obj.optInt("drawMode", ImageProcessor.MODE_COLOR));
        DrawRepository.setColorCount(obj.optInt("colorCount", 32));
        DrawRepository.setDetailLevel(obj.optInt("detailLevel", 190));
        DrawRepository.setStrokeDurationMs(obj.optLong("strokeDurationMs", 26L));
        DrawRepository.setIgnoreWhite(obj.optBoolean("ignoreWhite", false));
        DrawRepository.setAiRemoveBg(obj.optBoolean("aiRemoveBg", false));
        DrawRepository.setAiEnhance(obj.optBoolean("aiEnhance", true));
        DrawRepository.setAiAutoRepair(obj.optBoolean("aiAutoRepair", true));
        DrawRepository.setAiStyle(obj.optInt("aiStyle", AiImageEngine.STYLE_ORIGINAL));
        DrawRepository.setDitherEnabled(obj.optBoolean("ditherEnabled", false));
        DrawRepository.setProgressiveDrawing(obj.optBoolean("progressiveDrawing", true));
        DrawRepository.setColorHarmonyStrength((float) obj.optDouble("colorHarmonyStrength", 0.0));
        DrawRepository.setAutoHsvBuilda(obj.optBoolean("autoHsvBuilda", false));
        syncUiFromRepository();
        AutoDrawService.syncMode();
        Toast.makeText(this, "Đã tải preset \"" + obj.optString("name", "") + "\"!", Toast.LENGTH_SHORT).show();
        if (originalBitmap != null) reprocessImage();
    }

    private void pushUiToRepository() {
        int m = rbColor.isChecked() ? ImageProcessor.MODE_COLOR : (rbEdge.isChecked() ? ImageProcessor.MODE_EDGE : ImageProcessor.MODE_THRESHOLD);
        DrawRepository.setDrawMode(m);
        DrawRepository.setColorCount(seekColorCount.getProgress() + 2);
        DrawRepository.setDetailLevel(seekThresh.getProgress());
        DrawRepository.setStrokeDurationMs(Math.max(12L, seekSpeed.getProgress()));
        DrawRepository.setColorHarmonyStrength(seekColorHarmony.getProgress() / 100f);
        DrawRepository.setIgnoreWhite(cbIgnoreWhite.isChecked());
        DrawRepository.setDitherEnabled(cbDither.isChecked());
        DrawRepository.setProgressiveDrawing(cbProgressiveDraw.isChecked());
        DrawRepository.setAiEnhance(cbAiEnhance.isChecked());
        DrawRepository.setAiRemoveBg(cbAiRemoveBg.isChecked());
        DrawRepository.setAiAutoRepair(cbAiAutoRepair.isChecked());
        DrawRepository.setAiStyle(getSelectedAiStyle());
    }

    private void syncUiFromRepository() {
        suppressReprocess = true;
        int m = DrawRepository.getDrawMode();
        if (m == ImageProcessor.MODE_EDGE) rbEdge.setChecked(true);
        else if (m == ImageProcessor.MODE_THRESHOLD) rbThreshold.setChecked(true);
        else rbColor.setChecked(true);
        seekColorCount.setProgress(Math.max(0, Math.min(seekColorCount.getMax(), DrawRepository.getColorCount() - 2)));
        seekThresh.setProgress(Math.max(0, Math.min(seekThresh.getMax(), DrawRepository.getDetailLevel())));
        seekSpeed.setProgress(Math.max(12, Math.min(seekSpeed.getMax(), (int) DrawRepository.getStrokeDurationMs())));
        seekColorHarmony.setProgress(Math.max(0, Math.min(100, Math.round(DrawRepository.getColorHarmonyStrength() * 100f))));
        cbIgnoreWhite.setChecked(DrawRepository.isIgnoreWhite());
        cbDither.setChecked(DrawRepository.isDitherEnabled());
        cbProgressiveDraw.setChecked(DrawRepository.isProgressiveDrawing());
        cbAiEnhance.setChecked(DrawRepository.isAiEnhance());
        cbAiRemoveBg.setChecked(DrawRepository.isAiRemoveBg());
        cbAiAutoRepair.setChecked(DrawRepository.isAiAutoRepair());
        if (DrawRepository.isAutoHsvBuilda()) rbPickAuto.setChecked(true);
        else rbPickManual.setChecked(true);
        int st = DrawRepository.getAiStyle();
        if (st == AiImageEngine.STYLE_ANIME) rbStyleAnime.setChecked(true);
        else if (st == AiImageEngine.STYLE_SKETCH) rbStyleSketch.setChecked(true);
        else if (st == AiImageEngine.STYLE_VIVID) rbStyleVivid.setChecked(true);
        else if (st == AiImageEngine.STYLE_WATERCOLOR) rbStyleWatercolor.setChecked(true);
        else if (st == AiImageEngine.STYLE_OIL) rbStyleOil.setChecked(true);
        else rbStyleOrig.setChecked(true);
        updateSliderLabels();
        refreshAutoColorStatusCard();
        suppressReprocess = false;
    }

    private void updateSliderLabels() {
        txtColorCountLabel.setText("Số lượng màu tách (tối đa 128 màu / 800px): " + (seekColorCount.getProgress() + 2) + " màu");
        txtThreshLabel.setText("Độ sắc nét / Chi tiết ảnh (lên tới 800px): " + seekThresh.getProgress());
        txtSpeedLabel.setText("Thời gian vẽ mỗi nét: " + Math.max(12L, seekSpeed.getProgress()) + "ms");
        txtColorHarmonyLabel.setText("Độ hài hòa màu sắc (Color Harmony): " + seekColorHarmony.getProgress() + "%");
    }

    private int getSelectedAiStyle() {
        if (rbStyleAnime.isChecked()) return AiImageEngine.STYLE_ANIME;
        if (rbStyleSketch.isChecked()) return AiImageEngine.STYLE_SKETCH;
        if (rbStyleVivid.isChecked()) return AiImageEngine.STYLE_VIVID;
        if (rbStyleWatercolor.isChecked()) return AiImageEngine.STYLE_WATERCOLOR;
        if (rbStyleOil.isChecked()) return AiImageEngine.STYLE_OIL;
        return AiImageEngine.STYLE_ORIGINAL;
    }

    private void runAiAutoOptimize() {
        final Bitmap src = originalBitmap;
        if (src == null) {
            Toast.makeText(this, "Hãy chọn ảnh trước khi chạy AI Tự tối ưu!", Toast.LENGTH_SHORT).show();
            return;
        }
        AiImageEngine.AiReport r = lastAiReport != null ? lastAiReport : AiImageEngine.analyze(src);
        lastAiReport = r;
        suppressReprocess = true;
        rbColor.setChecked(true);
        seekColorCount.setProgress(Math.max(0, Math.min(seekColorCount.getMax(), r.recommendedColors - 2)));
        seekThresh.setProgress(Math.max(0, Math.min(seekThresh.getMax(), r.recommendedDetail)));
        seekSpeed.setProgress((int) Math.max(12L, Math.min(100L, r.recommendedSpeedMs)));
        cbIgnoreWhite.setChecked(r.recommendedIgnoreWhite);
        cbAiRemoveBg.setChecked(r.recommendedAiRemoveBg);
        cbAiEnhance.setChecked(true);
        cbAiAutoRepair.setChecked(true);
        cbProgressiveDraw.setChecked(true);
        cbDither.setChecked(r.recommendedStyle == AiImageEngine.STYLE_WATERCOLOR);
        if (r.recommendedStyle == AiImageEngine.STYLE_ANIME) rbStyleAnime.setChecked(true);
        else if (r.recommendedStyle == AiImageEngine.STYLE_SKETCH) rbStyleSketch.setChecked(true);
        else if (r.recommendedStyle == AiImageEngine.STYLE_VIVID) rbStyleVivid.setChecked(true);
        else if (r.recommendedStyle == AiImageEngine.STYLE_WATERCOLOR) rbStyleWatercolor.setChecked(true);
        else if (r.recommendedStyle == AiImageEngine.STYLE_OIL) rbStyleOil.setChecked(true);
        else rbStyleOrig.setChecked(true);
        pushUiToRepository();
        updateSliderLabels();
        suppressReprocess = false;

        txtAiReport.setText("✨ Đã áp dụng AI v22: " + r.summary);
        Toast.makeText(this, "AI v22 Ultra đã tự tối ưu độ nét, màu sắc & tốc độ vẽ!", Toast.LENGTH_SHORT).show();
        reprocessImage();
    }

    private void openFullGuideDialog() {
        String nl = String.valueOf((char) 10);
        String guide =
            "🎨 GIỚI THIỆU MYAUTODRAW PRO v22 AI ULTRA" + nl
            + "Ứng dụng mã nguồn mở (by @ellenjoe023) giúp tự động vẽ tranh siêu nét trực tiếp lên Builda bằng Trợ năng + Lớp phủ nổi + AI trên máy." + nl + nl
            + "🎯 ĐỊNH VỊ CHỌN MÀU TỰ ĐỘNG CROSSHAIR (NÂNG CẤP VIP V8):" + nl
            + "• Bật [Tự động (Crosshair)] → bấm [⚙ Định vị] → [ĐỊNH VỊ NHANH TỪNG BƯỚC (1 → 4)]." + nl
            + "• Tâm ngắm rời hoàn toàn — kéo tự do tới mọi góc màn hình (không bị bảng nút che nút Bút hay rìa trái!):" + nl
            + "  1. Nút MỞ BẢNG MÀU (vòng tròn cầu vồng trên Builda, khi bảng màu đang ĐÓNG)." + nl
            + "  2. Bấm [🪄 Mở bảng màu] ngay trên thanh nổi rồi ngắm Đầu TRÁI (0) → Đầu PHẢI (360) thanh H." + nl
            + "  3. Thanh S: tâm tự nhảy song song bên dưới → căn Trái (0) & Phải (100)." + nl
            + "  4. Thanh V: tâm tự nhảy đều khoảng cách → căn Trái (0) & Phải (100)." + nl
            + "  5. (Tùy chọn) Nút BÚT VẼ nếu không muốn bấm lại Nút Bảng Màu để đóng." + nl
            + "• Click tĩnh 1ms chuẩn Vip V8 + tự động retry khi hệ thống bận, bỏ qua thanh trùng màu!" + nl + nl
            + "🚀 NÂNG CẤP NỔI BẬT KHÁC TRÊN v22 ULTRA:" + nl
            + "1. Siêu bảng 128 màu & Lưới 800px đa luồng cho ảnh HD/4K/8K." + nl
            + "2. AI Khử mờ đa tầng bảo toàn biên + 2 phong cách mới: Màu nước & Sơn dầu." + nl
            + "3. Floyd-Steinberg Dithering, Color Harmony & Vẽ lũy tiến." + nl
            + "4. AI Tự quét & vẽ sửa đa vòng (tối đa 3 vòng, Android 11+)." + nl
            + "5. Preset nhanh, Hồ sơ cá nhân, Tạm dừng ▶/⏸, % ETA & hậu kiểm 6 lựa chọn." + nl + nl
            + "📱 THIẾT BỊ HỖ TRỢ & LƯU Ý:" + nl
            + "• Hỗ trợ Android 7.0 – Android 15 (tính năng AI tự chụp sửa vùng lỗi từ Android 11+)." + nl
            + "• Android 13–15 bị mờ công tắc Trợ năng: Thông tin ứng dụng → dấu 3 chấm (⋮) → Cho phép cài đặt bị hạn chế." + nl
            + "• Xiaomi / HyperOS: bật thêm quyền [Hiển thị cửa sổ pop-up khi chạy trong nền].";

        TextView tv = new TextView(this);
        tv.setText(guide);
        tv.setTextSize(12.5f);
        tv.setPadding(40, 26, 40, 26);
        tv.setLineSpacing(4f, 1.05f);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("📖 Hướng dẫn & Giới thiệu v22 AI Ultra")
                .setView(sv)
                .setPositiveButton("Đã hiểu", null)
                .show();
    }

    private void openAiAssistantDialog() {
        SharedPreferences prefs = getSharedPreferences("myautodraw_ai_v22", MODE_PRIVATE);
        String savedKey = prefs.getString("gemini_api_key", "");
        if (savedKey.isEmpty()) {
            savedKey = getSharedPreferences("myautodraw_ai_v21", MODE_PRIVATE).getString("gemini_api_key", "");
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(36, 24, 36, 12);

        TextView tvAnalysis = new TextView(this);
        tvAnalysis.setTextSize(12f);
        AiImageEngine.AiReport rep = lastAiReport != null ? lastAiReport : AiImageEngine.analyze(originalBitmap);
        lastAiReport = rep;
        tvAnalysis.setText(rep.detailedAdvice);
        box.addView(tvAnalysis);

        EditText etPrompt = new EditText(this);
        etPrompt.setHint("Hỏi AI (vd: Cách định vị màu Builda? Cỡ bút mấy px?)");
        etPrompt.setTextSize(13f);
        box.addView(etPrompt);

        EditText etKey = new EditText(this);
        etKey.setHint("Gemini API Key (Tùy chọn — bỏ trống vẫn dùng AI Offline)");
        etKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etKey.setText(savedKey);
        etKey.setTextSize(12f);
        box.addView(etKey);

        TextView tvReply = new TextView(this);
        tvReply.setPadding(0, 12, 0, 6);
        tvReply.setTextSize(12f);
        tvReply.setText("Mẹo: Nhập câu hỏi rồi bấm [Hỏi AI] để nhận tư vấn v22 ngay.");
        box.addView(tvReply);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("🤖 Trợ lý AI v22 Ultra (Offline & Gemini)")
                .setView(scroll)
                .setPositiveButton("Hỏi AI", null)
                .setNeutralButton("✨ Áp dụng AI", (d, w) -> runAiAutoOptimize())
                .setNegativeButton("Đóng", null)
                .create();

        dlg.setOnShowListener(di -> {
            Button btnAsk = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            btnAsk.setOnClickListener(v -> {
                String key = etKey.getText().toString().trim();
                String q = etPrompt.getText().toString().trim();
                prefs.edit().putString("gemini_api_key", key).apply();
                tvReply.setText(key.isEmpty() ? "Đang phân tích bằng AI Offline v22..." : "Đang hỏi Gemini AI Vision...");
                btnAsk.setEnabled(false);
                final Bitmap bmp = originalBitmap;
                final AiImageEngine.AiReport rSnapshot = lastAiReport;
                aiNetExecutor.execute(() -> {
                    String ans = AiCloudAdvisor.askGemini(key, bmp, q, rSnapshot);
                    runOnUiThread(() -> {
                        tvReply.setText(ans);
                        btnAsk.setEnabled(true);
                    });
                });
            });
        });
        dlg.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        AutoDrawService.ensureOverlaysVisible();
        if (DrawRepository.consumeAiConfigUpdated()) {
            syncUiFromRepository();
            refreshPreviewOnly();
            updateEstimatedTimeDisplay();
        }
        if (DrawRepository.isAutoHsvBuilda()) rbPickAuto.setChecked(true);
        else rbPickManual.setChecked(true);
        refreshAutoColorStatusCard();

        boolean overlayOk = Settings.canDrawOverlays(this);
        String expected = getPackageName() + "/" + AutoDrawService.class.getCanonicalName();
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean settingEnabled = !TextUtils.isEmpty(enabled) && (enabled.contains(expected) || enabled.contains(getPackageName() + "/.AutoDrawService"));
        boolean running = AutoDrawService.isRunning();
        btnPerm.setText(overlayOk ? "2. Quyền Overlay: ĐÃ BẬT ✓" : "2. Cấp quyền hiển thị nổi (Overlay)");
        if (running) {
            btnService.setText("3. Dịch vụ AutoDraw AI: ĐANG CHẠY ✓");
        } else if (settingEnabled) {
            btnService.setText("3. Bị hệ thống ngắt nền — Bấm để bật lại");
        } else {
            btnService.setText("3. Bật dịch vụ AutoDraw AI (Trợ năng)");
        }
    }

    /** Mở trình chọn ảnh từ thư viện (API chuẩn Android, không cần AndroidX). */
    private void pickImage() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "Không mở được trình chọn ảnh: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_IMAGE) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        loadBitmapFromUri(data.getData());
    }

    private void loadBitmapFromUri(Uri uri) {
        if (uri == null) return;
        final int gen = taskGen.incrementAndGet();
        progressProcessing.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream is1 = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(is1, null, bounds);
                }
                if (gen != taskGen.get() || bounds.outWidth <= 0 || bounds.outHeight <= 0) return;
                int sample = 1;
                while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > 2048) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bmp;
                try (InputStream is2 = getContentResolver().openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(is2, null, opts);
                }
                if (bmp != null && gen == taskGen.get()) {
                    originalBitmap = bmp;
                    DrawRepository.setSourceBitmap(bmp);
                    AiImageEngine.AiReport rep = AiImageEngine.analyze(bmp);
                    lastAiReport = rep;
                    runOnUiThread(() -> {
                        if (imgBackground != null) imgBackground.setImageBitmap(bmp);
                        txtAiReport.setText("✨ " + rep.summary + " (Bấm [AI Tự tối ưu] để áp dụng)");
                        reprocessImage();
                    });
                } else {
                    runOnUiThread(() -> progressProcessing.setVisibility(View.GONE));
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressProcessing.setVisibility(View.GONE);
                    Toast.makeText(this, "Lỗi đọc ảnh: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void reprocessImage() {
        final Bitmap src = originalBitmap;
        if (src == null) return;
        final int gen = taskGen.incrementAndGet();
        final int mode = rbColor.isChecked() ? ImageProcessor.MODE_COLOR : (rbEdge.isChecked() ? ImageProcessor.MODE_EDGE : ImageProcessor.MODE_THRESHOLD);
        final int thresh = seekThresh.getProgress();
        final int colors = seekColorCount.getProgress() + 2;
        final boolean ignoreW = cbIgnoreWhite.isChecked();
        final boolean dither = cbDither.isChecked();
        final boolean progressive = cbProgressiveDraw.isChecked();
        final float harmony = seekColorHarmony.getProgress() / 100f;
        final boolean aiRmBg = cbAiRemoveBg.isChecked();
        final boolean aiEnh = cbAiEnhance.isChecked();
        final int aiStyle = getSelectedAiStyle();
        final float bleed = DrawRepository.getBleedExtra();
        showingOriginalCompare = false;
        progressProcessing.setVisibility(View.VISIBLE);
        txtInfo.setText("AI v22 Ultra đang khử mờ đa tầng, tách " + colors + " màu & dựng lưới siêu nét 800px...");
        executor.execute(() -> {
            if (gen != taskGen.get()) return;
            ImageProcessor.ProcessResult res = ImageProcessor.process(
                    src, mode, thresh, colors, ignoreW, aiRmBg, aiEnh, aiStyle, bleed, dither, progressive, harmony);
            if (gen != taskGen.get()) return;
            DrawRepository.setLayers(res.layers, (float) src.getWidth() / src.getHeight(), res.gridW, res.gridH, res.referenceBitmap);
            runOnUiThread(() -> {
                if (gen != taskGen.get()) return;
                progressProcessing.setVisibility(View.GONE);
                lastPreviewBitmap = res.previewBitmap;
                imgPreview.setImageBitmap(res.previewBitmap);
                btnComparePreview.setVisibility(View.VISIBLE);
                btnComparePreview.setText("👁 Ảnh gốc");
                selectedLayer = res.layers.isEmpty() ? null : res.layers.get(0);
                refreshSelectedColorDisplay();
                refreshSwatchesUi();
                updateEstimatedTimeDisplay();
                txtInfo.setText("Sẵn sàng (" + res.gridW + "×" + res.gridH + "px): " + res.layers.size() + " màu | " + res.totalStrokes + " nét (" + res.totalPoints + " điểm).");
            });
        });
    }

    private void updateEstimatedTimeDisplay() {
        if (txtEstimatedTime == null) return;
        List<ColorLayer> enabled = DrawRepository.getEnabledLayers();
        if (enabled == null || enabled.isEmpty()) {
            txtEstimatedTime.setText("⏱ Ước tính thời gian vẽ: —");
            return;
        }
        int strokes = 0;
        for (ColorLayer l : enabled) if (l.strokes != null) strokes += l.strokes.size();
        long estMs = DrawRepository.estimateTotalDrawTimeMs();
        long totalSec = Math.max(1L, estMs / 1000L);
        String formatted;
        if (totalSec < 60) formatted = totalSec + "s";
        else if (totalSec < 3600) formatted = (totalSec / 60) + "m " + (totalSec % 60) + "s";
        else formatted = (totalSec / 3600) + "h " + ((totalSec % 3600) / 60) + "m";
        txtEstimatedTime.setText("⏱ Ước tính vẽ: ~" + formatted + " (" + enabled.size() + " màu / " + strokes + " nét)");
    }

    private void refreshPreviewOnly() {
        List<ColorLayer> layers = DrawRepository.getLayers();
        if (layers != null && !layers.isEmpty()) {
            Bitmap prev = ImageProcessor.renderPreview(layers, DrawRepository.getGridW(), DrawRepository.getGridH());
            lastPreviewBitmap = prev;
            if (!showingOriginalCompare) imgPreview.setImageBitmap(prev);
        }
    }

    private void refreshSelectedColorDisplay() {
        updatingHsvUi = true;
        if (selectedLayer != null) {
            viewSelectedColorBox.setBackgroundColor(selectedLayer.color);
            txtSelectedColorHex.setText("Màu chọn: " + selectedLayer.getHexString() + " (" + selectedLayer.strokes.size() + " nét)");
            seekHue.setProgress(selectedLayer.hue);
            seekSat.setProgress(selectedLayer.saturation);
            seekVal.setProgress(selectedLayer.value);
            txtHueVal.setText(String.valueOf(selectedLayer.hue));
            txtSatVal.setText(String.valueOf(selectedLayer.saturation));
            txtValVal.setText(String.valueOf(selectedLayer.value));
            cbLayerEnabled.setChecked(selectedLayer.enabled);
        }
        updatingHsvUi = false;
    }

    private void refreshSwatchesUi() {
        layoutColorSwatches.removeAllViews();
        List<ColorLayer> layers = DrawRepository.getLayers();
        if (layers == null) return;
        final String nl = String.valueOf((char) 10);
        for (int i = 0; i < layers.size(); i++) {
            final ColorLayer layer = layers.get(i);
            TextView sw = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(96, 76);
            lp.setMargins(0, 0, 10, 0);
            sw.setLayoutParams(lp);
            sw.setGravity(android.view.Gravity.CENTER);
            sw.setTextSize(10f);
            sw.setText(layer.enabled ? ("#" + (i + 1) + nl + "✓") : ("#" + (i + 1) + nl + "Tắt"));
            int br = (Color.red(layer.color) * 299 + Color.green(layer.color) * 587 + Color.blue(layer.color) * 114) / 1000;
            sw.setTextColor(br > 130 ? Color.BLACK : Color.WHITE);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(layer.color);
            bg.setCornerRadius(12f);
            bg.setStroke(layer == selectedLayer ? 6 : 2, Color.parseColor(layer == selectedLayer ? "#38BDF8" : "#475569"));
            sw.setBackground(bg);
            sw.setAlpha(layer.enabled ? 1.0f : 0.35f);
            sw.setOnClickListener(v -> { selectedLayer = layer; refreshSelectedColorDisplay(); refreshSwatchesUi(); });
            sw.setOnLongClickListener(v -> {
                layer.enabled = !layer.enabled;
                if (selectedLayer == layer) refreshSelectedColorDisplay();
                refreshSwatchesUi(); refreshPreviewOnly(); updateEstimatedTimeDisplay();
                return true;
            });
            layoutColorSwatches.addView(sw);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        taskGen.incrementAndGet();
        executor.shutdownNow();
        aiNetExecutor.shutdownNow();
    }
}
