package com.diandu.screen;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 把当前界面的无障碍节点树，转换成"从上到下、从左到右"的文字段落列表。
 */
public class ScreenScanner {

    public static List<Segment> scan(AccessibilityNodeInfo root, String selfPackage) {
        List<Segment> raw = new ArrayList<>();
        if (root == null) {
            return raw;
        }
        collect(root, 0, selfPackage, raw);
        List<Segment> merged = mergeSameLine(raw);
        List<Segment> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Segment s : merged) {
            String key = s.rect.left + "," + s.rect.top + "," + s.rect.right + "," + s.rect.bottom + "|" + s.text;
            if (seen.add(key)) {
                out.add(s);
            }
        }
        return out;
    }

    private static void collect(AccessibilityNodeInfo node, int depth, String selfPackage, List<Segment> out) {
        if (node == null || depth > 60 || out.size() > 800) {
            return;
        }
        try {
            CharSequence pkg = node.getPackageName();
            // 跳过本应用自己的悬浮球、控制条
            if (selfPackage != null && pkg != null && selfPackage.contentEquals(pkg)) {
                return;
            }
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            String text = null;
            CharSequence t = node.getText();
            if (t != null) {
                text = t.toString();
            }
            if (text == null || text.trim().isEmpty()) {
                CharSequence d = node.getContentDescription();
                if (d != null) {
                    text = d.toString();
                }
            }
            if (text != null) {
                text = text.trim().replace('\n', ' ').replaceAll("\\s+", " ");
            }
            if (text != null && !text.isEmpty() && node.isVisibleToUser()
                    && r.width() > 0 && r.height() > 0) {
                out.add(new Segment(text, r));
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                collect(node.getChild(i), depth + 1, selfPackage, out);
            }
        } catch (Exception ignored) {
        }
    }

    /** 把同一行上的若干碎片拼成一句。 */
    private static List<Segment> mergeSameLine(List<Segment> raw) {
        List<Segment> list = new ArrayList<>(raw);
        Collections.sort(list, new Comparator<Segment>() {
            @Override
            public int compare(Segment a, Segment b) {
                int ba = a.rect.top / 8;
                int bb = b.rect.top / 8;
                if (ba != bb) {
                    return ba < bb ? -1 : 1;
                }
                return Integer.compare(a.rect.left, b.rect.left);
            }
        });
        List<Segment> out = new ArrayList<>();
        for (Segment s : list) {
            if (!out.isEmpty()) {
                Segment last = out.get(out.size() - 1);
                boolean sameLine = s.rect.top < last.rect.bottom - 4 && s.rect.bottom > last.rect.top + 4;
                boolean nearRight = s.rect.left >= last.rect.left && s.rect.left <= last.rect.right + 90;
                if (sameLine && nearRight) {
                    last.text = join(last.text, s.text);
                    last.rect.union(s.rect);
                    continue;
                }
            }
            out.add(s);
        }
        return out;
    }

    private static String join(String a, String b) {
        if (a.isEmpty()) {
            return b;
        }
        if (b.isEmpty()) {
            return a;
        }
        boolean space = isAsciiWord(a.charAt(a.length() - 1)) && isAsciiWord(b.charAt(0));
        return a + (space ? " " : "") + b;
    }

    private static boolean isAsciiWord(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }
}
