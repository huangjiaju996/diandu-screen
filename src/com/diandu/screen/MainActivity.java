package com.diandu.screen;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView statusText;
    private TextView rateText;
    private TextView engineText;
    private CustomSwitch swBall;
    private SeekBar sbRate;
    private SeekBar sbAlpha;
    private SeekBar sbSize;
    private TextView sizeText;
    private TextView alphaText;
    private Prefs settings;
    /** 是不是刚从系统「文字转语音设置」回来，回来要重建引擎。 */
    private boolean backFromTts = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        settings = new Prefs(this);

        statusText = (TextView) findViewById(R.id.statusText);
        rateText = (TextView) findViewById(R.id.rateText);
        engineText = (TextView) findViewById(R.id.engineText);
        swBall = (CustomSwitch) findViewById(R.id.swBall);
        sbRate = (SeekBar) findViewById(R.id.sbRate);
        sbAlpha = (SeekBar) findViewById(R.id.sbAlpha);
        sbSize = (SeekBar) findViewById(R.id.sbSize);
        sizeText = (TextView) findViewById(R.id.sizeText);
        alphaText = (TextView) findViewById(R.id.alphaText);

        // iOS 风格滑块的填充色：语速用系统蓝，另外两条沿用主题绿
        ((IosSeekBar) sbRate).setFilledColor(getColor(R.color.ios_blue));
        ((IosSeekBar) sbAlpha).setFilledColor(getColor(R.color.ios_green));
        ((IosSeekBar) sbSize).setFilledColor(getColor(R.color.ios_green));

        // 松手时让数值标签弹一下，和滑块的回弹对上
        ((IosSeekBar) sbRate).setOnReleaseListener(new IosSeekBar.ReleaseListener() {
            @Override
            public void onRelease() {
                bounce(rateText);
            }
        });
        ((IosSeekBar) sbAlpha).setOnReleaseListener(new IosSeekBar.ReleaseListener() {
            @Override
            public void onRelease() {
                bounce(alphaText);
            }
        });
        ((IosSeekBar) sbSize).setOnReleaseListener(new IosSeekBar.ReleaseListener() {
            @Override
            public void onRelease() {
                bounce(sizeText);
            }
        });

        setupAuthorLine();

        findViewById(R.id.btnVoiceTest).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ReadService svc = ReadService.get();
                if (svc == null) {
                    Toast.makeText(MainActivity.this, "请先开启无障碍服务", Toast.LENGTH_SHORT).show();
                    openAccessibilitySettings();
                    return;
                }
                svc.speakTest();
            }
        });

        findViewById(R.id.btnEngine).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openTtsSettings();
            }
        });

        swBall.setChecked(settings.showBall());
        int progress = (int) Math.round((settings.rate() - 0.4f) / (2.5f - 0.4f) * 100);
        sbRate.setProgress(Math.max(0, Math.min(100, progress)));
        updateRateLabel(settings.rate());
        syncAlpha(settings.ballIdleAlpha());
        syncSize(settings.ballScale());

        findViewById(R.id.btnOpen).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccessibilitySettings();
            }
        });

        swBall.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                settings.setShowBall(checked);
                applyToService();
            }
        });

        sbRate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float rate = snapRate(0.4f + p / 100f * (2.5f - 0.4f));
                updateRateLabel(rate);
                if (fromUser) {
                    settings.setRate(rate);
                    ReadService svc = ReadService.get();
                    if (svc != null) {
                        svc.applySettings();
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });

        sbAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float a = 0.1f + p / 100f * 0.9f;
                alphaText.setText(Math.round(a * 100) + "%");
                if (fromUser) {
                    settings.setBallIdleAlpha(a);
                    applyToService();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });

        sbSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float s = 0.5f + p / 100f * 1.5f;
                sizeText.setText(Math.round(s * 100) + "%");
                if (fromUser) {
                    settings.setBallScale(s);
                    applyToService();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });

    }

    private void syncSize(float scale) {
        int p = Math.round((scale - 0.5f) / 1.5f * 100f);
        sbSize.setProgress(Math.max(0, Math.min(100, p)));
        sizeText.setText(Math.round(scale * 100) + "%");
    }

    private void syncAlpha(float a) {
        int p = (int) Math.round((a - 0.1f) / 0.9f * 100);
        sbAlpha.setProgress(Math.max(0, Math.min(100, p)));
        alphaText.setText(Math.round(a * 100) + "%");
    }

    /** 把连续值吸附到 0.05 一格；离 1.00 很近时直接锁死 1.00，正好卡停。 */
    private static float snapRate(float raw) {
        if (Math.abs(raw - 1.0f) <= 0.032f) return 1.0f;
        return Math.round(raw / 0.05f) * 0.05f;
    }

    /** 数值变化时的小回弹：先放大一点，再带过冲收回去。 */
    private void bounce(View v) {
        v.animate().cancel();
        v.setScaleX(1.12f);
        v.setScaleY(1.12f);
        v.animate().scaleX(1f).scaleY(1f)
                .setDuration(240)
                .setInterpolator(new android.view.animation.OvershootInterpolator(3f))
                .start();
    }

    private void updateRateLabel(float rate) {
        rateText.setText(String.format("%.2fx", rate));
    }

    /** 只刷新引擎状态那一行文字，不动开关状态。 */
    private void refreshEngine() {
        ReadService svc = ReadService.get();
        if (svc == null) {
            engineText.setText("未开启");
            engineText.setTextColor(getColor(R.color.ios_gray));
            return;
        }
        String st = svc.ttsStatusText();
        engineText.setText(st);
        boolean bad = st.contains("不可用") || st.contains("缺") || st.contains("不支持")
                || st.contains("初始化中");
        engineText.setTextColor(getColor(bad ? R.color.ios_red : R.color.ios_gray));
    }

    private void applyToService() {
        ReadService svc = ReadService.get();
        if (svc != null) {
            svc.applySettings();
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(this, "在列表里找到「点读屏」并打开开关", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "打不开无障碍设置，请手动到 设置-辅助功能 里开启", Toast.LENGTH_LONG).show();
        }
    }

    /** 通过系统设置判断无障碍服务是否已开启（比只看静态实例更可靠）。 */
    private boolean isServiceEnabled() {
        if (ReadService.get() != null) {
            return true;
        }
        try {
            String expected = getPackageName() + "/" + ReadService.class.getName();
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(enabled)) {
                return false;
            }
            return enabled.contains(expected) || enabled.contains(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean on = isServiceEnabled();
        if (on) {
            statusText.setText("已开启");
            statusText.setTextColor(getColor(R.color.ios_green));
        } else {
            statusText.setText("未开启");
            statusText.setTextColor(getColor(R.color.ios_red));
        }
        swBall.setChecked(settings.showBall());
        syncAlpha(settings.ballIdleAlpha());
        syncSize(settings.ballScale());

        if (backFromTts) {
            backFromTts = false;
            final ReadService svc0 = ReadService.get();
            if (svc0 != null) {
                // 引擎在系统里换过语言，旧实例会缓存老语言，这里重建一次
                svc0.reloadEngine();
                for (int delay : new int[]{600, 1400, 2400}) {
                    statusText.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            refreshEngine();
                        }
                    }, delay);
                }
            }
        }
        applyToService();

        refreshEngine();
    }

    /** 跳到系统的「文字转语音」设置，用来换引擎或下载中文语音包。 */
    private void openTtsSettings() {
        backFromTts = true;
        try {
            startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "打不开系统设置，请手动到 设置-辅助功能-文字转语音 里查看", Toast.LENGTH_LONG).show();
        }
    }

    /** 设置页底部署名：B站部分做成可点的蓝色超链接 */
    private void setupAuthorLine() {
        TextView author = (TextView) findViewById(R.id.authorLine);
        if (author == null) return;
        final String full = "作者：我的风险 · B站 @我的风险";
        SpannableString sp = new SpannableString(full);
        int start = full.indexOf("B站");
        if (start >= 0) {
            ClickableSpan link = new ClickableSpan() {
                @Override public void onClick(View widget) { openBilibili(); }
                @Override public void updateDrawState(TextPaint ds) {
                    ds.setColor(0xFF007AFF);
                    ds.setUnderlineText(true);
                }
            };
            sp.setSpan(link, start, full.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        author.setText(sp);
        author.setMovementMethod(LinkMovementMethod.getInstance());
        author.setHighlightColor(0x00000000);
    }

    /** 优先用哔哩哔哩 App 打开主页，没装才退回浏览器 */
    private void openBilibili() {
        final String mid = "3493265426877096";
        // 1) 隐式 deep link：不指名包名，谁注册了这个 scheme 就交给谁（B站全系都认）
        String[] schemes = {
                "bilibili://space/" + mid,
                "bilibili://author/" + mid,
                "bilibili://user/" + mid
        };
        for (String u : schemes) {
            if (tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse(u)), null)) return;
        }
        // 2) 显式点名两个已知包名（国内版 / 国际版），用网页链接让 App 自己接管
        final String web = "https://space.bilibili.com/" + mid;
        String[] pkgs = {"tv.danmaku.bili", "com.bilibili.app.in"};
        for (String p : pkgs) {
            if (tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse(web)), p)) return;
        }
        // 3) 最后交给系统浏览器
        if (!tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse(web)), null)) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 启动一次 Intent，成功返回 true；被系统拒绝或没有应用能处理时返回 false */
    private boolean tryStart(Intent i, String pkg) {
        try {
            if (pkg != null) i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
