package com.diandu.screen;

import android.content.Context;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 系统 TTS 的薄封装：负责初始化、语速、分段朗读、以及"这段念完了"的回调。
 */
public class TtsPlayer implements TextToSpeech.OnInitListener {

    public interface Callback {
        void onFinished();

        void onFailed(String msg);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Callback callback;
    private final Context ctx;

    private TextToSpeech tts;
    private boolean ready = false;
    private boolean broken = false;
    private float rate = 1.0f;
    private String pendingText;
    private String activeLastId;
    private int counter = 0;
    private String engineName = "";
    private int langResult = Integer.MIN_VALUE;
    /** App 内指定的语言 tag，空 = 跟随引擎。 */

    public TtsPlayer(Context ctx, Callback cb) {
        this.ctx = ctx.getApplicationContext();
        this.callback = cb;
        try {
            tts = new TextToSpeech(this.ctx, this);
        } catch (Exception e) {
            broken = true;
            notifyFailed("语音引擎初始化失败：" + e.getMessage());
        }
    }

    /** 给设置页显示的状态文案。 */
    public String statusText() {
        if (broken) {
            return "不可用";
        }
        if (!ready) {
            return "初始化中…";
        }
        if (langResult == TextToSpeech.LANG_MISSING_DATA) {
            return "缺中文语音包";
        }
        if (langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            return "不支持中文";
        }
        return engineName.isEmpty() ? "正常" : engineName;
    }

    public boolean isUsable() {
        return ready && !broken
                && langResult != TextToSpeech.LANG_MISSING_DATA
                && langResult != TextToSpeech.LANG_NOT_SUPPORTED;
    }

    /** 媒体音量为 0 时很多人以为是"没声音"，这里自动抬一下。返回是否动过音量。 */
    public boolean ensureAudible() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return false;
            }
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (v == 0) {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, max / 3), 0);
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) {
            broken = true;
            notifyFailed("系统没有可用的语音引擎，请先在系统设置里安装/开启「文字转语音」");
            return;
        }
        try {
            try {
                engineName = tts.getDefaultEngine();
            } catch (Exception ignored) {
            }
            // 语言完全由系统引擎决定，App 不指定、不覆盖
            try {
                langResult = tts.getLanguage() == null
                        ? TextToSpeech.LANG_MISSING_DATA : TextToSpeech.LANG_AVAILABLE;
            } catch (Exception e) {
                langResult = TextToSpeech.LANG_AVAILABLE;
            }
            tts.setSpeechRate(rate);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    if (utteranceId != null && utteranceId.equals(activeLastId)) {
                        activeLastId = null;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (callback != null) {
                                    callback.onFinished();
                                }
                            }
                        });
                    }
                }

                @Override
                public void onError(String utteranceId) {
                    if (utteranceId != null && utteranceId.equals(activeLastId)) {
                        activeLastId = null;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (callback != null) {
                                    callback.onFinished();
                                }
                            }
                        });
                    }
                }
            });
            ready = true;
            warmUp();
            if (pendingText != null) {
                String t = pendingText;
                pendingText = null;
                speakNow(t);
            }
        } catch (Exception e) {
            broken = true;
            notifyFailed("语音引擎设置失败：" + e.getMessage());
        }
    }

    private boolean isEnglish() {
        try {
            Locale l = tts.getLanguage();
            return l != null && "en".equals(l.getLanguage());
        } catch (Exception e) {
            return false;
        }
    }

    public void setRate(float r) {
        rate = Math.max(0.3f, Math.min(2.5f, r));
        try {
            if (tts != null) {
                tts.setSpeechRate(rate);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 预热：用 0 音量念一个极短的字，把合成引擎叫醒，
     * 真正要念的时候就不用再等引擎冷启动。
     */
    public void warmUp() {
        if (!ready || broken || tts == null) {
            return;
        }
        try {
            Bundle p = new Bundle();
            p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0f);
            tts.speak(isEnglish() ? "a" : "的", TextToSpeech.QUEUE_FLUSH, p, "warm");
        } catch (Exception ignored) {
        }
    }

    public void speak(String text) {
        if (text == null || text.trim().isEmpty() || broken) {
            return;
        }

        if (!ready) {
            pendingText = text;
            return;
        }
        speakNow(text);
    }

    public void stop() {
        activeLastId = null;
        try {
            if (tts != null) {
                tts.stop();
            }
        } catch (Exception ignored) {
        }
    }

    public void shutdown() {
        activeLastId = null;
        try {
            if (tts != null) {
                tts.stop();
                tts.shutdown();
            }
        } catch (Exception ignored) {
        }
    }

    private void speakNow(String text) {
        try {
            List<String> chunks = split(text);
            for (int i = 0; i < chunks.size(); i++) {
                String id = "s" + (++counter) + "_" + i;
                if (i == chunks.size() - 1) {
                    activeLastId = id;
                }
                Bundle params = new Bundle();
                // 只有在真的还在念时才清队列（清队列会让引擎重来一遍，更慢）
                boolean speakingNow;
                try {
                    speakingNow = tts.isSpeaking();
                } catch (Exception e) {
                    speakingNow = false;
                }
                int mode = (i == 0 && speakingNow) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                tts.speak(chunks.get(i), mode, params, id);
            }
        } catch (Exception e) {
            notifyFailed("朗读失败：" + e.getMessage());
        }
    }

    /** 太长的文字切成句子，避免 TTS 单次长度上限被截断。 */
    private List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text.length() <= 200) {
            out.add(text);
            return out;
        }
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean stop = c == '。' || c == '！' || c == '？' || c == '；' || c == '，'
                    || c == '.' || c == '!' || c == '?' || c == ';' || c == ',';
            if (stop && i - start >= 1) {
                out.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            out.add(text.substring(start));
        }
        // 兜底：单块仍超过 1000 字就硬切
        List<String> fixed = new ArrayList<>();
        for (String s : out) {
            if (s.length() <= 1000) {
                fixed.add(s);
                continue;
            }
            for (int i = 0; i < s.length(); i += 500) {
                fixed.add(s.substring(i, Math.min(s.length(), i + 500)));
            }
        }
        if (fixed.isEmpty()) {
            fixed.add(text);
        }
        return fixed;
    }

    private void notifyFailed(final String msg) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (callback != null) {
                    callback.onFailed(msg);
                }
            }
        });
    }
}
