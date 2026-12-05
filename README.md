# 倍增词典 · 离线跨端背单词 PWA

一款 **纯本地离线运行**、自适应 **电脑 / 平板 / 手机** 屏幕的背单词应用（PWA + IndexedDB），将学习流程拆分为 **「学习新词」** 与 **「复习」** 两个独立模块：
- **学习新词模块**：轮内背诵间隔随记牢次数逐步拉长（默认 3 遍：`隔 2 词 → 隔 4 词 → 完成学习`）。
- **复习模块**：采用 **×1.5 天数间隔递增** 记忆曲线（`1 → 2 → 3 → 5 → 8 → 12 → 18 → 27…` 天）。

---

## 核心特性

1. **学习新词（轮内递增间隔巩固）**
   - 每个新词在本轮学习中默认需通过 **3 遍** 记忆（可在设置中调整 1–5 遍）：
     - 第 1 遍记住：隔 **2** 个词后再次出现巩固。
     - 第 2 遍记住：隔 **4** 个词后再次出现巩固（若设 4 遍则继续按 `2 → 4 → 7 → 12` 拉大词距）。
     - 第 3 遍记住：完成今日新词学习，自动安排 **明天（1 天后）** 进入复习模块。
   - 任意一遍点「没记住 · 重来」会重置本轮进度，并在隔 1 个词后尽快重现。
2. **复习模块（×1.5 天数间隔）**
   - 只展示今日到期单词（支持切换「当前词书」或「全部词书」）：
     - **认识**：下次间隔 = `Math.ceil(当前间隔 × 1.5)`，如 `1 → 2 → 3 → 5 → 8 → 12 → 18 → 27 → 41` 天。
     - **模糊**：本轮重新巩固，间隔天数保持不变。
     - **忘记**：本轮重新巩固，间隔重置为 `1` 天（明日再复习）。
3. **丰富离线词典详情**
   - **分名词/动词等多词性发音**：如 `record` 分别展示 `n. /ˈrekɔːd/` 与 `v. /rɪˈkɔːd/`，点击对应词性标签调用离线 TTS 朗读对应重音。
   - **中英双释义（含英译英）**：支持中文释义 + 英文原版释义，可在设置中切换「优先展示英英释义」。
   - **双语例句**：高亮目标词、附带中文翻译，支持点击朗读整句例句。
   - **词性/词形变化**：复数、过去式、过去分词、现在分词、比较级/最高级等。
   - **常见固定搭配**：带中文释义，支持点击朗读搭配短语。
   - **派生词 & 近义词**：展示词族派生与近义辨析，支持点击朗读。
4. **本地词书导入 & 纯离线存储**
   - 支持导入 `.json`、`.csv`、`.tsv`、`.txt` 文件或粘贴词表，内置示例模板下载。
   - 所有数据存在浏览器本地 `IndexedDB`，支持导出 / 导入 `.json` 全量备份迁移。

---

## 本地运行与构建

> 在 Windows PowerShell 中如遇脚本策略限制，请使用 `npm.cmd` 和 `npx.cmd`。

```powershell
# 1. 安装依赖
npm.cmd install

# 2. 启动开发服务器（已开启局域网访问）
npm.cmd run dev

# 3. 运行单元测试
npm.cmd test -- --run

# 4. 打包生产版本（含 Service Worker 离线缓存）
npm.cmd run build

# 5. 本地预览生产版本（推荐用于手机/平板安装 PWA）
npm.cmd run preview
```

---

## 支持的完整词书导入格式

### 1. JSON 完整格式（最推荐）
```json
[
  {
    "word": "record",
    "pronunciations": [
      { "pos": "n.", "phonetic": "/ˈrekɔːd/", "speakText": "a record" },
      { "pos": "v.", "phonetic": "/rɪˈkɔːd/", "speakText": "to record" }
    ],
    "meaning": "n. 记录；最高纪录 v. 记录；录制",
    "englishMeaning": "n. an official account; v. to write down or capture sound/video.",
    "examples": [
      { "en": "Keep a record of your progress.", "zh": "记录下你的学习进度。" }
    ],
    "wordForms": [
      { "label": "复数", "form": "records" },
      { "label": "过去式", "form": "recorded" }
    ],
    "collocations": [
      { "phrase": "break a record", "meaning": "打破纪录" }
    ],
    "derivatives": [
      { "word": "recorder", "pos": "n.", "meaning": "录音机" }
    ],
    "synonyms": [
      { "word": "document", "pos": "v./n.", "meaning": "记录；文献" }
    ]
  }
]
```

### 2. CSV / TSV / TXT 格式
支持标准表头自动识别（可选列均可省略）：
`word, phonetic, meaning, englishMeaning, example, exampleZh, wordForms, collocations, derivatives, synonyms`
- 多词性音标写法：`n. /ˈrekɔːd/; v. /rɪˈkɔːd/`
- 词形变化写法：`复数:records; 过去式:recorded`
- 固定搭配写法：`break a record=打破纪录; on the record=记录在案的`
- 派生词 / 近义词写法：`recorder (n.) 录音机; document (v.) 记录`

---

## HTTPS 免费部署（安卓 & iOS 永久离线，强烈推荐）

已配置 `base: './'` 与相对路径 PWA 清单，可直接部署到任意 HTTPS 静态托管平台，既支持根域名也支持子路径。安装到手机桌面后即可**永久断网使用**，词书与进度 100% 存在手机本地 `IndexedDB`：

- **方式一（最简单，无需命令行）：Cloudflare Pages / Netlify Drop**
  1. 先在本地执行 `npm.cmd run build` 生成 `dist/` 文件夹。
  2. 登录 Cloudflare Pages（Workers & Pages → 创建 → Pages → 上传资产）或 Netlify Drop，直接把整个 `dist` 文件夹拖进去，立刻获得一个 `https://...` 链接。
- **方式二：GitHub Pages（已内置自动构建工作流）**
  1. 将 `E:\Projects\word-app` 推送到你的 GitHub 仓库 `main` 分支（仓库内已包含 `.github/workflows/deploy.yml`）。
  2. 在仓库 `Settings → Pages → Source` 选择 **GitHub Actions**，等待 1 分钟即可获得 `https://<用户名>.github.io/<仓库名>/`。

### 手机端安装步骤
- **iOS (iPhone / iPad)**：务必用 **Safari** 打开上述 HTTPS 链接 → 点击底部「分享」图标 → **「添加到主屏幕」**，之后开飞行模式也能独立启动使用。
- **Android**：用 **Chrome / Edge** 打开上述 HTTPS 链接 → 菜单选择 **「安装应用」** 或 **「添加到主屏幕」**。
