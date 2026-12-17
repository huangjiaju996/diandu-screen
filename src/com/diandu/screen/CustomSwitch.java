package com.diandu.screen;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;

/**
 * 按精确尺寸自绘的 iOS 风格开关：
 * 轨道 51dp x 31dp，圆角 15.5dp；圆钮 27dp，距左右各 2dp。
 */
public class CustomSwitch extends CompoundButton {

    private static final float TRACK_W = 51f;
    private static final float TRACK_H = 31f;
    private static final float RADIUS = 15.5f;
    private static final float THUMB_D = 27f;
    private static final float INSET = 2f;

    private int colorOn = 0xFF34C759;
    private int colorOff = 0xFFDCDCE0;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private final float density;
    private float pos = 0f;          // 0 = 关, 1 = 开
    private ValueAnimator anim;

    public CustomSwitch(Context c) {
        this(c, null);
    }

    public CustomSwitch(Context c, AttributeSet a) {
        super(c, a);
        density = getResources().getDisplayMetrics().density;
        setButtonDrawable(null);
        setBackground(null);
        setClickable(true);
        setFocusable(true);
        colorOn = c.getResources().getColor(R.color.ios_switch_on, c.getTheme());
        colorOff = c.getResources().getColor(R.color.ios_switch_off, c.getTheme());
        thumbPaint.setColor(c.getResources().getColor(R.color.ios_thumb, c.getTheme()));
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(0.5f * density);
        strokePaint.setColor(0x1A000000);
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(
                resolveSize(Math.round(dp(TRACK_W)), widthSpec),
                resolveSize(Math.round(dp(TRACK_H)), heightSpec));
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = isChecked() != checked;
        super.setChecked(checked);
        float target = checked ? 1f : 0f;
        if (!changed || !isAttachedToWindow()) {
            pos = target;
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(180);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            pos = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = dp(TRACK_W);
        float h = dp(TRACK_H);
        float r = dp(RADIUS);

        // 轨道颜色随动画插值
        int color = blend(colorOff, colorOn, pos);
        trackPaint.setColor(color);
        trackRect.set(0, 0, w, h);
        canvas.drawRoundRect(trackRect, r, r, trackPaint);

        // 圆钮
        float d = dp(THUMB_D);
        float left = dp(INSET) + pos * (w - d - dp(INSET) * 2f);
        float top = (h - d) / 2f;
        canvas.drawCircle(left + d / 2f, top + d / 2f, d / 2f, thumbPaint);
        canvas.drawCircle(left + d / 2f, top + d / 2f, d / 2f - strokePaint.getStrokeWidth() / 2f, strokePaint);
    }

    private static int blend(int from, int to, float t) {
        int a = (int) (0xFF + 0);
        int fr = (from >> 16) & 0xFF, fg = (from >> 8) & 0xFF, fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF, tg = (to >> 8) & 0xFF, tb = to & 0xFF;
        int r = (int) (fr + (tr - fr) * t);
        int g = (int) (fg + (tg - fg) * t);
        int b = (int) (fb + (tb - fb) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    @Override
    public void toggle() {
        if (isEnabled()) setChecked(!isChecked());
    }
}
