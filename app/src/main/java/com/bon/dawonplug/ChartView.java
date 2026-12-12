package com.bon.dawonplug;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.TypedValue;
import android.view.View;

/**
 * 원본(AIPM) 상세 화면과 같은 꺾은선 그래프: 점마다 동그라미와 값, 아래에 x축 글자.
 * 두 번째 선(전년)은 회색 점선. 점 간격이 고정이라 점이 많으면 가로로 넓어진다 (스크롤 안에 넣어 쓴다).
 */
final class ChartView extends View {
    private String[] labels = new String[0];
    private int[] labelColors;
    private double[] values = new double[0];
    private double[] old;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint oldLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint();
    private final Paint valText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float step, padTop, padBottom;
    private int axColor;

    ChartView(Context c, int accent, int textColor, int subColor, int fill, int bg) {
        super(c);
        step = dp(56);
        padTop = dp(30);
        padBottom = dp(34);
        line.setColor(accent);
        line.setStrokeWidth(dp(2));
        line.setStyle(Paint.Style.STROKE);
        oldLine.setColor(subColor);
        oldLine.setStrokeWidth(dp(1.5f));
        oldLine.setStyle(Paint.Style.STROKE);
        oldLine.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(3)}, 0));
        dot.setColor(accent);
        dot.setStyle(Paint.Style.STROKE);
        dot.setStrokeWidth(dp(2));
        dotFill.setColor(bg);
        grid.setColor(fill);
        grid.setStrokeWidth(dp(1));
        valText.setColor(textColor);
        valText.setTextSize(dp(12));
        valText.setTextAlign(Paint.Align.CENTER);
        axText.setColor(subColor);
        axText.setTextSize(dp(12));
        axText.setTextAlign(Paint.Align.CENTER);
        axColor = subColor;
    }

    private float dp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    void setData(String[] lab, int[] labColors, double[] val, double[] oldVal) {
        labels = lab;
        labelColors = labColors;
        values = val;
        old = oldVal;
        requestLayout();
        invalidate();
    }

    int count() { return values.length; }

    float stepPx() { return step; }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = (int) (step * Math.max(values.length, 1) + step * 0.2f);
        int min = MeasureSpec.getSize(wSpec);
        setMeasuredDimension(Math.max(w, MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? 0 : min), (int) dp(230));
    }

    static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e12) return String.valueOf((long) v);
        String s = String.format(java.util.Locale.US, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = values.length;
        if (n == 0) return;
        float w = getWidth(), h = getHeight();
        float off = (w - step * n) / 2f; // 폭이 남으면 가운데 정렬
        if (off < step * 0.1f) off = step * 0.1f;
        double max = 0, min = 0;
        for (double v : values) max = Math.max(max, v);
        if (old != null) for (double v : old) max = Math.max(max, v);
        if (max <= 0) max = 10;
        max *= 1.15;
        float top = padTop, bottom = h - padBottom - dp(18);
        // 세로 구분선
        for (int i = 1; i < n; i++) {
            float x = off + step * i;
            c.drawLine(x, dp(6), x, h - padBottom, grid);
        }
        if (old != null && old.length > 0) {
            path.reset();
            for (int i = 0; i < Math.min(n, old.length); i++) {
                float x = off + step * i + step / 2f;
                float y = (float) (bottom - (old[i] - min) / (max - min) * (bottom - top));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            c.drawPath(path, oldLine);
        }
        path.reset();
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = off + step * i + step / 2f;
            ys[i] = (float) (bottom - (values[i] - min) / (max - min) * (bottom - top));
            if (i == 0) path.moveTo(xs[i], ys[i]); else path.lineTo(xs[i], ys[i]);
        }
        c.drawPath(path, line);
        float r = dp(6);
        for (int i = 0; i < n; i++) {
            c.drawCircle(xs[i], ys[i], r, dotFill);
            c.drawCircle(xs[i], ys[i], r, dot);
            c.drawText(fmt(values[i]), xs[i], ys[i] + r + dp(15), valText);
            axText.setColor(labelColors != null && labelColors[i] != 0 ? labelColors[i] : axColor);
            c.drawText(labels[i], xs[i], h - dp(10), axText);
        }
    }
}
