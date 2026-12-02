package com.myautodraw;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.CompoundButton;

/**
 * v26: hiệu ứng giao diện nhẹ, không làm chậm luồng vẽ.
 * - pressable: nút co nhẹ khi chạm, bật lại có nảy (không chặn onClick).
 * - enter: panel trượt + hiện mờ dần khi xuất hiện.
 * Mọi animation chạy trên UI thread bằng ViewPropertyAnimator (GPU-friendly).
 */
final class UiFx {
    private static final long PRESS_MS = 110L;
    private static final long RELEASE_MS = 190L;
    private static final long ENTER_MS = 260L;

    private UiFx() {}

    /** Gắn hiệu ứng nhấn cho mọi Button thuần (bỏ qua CheckBox/RadioButton). */
    static void applyToTree(View root) {
        if (root == null) return;
        if (root instanceof Button && !(root instanceof CompoundButton)) pressable(root);
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) applyToTree(g.getChildAt(i));
        }
    }

    static void pressable(final View v) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.9f)
                        .setDuration(PRESS_MS).setInterpolator(new DecelerateInterpolator()).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(RELEASE_MS).setInterpolator(new OvershootInterpolator(1.4f)).start();
                    break;
                default:
                    break;
            }
            return false; // để onClick vẫn chạy bình thường
        });
    }

    static void enter(View v) {
        if (v == null) return;
        float dy = 14f * v.getResources().getDisplayMetrics().density;
        v.setAlpha(0f);
        v.setTranslationY(dy);
        v.animate().alpha(1f).translationY(0f)
            .setDuration(ENTER_MS).setInterpolator(new DecelerateInterpolator()).start();
    }
}
