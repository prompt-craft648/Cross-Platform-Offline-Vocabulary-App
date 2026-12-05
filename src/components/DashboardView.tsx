import {
  BookOpen,
  Flame,
  GraduationCap,
  Plus,
  RotateCw,
  TrendingUp,
} from 'lucide-react';
import { computeReviewForecast, computeStreak, isDueForReview } from '../core/srs';
import type { AppSettings, DailyLog, WordBook, WordCard } from '../types/models';
import type { TabId } from './Layout';

interface DashboardViewProps {
  books: WordBook[];
  words: WordCard[];
  dailyLogs: DailyLog[];
  settings: AppSettings;
  todayKey: string;
  onSelectBook: (bookId: string) => void;
  onNavigate: (tab: TabId) => void;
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
  onOpenImport,
}: DashboardViewProps) {
  const activeBook = books.find((b) => b.id === settings.activeBookId) ?? books[0] ?? null;
  const activeBookWords = activeBook
    ? words.filter((w) => w.bookId === activeBook.id)
    : [];

  const todayLog = dailyLogs.find((l) => l.date === todayKey) ?? {
    date: todayKey,
    newLearned: 0,
    reviewed: 0,
    forgot: 0,
    fuzzy: 0,
    known: 0,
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

  const streak = computeStreak(dailyLogs, todayKey);
  const forecast = computeReviewForecast(words, todayKey, 7);
  const maxForecast = Math.max(1, ...forecast.map((d) => d.count));

  return (
    <div className="stack-lg">
      <header className="page-header">
        <div>
          <h1 className="page-title">今日学习台</h1>
          <p className="page-subtitle">
            本地离线运行 · 间隔倍率 ×{settings.intervalMultiplier}
          </p>
        </div>

        <div className="row-wrap">
          {books.length > 0 && (
            <select
              className="select"
              style={{ width: 'auto', minWidth: 180 }}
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
          <button type="button" className="btn btn-subtle" onClick={onOpenImport}>
            <Plus size={16} />
            导入词书
          </button>
        </div>
      </header>

      {books.length === 0 ? (
        <div className="card empty-state">
          <BookOpen size={40} color="var(--learn)" />
          <div style={{ fontSize: 18, fontWeight: 700 }}>还没有词书</div>
          <div style={{ color: 'var(--muted)', maxWidth: 420, fontSize: 14 }}>
            支持导入本地 TXT、CSV、TSV 或 JSON 词书文件，纯本地存储，导入后随时离线背诵。
          </div>
          <button type="button" className="btn btn-learn" onClick={onOpenImport}>
            <Plus size={16} />
            立即导入词书
          </button>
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

                <div className="row-between" style={{ alignItems: 'baseline', marginTop: 6 }}>
                  <div>
                    <div className="module-big-num" style={{ color: 'var(--learn)' }}>
                      {newQuotaRemain}
                    </div>
                    <div style={{ fontSize: 13, color: 'var(--muted)', marginTop: 2 }}>
                      今日待学新词
                    </div>
                  </div>
                  <div style={{ textAlign: 'right', fontSize: 13, color: 'var(--muted)' }}>
                    <div>
                      今日已学 <strong style={{ color: 'var(--text)' }}>{todayLog.newLearned}</strong> /{' '}
                      {settings.dailyNewLimit}
                    </div>
                    <div>学完明日自动进入复习</div>
                  </div>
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

                <div className="row-between" style={{ alignItems: 'baseline', marginTop: 6 }}>
                  <div>
                    <div className="module-big-num" style={{ color: 'var(--review)' }}>
                      {totalDue}
                    </div>
                    <div style={{ fontSize: 13, color: 'var(--muted)', marginTop: 2 }}>
                      今日到期需复习
                    </div>
                  </div>
                  <div style={{ textAlign: 'right', fontSize: 13, color: 'var(--muted)' }}>
                    <div>
                      今日已复习 <strong style={{ color: 'var(--text)' }}>{todayLog.reviewed}</strong> 次
                    </div>
                    <div>认识后间隔 ×{settings.intervalMultiplier}</div>
                  </div>
                </div>

                <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                  节奏预览：1 → 2 → 3 → 5 → 8 → 12 → 18 天…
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
              <div className="stat-label">连续打卡</div>
              <div className="stat-value" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <Flame size={20} color="#ea580c" />
                {streak} 天
              </div>
            </div>
            <div className="stat-tile">
              <div className="stat-label">当前词书总词数</div>
              <div className="stat-value">{activeBookWords.length}</div>
            </div>
            <div className="stat-tile">
              <div className="stat-label">复习记忆中</div>
              <div className="stat-value" style={{ color: 'var(--review)' }}>
                {learningInBook}
              </div>
            </div>
            <div className="stat-tile">
              <div className="stat-label">已掌握 (≥{settings.masteryThresholdDays}天)</div>
              <div className="stat-value" style={{ color: 'var(--ok)' }}>
                {masteredInBook}
              </div>
            </div>
          </section>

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
        </>
      )}
    </div>
  );
}
