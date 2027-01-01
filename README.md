# 倍增词典 — 原生 Android 离线神经语音版

完全离线、零联网权限（不申请 `INTERNET`）、专为真实背词体验从根源重构的原生 Android 应用（Kotlin + Jetpack Compose + Material 3 + Room + ONNX Runtime Piper VITS）。

## 核心特性

1. **离线 IPA 神经网络真人语音（彻底告别 `to` / `a` 前缀）**
   - 内置 `Microsoft ONNX Runtime` + `Piper VITS (en_US-lessac-medium)` 22kHz 神经人声模型与 126,000 词离线美式 IPA 音标库。
   - **直接按音标音素合成**：点 `n. /ˈrekərd/` 只读重音在前的名词，点 `v. /rɪˈkɔːrd/` 只读重音在后的动词，无需任何 `"a "` 或 `"to "` 提示词。
2. **蓝牙耳机防吞音 & 锁屏磨耳朵电台**
   - 自动侦测蓝牙 A2DP / BLE / SCO 音频输出，通过原生 `AudioTrack` 维持 `-90 dBFS` 不可感知保活链路与冷起播静音缓冲，彻底解决首音节吞音。
   - 真正的 Android `ForegroundService` + `MediaSessionCompat` 后台电台：按顺序读完每个单词的**全部音标读音**与**全部英文例句**，锁屏与耳机按键均可控制。
3. **清晰分离的双核心学习模块**
   - **学习新词**：轮内递增穿插巩固（`+2词 → +4词 → 完成学词`），5 种记忆模式（看词想义 / 四选一 / 听音辨词 / 看义想词 / 拼写默写），支持左/右滑动手势与撤销。
   - **智能复习**：默认 `×1.5` 倍增复习间隔（`1 → 2 → 3 → 5 → 8 → 12 → 18 天`），支持当前词书 / 全部到期 / 难词专攻。
4. **本地数据绝对安全 + 网页版备份互通**
   - 数据全部存于手机本地 Room SQLite 与 DataStore，内置 4 套 110 词精品离线词库，支持 UTF-8 / GB18030 智能导入导出及与 Web 版完全兼容的 JSON 备份。

## 直接下载安装 APK

推送到 `android` 分支后，GitHub Actions 会自动下载离线神经语音模型、运行全部单元测试并打包发布到本仓库的 **Releases (`android-latest`)**：

- 下载 `beizeng-wordapp-offline-neural.apk` 到手机直接安装即可（Android 8.0+ / API 26+）。
