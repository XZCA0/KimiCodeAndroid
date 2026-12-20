package com.kimicode.mobile;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/**
 * 启动页 / 页面加载进度条：圆角轨道 + 渐变高光 + 柔和辉光。
 * 不确定进度时是一段带拖尾的流光，来回滑动；确定进度时平滑过渡到目标百分比。
 */
public class ProgressGlowView extends View {

    private static final int C1 = 0xFF6366F1;
    private static final int C2 = 0xFF8B5CF6;
    private static final int C3 = 0xFF22D3EE;
    private static final int GLOW = 0x996366F1;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float glowRadius;

    private float progress = 0f;
    private boolean indeterminate = true;
    private float phase = 0f;
    private ValueAnimator glide;
    private ValueAnimator ease;

    public ProgressGlowView(Context context) {
        this(context, null);
    }

    public ProgressGlowView(Context context, AttributeSet attrs) {
        super(context, attrs);
        trackPaint.setColor(0x1FFFFFFF);
        fillPaint.setStyle(Paint.Style.FILL);
        glowRadius = 8f * context.getResources().getDisplayMetrics().density;
        // shadowLayer 需要软件层才能对图形产生辉光
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void setIndeterminate(boolean ind) {
        if (indeterminate == ind) {
            if (ind && glide == null && getVisibility() == VISIBLE) startGlide();
            return;
        }
        indeterminate = ind;
        if (ind) {
            stopEase();
            if (getVisibility() == VISIBLE) startGlide();
        } else {
            stopGlide();
        }
        invalidate();
    }

    public void setProgress(int percent) {
        float target = Math.max(0f, Math.min(1f, percent / 100f));
        if (indeterminate) {
            indeterminate = false;
            stopGlide();
        }
        stopEase();
        ease = ValueAnimator.ofFloat(progress, target);
        ease.setDuration(320);
        ease.setInterpolator(new DecelerateInterpolator());
        ease.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        ease.start();
    }

    private void startGlide() {
        stopGlide();
        glide = ValueAnimator.ofFloat(0f, 1f);
        glide.setDuration(1500);
        glide.setRepeatCount(ValueAnimator.INFINITE);
        glide.setInterpolator(new LinearInterpolator());
        glide.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        glide.start();
    }

    private void stopGlide() {
        if (glide != null) {
            glide.cancel();
            glide = null;
        }
    }

    private void stopEase() {
        if (ease != null) {
            ease.cancel();
            ease = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (indeterminate && getVisibility() == VISIBLE && glide == null) startGlide();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (!isAttachedToWindow()) return;
        if (visibility == VISIBLE) {
            if (indeterminate && glide == null) startGlide();
        } else {
            stopGlide();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopGlide();
        stopEase();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = h / 2f;
        canvas.drawRoundRect(0, 0, w, h, r, r, trackPaint);

        if (indeterminate) {
            // 流光拖尾：两端透明，中间紫青渐变
            float seg = Math.max(h * 2.6f, w * 0.3f);
            float travel = w + seg;
            float x = -seg + travel * phase;
            float left = Math.max(0f, x);
            float right = Math.min(w, x + seg);
            if (right - left > 1f) {
                int[] colors = {0x006366F1, 0xCC6366F1, 0xFF8B5CF6, 0xFF22D3EE, 0x0022D3EE};
                float[] pos = {0f, 0.22f, 0.5f, 0.78f, 1f};
                fillPaint.setShader(new LinearGradient(x, 0, x + seg, 0, colors, pos, Shader.TileMode.CLAMP));
                fillPaint.setShadowLayer(glowRadius, 0, 0, GLOW);
                float rr = Math.min(h / 2f, (right - left) / 2f);
                canvas.drawRoundRect(left, 0, right, h, rr, rr, fillPaint);
                fillPaint.clearShadowLayer();
            }
        } else if (progress > 0.001f) {
            float fw = w * progress;
            fillPaint.setShader(new LinearGradient(0, 0, Math.max(fw, 1f), 0,
                    new int[]{C1, C2, C3}, null, Shader.TileMode.CLAMP));
            fillPaint.setShadowLayer(glowRadius, 0, 0, GLOW);
            float rr = Math.min(h / 2f, fw / 2f);
            canvas.drawRoundRect(0, 0, fw, h, rr, rr, fillPaint);
            fillPaint.clearShadowLayer();
            // 进度头部的小高光点，增强精致感
            if (fw > h) {
                trackPaint.setColor(0x66FFFFFF);
                canvas.drawCircle(fw - r, h / 2f, h * 0.16f, trackPaint);
                trackPaint.setColor(0x1FFFFFFF);
            }
        }
    }
}
