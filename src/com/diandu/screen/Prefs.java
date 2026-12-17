package com.diandu.screen;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {

    private static final String NAME = "speakscreen";
    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public boolean showBall() {
        return sp.getBoolean("ball", true);
    }

    public void setShowBall(boolean v) {
        sp.edit().putBoolean("ball", v).apply();
    }

    /** 悬浮球闲置时的透明度，0.1 ~ 1.0。 */
    public float ballIdleAlpha() {
        return sp.getFloat("ballAlpha", 0.45f);
    }

    public void setBallIdleAlpha(float v) {
        sp.edit().putFloat("ballAlpha", Math.max(0.1f, Math.min(1.0f, v))).apply();
    }

    /** 悬浮球大小倍率，0.5 ~ 2.0，默认 1.0（100%）。 */
    public float ballScale() {
        return sp.getFloat("ballScale", 1f);
    }

    public void setBallScale(float v) {
        sp.edit().putFloat("ballScale", Math.max(0.5f, Math.min(2f, v))).apply();
    }

    /** 悬浮球位置：屏幕可用区域内的比例，0~1。-1 表示还没拖过。 */
    public float ballX() {
        return sp.getFloat("ballX", -1f);
    }

    public float ballY() {
        return sp.getFloat("ballY", 0.62f);
    }

    public void setBallPos(float fx, float fy) {
        sp.edit()
                .putFloat("ballX", Math.max(0f, Math.min(1f, fx)))
                .putFloat("ballY", Math.max(0f, Math.min(1f, fy)))
                .apply();
    }

    public float rate() {
        return sp.getFloat("rate", 1.0f);
    }

    public void setRate(float v) {
        sp.edit().putFloat("rate", v).apply();
    }
}
