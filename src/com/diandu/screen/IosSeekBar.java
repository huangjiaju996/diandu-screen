package com.diandu.screen;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.animation.ValueAnimator;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.SeekBar;

/**
 * iOS 风格滑块：轨道 4dp 高、两端全圆角，圆钮 28dp 纯白带柔影，触控热区 44dp。
 * 进度、拖拽、监听全部沿用系统 SeekBar 的行为，只是把外观换成自绘。
 */
public class IosSeekBar extends SeekBar {

    /** 手指离开时回调，用来让数值标签弹一下。 */
    public interface ReleaseListener {
        void onRelease();
    }

    private ReleaseListener releaseListener;
    /** 0 = 静置，1 = 按住：控制圆钮放大和轨道变粗。 */
    private float pressT = 0f;
    private ValueAnimator pressAnim;

    private static final float TRACK_H = 4f;
    private static final float THUMB_R = 14f;
    private static final float TOUCH_H = 44f;

    private final float density;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int filledColor = 0xFF007AFF;
    private int emptyColor = 0xFFE5E5EA;

    public IosSeekBar(Context c) {
        this(c, null);
    }

    public IosSeekBar(Context c, AttributeSet a) {
        super(c, a);
        density = getResources().getDisplayMetrics().density;
        // 原生皮全部关掉，只留行为
        setProgressDrawable(null);
        setThumb(null);
        setBackground(null);
        setPadding(Math.round(dp(THUMB_R + 1)), 0, Math.round(dp(THUMB_R + 1)), 0);
        setSplitTrack(false);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null); // 让柔和阴影能画出来
        emptyPaint.setColor(emptyColor);
        trackPaint.setColor(filledColor);
        thumbPaint.setColor(0xFFFFFFFF);
        thumbPaint.setShadowLayer(dp(3f), 0f, dp(1.5f), 0x1F000000);
    }

    private float dp(float v) {
        return v * density;
    }

    public void setOnReleaseListener(ReleaseListener l) {
        releaseListener = l;
    }

    private void animatePress(float target, int duration, boolean overshoot) {
        if (pressAnim != null) {
            pressAnim.cancel();
        }
        ValueAnimator a = ValueAnimator.ofFloat(pressT, target);
        a.setDuration(duration);
        a.setInterpolator(overshoot ? new OvershootInterpolator(2.4f) : new DecelerateInterpolator(2f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                pressT = (Float) anim.getAnimatedValue();
                invalidate();
            }
        });
        pressAnim = a;
        a.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (isEnabled()) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animatePress(1f, 110, false);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animatePress(0f, 280, true);
                if (action == MotionEvent.ACTION_UP) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (releaseListener != null) {
                        releaseListener.onRelease();
                    }
                }
            }
        }
        return super.onTouchEvent(e);
    }

    /** 已填充部分（左侧）的颜色，默认系统蓝。 */
    public void setFilledColor(int color) {
        filledColor = color;
        trackPaint.setColor(color);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        int h = Math.round(dp(TOUCH_H));
        int w = getMeasuredWidth();
        if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
            h = getMeasuredHeight();
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int h = getHeight();
        float cy = h / 2f;
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        if (right <= left) {
            return;
        }
        // 按住时轨道从 4dp 长到 6dp，跟圆钮一起放大，手感更"实"
        float th = dp(TRACK_H + 2f * pressT);
        float radius = th / 2f;

        // 右侧剩余轨道
        rect.set(left, cy - th / 2f, right, cy + th / 2f);
        canvas.drawRoundRect(rect, radius, radius, emptyPaint);

        // 左侧已填充轨道
        int max = getMax();
        float fraction = max <= 0 ? 0f : Math.min(1f, getProgress() / (float) max);
        float filledRight = left + (right - left) * fraction;
        if (filledRight > left) {
            rect.set(left, cy - th / 2f, filledRight, cy + th / 2f);
            canvas.drawRoundRect(rect, radius, radius, trackPaint);
        }

        // 圆钮 + 柔影：按住时放大 12%，阴影也跟着变重
        float radiusThumb = dp(THUMB_R) * (1f + 0.12f * pressT);
        thumbPaint.setShadowLayer(dp(3f + 2f * pressT), 0f, dp(1.5f + pressT), 0x1F000000 + ((int) (0x18 * pressT) << 24));
        canvas.drawCircle(filledRight, cy, radiusThumb, thumbPaint);
    }
}
