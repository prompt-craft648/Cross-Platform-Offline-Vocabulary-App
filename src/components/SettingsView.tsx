import { useEffect, useState } from 'react';
import {
  Bluetooth,
  ClipboardCopy,
  ClipboardPaste,
  Download,
  HardDrive,
  ShieldCheck,
  Smartphone,
  Upload,
  Volume1,
  Volume2,
} from 'lucide-react';
import { getIntervalSequencePreview, getLearnGapPreview } from '../core/srs';
import {
  getStorageStatus,
  requestPersistentStorage,
  type StoragePersistenceInfo,
} from '../db/storage';
import type {
  AppSettings,
  FontScale,
  LearnOrder,
  ReviewOrder,
  StudyMode,
  ThemeMode,
} from '../types/models';
import {
  triggerInstallPrompt,
  type PwaOfflineStatus,
} from '../utils/pwaStatus';
import { playSoundFx } from '../utils/soundFx';
import {
  getSpeechVoiceStatus,
  isSpeechSupported,
  listRankedEnglishVoices,
  speakWord,
  subscribeVoicesChanged,
  type RankedVoiceOption,
} from '../utils/speech';

function formatBytes(bytes: number | null): string {
  if (bytes === null) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function formatDateTime(ts: number | null): string {
  if (!ts) return '尚未导出过备份';
  try {
    return new Date(ts).toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
    });
  } catch {
    return '已记录';
  }
}

interface SettingsViewProps {
  settings: AppSettings;
  pwaStatus: PwaOfflineStatus;
  canInstallPwa: boolean;
  onUpdateSettings: (patch: Partial<AppSettings>) => Promise<void>;
  onExportBackup: () => Promise<void>;
  onCopyBackupJson: () => Promise<void>;
  onImportBackup: (file: File) => Promise<void>;
  onImportBackupText: (jsonText: string) => Promise<void>;
}

export function SettingsView({
  settings,
  pwaStatus,
  canInstallPwa,
  onUpdateSettings,
  onExportBackup,
  onCopyBackupJson,
  onImportBackup,
  onImportBackupText,
}: SettingsViewProps) {
  const [statusMsg, setStatusMsg] = useState('');
  const [showPasteBackup, setShowPasteBackup] = useState(false);
  const [backupDraft, setBackupDraft] = useState('');
  const [voiceStatus, setVoiceStatus] = useState(() =>
    getSpeechVoiceStatus(settings.speechLang, settings.speechVoiceURI)
  );
  const [rankedVoices, setRankedVoices] = useState<RankedVoiceOption[]>(() =>
    listRankedEnglishVoices(settings.speechLang)
  );
  const [storageInfo, setStorageInfo] = useState<StoragePersistenceInfo | null>(null);

  useEffect(() => {
    const syncVoices = () => {
      setVoiceStatus(getSpeechVoiceStatus(settings.speechLang, settings.speechVoiceURI));
      setRankedVoices(listRankedEnglishVoices(settings.speechLang));
    };
    syncVoices();
    return subscribeVoicesChanged(syncVoices);
  }, [settings.speechLang, settings.speechVoiceURI]);

  useEffect(() => {
    void getStorageStatus().then(setStorageInfo);
  }, []);

  const sequence = getIntervalSequencePreview(settings.intervalMultiplier, 8);
  const learnGaps = getLearnGapPreview(settings.learnRepeats, settings.intervalMultiplier);
  const ttsOk = isSpeechSupported();

  const handleBackupFile = async (file: File) => {
    setStatusMsg('');
    try {
      await onImportBackup(file);
      setStatusMsg('本地备份恢复成功！');
    } catch (err) {
      setStatusMsg(err instanceof Error ? err.message : '备份恢复失败');
    }
  };

  const handleRestorePasted = async () => {
    if (!backupDraft.trim()) return;
    if (!window.confirm('粘贴恢复将覆盖当前设备上的所有词书与学习记录，确定继续吗？')) {
      return;
    }
    setStatusMsg('');
    try {
      await onImportBackupText(backupDraft.trim());
      setBackupDraft('');
      setShowPasteBackup(false);
      setStatusMsg('已从剪贴板 JSON 恢复备份！');
    } catch (err) {
      setStatusMsg(err instanceof Error ? err.message : '备份文本格式有误');
    }
  };

  return (
    <div className="stack-lg">
      <header className="page-header">
        <div>
          <h1 className="page-title">学习设置与本地备份</h1>
          <p className="page-subtitle">所有设置与学习数据均保存在当前设备的浏览器本地存储中</p>
        </div>
      </header>

      {/* SRS & Goal Settings */}
      <section className="card stack-md">
        <div style={{ fontWeight: 800, fontSize: 17 }}>
          学习计划与 ×{settings.intervalMultiplier} 间隔规则
        </div>

        <div className="form-grid-2">
          <div>
            <label className="field-label" htmlFor="daily-limit">
              每日新词上限
            </label>
            <input
              id="daily-limit"
              type="number"
              min={1}
              max={500}
              className="input"
              value={settings.dailyNewLimit}
              onChange={(e) => {
                const v = Math.max(1, Math.min(500, Number(e.target.value) || 20));
                void onUpdateSettings({ dailyNewLimit: v });
              }}
            />
          </div>

          <div>
            <label className="field-label" htmlFor="daily-review-limit">
              每日复习上限（0 为不限）
            </label>
            <input
              id="daily-review-limit"
              type="number"
              min={0}
              max={1000}
              className="input"
              value={settings.dailyReviewLimit}
              onChange={(e) => {
                const raw = Number(e.target.value);
                const v = Number.isNaN(raw) ? 100 : Math.max(0, Math.min(1000, raw));
                void onUpdateSettings({ dailyReviewLimit: v });
              }}
            />
          </div>

          <div>
            <label className="field-label" htmlFor="multiplier-select">
              复习间隔倍率
            </label>
            <select
              id="multiplier-select"
              className="select"
              value={String(settings.intervalMultiplier)}
              onChange={(e) =>
                void onUpdateSettings({ intervalMultiplier: Number(e.target.value) })
              }
            >
              <option value="1.5">×1.5 倍（默认推荐）</option>
              <option value="1.3">×1.3 倍（更密集巩固）</option>
              <option value="1.8">×1.8 倍（更快拉长间隔）</option>
              <option value="2">×2.0 倍（快速跨度）</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="mastery-days">
              标记「已掌握」间隔门槛（天）
            </label>
            <input
              id="mastery-days"
              type="number"
              min={7}
              max={180}
              className="input"
              value={settings.masteryThresholdDays}
              onChange={(e) => {
                const v = Math.max(7, Math.min(180, Number(e.target.value) || 18));
                void onUpdateSettings({ masteryThresholdDays: v });
              }}
            />
          </div>

          <div>
            <label className="field-label" htmlFor="learn-repeats">
              学新词本轮巩固次数（递增间隔）
            </label>
            <select
              id="learn-repeats"
              className="select"
              value={String(settings.learnRepeats)}
              onChange={(e) =>
                void onUpdateSettings({ learnRepeats: Number(e.target.value) })
              }
            >
              <option value="1">1 遍（直接记住）</option>
              <option value="2">2 遍（隔 2 词复现）</option>
              <option value="3">3 遍（默认：隔 2 → 4 词）</option>
              <option value="4">4 遍（隔 2 → 4 → 7 词）</option>
              <option value="5">5 遍（隔 2 → 4 → 7 → 12 词）</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="study-mode-select">
              默认记忆模式
            </label>
            <select
              id="study-mode-select"
              className="select"
              value={settings.studyMode}
              onChange={(e) =>
                void onUpdateSettings({ studyMode: e.target.value as StudyMode })
              }
            >
              <option value="en-to-zh">看词想义（默认）</option>
              <option value="quiz">四选一速测（释义选择）</option>
              <option value="listen">听音辨词（听力训练）</option>
              <option value="zh-to-en">看义想词（中译英）</option>
              <option value="spell">拼写默写（输入校验）</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="learn-order-select">
              新词出词顺序
            </label>
            <select
              id="learn-order-select"
              className="select"
              value={settings.learnOrder}
              onChange={(e) =>
                void onUpdateSettings({ learnOrder: e.target.value as LearnOrder })
              }
            >
              <option value="sequential">按词书原序（默认）</option>
              <option value="random">随机乱序出词</option>
              <option value="short-first">短词优先（由简入繁）</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="review-order-select">
              复习排序策略
            </label>
            <select
              id="review-order-select"
              className="select"
              value={settings.reviewOrder}
              onChange={(e) =>
                void onUpdateSettings({ reviewOrder: e.target.value as ReviewOrder })
              }
            >
              <option value="overdue-first">到期最早优先（默认）</option>
              <option value="hard-first">难词/易忘词优先</option>
              <option value="random">随机打乱复习</option>
            </select>
          </div>
        </div>

        <div
          style={{
            padding: '12px 14px',
            borderRadius: 12,
            background: 'var(--surface-subtle)',
            fontSize: 13,
          }}
        >
          <div>
            <strong>学新词轮内间隔预览：</strong>
            <span>
              {learnGaps.length === 0
                ? '第1遍记住 → 明日复习'
                : learnGaps
                    .map((g, idx) => `第${idx + 1}遍记住 → 隔 ${g} 词复现`)
                    .join(' → ') + ` → 第${settings.learnRepeats}遍记住 → 明日复习`}
            </span>
          </div>
          <div style={{ marginTop: 6 }}>
            <strong>复习模块天数序列预览（向上取整）：</strong>
            <span>{sequence.join(' → ')} 天</span>
          </div>
          <div style={{ color: 'var(--muted)', marginTop: 4, fontSize: 12 }}>
            规则：新词本轮按递增词距巩固后，第 1 天进入复习模块；复习中点「认识」按倍率放大天数，点「模糊」当天重背且间隔不变，点「忘记」当天重背并重置为 1 天。
          </div>
        </div>
      </section>

      {/* Appearance & UX Preferences */}
      <section className="card stack-md">
        <div style={{ fontWeight: 800, fontSize: 17 }}>视觉主题、字号与学习体验</div>

        <div className="form-grid-2">
          <div>
            <label className="field-label" htmlFor="theme-select">
              界面配色主题
            </label>
            <select
              id="theme-select"
              className="select"
              value={settings.theme}
              onChange={(e) =>
                void onUpdateSettings({ theme: e.target.value as ThemeMode })
              }
            >
              <option value="system">跟随系统自动浅/深</option>
              <option value="light">暖白纸张（浅色经典）</option>
              <option value="sepia">羊皮纸护眼（Kindle 暖棕）</option>
              <option value="dark">深炭黑夜（深色护眼）</option>
              <option value="forest">静谧墨绿（深绿护眼）</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="font-scale-select">
              卡片字号大小
            </label>
            <select
              id="font-scale-select"
              className="select"
              value={settings.fontScale}
              onChange={(e) =>
                void onUpdateSettings({ fontScale: e.target.value as FontScale })
              }
            >
              <option value="normal">标准字号（默认）</option>
              <option value="large">大号舒适（+10%）</option>
              <option value="xlarge">超大护眼（+20%）</option>
            </select>
          </div>
        </div>

        <div className="stack-sm">
          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}>
            <input
              type="checkbox"
              checked={!settings.showChineseFirst}
              onChange={(e) =>
                void onUpdateSettings({ showChineseFirst: !e.target.checked })
              }
            />
            优先展示英英释义（英译英）
          </label>
          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}>
            <input
              type="checkbox"
              checked={settings.hideExampleZhByDefault}
              onChange={(e) =>
                void onUpdateSettings({ hideExampleZhByDefault: e.target.checked })
              }
            />
            背词时默认隐藏例句中文翻译（点击可随时显示）
          </label>
          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}>
            <input
              type="checkbox"
              checked={settings.soundEffects}
              onChange={(e) => {
                const next = e.target.checked;
                void onUpdateSettings({ soundEffects: next });
                if (next) playSoundFx('good', true);
              }}
            />
            开启离线轻音效反馈（翻卡、答对、通关轻提示音）
          </label>
        </div>
      </section>

      {/* Pronunciation & Bluetooth Optimization */}
      <section className="card stack-md">
        <div className="row-between" style={{ flexWrap: 'wrap' }}>
          <div style={{ fontWeight: 800, fontSize: 17 }}>清晰发音与蓝牙耳机防吞字优化</div>
          <div className="row-wrap" style={{ gap: 6 }}>
            <button
              type="button"
              className="btn btn-sm btn-learn"
              disabled={!ttsOk}
              onClick={() =>
                speakWord('Resilient', settings.speechLang, settings.speechRate)
              }
            >
              <Volume2 size={14} />
              试听单词
            </button>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              disabled={!ttsOk}
              onClick={() =>
                speakWord('Resilient', settings.speechLang, settings.speechRate, {
                  slow: true,
                })
              }
            >
              <Volume1 size={14} />
              慢读
            </button>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              disabled={!ttsOk}
              onClick={() =>
                speakWord(
                  'Consistent daily review builds lasting memory.',
                  settings.speechLang,
                  settings.speechRate
                )
              }
            >
              试听例句
            </button>
          </div>
        </div>

        {!ttsOk && (
          <div style={{ fontSize: 13, color: 'var(--warn)' }}>
            当前浏览器暂不支持 Web Speech 发音接口。
          </div>
        )}

        <div className="form-grid-2">
          <div>
            <label className="field-label" htmlFor="tts-lang">
              口音偏好
            </label>
            <select
              id="tts-lang"
              className="select"
              value={settings.speechLang}
              onChange={(e) =>
                void onUpdateSettings({
                  speechLang: e.target.value as 'en-US' | 'en-GB',
                  speechVoiceURI: '',
                })
              }
            >
              <option value="en-US">美式英语 (en-US)</option>
              <option value="en-GB">英式英语 (en-GB)</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="tts-rate">
              语速：{settings.speechRate.toFixed(2)}x（推荐 0.90–0.95x 更清晰）
            </label>
            <input
              id="tts-rate"
              type="range"
              min="0.6"
              max="1.3"
              step="0.05"
              value={settings.speechRate}
              onChange={(e) =>
                void onUpdateSettings({ speechRate: Number(e.target.value) })
              }
              style={{ width: '100%', accentColor: 'var(--learn)' }}
            />
          </div>
        </div>

        {ttsOk && (
          <div>
            <label className="field-label" htmlFor="tts-voice-select">
              发音人声选择（已按清晰度自动排序，告别机械音）
            </label>
            <select
              id="tts-voice-select"
              className="select"
              value={settings.speechVoiceURI}
              onChange={(e) => {
                const uri = e.target.value;
                void onUpdateSettings({ speechVoiceURI: uri });
                speakWord('Resilient', settings.speechLang, settings.speechRate, {
                  voiceURI: uri,
                });
              }}
            >
              <option value="">
                自动挑选最佳清晰人声（推荐
                {voiceStatus.selectedName ? ` · 当前：${voiceStatus.selectedName}` : ''}）
              </option>
              {rankedVoices.map((v) => {
                const tag =
                  v.tier === 'natural'
                    ? '★自然高清'
                    : v.tier === 'clear'
                    ? '清晰'
                    : v.tier === 'robotic'
                    ? '不推荐'
                    : '标准';
                const mode = v.localService ? '离线' : '联网';
                return (
                  <option key={v.voiceURI} value={v.voiceURI}>
                    [{tag} · {mode}] {v.name} ({v.lang})
                  </option>
                );
              })}
            </select>
          </div>
        )}

        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}>
          <input
            type="checkbox"
            checked={settings.autoSpeak}
            onChange={(e) => void onUpdateSettings({ autoSpeak: e.target.checked })}
          />
          展示新卡片时自动朗读单词
        </label>

        {/* Bluetooth Anti-Clipping Panel */}
        <div className="voice-guide-box stack-sm">
          <div className="row-between" style={{ flexWrap: 'wrap' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontWeight: 700, fontSize: 13 }}>
              <Bluetooth size={15} color="var(--review)" />
              <span>蓝牙耳机防吞字 / 音频保活保护</span>
            </div>
            <span className={`pill ${settings.bluetoothKeepAlive ? 'pill-ok' : ''}`}>
              {settings.bluetoothKeepAlive ? '已开启' : '已关闭'}
            </span>
          </div>

          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
            <input
              type="checkbox"
              checked={settings.bluetoothKeepAlive}
              onChange={(e) =>
                void onUpdateSettings({ bluetoothKeepAlive: e.target.checked })
              }
            />
            开启蓝牙声道保活（解决蓝牙耳机开头听不到、连续放才响的问题）
          </label>

          {settings.bluetoothKeepAlive && (
            <div className="form-grid-2" style={{ alignItems: 'end' }}>
              <div>
                <label className="field-label" htmlFor="bt-preroll">
                  蓝牙冷启动唤醒缓冲（仅首词休眠唤醒时触发，连续听 0 延迟）
                </label>
                <select
                  id="bt-preroll"
                  className="select"
                  value={String(settings.bluetoothPreRollMs)}
                  onChange={(e) =>
                    void onUpdateSettings({ bluetoothPreRollMs: Number(e.target.value) })
                  }
                >
                  <option value="0">0 ms（仅保活，不额外等待）</option>
                  <option value="250">250 ms（轻度唤醒，适合新款耳机）</option>
                  <option value="350">350 ms（推荐，绝大多数蓝牙耳机首字清晰）</option>
                  <option value="500">500 ms（强力唤醒，适合唤醒慢的老款蓝牙）</option>
                </select>
              </div>
              <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                原理：背词时维持人耳不可闻的超低电平声道唤醒，避免蓝牙休眠吃掉开头音节；切后台或空闲 90 秒后自动休眠，不耗电。
              </div>
            </div>
          )}
        </div>

        {ttsOk && (
          <div className="voice-status-row">
            <span>
              当前生效语音：
              <strong>{voiceStatus.selectedName || '等待系统加载（点击试听可唤醒）'}</strong>
            </span>
            {voiceStatus.selectedName && (
              <span
                className={`pill ${
                  voiceStatus.selectedTier === 'natural'
                    ? 'pill-ok'
                    : voiceStatus.selectedTier === 'robotic'
                    ? 'pill-warn'
                    : 'pill-learn'
                }`}
              >
                {voiceStatus.selectedTier === 'natural'
                  ? '自然清晰人声'
                  : voiceStatus.selectedTier === 'clear'
                  ? '清晰人声'
                  : voiceStatus.selectedTier === 'robotic'
                  ? '机械音 · 建议切换下方语音'
                  : '系统标准语音'}
                {voiceStatus.selectedIsLocal ? ' · 离线可用' : ' · 断网自动切本地'}
              </span>
            )}
          </div>
        )}

        <div style={{ fontSize: 12, color: 'var(--muted)', lineHeight: 1.6 }}>
          <strong>如何获得接近真人的高清发音：</strong>
          <br />
          • <strong>Windows 电脑：</strong>优先用 <strong>Microsoft Edge</strong> 打开（免费自带 <code>Aria / Jenny / Guy / Sonia Natural</code> 神经网络真人语音，音质远胜系统默认 David 机械音）。
          <br />
          • <strong>iPhone / iPad：</strong>系统「设置 → 辅助功能 → 朗读内容 → 语音 → 英语」下载 <strong>增强版 / 优化版</strong>（如 Ava / Zoe / Samantha），下载后 100% 离线且极清晰。
          <br />
          • <strong>安卓手机：</strong>系统设置搜索「文字转语音 (TTS)」→ 选用 Google 语音服务并下载离线英文高清语音包。
        </div>
      </section>

      {/* Backup & Restore */}
      <section className="card stack-md">
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 800, fontSize: 17 }}>
          <HardDrive size={18} color="var(--learn)" />
          本地数据备份与跨设备迁移
        </div>
        <div style={{ fontSize: 13, color: 'var(--muted)' }}>
          由于应用纯离线运行、不依赖远程服务器，你可以随时导出 JSON 备份文件，或直接复制/粘贴备份文本在电脑与手机间快速迁移。
        </div>

        <div className="row-wrap">
          <button
            type="button"
            className="btn btn-learn"
            onClick={() => void onExportBackup()}
          >
            <Download size={16} />
            导出本地备份 (.json)
          </button>

          <label className="btn btn-subtle" style={{ cursor: 'pointer' }}>
            <Upload size={16} />
            从备份文件恢复
            <input
              type="file"
              accept=".json"
              style={{ display: 'none' }}
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) {
                  if (
                    window.confirm(
                      '恢复备份将覆盖当前设备上的所有词书与学习记录，确定继续吗？'
                    )
                  ) {
                    void handleBackupFile(file);
                  }
                }
                e.target.value = '';
              }}
            />
          </label>

          <button
            type="button"
            className="btn btn-subtle"
            onClick={() => void onCopyBackupJson()}
          >
            <ClipboardCopy size={15} />
            复制备份 JSON
          </button>

          <button
            type="button"
            className="btn btn-subtle"
            onClick={() => setShowPasteBackup((v) => !v)}
          >
            <ClipboardPaste size={15} />
            粘贴文本恢复
          </button>
        </div>

        {showPasteBackup && (
          <div className="stack-sm">
            <textarea
              className="textarea"
              placeholder="在此粘贴从其他设备复制的完整 JSON 备份文本..."
              value={backupDraft}
              onChange={(e) => setBackupDraft(e.target.value)}
            />
            <div className="row-wrap" style={{ justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-sm btn-subtle"
                onClick={() => setShowPasteBackup(false)}
              >
                取消
              </button>
              <button
                type="button"
                className="btn btn-sm btn-learn"
                disabled={!backupDraft.trim()}
                onClick={() => void handleRestorePasted()}
              >
                确认覆盖恢复
              </button>
            </div>
          </div>
        )}

        <div className="row-wrap" style={{ fontSize: 12, color: 'var(--muted)' }}>
          <span>上次导出备份：{formatDateTime(settings.lastBackupAt)}</span>
          {storageInfo?.supported && (
            <>
              <span>·</span>
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                <ShieldCheck size={14} color={storageInfo.persisted ? 'var(--ok)' : 'var(--muted)'} />
                {storageInfo.persisted ? '浏览器持久化防清理已开启' : '存储暂未锁定持久化'}
                {storageInfo.usageBytes !== null && `（已用 ${formatBytes(storageInfo.usageBytes)}）`}
              </span>
              {!storageInfo.persisted && (
                <button
                  type="button"
                  className="btn btn-sm btn-subtle"
                  onClick={() => void requestPersistentStorage(true).then(setStorageInfo)}
                >
                  申请持久化防清理
                </button>
              )}
            </>
          )}
        </div>

        {statusMsg && (
          <div style={{ fontSize: 13, fontWeight: 600, color: 'var(--learn)' }}>
            {statusMsg}
          </div>
        )}
      </section>

      {/* Offline PWA tip */}
      <section className="card stack-sm" style={{ background: 'var(--surface-subtle)' }}>
        <div className="row-between" style={{ flexWrap: 'wrap' }}>
          <div style={{ fontWeight: 700, fontSize: 14 }}>多端离线安装与缓存状态</div>
          <span
            className={`pill ${
              pwaStatus === 'ready'
                ? 'pill-ok'
                : pwaStatus === 'unsupported'
                ? 'pill-warn'
                : ''
            }`}
          >
            {pwaStatus === 'ready'
              ? '离线缓存已就绪（可断网使用）'
              : pwaStatus === 'unsupported'
              ? '需通过 HTTPS 或 localhost 访问以启用离线缓存'
              : '正在检查离线缓存...'}
          </span>
        </div>

        {canInstallPwa && (
          <div>
            <button
              type="button"
              className="btn btn-learn"
              onClick={() => void triggerInstallPrompt()}
            >
              <Smartphone size={16} />
              一键安装应用到当前设备
            </button>
          </div>
        )}

        <div style={{ fontSize: 13, color: 'var(--muted)' }}>
          <strong>iPhone / iPad (iOS)：</strong>用 Safari 打开 HTTPS 网址 → 点底部「分享」按钮 → 选择「添加到主屏幕」。
          <br />
          <strong>安卓手机 / 平板：</strong>用 Chrome 或 Edge 打开 HTTPS 网址 → 右上角菜单选择「安装应用 / 添加到主屏幕」。
          <br />
          <strong>电脑：</strong>Edge / Chrome 地址栏右侧点击「安装」图标，即可独立窗口离线运行。
        </div>
      </section>
    </div>
  );
}
