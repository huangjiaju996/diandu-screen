package com.diandu.screen;

import android.graphics.Rect;

/** 屏幕上的一段可朗读文字：内容 + 它在屏幕上的位置。 */
public class Segment {

    public String text;
    public final Rect rect;

    public Segment(String text, Rect rect) {
        this.text = text;
        this.rect = rect;
    }
}
