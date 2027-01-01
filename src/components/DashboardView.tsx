import { useEffect, useState } from 'react';
import {
  Award,
  BookOpen,
  Calendar,
  Clock,
  Download,
  Flame,
  GraduationCap,
  Headphones,
  Plus,
  RotateCw,
  ShieldAlert,
  Star,
  Target,
  TrendingUp,
  Trophy,
} from 'lucide-react';
import {
  computeAchievements,
  computeActivityHeatmap,
  computeEstimatedFinishDays,
  computeReviewAccuracy,
  computeReviewForecast,
  computeStreak,
  computeTotalStudySeconds,
  getIntervalSequencePreview,
  isDueForReview,
  isHardWord,
} from '../core/srs';
import type { AppSettings, DailyLog, WordBook, WordCard } from '../types/models';
import type { TabId } from './Layout';
import { ProgressRing } from './ProgressRing';

function getGreeting(): string {
  const hour = new Date().getHours();
  if (hour < 6) return '夜深了';
  if (hour < 11) return '早安';
  if (hour < 14) return '中午好';
  if (hour < 18) return '下午好';
  return '晚上好';
}

function formatStudyMinutes(seconds: number): string {
  if (seconds <= 0) return '0 分钟';
  const mins = Math.max(1, Math.round(seconds / 60));
  if (mins < 60) return `${mins} 分钟`;
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  return m > 0 ? `${h} 小时 ${m} 分` : `${h} 小时`;
}

interface DashboardViewProps {
  books: WordBook[];
  words: WordCard[];
  dailyLogs: DailyLog[];
  settings: AppSettings;
  todayKey: string;
  onSelectBook: (bookId: string) => void;
  onNavigate: (tab: TabId) => void;
  onStartHardReview: () => void;
  onOpenAudio: () => void;
  onExportBackup: () => Promise<void>;
  onOpenImport: () => void;
}

export function DashboardView({
  books,
  words,
  dailyLogs,
  settings,
  todayKey,
  onSelectBook,
  onNavigate,
  onStartHardReview,
  onOpenAudio,
  onExportBackup,
  onOpenImport,
}: DashboardViewProps) {
  const [selectedHeatDate, setSelectedHeatDate] = useState<string>(todayKey);

  useEffect(() => {
    setSelectedHeatDate(todayKey);
  }, [todayKey]);

  const activeBook = books.find((b) => b.id === settings.activeBookId) ?? books[0] ?? null;
  const activeBookWords = activeBook
    ? words.filter((w) => w.bookId === activeBook.id)
    : [];

  const logByDate = new Map(dailyLogs.map((l) => [l.date, l]));
  const todayLog = logByDate.get(todayKey) ?? {
    date: todayKey,
    newLearned: 0,
    reviewed: 0,
    forgot: 0,
    fuzzy: 0,
    known: 0,
    studySeconds: 0,
  };

  const unseenInBook = activeBookWords.filter((w) => w.status === 'new').length;
  const dueInBook = activeBookWords.filter((w) => isDueForReview(w, todayKey)).length;
  const totalDue = words.filter((w) => isDueForReview(w, todayKey)).length;
  const masteredInBook = activeBookWords.filter((w) => w.status === 'mastered').length;
  const learningInBook = activeBookWords.filter(
    (w) => w.status === 'learning' || w.status === 'review'
  ).length;

  const newQuotaRemain = Math.max(
    0,
    Math.min(unseenInBook, settings.dailyNewLimit - todayLog.newLearned)
  );
  const newProgressPct =
    settings.dailyNewLimit > 0
      ? Math.min(100, Math.round((todayLog.newLearned / settings.dailyNewLimit) * 100))
      : 0;

  const reviewTarget =
    settings.dailyReviewLimit > 0
      ? Math.min(settings.dailyReviewLimit, todayLog.reviewed + totalDue)
      : todayLog.reviewed + totalDue;
  const reviewProgressPct =
    reviewTarget > 0
      ? Math.min(100, Math.round((todayLog.reviewed / reviewTarget) * 100))
      : 100;

  const streak = computeStreak(dailyLogs, todayKey);
  const forecast = computeReviewForecast(words, todayKey, 7);
  const maxForecast = Math.max(1, ...forecast.map((d) => d.count));
  const sequencePreview = getIntervalSequencePreview(settings.intervalMultiplier, 7);
  const hardWordsCount = words.filter(isHardWord).length;
  const accuracy = computeReviewAccuracy(dailyLogs, todayKey, 7);
  const heatmap = computeActivityHeatmap(dailyLogs, todayKey, 30);
  const estFinishDays = computeEstimatedFinishDays(unseenInBook, settings.dailyNewLimit);
  const totalStudySec = computeTotalStudySeconds(dailyLogs);
  const achievements = computeAchievements(words, dailyLogs, books, todayKey);
  const unlockedCount = achievements.filter((a) => a.unlocked).length;

  const selectedHeatCell =
    heatmap.find((c) => c.date === selectedHeatDate) ?? heatmap[heatmap.length - 1];
  const selectedHeatLog = selectedHeatCell ? logByDate.get(selectedHeatCell.date) : undefined;

  const learnedTotalCount = words.filter((w) => w.status !== 'new').length;
  const sevenDaysMs = 7 * 24 * 60 * 60 * 1000;
  const needsBackupReminder =
    (settings.lastBackupAt === null && learnedTotalCount >= 10) ||
    (settings.lastBackupAt !== null && Date.now() - settings.lastBackupAt > sevenDaysMs);

  const bookTotal = activeBookWords.length;
  const masteredPct = bookTotal > 0 ? Math.round((masteredInBook / bookTotal) * 100) : 0;
  const learningPct = bookTotal > 0 ? Math.round((learningInBook / bookTotal) * 100) : 0;

  return (
    <div className="stack-lg">
      <header className="page-header">
        <div>
          <h1 className="page-title">{getGreeting()}，今日学习台</h1>
          <p className="page-subtitle">
            本地离线运行 · 间隔倍率 ×{settings.intervalMultiplier}
            {(todayLog.studySeconds ?? 0) > 0
              ? ` · 今日已专注 ${formatStudyMinutes(todayLog.studySeconds ?? 0)}`
              : ''}
          </p>
        </div>

        <div className="row-wrap">
          {books.length > 0 && (
            <select
              className="select"
              style={{ width: 'auto', minWidth: 170 }}
              value={activeBook?.id ?? ''}
              onChange={(e) => onSelectBook(e.target.value)}
              aria-label="切换当前词书"
            >
              {books.map((b) => (
                <option key={b.id} value={b.id}>
                  {b.name}
                </option>
              ))}
            </select>
          )}
          <button type="button" className="btn btn-subtle" onClick={onOpenAudio}>
            <Headphones size={16} />
            磨耳朵
          </button>
          <button type="button" className="btn btn-subtle" onClick={onOpenImport}>
            <Plus size={16} />
            导入词书
          </button>
        </div>
      </header>

      {needsBackupReminder && (
        <div className="backup-reminder-banner">
          <div className="row-wrap" style={{ gap: 8 }}>
            <ShieldAlert size={18} color="var(--warn)" />
            <span style={{ fontSize: 13 }}>
              {settings.lastBackupAt === null
                ? `你已累计学习 ${learnedTotalCount} 个单词，建议导出一份本地 JSON 备份防止浏览器清理缓存。`
                : '距离上次导出本地备份已超过 7 天，建议更新备份以防数据丢失。'}
            </span>
          </div>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={() => void onExportBackup()}
          >
            <Download size={14} />
            立即备份
          </button>
        </div>
      )}

      {books.length === 0 ? (
        <div className="card empty-state">
          <BookOpen size={40} color="var(--learn)" />
          <div style={{ fontSize: 18, fontWeight: 700 }}>还没有词书</div>
          <div style={{ color: 'var(--muted)', maxWidth: 420, fontSize: 14 }}>
            支持导入本地 TXT、CSV、TSV 或 JSON 词书文件，或在「词书」页一键安装内置离线词库。
          </div>
          <div className="row-wrap">
            <button type="button" className="btn btn-learn" onClick={onOpenImport}>
              <Plus size={16} />
              立即导入词书
            </button>
            <button type="button" className="btn btn-subtle" onClick={() => onNavigate('books')}>
              查看内置词书库
            </button>
          </div>
        </div>
      ) : (
        <>
          {/* Two core modules */}
          <section className="hero-grid">
            <div className="card module-card learn-card">
              <div className="stack-sm">
                <div className="row-between">
                  <span className="pill pill-learn">
                    <GraduationCap size={14} />
                    模块一 · 学习新词
                  </span>
                  <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                    词书剩余 {unseenInBook} 词
                  </span>
                </div>

                <div className="row-between" style={{ alignItems: 'center', marginTop: 6 }}>
                  <div>
                    <div className="module-big-num" style={{ color: 'var(--learn)' }}>
                      {newQuotaRemain}
                    </div>
                    <div style={{ fontSize: 13, color: 'var(--muted)', marginTop: 2 }}>
                      今日待学新词
                    </div>
                    <div style={{ fontSize: 12, color: 'var(--muted)', marginTop: 6 }}>
                      今日已学 <strong style={{ color: 'var(--text)' }}>{todayLog.newLearned}</strong> /{' '}
                      {settings.dailyNewLimit}
                      {estFinishDays !== null ? ` · 约 ${estFinishDays} 天学完本书` : ' · 本书新词已清空'}
                    </div>
                  </div>
                  <ProgressRing
                    size={68}
                    strokeWidth={6}
                    percent={newProgressPct}
                    color="var(--learn)"
                    label={`${newProgressPct}%`}
                    sublabel="今日目标"
                  />
                </div>

                <div className="progress-track" aria-label="今日新词进度">
                  <div
                    className="progress-fill learn"
                    style={{ width: `${newProgressPct}%` }}
                  />
                </div>
              </div>

              <button
                type="button"
                className="btn btn-learn"
                style={{ width: '100%' }}
                onClick={() => onNavigate('learn')}
              >
                <GraduationCap size={18} />
                {newQuotaRemain > 0 ? '开始学习新词' : '进入学习新词'}
              </button>
            </div>

            <div className="card module-card review-card">
              <div className="stack-sm">
                <div className="row-between">
                  <span className="pill pill-review">
                    <RotateCw size={14} />
                    模块二 · 间隔复习
                  </span>
                  <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                    当前词书 {dueInBook} · 全部 {totalDue}
                  </span>
                </div>

                <div className="row-between" style={{ alignItems: 'center', marginTop: 6 }}>
                  <div>
                    <div className="module-big-num" style={{ color: 'var(--review)' }}>
                      {totalDue}
                    </div>
                    <div style={{ fontSize: 13, color: 'var(--muted)', marginTop: 2 }}>
                      今日到期需复习
                    </div>
                    <div style={{ fontSize: 12, color: 'var(--muted)', marginTop: 6 }}>
                      今日已复习 <strong style={{ color: 'var(--text)' }}>{todayLog.reviewed}</strong>
                      {settings.dailyReviewLimit > 0 ? ` / ${settings.dailyReviewLimit}` : ''} 次
                    </div>
                  </div>
                  <ProgressRing
                    size={68}
                    strokeWidth={6}
                    percent={reviewProgressPct}
                    color="var(--review)"
                    label={`${reviewProgressPct}%`}
                    sublabel="复习进度"
                  />
                </div>

                <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                  节奏预览：{sequencePreview.join(' → ')} 天…
                </div>
              </div>

              <button
                type="button"
                className="btn btn-review"
                style={{ width: '100%' }}
                onClick={() => onNavigate('review')}
              >
                <RotateCw size={18} />
                {totalDue > 0 ? `开始复习 (${totalDue})` : '查看复习模块'}
              </button>
            </div>
          </section>

          {/* Summary tiles */}
          <section className="stats-grid">
            <div className="stat-tile">
              <div className="stat-tile-head">
                <span className="stat-label">连续打卡</span>
                <span className="stat-icon-badge warn">
                  <Flame size={14} />
                </span>
              </div>
              <div className="stat-value">{streak} 天</div>
            </div>
            <div className="stat-tile">
              <div className="stat-tile-head">
                <span className="stat-label">累计学习时长</span>
                <span className="stat-icon-badge learn">
                  <Clock size={14} />
                </span>
              </div>
              <div className="stat-value" style={{ fontSize: 20 }}>
                {formatStudyMinutes(totalStudySec)}
              </div>
            </div>
            <div className="stat-tile">
              <div className="stat-tile-head">
                <span className="stat-label">当前词书记忆中</span>
                <span className="stat-icon-badge review">
                  <RotateCw size={14} />
                </span>
              </div>
              <div className="stat-value" style={{ color: 'var(--review)' }}>
                {learningInBook}
              </div>
            </div>
            <div className="stat-tile">
              <div className="stat-tile-head">
                <span className="stat-label">已掌握 (≥{settings.masteryThresholdDays}天)</span>
                <span className="stat-icon-badge ok">
                  <Award size={14} />
                </span>
              </div>
              <div className="stat-value" style={{ color: 'var(--ok)' }}>
                {masteredInBook}
              </div>
            </div>
          </section>

          {/* Active Book Distribution Bar */}
          {bookTotal > 0 && (
            <section className="card stack-sm" style={{ padding: '14px 18px' }}>
              <div className="row-between" style={{ flexWrap: 'wrap' }}>
                <div style={{ fontWeight: 700, fontSize: 14 }}>
                  当前词书掌握全景 · {activeBook?.name}
                </div>
                <div className="row-wrap" style={{ fontSize: 12, color: 'var(--muted)' }}>
                  <span style={{ color: 'var(--ok)', fontWeight: 600 }}>
                    已掌握 {masteredInBook} ({masteredPct}%)
                  </span>
                  <span>·</span>
                  <span style={{ color: 'var(--review)', fontWeight: 600 }}>
                    复习中 {learningInBook} ({learningPct}%)
                  </span>
                  <span>·</span>
                  <span>未学 {unseenInBook}</span>
                </div>
              </div>
              <div className="book-progress-bar" style={{ height: 9 }}>
                {masteredPct > 0 && (
                  <div className="book-progress-seg mastered" style={{ width: `${masteredPct}%` }} />
                )}
                {learningPct > 0 && (
                  <div className="book-progress-seg learning" style={{ width: `${learningPct}%` }} />
                )}
              </div>
            </section>
          )}

          {hardWordsCount > 0 && (
            <section className="card row-between" style={{ padding: '14px 18px', flexWrap: 'wrap' }}>
              <div className="row-wrap">
                <Star size={18} color="#d97706" fill="#d97706" />
                <div>
                  <div style={{ fontWeight: 700, fontSize: 14 }}>
                    难词 / 星标专项强化（共 {hardWordsCount} 词）
                  </div>
                  <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                    包含手动星标的单词与复习遗忘 ≥ 2 次的高频难词，强化练习不改原定复习计划
                  </div>
                </div>
              </div>
              <button
                type="button"
                className="btn btn-sm btn-review"
                onClick={onStartHardReview}
              >
                <RotateCw size={14} />
                专项强化
              </button>
            </section>
          )}

          {/* 7-day forecast */}
          <section className="card">
            <div className="row-between" style={{ marginBottom: 4 }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700 }}>
                <TrendingUp size={18} color="var(--review)" />
                <span>未来 7 天待复习词量（全部词书）</span>
              </div>
              <span style={{ fontSize: 12, color: 'var(--muted)' }}>含今日到期词</span>
            </div>
            <div className="forecast-bars">
              {forecast.map((day, idx) => {
                const heightPct = day.count === 0 ? 4 : Math.max(10, Math.round((day.count / maxForecast) * 100));
                return (
                  <div key={day.date} className="forecast-col">
                    <span className="forecast-count">{day.count}</span>
                    <div className="forecast-bar-wrap">
                      <div
                        className="forecast-bar"
                        style={{
                          height: `${heightPct}%`,
                          opacity: idx === 0 ? 1 : 0.72,
                        }}
                      />
                    </div>
                    <span className="forecast-day">{day.label}</span>
                  </div>
                );
              })}
            </div>
          </section>

          {/* 7-day accuracy & interactive 30-day heatmap */}
          <section className="analytics-grid">
            <div className="card stack-sm">
              <div className="row-between">
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700 }}>
                  <Target size={18} color="var(--ok)" />
                  <span>近 7 天复习正确率</span>
                </div>
                <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                  共 {accuracy.total} 次评分
                </span>
              </div>

              {accuracy.total === 0 ? (
                <div style={{ fontSize: 13, color: 'var(--muted)', padding: '12px 0' }}>
                  最近 7 天暂无复习评分记录，完成复习后将在这里展示「认识 / 模糊 / 忘记」分布。
                </div>
              ) : (
                <>
                  <div className="row-between" style={{ alignItems: 'baseline' }}>
                    <div className="module-big-num" style={{ fontSize: 32, color: 'var(--ok)' }}>
                      {accuracy.ratePct}%
                    </div>
                    <div className="row-wrap" style={{ fontSize: 12, color: 'var(--muted)' }}>
                      <span style={{ color: 'var(--ok)', fontWeight: 600 }}>
                        认识 {accuracy.known}
                      </span>
                      <span style={{ color: 'var(--warn)', fontWeight: 600 }}>
                        模糊 {accuracy.fuzzy}
                      </span>
                      <span style={{ color: 'var(--danger)', fontWeight: 600 }}>
                        忘记 {accuracy.forgot}
                      </span>
                    </div>
                  </div>
                  <div className="accuracy-bar" aria-label="复习评分分布">
                    {accuracy.known > 0 && (
                      <div
                        className="accuracy-seg known"
                        style={{ width: `${(accuracy.known / accuracy.total) * 100}%` }}
                      />
                    )}
                    {accuracy.fuzzy > 0 && (
                      <div
                        className="accuracy-seg fuzzy"
                        style={{ width: `${(accuracy.fuzzy / accuracy.total) * 100}%` }}
                      />
                    )}
                    {accuracy.forgot > 0 && (
                      <div
                        className="accuracy-seg forgot"
                        style={{ width: `${(accuracy.forgot / accuracy.total) * 100}%` }}
                      />
                    )}
                  </div>
                </>
              )}
            </div>

            <div className="card stack-sm">
              <div className="row-between">
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700 }}>
                  <Calendar size={18} color="var(--learn)" />
                  <span>近 30 天打卡热力图</span>
                </div>
                <div className="heatmap-legend" aria-hidden="true">
                  <span>少</span>
                  <span className="heatmap-cell level-0" />
                  <span className="heatmap-cell level-1" />
                  <span className="heatmap-cell level-2" />
                  <span className="heatmap-cell level-3" />
                  <span className="heatmap-cell level-4" />
                  <span>多</span>
                </div>
              </div>

              <div className="heatmap-grid">
                {heatmap.map((cell) => (
                  <button
                    key={cell.date}
                    type="button"
                    className={`heatmap-cell level-${cell.level} ${
                      cell.date === todayKey ? 'today' : ''
                    } ${cell.date === selectedHeatCell?.date ? 'selected' : ''}`}
                    title={`${cell.date}：新学 ${cell.newLearned} 词，复习 ${cell.reviewed} 次`}
                    aria-label={`${cell.date} 新学 ${cell.newLearned} 词 复习 ${cell.reviewed} 次`}
                    onClick={() => setSelectedHeatDate(cell.date)}
                  />
                ))}
              </div>

              {selectedHeatCell && (
                <div className="heatmap-detail-bar">
                  <strong>{selectedHeatCell.date}</strong>
                  <span>
                    新学 {selectedHeatCell.newLearned} 词 · 复习 {selectedHeatCell.reviewed} 次
                    {(selectedHeatLog?.studySeconds ?? 0) > 0
                      ? ` · 用时 ${formatStudyMinutes(selectedHeatLog?.studySeconds ?? 0)}`
                      : ''}
                  </span>
                </div>
              )}
            </div>
          </section>

          {/* Offline Achievements */}
          <section className="card stack-sm">
            <div className="row-between">
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700 }}>
                <Trophy size={18} color="var(--warn)" />
                <span>学习里程碑</span>
              </div>
              <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                已解锁 {unlockedCount} / {achievements.length}
              </span>
            </div>
            <div className="achievement-grid">
              {achievements.map((badge) => (
                <div
                  key={badge.id}
                  className={`achievement-card ${badge.unlocked ? 'unlocked' : ''}`}
                >
                  <div className="row-between">
                    <span className="achievement-title">{badge.title}</span>
                    <span className="achievement-prog">{badge.progressText}</span>
                  </div>
                  <div className="achievement-desc">{badge.description}</div>
                </div>
              ))}
            </div>
          </section>
        </>
      )}
    </div>
  );
}
