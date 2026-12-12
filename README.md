# 视频转 MP3

[![Android CI](https://github.com/FIVchaofan/switchMp3/actions/workflows/android.yml/badge.svg)](https://github.com/FIVchaofan/switchMp3/actions/workflows/android.yml)
[![Latest Release](https://img.shields.io/github/v/release/FIVchaofan/switchMp3?display_name=release)](https://github.com/FIVchaofan/switchMp3/releases/latest)
[![License](https://img.shields.io/github/license/FIVchaofan/switchMp3)](LICENSE)

一个完全在 Android 设备本地运行的视频转音频 App：选择视频 → 提取音轨 → 直接生成 MP3。视频不会上传到服务器，应用本身也没有申请网络权限。

代码仓库：<https://github.com/FIVchaofan/switchMp3>

![首页](screenshots/01-home.png)

## 功能

- 从系统文件选择器 / 相册中选择视频（SAF，`video/*`），支持 MP4、MOV、MKV 等常见容器
- 读取视频缩略图、时长、大小和分辨率
- 输出 **MP3**，可选 **128 / 192 / 320 kbps**，采样率 44.1 kHz
- 使用 FFmpegKit + LAME 在设备内解码音轨并编码 MP3
- 前台服务执行转换，切到后台也能继续；通知栏显示进度并支持取消
- 转换完成后自动保存到系统音乐库：`音乐/SwitchMp3/`
- 转换历史保存在本机，支持直接播放、**重命名**、分享、删除
- **应用内在线播放**：播放/暂停、拖动进度、前进/后退 10 秒，不需要跳转外部播放器
- **文件管理页**：查看全部已转换文件（最多保留最近 100 条记录），集中重命名、分享、删除
- 主界面展示最近 4 个文件，其余文件在「文件管理」中查看
- 重命名会同时修改实际文件名和媒体库标题，自动保留 `.mp3` 扩展名
- 同名文件自动命名为 `xxx (2).mp3`，不会覆盖原文件
- 没有音轨的视频会在选择后直接提示，不会发起无效转换

| 选择视频 | 最近转换 |
| --- | --- |
| ![选择视频](screenshots/02-selected.png) | ![最近转换](screenshots/03-converted.png) |

| 应用内播放 | 文件管理 |
| --- | --- |
| ![播放器](screenshots/07-player.png) | ![文件管理](screenshots/08-files.png) |

无音轨提示：

![无音轨](screenshots/04-no-audio.png)

重命名：点击历史记录右侧的铅笔按钮，输入新名称；同名或非法字符会直接提示。

| 输入新名称 | 保存成功 |
| --- | --- |
| ![重命名](screenshots/05-rename.png) | ![重命名成功](screenshots/06-rename-success.png) |

## 下载与安装

从 [GitHub Releases](https://github.com/FIVchaofan/switchMp3/releases/latest) 下载最新 APK。

当前发布版本：**v1.2.0**

- 资产：`switchmp3-1.2.0-debug.apk`
- 大小：约 50 MB
- 安装需要开启“允许安装未知来源应用”

安装方式：

```powershell
adb install -r switchmp3-1.2.0-debug.apk
```

也可以把 APK 传到手机上直接点击安装。

APK SHA-256：

```text
43980EC13565594928EF53A4DBD837D9EA3C2E001B6102D3A52C04FB5815A47F
```

> 当前 APK 使用 Android debug 签名，适合自用和测试。正式发布到应用商店前，请配置自己的 release keystore。

### 系统要求

- Android 8.0（API 26）及以上
- 64 位设备（`arm64-v8a`，模拟器为 `x86_64`）
  - FFmpegKit 官方/维护版 AAR 只提供这两个 ABI；32 位设备无法安装
- 首次转换时系统可能询问通知权限；拒绝也不影响转换，只是通知栏不可见

## 本地构建

克隆仓库：

```bash
git clone https://github.com/FIVchaofan/switchMp3.git
cd switchMp3
```

需要：

- JDK 17
- Android SDK Platform 35、Build-Tools 35.0.0
- 可访问 Google Maven 与 Maven Central

Windows：

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-17"
.\gradlew.bat :app:assembleDebug
```

macOS / Linux：

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew :app:assembleDebug
```

产物：

```text
app/build/outputs/apk/debug/app-debug.apk
```

`gradle/wrapper/gradle-wrapper.properties` 默认使用 Gradle 官方源。如果所在网络访问 Gradle 官方源较慢，可以改为国内镜像，例如：

```properties
distributionUrl=https\://mirrors.cloud.tencent.com/gradle/gradle-8.11.1-bin.zip
```

也可以在 Android Studio 中直接打开项目，使用 Android Studio 自带的 JDK 17 构建。

如果 Android SDK 不在默认位置，请修改项目根目录的 `local.properties`：

```properties
sdk.dir=C\:\\path\\to\\Android\\Sdk
```

## 使用

1. 点击「选择视频」，从系统文件选择器中选择一个带音轨的视频。
2. 选择输出音质（默认 192 kbps）。
3. 点击「转换为 MP3」。
4. 完成后 MP3 会出现在「最近转换」和系统音乐库的 `Music/SwitchMp3` 中。
5. 点击历史记录进入应用内播放器，可播放/暂停、拖动进度、前进/后退 10 秒或分享。
6. 点击「文件管理 >」查看全部文件；右侧铅笔、分享、垃圾桶按钮分别用于重命名、分享和删除。
7. 重命名只输入新文件名主体即可，`.mp3` 会自动保留；同名或非法字符会提示修改。

## 实现说明

- `MainActivity`：选择视频、读取元数据、音质选择、最近文件、通知权限
- `ui/FileManagerActivity`：全部转换文件的管理页
- `player/PlayerActivity`：基于 MediaPlayer 的应用内播放器，支持进度、暂停、±10 秒与分享
- `ui/RenameDialog` / `ui/MediaActions`：播放、重命名、分享、删除的共享操作
- `conversion/ConversionService`：前台服务，复制输入到缓存、调用 FFmpegKit、发布 MediaStore、发送通知
- `data/HistoryRepository`：SharedPreferences 持久化最近 100 条记录，维护重命名后的记录
- `util/MediaUtils`：MediaMetadataRetriever / MediaExtractor 元数据读取、格式化
- `ConversionState`：服务与 Activity 之间的进程内状态流（LiveData）

播放说明：播放器读取已转换文件的 content URI，在应用内直接解码播放；没有网络请求。离开播放页会暂停，返回后继续。播放器持有音频焦点，来电或其他应用播放时会自动暂停。

重命名路径：

- Android 10+：更新 MediaStore 的 `DISPLAY_NAME` 和 `TITLE`，系统会同步重命名实际文件
- Android 8/9：`File.renameTo` 修改应用专属目录中的文件，并生成新的 FileProvider URI
- 重命名结果立即写回历史记录，App 重启后仍保持

FFmpeg 命令核心参数：

```text
-vn -map 0:a:0 -c:a libmp3lame -b:a 192k -ar 44100 -ac 2
-id3v2_version 3 -write_xing 1
```

说明：为保证 MP3 兼容性，输出固定为 44.1 kHz；多声道音轨会下混为立体声。视频画面不会被修改或重新编码。

## 验证情况

在 Android 15（API 35）x86_64 模拟器上验证：

- 选择视频、读取缩略图/时长/分辨率
- 192 kbps 转换：33 秒视频生成 775 KB MP3，ID3v2 + MPEG 帧头正确
- 320 kbps 转换：同名文件生成 `bunny_audio (2).mp3`
- 系统音乐库 `Music/SwitchMp3` 落盘、历史记录跨进程重启保留
- 分享/删除历史记录、无音轨提示、通知栏完成通知
- 重命名：`MySong.mp3` → `Test.mp3` 实际文件同步改名，历史记录跨重启保留
- 重命名校验：重名、包含 `/ \ : * ? " < > |` 等非法字符、空文件名均会拦截并提示
- 应用内播放器：自动播放、暂停、进度更新、±10 秒、分享；退出页面后停止
- 文件管理页：最近文件统计、全部文件列表、重命名/分享/删除操作

## 持续集成与发布

- 每次推送到 `main` 或提交 Pull Request，GitHub Actions 会执行 `assembleDebug` 和 `lintDebug`，并上传构建产物作为 workflow artifact。
- 正式 APK 通过 GitHub Releases 发布，仓库不提交二进制文件。
- 版本变更记录见 [CHANGELOG.md](CHANGELOG.md)。

发布新版本时：

1. 更新 `app/build.gradle` 中的 `versionCode` 和 `versionName`。
2. 执行 `./gradlew :app:assembleDebug`。
3. 创建形如 `v1.2.0` 的 tag，并创建同名 GitHub Release。
4. 上传 APK 和对应的 SHA-256 文件。

## 已知限制

- 仅单文件转换，不做批量队列
- 输出音质是 CBR；没有 VBR / 自定义采样率选项
- 大视频需要先复制到应用缓存，缓存空间不足时会提示存储不足
- 重命名会修改文件名和媒体库标题，但不会重写 MP3 内嵌的 ID3 标题标签
- 播放器是应用内本地播放，不支持网络 URL 流式播放或锁屏/后台媒体控制
- 文件管理展示最近 100 条转换记录；更早的 MP3 仍保留在 `Music/SwitchMp3`，但不会出现在 App 列表中
- 分享入口（`ACTION_SEND`）已注册，但部分应用分享视频时只提供临时 URI；如果对方没有授予读取权限，会选择失败并提示重新选择
- 当前 APK 使用 debug 签名，适合自用/测试；正式发布请配置自己的 release keystore

## 第三方组件与许可

- [FFmpegKit for Android（维护分支）](https://github.com/ffmpegkit-maintained/ffmpeg) — LGPL-3.0
- FFmpeg / libmp3lame — LGPL
- [SmartException](https://repo1.maven.org/maven2/com/arthenica/smart-exception-java/) — BSD 3-Clause

本项目以动态链接方式使用 FFmpegKit/LGPL 组件。分发 APK 时请保留 AAR 内的第三方声明，并遵守 LGPL 的源码与替换库要求。详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 许可证

本项目代码采用 [Apache License 2.0](LICENSE) 许可。第三方组件（FFmpegKit / FFmpeg / LAME / SmartException / AndroidX / Material Components）仍遵循各自许可证，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 和 [NOTICE](NOTICE)。

## 目录

```text
app/                         Android 应用
  src/main/java/...           Java 源码
  src/main/res/               布局、主题、图标
.github/workflows/            GitHub Actions 构建流程
gradle/                      Gradle Wrapper
screenshots/                 界面截图
CHANGELOG.md                 版本变更记录
LICENSE                      Apache License 2.0
```
