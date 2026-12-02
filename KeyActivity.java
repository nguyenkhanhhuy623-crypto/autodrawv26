package com.myautodraw;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/** Màn hình nhập key — hiện trước khi vào công cụ. */
public class KeyActivity extends Activity {

    static final String VALID_KEY = "khanhhuy";
    private static final String PREFS = "autodraw_auth";
    private static final String KEY_UNLOCKED = "unlocked";

    private EditText etKey;
    private TextView txtKeyStatus;
    private Button btnUnlock;

    /** Đã kích hoạt key trên máy này chưa. */
    public static boolean isUnlocked(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return sp.getBoolean(KEY_UNLOCKED, false);
        } catch (Exception e) {
            return false;
        }
    }

    private static void saveUnlocked(Context ctx) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_UNLOCKED, true).apply();
        } catch (Exception ignored) { }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isUnlocked(this)) {
            openMain();
            return;
        }
        setContentView(R.layout.activity_key);
        etKey = findViewById(R.id.etKey);
        txtKeyStatus = findViewById(R.id.txtKeyStatus);
        btnUnlock = findViewById(R.id.btnUnlock);

        btnUnlock.setOnClickListener(v -> tryUnlock());
        etKey.setOnEditorActionListener((tv, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                tryUnlock();
                return true;
            }
            return false;
        });
    }

    private void tryUnlock() {
        String input = etKey.getText() == null ? "" : etKey.getText().toString().trim();
        if (TextUtils.isEmpty(input)) {
            showError("Vui lòng nhập key.");
            return;
        }
        if (!VALID_KEY.equals(input)) {
            showError("Key không đúng. Vui lòng thử lại.");
            return;
        }
        saveUnlocked(this);
        txtKeyStatus.setVisibility(View.GONE);
        Toast.makeText(this, "✅ Kích hoạt thành công!", Toast.LENGTH_SHORT).show();
        openMain();
    }

    private void showError(String msg) {
        txtKeyStatus.setText("⚠ " + msg);
        txtKeyStatus.setVisibility(View.VISIBLE);
        etKey.setSelection(etKey.getText() == null ? 0 : etKey.getText().length());
    }

    private void openMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
