package com.myautodraw;
import android.graphics.Color;
import android.graphics.PointF;
import java.util.ArrayList;
import java.util.List;

public class ColorLayer implements Cloneable {
    // === Existing fields ===
    public int color;
    public int hue;
    public int saturation;
    public int value;
    public boolean enabled = true;
    public List<List<PointF>> strokes = new ArrayList<>();
    public int pointCount = 0;

    // === v22 AI Ultra fields ===
    /** Priority for progressive drawing (background layers first, detail last). */
    public int priority = 0;

    /** Weight used for color harmony blending (0.0 – 1.0+). */
    public float blendWeight = 1.0f;

    /** Estimated draw time in milliseconds for time-estimation features. */
    public long estimatedDrawTimeMs = 0;

    /** Whether Floyd–Steinberg style dithering is applied to this layer. */
    public boolean ditherEnabled = false;

    // === Constructors ===
    public ColorLayer(int color) { setColor(color); }

    // === Existing methods ===
    public void setColor(int newColor) {
        this.color = newColor;
        float[] hsv = new float[3];
        Color.colorToHSV(newColor, hsv);
        this.hue = Math.round(hsv[0]);
        this.saturation = Math.round(hsv[1] * 100f);
        this.value = Math.round(hsv[2] * 100f);
    }

    public void updateFromHsv(int h, int s, int v) {
        this.hue = Math.max(0, Math.min(360, h));
        this.saturation = Math.max(0, Math.min(100, s));
        this.value = Math.max(0, Math.min(100, v));
        this.color = Color.HSVToColor(new float[]{(float) this.hue, this.saturation / 100f, this.value / 100f});
    }

    public String getHexString() { return String.format("#%06X", (0xFFFFFF & color)); }

    // === v22 AI Ultra methods ===

    /**
     * Returns a human-readable HSV string in the format "H:xxx S:xxx V:xxx".
     */
    public String getHsvString() {
        return "H:" + hue + " S:" + saturation + " V:" + value;
    }

    /**
     * Estimates the visual complexity of this layer based on stroke count and
     * total point count.
     */
    public float estimateComplexity() {
        return strokes.size() * 1.0f + pointCount * 0.1f;
    }

    /**
     * Returns a deep copy of this ColorLayer.
     */
    @Override
    public ColorLayer clone() {
        ColorLayer copy = new ColorLayer(this.color);
        copy.hue = this.hue;
        copy.saturation = this.saturation;
        copy.value = this.value;
        copy.enabled = this.enabled;
        copy.pointCount = this.pointCount;

        copy.strokes = new ArrayList<>();
        for (List<PointF> stroke : this.strokes) {
            List<PointF> strokeCopy = new ArrayList<>(stroke.size());
            for (PointF pt : stroke) {
                strokeCopy.add(new PointF(pt.x, pt.y));
            }
            copy.strokes.add(strokeCopy);
        }

        copy.priority = this.priority;
        copy.blendWeight = this.blendWeight;
        copy.estimatedDrawTimeMs = this.estimatedDrawTimeMs;
        copy.ditherEnabled = this.ditherEnabled;

        return copy;
    }
}
