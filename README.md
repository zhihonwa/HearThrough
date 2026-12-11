# 听透 / HearThrough

听透是一款专注外语精听的本地 Android 应用。它把 LRC 字幕与音频同步显示，带你以「盲听 → 原文 / 对照」的方式反复聆听，直到真正听透。

所有音频和字幕都在设备本地处理，不会上传到服务器。

<p align="center">
  <img src="screenshots/playwithsubtitiles.jpg" width="320" alt="听透 / HearThrough 应用截图：字幕跟随播放滚动并高亮当前句">
</p>

当前版本：**v1.20**

## 功能特性

- **整篇连播**：不按段落拆开，整篇连贯播放；默认持续循环，直到用户主动暂停。
- **盲听**：未选择「原文 / 对照」时，只播放音频、不显示字幕，先抓住大意与语气。
- **字幕对照**：支持原文与双语对照两种显示方式。
- **卡拉 OK 字幕**：字幕框置顶显示全部字幕，随播放按句向上滚动，并高亮当前播放的句子。
- **AB 循环**：拖动字幕上的 A（绿）/ B（红）标记选定区间，点击播放即可在该区间内反复循环精听。
- **后台播放**：切换到其他应用后仍可继续播放，并显示播放通知。
- **自动查找字幕**：选择音频后，自动加载同目录下同名 `.lrc` 字幕（`lesson.lrc`、`lesson.en.lrc` 均算同名），无需弹出文件选择框；首次使用需一次性授权音频所在文件夹（Android 平台限制：单文件授权无法读取同目录文件）。
- **字幕选择过滤**：手动选择字幕时仅列出 `.lrc` 文件，其它文件不可选。
- **最近文件恢复**：重新打开应用时自动恢复上次选择的音频和字幕。

## 使用方式

1. 打开应用，点击「音频」选择 MP3 文件。
2. 应用会自动匹配同目录下同名 `.lrc` 字幕；也可以手动选择原文字幕和翻译字幕。
3. 点击「播放」开始整篇聆听；未选择任何字幕按钮时进入盲听状态。
4. 需要对照时，点选「原文 / 对照」，字幕会随音频滚动并高亮当前句。
5. 随时点击「暂停」停止播放；再次点击「播放」继续。

Android 13 及以上系统会请求通知权限，用于后台播放通知。若部分手机在后台停止播放，请在系统设置中允许本应用后台运行或关闭电池优化。

## 支持的格式

- 音频：MP3
- 字幕：LRC（Lyrics）

LRC 字幕使用毫秒级时间标签格式（只记录开始时间）：

```text
[06:24.265]某一句字幕文本
```

字幕分段规则：

- LRC 每一行 `[时间]文本` 即一个练习段落。
- LRC 只有开始时间，段落结束时间由下一段的开始时间自动推导，最后一段以音频总时长为结束。
- 时间戳支持 `[mm:ss]`、`[mm:ss.ff]`、`[mm:ss.fff]`，解析与显示均精确到毫秒。
- 不再使用 `---分段标记---`，也不再按时间间隔 / 文本长度自动合并。

## 本地构建

环境要求：

- JDK 17
- Android SDK Platform 34
- Gradle Wrapper（仓库已包含）

构建 debug APK：

```bash
./gradlew :app:assembleDebug
```

构建产物：

```text
app/build/outputs/apk/debug/app-debug.apk
```

按项目约定复制到 `dist/`：

```bash
cp app/build/outputs/apk/debug/app-debug.apk "dist/听透-v1.20-debug.apk"
```

版本号以 `app/build.gradle.kts` 中的 `versionName` 为准，同时保持 `app/src/main/res/values/strings.xml` 中的 `version_label` 和关于弹窗版本号一致。

## 自动构建与发布

仓库包含 GitHub Actions 工作流：`.github/workflows/release.yml`。

推送版本 tag 会自动触发构建：

```bash
git tag v1.20
git push origin v1.20
```

工作流会：

1. 读取 `app/build.gradle.kts` 中的 `versionName`。
2. 构建 debug APK。
3. 将 APK 重命名为 `听透-v{versionName}-debug.apk`，例如 `听透-v1.15-debug.apk`。
4. 上传构建产物到 Actions Artifact。
5. 创建对应的 GitHub Release 并附带 APK。

工作流构建的是 debug 签名 APK，适合直接安装测试；如需上架应用商店，请另行配置 release 签名。

## 项目结构

```text
.
├── app/
│   ├── build.gradle.kts                 # 应用版本、SDK 和构建配置
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/example/hearthrough/
│       │   ├── MainActivity.kt          # 主界面、播放控制、字幕同步与高亮
│       │   ├── SubtitleParser.kt        # LRC / 时间轴解析与分段
│       │   ├── Lesson.kt                # 段落材料与示例内容
│       │   └── PlaybackService.kt       # 后台播放通知与 WakeLock
│       └── res/                         # 布局、样式、颜色和字符串资源
├── dist/                                # 本地构建的 APK
├── .github/workflows/release.yml        # tag 触发的 APK 构建与发布工作流
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew
```

## 隐私说明

- 音频、字幕和练习进度均在设备本地处理。
- 应用不会上传音频、字幕或学习记录。
- 后台播放仅用于保持音频继续播放，不涉及网络传输。

## 已知限制

- 当前音频仅支持 MP3。
- 当前字幕使用 LRC 格式。

