package com.diandu.screen;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 核心：无障碍服务 + 朗读调度。
 */
public class ReadService extends AccessibilityService implements Overlays.Listener, TtsPlayer.Callback {

    private static ReadService instance;

    public static ReadService get() {
        return instance;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Prefs settings;
    private TtsPlayer tts;
    private Overlays ui;

    private final List<Segment> segments = new ArrayList<>();
    private final Set<String> spoken = new HashSet<>();
    private int index = 0;
    private boolean reading = false;
    private boolean paused = false;
    /** 是否是「因为别人抢了声音」而暂停的，这种情况下恢复出声才自动续读。 */
    private boolean focusPaused = false;
    private AudioManager am;
    private AudioFocusRequest focusRequest;
    private int scrollTries = 0;
    private String lastSignature = "";
    private String selectedText;
    private boolean singleShot = false;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        settings = new Prefs(this);
        tts = new TtsPlayer(this, this);
        ui = new Overlays(this, this);
        try {
            IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(noisyReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(noisyReceiver, f);
            }
        } catch (Exception ignored) {
        }
        applySettings();
    }

    /** 设置页改动后调用，让悬浮球/手势热区立即生效。 */
    public void applySettings() {
        if (settings == null || ui == null) {
            return;
        }
        if (settings.showBall()) {
            ui.showBall();
        } else {
            ui.hideBall();
        }
        ui.setIdleAlpha(settings.ballIdleAlpha());
        ui.setBallScale(settings.ballScale());
        if (tts != null) {
            tts.setRate(settings.rate());
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        if (ui != null) {
            ui.onScreenChanged();
        }
    }

    // ---------------- 声音焦点 ----------------

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(final int change) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (change == AudioManager.AUDIOFOCUS_LOSS
                                    || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                                    || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                                pauseForInterruption();
                            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                                resumeAfterInterruption();
                            }
                        }
                    });
                }
            };

    /** 念之前先把声音通道占住，属于「可被压低」的短暂占用，音乐不会被停。 */
    private void grabFocus() {
        try {
            if (am == null) {
                am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            }
            if (am == null) {
                return;
            }
            if (focusRequest == null) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
            }
            am.requestAudioFocus(focusRequest);
        } catch (Exception ignored) {
        }
    }

    private void releaseFocus() {
        try {
            if (am != null && focusRequest != null) {
                am.abandonAudioFocusRequest(focusRequest);
            }
        } catch (Exception ignored) {
        }
    }

    /** 来电、别的 App 抢声音、拔耳机：先停下，不丢位置。 */
    private void pauseForInterruption() {
        if (reading && !paused) {
            paused = true;
            focusPaused = true;
            if (tts != null) {
                tts.stop();
            }
            if (ui != null) {
                ui.setPlayState(false);
            }
        } else if (singleShot) {
            singleShot = false;
            if (tts != null) {
                tts.stop();
            }
            if (ui != null) {
                ui.setBallState(Overlays.BALL_IDLE);
            }
        }
    }

    /** 别人让出声音后自动接着读那句话。 */
    private void resumeAfterInterruption() {
        if (reading && paused && focusPaused) {
            focusPaused = false;
            paused = false;
            if (ui != null) {
                ui.setPlayState(true);
            }
            index = Math.max(0, index - 1);
            speakNext(true);
        }
    }

    /** 拔耳机 / 断蓝牙：外放突然出声很尴尬，直接暂停。 */
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pauseForInterruption();
            }
        }
    };

    public boolean isReading() {
        return reading;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            try {
                AccessibilityNodeInfo src = event.getSource();
                if (src == null) {
                    return;
                }
                int s = src.getTextSelectionStart();
                int e = src.getTextSelectionEnd();
                CharSequence t = src.getText();
                if (t != null && s >= 0 && e > s && e <= t.length()) {
                    String sel = t.subSequence(s, e).toString().trim();
                    if (sel.length() > 1) {
                        selectedText = sel;
                        if (ui != null) {
                            ui.showChip();
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onInterrupt() {
        stopRead();
    }

    @Override
    public void onDestroy() {
        stopRead();
        if (ui != null) {
            ui.removeAll();
        }
        if (tts != null) {
            tts.shutdown();
        }
        releaseFocus();
        try {
            unregisterReceiver(noisyReceiver);
        } catch (Exception ignored) {
        }
        instance = null;
        super.onDestroy();
    }

    // ---------------- 朗读流程 ----------------

    public void startRead() {
        AccessibilityNodeInfo root;
        try {
            root = getRootInActiveWindow();
        } catch (Exception e) {
            root = null;
        }
        if (root == null) {
            toast("读不到当前界面，请确认无障碍服务已开启");
            return;
        }
        List<Segment> list = ScreenScanner.scan(root, getPackageName());
        if (list.isEmpty()) {
            CharSequence pkg = root.getPackageName();
            if (pkg != null && getPackageName().contentEquals(pkg)) {
                toast("请先切到要朗读的界面（如微信、浏览器），再点悬浮球");
            } else {
                toast("这个界面没有能朗读的文字（图片/视频里的字读不到）");
            }
            return;
        }
        stopQuietly();
        segments.clear();
        segments.addAll(list);
        spoken.clear();
        index = 0;
        scrollTries = 0;
        reading = true;
        paused = false;
        lastSignature = signature(segments);
        if (!tts.isUsable()) {
            toast("语音引擎异常：" + tts.statusText());
        }
        if (tts.ensureAudible()) {
            toast("媒体音量为 0，已自动调高");
        }
        grabFocus();
        ui.showBar();
        ui.setPlayState(true);
        speakNext(false);
    }

    private String signature(List<Segment> list) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : list) {
            sb.append(s.text).append('|');
        }
        return Integer.toHexString(sb.toString().hashCode()) + "#" + list.size();
    }

    private void speakNext(boolean force) {
        if (!reading) {
            return;
        }
        while (index < segments.size()) {
            Segment s = segments.get(index++);
            if (s.text == null || s.text.isEmpty()) {
                continue;
            }
            if (!force && !spoken.add(s.text)) {
                continue;
            }
            if (force) {
                spoken.add(s.text);
            }
            tts.speak(s.text);
            return;
        }
        if (scrollTries < 12 && scrollForward()) {
            scrollTries++;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    afterScroll();
                }
            }, 800);
            return;
        }
        stopRead();
    }

    private void afterScroll() {
        if (!reading) {
            return;
        }
        AccessibilityNodeInfo root;
        try {
            root = getRootInActiveWindow();
        } catch (Exception e) {
            root = null;
        }
        if (root == null) {
            stopRead();
            return;
        }
        List<Segment> list = ScreenScanner.scan(root, getPackageName());
        if (list.isEmpty()) {
            stopRead();
            return;
        }
        String sig = signature(list);
        if (sig.equals(lastSignature)) {
            stopRead();
            return;
        }
        lastSignature = sig;
        segments.clear();
        segments.addAll(list);
        index = 0;
        speakNext(false);
    }

    private boolean scrollForward() {
        try {
            return scrollNode(getRootInActiveWindow(), 0);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean scrollNode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 40) {
            return false;
        }
        try {
            if (node.isScrollable()
                    && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true;
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                if (scrollNode(node.getChild(i), depth + 1)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public void stopRead() {
        stopQuietly();
        singleShot = false;
        if (ui != null) {
            ui.hideBar();
            ui.setBallState(Overlays.BALL_IDLE);
        }
    }

    private void stopQuietly() {
        reading = false;
        paused = false;
        focusPaused = false;
        singleShot = false;
        releaseFocus();
        if (tts != null) {
            tts.stop();
        }
    }

    // ---------------- TTS 回调 ----------------

    @Override
    public void onFinished() {
        if (singleShot) {
            singleShot = false;
            if (ui != null) {
                ui.setBallState(Overlays.BALL_IDLE);
            }
            // 一句话念完就立刻交还声音通道，被压低的音乐马上回原音量
            releaseFocus();
            return;
        }
        if (reading && !paused) {
            speakNext(false);
        }
    }

    @Override
    public void onFailed(String msg) {
        toast(msg);
        stopRead();
    }

    // ---------------- 悬浮窗交互 ----------------

    /** 单击：正在朗读就停止；没在读就给个提示。 */
    @Override
    public void onBallClick() {
        if (reading) {
            stopRead();
            return;
        }
        if (singleShot) {
            singleShot = false;
            tts.stop();
            ui.setBallState(Overlays.BALL_IDLE);
            return;
        }
        toast("双击悬浮球，再点屏幕上想听的地方");
    }

    /** 双击：进入"点哪里读哪里"状态，一次只读一处。 */
    @Override
    public void onBallDoubleTap() {
        if (ui.isPicking()) {
            ui.hidePickLayer();
            ui.setBallState(Overlays.BALL_IDLE);
            return;
        }
        stopRead();
        ui.showPickLayer();
        ui.setBallState(Overlays.BALL_PICK);
        tts.warmUp();
        toast("点一下屏幕上要朗读的文字");
    }

    /** 取词遮罩被点了一下：把那个位置上的文字读出来。 */
    @Override
    public void onPick(final float x, final float y) {
        ui.setBallState(Overlays.BALL_BUSY);
        // 先立刻取词：绝大多数情况遮罩移除后节点已经可用，不必白等。
        // 只有取不到时才等一小会儿重试（系统窗口状态刷新需要时间）。
        doPick((int) x, (int) y, 0);
    }

    private void doPick(final int x, final int y, final int attempt) {
        String text = null;
        Cand c = segmentAt(x, y);
        if (c != null) {
            text = expandText(x, y, c);
        }
        if ((text == null || text.trim().isEmpty()) && attempt > 0) {
            // 第一次没取到才用兜底扫描，保证快路径不浪费
            Segment s = nearestSegment(x, y);
            if (s != null) {
                text = s.text;
            }
        }
        if (text == null || text.trim().isEmpty()) {
            if (attempt == 0) {
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        doPick(x, y, 1);
                    }
                }, 130);
                return;
            }
            ui.setBallState(Overlays.BALL_IDLE);
            toast("这个界面没把文字开放给读屏软件，读不出来（微信、部分网页就是这样）");
            return;
        }
        speakOne(text);
    }

    // ---------------- 把点中的字扩成完整一句/一段 ----------------

    private static class NodeText {
        String text;
        Rect rect;
    }

    /** 这些是按钮/元信息，拼进去只会干扰朗读。 */
    private static final java.util.regex.Pattern NOISE = java.util.regex.Pattern.compile(
            "^(回复|展开\\s*\\d*\\s*条回复|展开|收起|作者|置顶|分享|收藏|举报|删除|复制|翻译|"
                    + "\\d+(\\.\\d+)?[万wW]?|\\d+\\s*[分钟小时天月年]前|\\d{1,2}-\\d{1,2}.*)$");

    /**
     * 命中的往往只是一个碎片（一行里的几个字）。这里往上找 1~2 层容器，
     * 把同一块区域里水平重叠、行距相连的文字拼成一句/一段再念。
     */
    private String expandText(int x, int y, Cand hit) {
        String base = hit.seg.text;
        if (hit.node == null) {
            return base;
        }
        List<NodeText> pool = new ArrayList<>();
        AccessibilityNodeInfo cur = hit.node;
        try {
            for (int lvl = 0; lvl < 3 && cur != null; lvl++) {
                pool.clear();
                collectTexts(cur, 0, pool, 150);
                if (pool.size() >= 2) {
                    break;
                }
                cur = cur.getParent();
            }
        } catch (Exception ignored) {
        }
        if (pool.size() < 2) {
            return base;
        }

        // 排序：先上后下、先左后右
        java.util.Collections.sort(pool, new java.util.Comparator<NodeText>() {
            @Override
            public int compare(NodeText a, NodeText b) {
                if (Math.abs(a.rect.top - b.rect.top) > 12) {
                    return a.rect.top - b.rect.top;
                }
                return a.rect.left - b.rect.left;
            }
        });

        // 找到包含点击位置的那一条，作为起点
        int start = -1;
        for (int i = 0; i < pool.size(); i++) {
            if (pool.get(i).rect.contains(x, y)) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            int bestD = Integer.MAX_VALUE;
            for (int i = 0; i < pool.size(); i++) {
                int cy = (pool.get(i).rect.top + pool.get(i).rect.bottom) / 2;
                if (Math.abs(cy - y) < bestD) {
                    bestD = Math.abs(cy - y);
                    start = i;
                }
            }
        }
        if (start < 0) {
            return base;
        }

        NodeText anchor = pool.get(start);
        List<NodeText> group = new ArrayList<>();
        group.add(anchor);

        // 往下接
        NodeText prev = anchor;
        for (int i = start + 1; i < pool.size(); i++) {
            NodeText n2 = pool.get(i);
            if (!connected(prev, n2, anchor)) {
                break;
            }
            group.add(n2);
            prev = n2;
        }
        // 往上接：只接紧贴着的折行，绝不把上一行的用户名/时间带进来
        prev = anchor;
        for (int i = start - 1; i >= 0; i--) {
            NodeText n2 = pool.get(i);
            if (!connectedUp(n2, prev)) {
                break;
            }
            group.add(0, n2);
            prev = n2;
        }

        StringBuilder sb = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (NodeText n2 : group) {
            String t = n2.text;
            boolean isAnchor = n2 == anchor;
            if (!isAnchor && NOISE.matcher(t).matches()) {
                continue;
            }
            if (!seen.add(t)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t);
        }
        String out = sb.toString().trim();
        if (out.isEmpty()) {
            return base;
        }
        if (out.length() > 600) {
            out = out.substring(0, 600);
        }
        return out;
    }

    /** 相邻两行是否属于同一段：行距不大 + 水平方向有重叠。 */
    private boolean connected(NodeText a, NodeText b, NodeText anchor) {
        if (a.rect.height() <= 0 || b.rect.height() <= 0) {
            return false;
        }
        float h = (a.rect.height() + b.rect.height()) / 2f;
        int gap = b.rect.top - a.rect.bottom;
        if (gap > h * 1.6f || gap < -h * 0.8f) {
            return false;
        }
        int overlap = Math.min(a.rect.right, b.rect.right) - Math.max(a.rect.left, b.rect.left);
        if (overlap <= 0) {
            return false;
        }
        // 不许跑出锚点那一列的左右太多，避免把整页都吞进来
        int leftLimit = Math.max(0, anchor.rect.left - (int) (h * 6));
        int rightLimit = anchor.rect.right + (int) (h * 6);
        return a.rect.right >= leftLimit && a.rect.left <= rightLimit;
    }

    /**
     * 向上只认"同一段落的折行"：行与行之间几乎不留缝，且左边基本对齐。
     * 抖音的评论区里，用户名单独占一行、和正文之间有间距，靠这一条就能把它挡掉。
     */
    private boolean connectedUp(NodeText a, NodeText b) {
        if (a.rect.height() <= 0 || b.rect.height() <= 0) {
            return false;
        }
        float h = (a.rect.height() + b.rect.height()) / 2f;
        int gap = b.rect.top - a.rect.bottom;
        if (gap > h * 0.18f || gap < -h * 0.5f) {
            return false;
        }
        if (Math.abs(a.rect.left - b.rect.left) > h * 0.8f) {
            return false;
        }
        return Math.min(a.rect.right, b.rect.right) - Math.max(a.rect.left, b.rect.left) > 0;
    }

    private void collectTexts(AccessibilityNodeInfo n, int depth, List<NodeText> out, int cap) {
        if (n == null || depth > 20 || out.size() >= cap) {
            return;
        }
        try {
            String t = nodeText(n);
            if (t != null) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    NodeText nt = new NodeText();
                    nt.text = t;
                    nt.rect = r;
                    out.add(nt);
                }
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                collectTexts(n.getChild(i), depth + 1, out, cap);
            }
        } catch (Exception ignored) {
        }
    }

    private void speakOne(String text) {
        grabFocus();
        ui.setBallState(Overlays.BALL_SPEAK);
        reading = false;
        paused = false;
        singleShot = true;
        tts.setRate(settings.rate());
        if (!tts.isUsable()) {
            releaseFocus();
            singleShot = false;
            ui.setBallState(Overlays.BALL_IDLE);
            toast("语音引擎异常：" + tts.statusText() + "，请到设置里的「语音引擎」检查");
            return;
        }
        if (tts.ensureAudible()) {
            toast("媒体音量为 0，已自动调高");
        }
        tts.speak(text);
    }

    /** 精确命中失败时的兜底：全屏扫一遍文字，读离点击点最近的那块。 */
    private Segment nearestSegment(int x, int y) {
        List<Segment> list = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                        continue;
                    }
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null) {
                        continue;
                    }
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null && getPackageName().contentEquals(pkg)) {
                        continue;
                    }
                    list.addAll(ScreenScanner.scan(root, getPackageName()));
                }
            }
        } catch (Exception ignored) {
        }
        if (list.isEmpty()) {
            try {
                list = ScreenScanner.scan(getRootInActiveWindow(), getPackageName());
            } catch (Exception ignored) {
            }
        }
        Segment best = null;
        double bestDist = Double.MAX_VALUE;
        for (Segment s : list) {
            double cx = (s.rect.left + s.rect.right) / 2.0;
            double cy = (s.rect.top + s.rect.bottom) / 2.0;
            double d = Math.sqrt((cx - x) * (cx - x) + (cy - y) * (cy - y));
            if (d < bestDist) {
                bestDist = d;
                best = s;
            }
        }
        int limit = getResources().getDisplayMetrics().heightPixels / 4;
        return (best != null && bestDist <= limit) ? best : null;
    }


    // ---------------- 诊断 ----------------

    @Override
    public void onBallLongPress() {
        if (ui.isPicking()) {
            ui.hidePickLayer();
        }
        ui.showPanel(buildDiagnostics());
    }

    /** 长按悬浮球时生成：这个界面的节点树到底能不能读到文字。 */
    public String buildDiagnostics() {
        StringBuilder sb = new StringBuilder();
        try {
            int flags = getServiceInfo().flags;
            boolean canWin = (flags & AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) != 0;
            try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            sb.append("触摸探索：").append(am != null && am.isTouchExplorationEnabled() ? "已开启" : "未开启")
                    .append("\n");
        } catch (Throwable ignored) {
        }
        sb.append("多窗口能力：").append(canWin ? "已开启" : "未开启").append("\n");
        } catch (Exception ignored) {
        }
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            sb.append("窗口数：").append(wins == null ? 0 : wins.size()).append("\n");
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) {
                        continue;
                    }
                    AccessibilityNodeInfo r = w.getRoot();
                    String pkg = "null";
                    int texts = 0;
                    int all = 0;
                    try {
                        if (r != null) {
                            CharSequence p = r.getPackageName();
                            pkg = p == null ? "null" : p.toString();
                            texts = countTextNodes(r, 0);
                            all = countAllNodes(r, 0);
                        }
                    } catch (Exception ignored) {
                    }
                    sb.append("· type=").append(w.getType())
                            .append(w.isActive() ? " 作用中" : "")
                            .append(" 文字节点=").append(texts)
                            .append("/总节点=").append(all)
                            .append(" ").append(pkg).append("\n");
                }
            }
        } catch (Exception e) {
            sb.append("getWindows 异常：").append(e.getMessage()).append("\n");
        }
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                sb.append("活动窗口：null\n");
            } else {
                sb.append("活动窗口 ").append(root.getPackageName())
                        .append("，文字节点 ").append(countTextNodes(root, 0)).append(" 个\n");
                sb.append("采样：\n");
                sample(root, 0, sb, new int[]{0});
            }
        } catch (Exception e) {
            sb.append("活动窗口异常：").append(e.getMessage()).append("\n");
        }
        return sb.toString();
    }

    private int countAllNodes(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 60) {
            return 0;
        }
        int c = 1;
        try {
            for (int i = 0; i < n.getChildCount(); i++) {
                c += countAllNodes(n.getChild(i), depth + 1);
            }
        } catch (Exception ignored) {
        }
        return c;
    }

    private int countTextNodes(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 60) {
            return 0;
        }
        int c = 0;
        try {
            CharSequence t = n.getText();
            if (t != null && t.toString().trim().length() > 0) {
                c++;
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                c += countTextNodes(n.getChild(i), depth + 1);
            }
        } catch (Exception ignored) {
        }
        return c;
    }

    private void sample(AccessibilityNodeInfo n, int depth, StringBuilder sb, int[] left) {
        if (n == null || depth > 60 || left[0] >= 6) {
            return;
        }
        try {
            CharSequence t = n.getText();
            if (t != null && t.toString().trim().length() > 0) {
                String s = t.toString().trim().replace('\n', ' ');
                if (s.length() > 26) {
                    s = s.substring(0, 26) + "…";
                }
                sb.append("  ").append(s).append("\n");
                left[0]++;
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                sample(n.getChild(i), depth + 1, sb, left);
            }
        } catch (Exception ignored) {
        }
    }

    /** 设置页的「试听一句话」。 */
    public void speakTest() {
        if (tts == null) {
            toast("服务还没就绪");
            return;
        }
        if (!tts.isUsable()) {
            ui.setBallState(Overlays.BALL_IDLE);
            toast("语音引擎异常：" + tts.statusText());
            return;
        }
        if (tts.ensureAudible()) {
            toast("媒体音量为 0，已自动调高");
        }
        grabFocus();
        singleShot = true;
        tts.setRate(settings.rate());
        tts.speak("你好，这是点读屏的语音测试。能听到这句话，就说明语音引擎正常。");
        toast("引擎：" + tts.statusText());
    }

    /** 用户去系统里改过 TTS 语言后回来，重建一次引擎，确保语言立刻跟上。 */
    public void reloadEngine() {
        if (settings == null) {
            return;
        }
        try {
            if (reading) {
                stopRead();
            }
            if (tts != null) {
                tts.stop();
                tts.shutdown();
            }
        } catch (Exception ignored) {
        }
        tts = new TtsPlayer(this, this);
        tts.setRate(settings.rate());
    }

    public String ttsStatusText() {
        return tts == null ? "未初始化" : tts.statusText();
    }

    /** 命中的候选节点。面积越小越精确。 */
    private static class Cand {
        Segment seg;
        AccessibilityNodeInfo node;
        long area;
        boolean visible;
        boolean clickable;
    }

    /**
     * 在屏幕坐标处找最精确的文字节点。
     * 关键：抖音这类 App 有一个覆盖全屏的手势层（contentDescription 是"暂停视频"），
     * 如果只取"第一个命中"的节点就会被它吃掉。所以这里收集所有命中点，
     * 再挑面积最小的那个——面积最小 = 最贴近你手指的那块文字。
     */
    private Cand segmentAt(int x, int y) {
        List<Cand> cands = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) {
                        continue;
                    }
                    if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                        continue;
                    }
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null) {
                        continue;
                    }
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null && getPackageName().contentEquals(pkg)) {
                        continue;
                    }
                    collectCandidates(root, x, y, 0, cands, new int[]{0});
                }
            }
        } catch (Exception ignored) {
        }
        if (cands.isEmpty()) {
            try {
                collectCandidates(getRootInActiveWindow(), x, y, 0, cands, new int[]{0});
            } catch (Exception ignored) {
            }
        }
        return pickBest(cands);
    }

    private void collectCandidates(AccessibilityNodeInfo node, int x, int y, int depth,
                                   List<Cand> out, int[] visited) {
        if (node == null || depth > 80 || visited[0] > 3000 || out.size() > 400) {
            return;
        }
        visited[0]++;
        try {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            boolean hit = r.contains(x, y);
            if (hit) {
                String text = nodeText(node);
                if (text != null) {
                    Cand c = new Cand();
                    c.node = node;
                    c.seg = new Segment(text, new Rect(r));
                    c.area = (long) r.width() * (long) r.height();
                    c.visible = node.isVisibleToUser();
                    c.clickable = node.isClickable();
                    out.add(c);
                }
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                collectCandidates(node.getChild(i), x, y, depth + 1, out, visited);
            }
        } catch (Exception ignored) {
        }
    }

    private String nodeText(AccessibilityNodeInfo node) {
        try {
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
            if (text == null) {
                return null;
            }
            text = text.trim().replace('\n', ' ').replaceAll("\\s+", " ");
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            return null;
        }
    }

    private Cand pickBest(List<Cand> cands) {
        Cand best = null;
        for (Cand c : cands) {
            if (best == null) {
                best = c;
                continue;
            }
            // 优先可见的
            if (c.visible != best.visible) {
                if (c.visible) {
                    best = c;
                }
                continue;
            }
            // 再优先非按钮（按钮通常是"回复""展开"这类功能件，文字很短）
            if (c.clickable != best.clickable) {
                if (!c.clickable && c.seg.text.length() > 1) {
                    best = c;
                }
                continue;
            }
            // 最后取面积最小的
            if (c.area < best.area) {
                best = c;
            }
        }
        return best;
    }

    @Override
    public void onPlayPause() {
        if (!reading) {
            return;
        }
        if (paused) {
            paused = false;
            ui.setPlayState(true);
            index = Math.max(0, index - 1);
            speakNext(true);
        } else {
            paused = true;
            ui.setPlayState(false);
            tts.stop();
        }
    }

    @Override
    public void onPrev() {
        if (!reading) {
            return;
        }
        tts.stop();
        paused = false;
        ui.setPlayState(true);
        index = Math.max(0, index - 2);
        speakNext(true);
    }

    @Override
    public void onNext() {
        if (!reading) {
            return;
        }
        tts.stop();
        paused = false;
        ui.setPlayState(true);
        speakNext(true);
    }

    @Override
    public void onSlower() {
        changeRate(-0.15f);
    }

    @Override
    public void onFaster() {
        changeRate(0.15f);
    }

    private void changeRate(float delta) {
        float r = settings.rate() + delta;
        r = Math.max(0.4f, Math.min(2.5f, r));
        settings.setRate(r);
        if (tts != null) {
            tts.setRate(r);
        }
        toast("语速 " + String.format("%.2f", r) + "x");
    }

    @Override
    public void onClose() {
        stopRead();
    }

    @Override
    public void onReadSelection() {
        if (selectedText == null || selectedText.isEmpty()) {
            return;
        }
        if (reading) {
            stopRead();
        }
        grabFocus();
        singleShot = true;
        tts.setRate(settings.rate());
        tts.speak(selectedText);
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}
