package com.diandu.screen;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 所有悬浮窗界面：悬浮球、控制条、高亮框、"朗读所选"提示、顶部的双指手势热区。
 * 全部使用 TYPE_ACCESSIBILITY_OVERLAY，不需要"悬浮窗"权限。
 */
public class Overlays {

    public interface Listener {
        void onBallClick();

        void onBallDoubleTap();

        void onPick(float x, float y);

        void onPlayPause();

        void onPrev();

        void onNext();

        void onSlower();

        void onFaster();

        void onClose();

        void onReadSelection();

        void onBallLongPress();
    }

    private static final int TYPE_OVERLAY = 2032; // TYPE_ACCESSIBILITY_OVERLAY
    private static final int FLAG_BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

    private final Context ctx;
    private final WindowManager wm;
    private final Listener listener;
    private final Prefs prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout ball;
    private ImageView ballIcon;
    private WindowManager.LayoutParams ballLp;
    private LinearLayout bar;
    private TextView playBtn;
    private TextView chip;
    private final Runnable hideChipTask = new Runnable() {
        @Override
        public void run() {
            hideChip();
        }
    };

    public Overlays(Context ctx, Listener l) {
        this.ctx = ctx;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        this.listener = l;
        this.prefs = new Prefs(ctx);
    }

    /** 悬浮球基准边长（100% 时）。 */
    private static final int BALL_SIZE_DP = 56;
    /** 大小倍率，0.5 ~ 2.0。 */
    private float ballScale = 1f;

    private int ballSize() {
        return Math.round(dp(BALL_SIZE_DP) * ballScale);
    }

    /** 设置页调大小：立即缩放球、图标、圆角，并把球收回屏幕内。 */
    public void setBallScale(float s) {
        ballScale = Math.max(0.5f, Math.min(2f, s));
        if (ball == null || ballLp == null) {
            return;
        }
        int size = ballSize();
        ballLp.width = size;
        ballLp.height = size;
        if (ballIcon != null) {
            FrameLayout.LayoutParams ilp = (FrameLayout.LayoutParams) ballIcon.getLayoutParams();
            int icon = Math.round(dp(26) * ballScale);
            ilp.width = icon;
            ilp.height = icon;
            ballIcon.setLayoutParams(ilp);
        }
        if (ball.getBackground() instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) ball.getBackground();
            g.setCornerRadius(dp(16) * ballScale);
            g.setStroke(Math.max(1, Math.round(dp(1) * ballScale)), 0x40FFFFFF);
        }
        float fx = prefs.ballX();
        ballLp.x = clamp(fx < 0 ? maxBallX() : Math.round(fx * maxBallX()), 0, maxBallX());
        ballLp.y = clamp(ballLp.y, 0, maxBallY());
        try {
            wm.updateViewLayout(ball, ballLp);
        } catch (Exception ignored) {
        }
    }

    /** 整块屏幕的宽（平板、横屏、分屏都按真实物理屏算）。 */
    private int screenW() {
        if (Build.VERSION.SDK_INT >= 30) {
            return wm.getMaximumWindowMetrics().getBounds().width();
        }
        Point p = new Point();
        wm.getDefaultDisplay().getRealSize(p);
        return p.x;
    }

    private int screenH() {
        if (Build.VERSION.SDK_INT >= 30) {
            return wm.getMaximumWindowMetrics().getBounds().height();
        }
        Point p = new Point();
        wm.getDefaultDisplay().getRealSize(p);
        return p.y;
    }

    private int maxBallX() {
        return Math.max(0, screenW() - ballSize());
    }

    /** 纵向给底部导航条留一点，免得压在手势条上。 */
    private int maxBallY() {
        return Math.max(0, screenH() - ballSize() - dp(20));
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    /** 屏幕尺寸或方向变了：按比例重新摆球，保证不会跑到屏幕外。 */
    public void onScreenChanged() {
        if (ball == null || ballLp == null) {
            return;
        }
        int maxX = maxBallX();
        int maxY = maxBallY();
        float fx = prefs.ballX();
        ballLp.x = clamp(fx < 0 ? maxX : Math.round(fx * maxX), 0, maxX);
        ballLp.y = clamp(Math.round(prefs.ballY() * maxY), 0, maxY);
        try {
            wm.updateViewLayout(ball, ballLp);
        } catch (Exception ignored) {
        }
    }

    /** 松手后原地停住，把位置按比例存进设置，下次原样还原。 */
    private void saveBallPosition() {
        if (ball == null || ballLp == null) {
            return;
        }
        int maxX = maxBallX();
        int maxY = maxBallY();
        ballLp.x = clamp(ballLp.x, 0, maxX);
        ballLp.y = clamp(ballLp.y, 0, maxY);
        prefs.setBallPos(maxX == 0 ? 0.5f : ballLp.x / (float) maxX,
                maxY == 0 ? 0.5f : ballLp.y / (float) maxY);
        try {
            wm.updateViewLayout(ball, ballLp);
        } catch (Exception ignored) {
        }
    }

    private ValueAnimator settleAnim;

    /** 拖出屏幕边界时允许一点点超出行程，手感像橡皮筋，松手再弹回来。 */
    private int rubber(float v, int min, int max) {
        if (v < min) {
            return Math.round(min + (v - min) * 0.30f);
        }
        if (v > max) {
            return Math.round(max + (v - max) * 0.30f);
        }
        return Math.round(v);
    }

    /** 松手后带一点过冲弹回合法位置，这是"Q 弹"的主要来源。 */
    private void settleTo(final int targetX, final int targetY) {
        final int fromX = ballLp.x;
        final int fromY = ballLp.y;
        if (settleAnim != null) {
            settleAnim.cancel();
        }
        if (fromX == targetX && fromY == targetY) {
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(340);
        a.setInterpolator(new OvershootInterpolator(1.5f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                float t = (Float) anim.getAnimatedValue();
                ballLp.x = fromX + Math.round((targetX - fromX) * t);
                ballLp.y = fromY + Math.round((targetY - fromY) * t);
                try {
                    wm.updateViewLayout(ball, ballLp);
                } catch (Exception ignored) {
                }
            }
        });
        settleAnim = a;
        a.start();
    }

    /** 只存位置不重画，避免和回弹动画抢 updateViewLayout。 */
    private void saveBallPosValue(int x, int y) {
        int maxX = maxBallX();
        int maxY = maxBallY();
        prefs.setBallPos(maxX == 0 ? 0.5f : clamp(x, 0, maxX) / (float) maxX,
                maxY == 0 ? 0.5f : clamp(y, 0, maxY) / (float) maxY);
    }

    private int dp(float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    private WindowManager.LayoutParams lp(int w, int h, int flags) {
        WindowManager.LayoutParams p =
                new WindowManager.LayoutParams(w, h, TYPE_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    private void add(View v, WindowManager.LayoutParams p) {
        try {
            wm.addView(v, p);
        } catch (Exception ignored) {
        }
    }

    private void remove(View v) {
        if (v == null) {
            return;
        }
        try {
            if (v.getParent() != null) {
                wm.removeView(v);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------- 悬浮球 ----------------

    /** 悬浮球外观状态：一眼看出现在能不能读、在不在读。 */
    public static final int BALL_IDLE = 0;   // 待命：深灰「读」
    public static final int BALL_PICK = 1;   // 等你点屏幕：蓝色「点」
    public static final int BALL_SPEAK = 2;  // 正在朗读：绿色「响」
    public static final int BALL_BUSY = 3;   // 正在处理：橙色「…」

    private int ballState = BALL_IDLE;
    /** 闲置时的透明度（0.2 ~ 1.0），由设置页调节。 */
    private float idleAlpha = 0.45f;
    /** 闲置多久之后开始淡出。 */
    private static final long FADE_DELAY = 5000L;
    /** 球现在是"醒着"（不透明）还是"睡着的"（半透明）。 */
    private boolean ballAwake = true;

    private final Runnable fadeTask = new Runnable() {
        @Override
        public void run() {
            if (ball != null && ballState == BALL_IDLE) {
                ballAwake = false;
                ball.animate().alpha(idleAlpha).setDuration(320).start();
            }
        }
    };

    /** 手指碰上来：立刻恢复不透明，并取消淡出倒计时。 */
    private void wakeBall() {
        handler.removeCallbacks(fadeTask);
        ballAwake = true;
        if (ball != null) {
            ball.animate().alpha(1f).setDuration(120).start();
        }
    }

    /** 手指离开：开始 10 秒倒计时，时间到了再淡下去。 */
    private void scheduleFade() {
        handler.removeCallbacks(fadeTask);
        if (ballState == BALL_IDLE) {
            handler.postDelayed(fadeTask, FADE_DELAY);
        }
    }

    public void setIdleAlpha(float a) {
        idleAlpha = Math.max(0.1f, Math.min(1f, a));
        // 睡着的时候改透明度立即生效；醒着的话等下次淡出才用新值
        if (ball != null && ballState == BALL_IDLE && !ballAwake) {
            ball.animate().alpha(idleAlpha).setDuration(180).start();
        }
    }

    public void setBallState(int state) {
        if (ballState == state && ball != null) {
            return;
        }
        ballState = state;
        if (ball == null) {
            return;
        }
        int color;
        int icon;
        switch (state) {
            case BALL_PICK:
                color = 0xFF007AFF;
                icon = R.drawable.ic_ball_pick;
                break;
            case BALL_SPEAK:
                color = 0xFF34C759;
                icon = R.drawable.ic_ball_speak;
                break;
            case BALL_BUSY:
                color = 0xFFFF9500;
                icon = R.drawable.ic_ball_busy;
                break;
            default:
                color = 0xE62C2C2E;
                icon = R.drawable.ic_ball_read;
                break;
        }
        if (ballIcon != null) {
            ballIcon.setImageResource(icon);
        }
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(16));
        g.setColor(color);
        g.setStroke(dp(state == BALL_IDLE ? 1 : 2), state == BALL_IDLE ? 0x40FFFFFF : 0x66FFFFFF);
        ball.setBackground(g);
        // 状态一变就恢复不透明；回到待命后重新开始 10 秒淡出倒计时
        handler.removeCallbacks(fadeTask);
        ballAwake = true;
        ball.animate().alpha(1f).setDuration(180).start();
        if (state == BALL_IDLE) {
            scheduleFade();
        }
        // 轻微放大一下，让状态切换有"被按下"的手感
        ball.animate().scaleX(1.12f).scaleY(1.12f).setDuration(110).withEndAction(new Runnable() {
            @Override
            public void run() {
                if (ball != null) {
                    ball.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                }
            }
        }).start();
    }

    public void showBall() {
        if (ball != null) {
            return;
        }
        ball = new FrameLayout(ctx);
        ballIcon = new ImageView(ctx);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(26), dp(26));
        ilp.gravity = Gravity.CENTER;
        ballIcon.setLayoutParams(ilp);
        ballIcon.setImageResource(R.drawable.ic_ball_read);
        ball.addView(ballIcon);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(16));
        bg.setColor(0xE62C2C2E);
        bg.setStroke(dp(1), 0x40FFFFFF);
        ball.setBackground(bg);
        ballAwake = true;
        ball.setAlpha(1f);
        ball.setElevation(dp(6));
        int size = ballSize();
        ballLp = lp(size, size, FLAG_BASE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        float savedX = prefs.ballX();
        float savedY = prefs.ballY();
        ballLp.x = savedX < 0 ? maxBallX() : Math.round(savedX * maxBallX());
        ballLp.y = Math.round(savedY * maxBallY());
        ball.setOnTouchListener(new BallTouch());
        add(ball, ballLp);
        int st = ballState;
        ballState = -1;
        setBallState(st);
        scheduleFade();
    }

    public void hideBall() {
        handler.removeCallbacks(fadeTask);
        remove(ball);
        ball = null;
        ballIcon = null;
    }

    /** 把悬浮球重新加到最上层，避免被取词遮罩挡住。 */
    private void bringBallToFront() {
        if (ball == null) {
            return;
        }
        remove(ball);
        add(ball, ballLp);
    }

    // ---------------- 点读遮罩 ----------------

    private View pickLayer;

    public boolean isPicking() {
        return pickLayer != null;
    }

    public void showPickLayer() {
        if (pickLayer != null) {
            return;
        }
        View v = new View(ctx);
        v.setBackgroundColor(0x0D000000);
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    float x = e.getRawX();
                    float y = e.getRawY();
                    hidePickLayer();
                    listener.onPick(x, y);
                }
                return true;
            }
        });
        WindowManager.LayoutParams p = lp(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, FLAG_BASE);
        pickLayer = v;
        add(pickLayer, p);
        bringBallToFront();
    }

    public void hidePickLayer() {
        remove(pickLayer);
        pickLayer = null;
    }

    private class BallTouch implements View.OnTouchListener {
        private float downX, downY;
        private int startX, startY;
        private boolean moved;
        private boolean waitingSecondTap;
        private boolean longPressed;
        private final Runnable longPressTask = new Runnable() {
            @Override
            public void run() {
                if (!moved) {
                    longPressed = true;
                    listener.onBallLongPress();
                }
            }
        };
        private final Runnable singleTapTask = new Runnable() {
            @Override
            public void run() {
                waitingSecondTap = false;
                listener.onBallClick();
            }
        };

        private int maxX, maxY;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    wakeBall();
                    if (settleAnim != null) {
                        settleAnim.cancel();
                        settleAnim = null;
                    }
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = ballLp.x;
                    startY = ballLp.y;
                    maxX = maxBallX();
                    maxY = maxBallY();
                    moved = false;
                    longPressed = false;
                    // 捏起来一点点，给手指一个反馈
                    ball.animate().scaleX(1.06f).scaleY(1.06f)
                            .setDuration(110)
                            .setInterpolator(new DecelerateInterpolator(2f))
                            .start();
                    handler.postDelayed(longPressTask, 650);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                        moved = true;
                    }
                    if (moved) {
                        handler.removeCallbacks(singleTapTask);
                        handler.removeCallbacks(longPressTask);
                        waitingSecondTap = false;
                        wakeBall();
                        ballLp.x = rubber(startX + dx, 0, maxX);
                        ballLp.y = rubber(startY + dy, 0, maxY);
                        try {
                            wm.updateViewLayout(ball, ballLp);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    scheduleFade();
                    handler.removeCallbacks(longPressTask);
                    ball.animate().scaleX(1f).scaleY(1f)
                            .setDuration(280)
                            .setInterpolator(new OvershootInterpolator(2.6f))
                            .start();
                    if (longPressed) {
                        longPressed = false;
                        waitingSecondTap = false;
                        handler.removeCallbacks(singleTapTask);
                        return true;
                    }
                    if (moved) {
                        int tx = clamp(ballLp.x, 0, maxX);
                        int ty = clamp(ballLp.y, 0, maxY);
                        settleTo(tx, ty);
                        saveBallPosValue(tx, ty);
                    }
                    if (!moved) {
                        if (waitingSecondTap) {
                            handler.removeCallbacks(singleTapTask);
                            waitingSecondTap = false;
                            listener.onBallDoubleTap();
                        } else {
                            waitingSecondTap = true;
                            handler.postDelayed(singleTapTask, 260);
                        }
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    // ---------------- 控制条 ----------------

    public void showBar() {
        if (bar != null) {
            return;
        }
        bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF7FFFFFF);
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x1A000000);
        bar.setBackground(bg);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setElevation(dp(8));

        bar.addView(makeBtn("上一段", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onPrev();
            }
        }));
        playBtn = makeBtn("暂停", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onPlayPause();
            }
        });
        bar.addView(playBtn);
        bar.addView(makeBtn("下一段", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onNext();
            }
        }));
        bar.addView(makeBtn("慢", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onSlower();
            }
        }));
        bar.addView(makeBtn("快", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onFaster();
            }
        }));
        bar.addView(makeBtn("×", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onClose();
            }
        }));

        WindowManager.LayoutParams p = lp(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, FLAG_BASE);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(96);
        add(bar, p);
    }

    private TextView makeBtn(String text, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(0xFF1C1C1E);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(9), dp(10), dp(9));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), 0, dp(2), 0);
        t.setLayoutParams(lp);
        return t;
    }

    public void setPlayState(boolean playing) {
        if (playBtn != null) {
            playBtn.setText(playing ? "暂停" : "继续");
        }
    }

    public void hideBar() {
        remove(bar);
        bar = null;
        playBtn = null;
    }

    // ---------------- 朗读所选 ----------------

    public void showChip() {
        handler.removeCallbacks(hideChipTask);
        if (chip == null) {
            chip = new TextView(ctx);
            chip.setText("朗读所选");
            chip.setTextSize(13);
            chip.setTextColor(0xFF1C1C1E);
            chip.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF7FFFFFF);
            bg.setCornerRadius(dp(20));
            bg.setStroke(dp(1), 0x1A000000);
            chip.setBackground(bg);
            chip.setPadding(dp(16), dp(10), dp(16), dp(10));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideChip();
                    listener.onReadSelection();
                }
            });
            WindowManager.LayoutParams p = lp(WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT, FLAG_BASE);
            p.gravity = Gravity.BOTTOM | Gravity.END;
            p.x = dp(16);
            p.y = dp(150);
            add(chip, p);
        }
        handler.postDelayed(hideChipTask, 8000);
    }

    public void hideChip() {
        handler.removeCallbacks(hideChipTask);
        remove(chip);
        chip = null;
    }

    // ---------------- 诊断面板 ----------------

    private View panel;

    public void showPanel(String body) {
        hidePanel();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF7FFFFFF);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x22000000);
        box.setBackground(bg);
        box.setPadding(dp(16), dp(14), dp(16), dp(12));
        box.setElevation(dp(10));

        TextView tv = new TextView(ctx);
        tv.setText(body);
        tv.setTextSize(12);
        tv.setTextColor(0xFF1C1C1E);
        tv.setLineSpacing(dp(3), 1f);
        tv.setTextIsSelectable(true);

        ScrollView sv = new ScrollView(ctx);
        sv.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        int screenH = screenH();
        box.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.min(screenH / 2, dp(420))));

        TextView tip = new TextView(ctx);
        tip.setText("点面板任意位置关闭");
        tip.setTextSize(11);
        tip.setTextColor(0xFF8E8E93);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(8), 0, 0);
        box.addView(tip, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hidePanel();
            }
        });

        int w = Math.min(screenW() - dp(36), dp(560));
        WindowManager.LayoutParams p = lp(w, WindowManager.LayoutParams.WRAP_CONTENT, FLAG_BASE);
        p.gravity = Gravity.CENTER;
        panel = box;
        add(panel, p);
    }

    public void hidePanel() {
        remove(panel);
        panel = null;
    }

    public void removeAll() {
        hidePanel();
        hidePickLayer();
        hideBall();
        hideBar();
        hideChip();
    }
}
