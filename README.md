# 点读屏 DianDu Ping

> 双击悬浮球，点屏幕哪里就读哪里。安卓版 iOS「朗读屏幕」。

安卓上一个极小的应用：屏幕边上的小方球双击一下，界面浮现一层淡遮罩，然后用手指点任意一段文字，它就用系统语音把这句话念出来。不用长按选中、不用调出菜单、不用复制粘贴。

- 安装包 199 KB，无广告、无弹窗、无后台常驻通知
- 全程离线：不申请网络权限、不含任何统计与第三方 SDK、不上传任何内容
- 纯 Java + 原生控件，无 AndroidX、无 Kotlin、无 Gradle，命令行可直接构建
- 要求 Android 8.0（API 26）及以上，已适配到 Android 14（API 34）

## 下载

[**点这里下载 点读屏 1.0（199 KB）**](https://github.com/huangjiaju996/diandu-screen/releases/download/v1.0/diandu-screen-1.0.apk)

也可以在 **[Releases](https://github.com/huangjiaju996/diandu-screen/releases/latest)** 页面下载 `diandu-screen-1.0.apk`，传到手机安装即可。

## 安装

1. 把 APK 传到手机并安装（首次会提示允许「安装未知应用」）
2. 打开 App，点「去开启无障碍服务」
3. 在系统列表里找到「点读屏」，打开开关，确认弹窗
4. 回到桌面，屏幕边上会出现小方球，拖到顺手的位置

## 用法

- **双击悬浮球** → 进入点读状态，点哪句话就读哪句，一次读一处
- **双击悬浮球** → 退出点读状态
- **单击悬浮球** → 停止朗读
- **长按悬浮球** → 显示当前界面的诊断信息
- 设置页可调语速、悬浮球大小、闲置透明度；下拉通知栏磁贴可快速显示/隐藏悬浮球

## 已知限制

- 只能读到「通过无障碍接口暴露的文字」，自己绘制界面的 App（部分 Flutter / 游戏 / 阅读器）可能读不出
- **不支持微信**：微信关闭了无障碍节点，整个窗口只暴露 1 个节点、文字节点为 0，任何读屏工具都读不到，不是本应用能解决的
- 图片、截图、视频封面、游戏画面里的字读不到（属于图像识别，本项目未实现）
- 音色取决于手机安装的语音引擎（Google 语音、讯飞等），本应用只负责把文字交给系统 TTS

## 隐私

不联网、不申请网络权限、不收集任何信息。启用无障碍服务后，应用仅在本机读取当前屏幕上的文字并交给系统语音引擎朗读，不截屏、不保存、不传输任何屏幕内容与个人信息。

## 构建

不需要 Android Studio，只需要 JDK 17 和 Android SDK（platforms;android-34、build-tools;34.0.0）。

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
bash build.sh
```

构建流程：aapt2 compile → aapt2 link → javac → d8 → zipalign → apksigner，产物为 `点读屏-1.0.apk`。上传到 Releases 时改名为 `diandu-screen-1.0.apk`——GitHub 会丢弃附件名里的中文，只留英文和数字。

签名需要自备 keystore：`build.sh` 会自动生成 `build/ks.jks`，正式发布请换成你自己的。

## 目录

```
AndroidManifest.xml            应用清单：无障碍服务、控制中心磁贴
res/xml/read_service.xml       无障碍服务能力声明
res/layout/activity_main.xml   设置页
res/values/                    应用名、配色、主题
res/mipmap-*/ic_launcher.png   图标（5 档尺寸）
src/com/diandu/screen/
  MainActivity.java            设置页与引导
  ReadService.java             无障碍服务 + 朗读调度（核心）
  ScreenScanner.java           节点树 → 有序文字段落
  TtsPlayer.java               系统 TTS 封装
  Overlays.java                悬浮球 / 遮罩 / 诊断面板
  BallTileService.java         控制中心磁贴
  IosSeekBar.java              iOS 风格滑条
  CustomSwitch.java            iOS 风格开关
  Prefs.java                   设置存储
  Segment.java                 段落数据
tools/IconGen.java             旧版图标生成脚本（构建已跳过）
```

## 作者

B站 [@我的风险](https://space.bilibili.com/3493265426877096)（UID 3493265426877096）

用出问题欢迎来 B 站评论区或 Issues 说，能改的都会改。
