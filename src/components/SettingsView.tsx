import { useEffect, useState } from 'react';
import { Download, HardDrive, ShieldCheck, Upload, Volume2 } from 'lucide-react';
import { getIntervalSequencePreview, getLearnGapPreview } from '../core/srs';
import {
  getStorageStatus,
  requestPersistentStorage,
  type StoragePersistenceInfo,
} from '../db/storage';
import type { AppSettings, StudyMode, ThemeMode } from '../types/models';
import type { PwaOfflineStatus } from '../utils/pwaStatus';
import {
  getSpeechVoiceStatus,
  isSpeechSupported,
  speakWord,
  subscribeVoicesChanged,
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
  onUpdateSettings: (patch: Partial<AppSettings>) => Promise<void>;
  onExportBackup: () => Promise<void>;
  onImportBackup: (file: File) => Promise<void>;
}

export function SettingsView({
  settings,
  pwaStatus,
  onUpdateSettings,
  onExportBackup,
  onImportBackup,
}: SettingsViewProps) {
  const [statusMsg, setStatusMsg] = useState('');
  const [voiceStatus, setVoiceStatus] = useState(() =>
    getSpeechVoiceStatus(settings.speechLang)
  );
  const [storageInfo, setStorageInfo] = useState<StoragePersistenceInfo | null>(null);

  useEffect(() => {
    setVoiceStatus(getSpeechVoiceStatus(settings.speechLang));
    return subscribeVoicesChanged(() => {
      setVoiceStatus(getSpeechVoiceStatus(settings.speechLang));
    });
  }, [settings.speechLang]);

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
        <div style={{ fontWeight: 800, fontSize: 17 }}>学习计划与 ×{settings.intervalMultiplier} 间隔规则</div>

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
            <span className="field-label">界面主题</span>
            <select
              className="select"
              value={settings.theme}
              onChange={(e) =>
                void onUpdateSettings({ theme: e.target.value as ThemeMode })
              }
            >
              <option value="system">跟随系统</option>
              <option value="light">浅色纸张</option>
              <option value="dark">深色护眼</option>
            </select>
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
              <option value="listen">听音辨词（听力训练）</option>
              <option value="zh-to-en">看义想词（中译英）</option>
              <option value="spell">拼写默写（输入校验）</option>
            </select>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', paddingTop: 18 }}>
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

      {/* Offline TTS */}
      <section className="card stack-md">
        <div className="row-between">
          <div style={{ fontWeight: 800, fontSize: 17 }}>系统离线发音（TTS）</div>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            disabled={!ttsOk}
            onClick={() =>
              speakWord('Resilient', settings.speechLang, settings.speechRate)
            }
          >
            <Volume2 size={14} />
            测试发音
          </button>
        </div>

        {!ttsOk && (
          <div style={{ fontSize: 13, color: 'var(--warn)' }}>
            当前浏览器暂不支持 Web Speech 离线发音接口。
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
                })
              }
            >
              <option value="en-US">美式英语 (en-US)</option>
              <option value="en-GB">英式英语 (en-GB)</option>
            </select>
          </div>

          <div>
            <label className="field-label" htmlFor="tts-rate">
              语速：{settings.speechRate.toFixed(1)}x
            </label>
            <input
              id="tts-rate"
              type="range"
              min="0.7"
              max="1.3"
              step="0.1"
              value={settings.speechRate}
              onChange={(e) =>
                void onUpdateSettings({ speechRate: Number(e.target.value) })
              }
              style={{ width: '100%', accentColor: 'var(--learn)' }}
            />
          </div>
        </div>

        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 14 }}>
          <input
            type="checkbox"
            checked={settings.autoSpeak}
            onChange={(e) => void onUpdateSettings({ autoSpeak: e.target.checked })}
          />
          展示新卡片时自动朗读单词
        </label>

        {ttsOk && (
          <div style={{ fontSize: 12, color: 'var(--muted)' }}>
            语音包状态：
            {voiceStatus.voiceCount > 0
              ? `已检测到 ${voiceStatus.voiceCount} 个英文语音${
                  voiceStatus.selectedName ? `（当前选用：${voiceStatus.selectedName}）` : ''
                }${voiceStatus.hasLocalVoice ? ' · 支持离线本地语音' : ''}`
              : '系统正在加载语音引擎，点击「测试发音」可唤醒语音包'}
            {settings.autoSpeak && ' · 提示：部分手机浏览器需手动点一次喇叭解锁自动朗读。'}
          </div>
        )}
      </section>

      {/* Backup & Restore */}
      <section className="card stack-md">
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 800, fontSize: 17 }}>
          <HardDrive size={18} color="var(--learn)" />
          本地数据备份与跨设备迁移
        </div>
        <div style={{ fontSize: 13, color: 'var(--muted)' }}>
          由于应用纯离线运行、不依赖远程服务器，你可以随时将全部词书、复习间隔与打卡记录导出为 JSON 文件，拷贝到电脑、平板或手机中恢复。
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
                  if (window.confirm('恢复备份将覆盖当前设备上的所有词书与学习记录，确定继续吗？')) {
                    void handleBackupFile(file);
                  }
                }
                e.target.value = '';
              }}
            />
          </label>
        </div>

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
        <div className="row-between">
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
