/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package com.foxnet.app.ui.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

public class TrafficSpeedChart extends View {
    private final TrafficWindow window = new TrafficWindow();
    private final Paint download = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint upload = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint();
    private final Paint downFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint upFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path downPath = new Path();
    private final Path upPath = new Path();
    private final Path area = new Path();
    private final ValueAnimator slide = ValueAnimator.ofFloat(0f, 1f);
    private final float density;
    private long[] lastSample;
    private float progress = 1f;
    private float previousScale;

    public TrafficSpeedChart(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        configureStroke(download);
        configureStroke(upload);
        upload.setPathEffect(new DashPathEffect(new float[]{6f * density, 4f * density}, 0f));
        grid.setStrokeWidth(0.85f * density);
        slide.setDuration(420L);
        slide.setInterpolator(new LinearInterpolator());
        slide.addUpdateListener(animation -> {
            progress = animation.getAnimatedFraction();
            invalidate();
        });
    }

    private void configureStroke(Paint paint) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.15f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setPalette(int downColor, int upColor, int gridColor) {
        if (download.getColor() == downColor && upload.getColor() == upColor
                && grid.getColor() == gridColor) return;
        download.setColor(downColor);
        upload.setColor(upColor);
        grid.setColor(gridColor);
        updateGradients();
        invalidate();
    }

    private LinearGradient gradient(int color) {
        int rgb = color & 0x00ffffff;
        return new LinearGradient(0, 0, 0, getHeight(),
                rgb | 0x42000000, rgb | 0x06000000, Shader.TileMode.CLAMP);
    }

    private void updateGradients() {
        if (getHeight() <= 0) return;
        downFill.setShader(gradient(download.getColor()));
        upFill.setShader(gradient(upload.getColor()));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        updateGradients();
    }

    // The service delivers a new array each second. Recompositions may reuse the same one.
    public void setSample(long[] sample) {
        if (sample == null || sample.length < 2 || sample == lastSample) return;
        lastSample = sample;
        slide.cancel();
        previousScale = window.scale();
        window.add(sample[0], sample[1], SystemClock.elapsedRealtime());
        progress = 1f;
        if (window.size() > 2 && isShown() && getWindowVisibility() == VISIBLE) {
            progress = 0f;
            slide.start();
        }
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        slide.cancel();
        progress = 1f;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // The extra slot during a slide intentionally travels outside the viewport.
        // Clip the whole pass, including the gradient fills, dashes and round caps.
        int checkpoint = canvas.save();
        try {
            if (canvas.clipRect(0, 0, getWidth(), getHeight())) drawChart(canvas);
        } finally {
            canvas.restoreToCount(checkpoint);
        }
    }

    private void drawChart(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        for (int i = 1; i < 4; i++) {
            float y = h * i / 4f;
            canvas.drawLine(0, y, w, y, grid);
        }
        if (window.size() == 0) return;
        float baseline = Math.max(0f, h - 6f * density);
        float step = w / (TrafficWindow.VISIBLE - 1);
        // Expand immediately for a new peak. Ease down when an old peak expires.
        float scale = window.scale() + Math.max(0f, previousScale - window.scale()) * (1f - progress);
        float factor = baseline / scale;
        for (int first = 0; first < window.size(); ) {
            int last = window.segmentEnd(first);
            if (first == last) {
                float x = window.slot(first, progress) * step;
                if (first == window.size() - 1) x = Math.min(x, w - density);
                canvas.drawPoint(x, baseline - window.rate(false, first) * factor, download);
                canvas.drawPoint(x, baseline - window.rate(true, first) * factor, upload);
            } else {
                buildCurve(downPath, false, first, last, baseline, step, factor);
                buildCurve(upPath, true, first, last, baseline, step, factor);
                // Close each fill separately so it cannot bridge a gap in either line.
                float left = window.slot(first, progress) * step;
                float right = window.slot(last, progress) * step;
                fill(canvas, downPath, downFill, left, right);
                fill(canvas, upPath, upFill, left, right);
                canvas.drawPath(downPath, download);
                canvas.drawPath(upPath, upload);
            }
            first = last + 1;
        }
    }

    private void fill(Canvas canvas, Path line, Paint paint, float left, float right) {
        area.set(line);
        area.lineTo(right, getHeight());
        area.lineTo(left, getHeight());
        area.close();
        canvas.drawPath(area, paint);
    }

    private void buildCurve(Path line, boolean up, int first, int last,
                            float baseline, float step, float factor) {
        line.rewind();
        float x = window.slot(first, progress) * step;
        // An expired peak may be orders of magnitude larger than the new scale.
        // Bound its offscreen tail to avoid tessellating a huge dashed segment.
        float y = Math.max(0f, baseline - window.rate(up, first) * factor);
        float slope = 0f;
        line.moveTo(x, y);
        for (int i = first + 1; i <= last; i++) {
            float nextY = baseline - window.rate(up, i) * factor;
            float nextSlope = 0f;
            if (i < last) {
                float afterY = baseline - window.rate(up, i + 1) * factor;
                nextSlope = TrafficWindow.tangent(nextY - y, afterY - nextY);
            }
            line.cubicTo(x + step / 3f, y + slope / 3f,
                    x + 2f * step / 3f, nextY - nextSlope / 3f, x + step, nextY);
            x += step;
            y = nextY;
            slope = nextSlope;
        }
    }
}
