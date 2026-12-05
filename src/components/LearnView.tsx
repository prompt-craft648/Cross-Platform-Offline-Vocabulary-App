import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  CheckCircle2,
  Eye,
  GraduationCap,
  PlusCircle,
  RotateCcw,
  Undo2,
} from 'lucide-react';
import {
  advanceLearnQueue,
  applyLearnAction,
  calcLearnSessionGap,
} from '../core/srs';
import type {
  AppSettings,
  DailyLog,
  LearnSessionItem,
  WordBook,
  WordCard,
} from '../types/models';
import { speakWord } from '../utils/speech';
import { PronunciationRow, WordDetails } from './WordDetails';

interface LearnViewProps {
  activeBook: WordBook | null;
  bookWords: WordCard[];
  todayLog: DailyLog;
  settings: AppSettings;
  todayKey: string;
  modalOpen: boolean;
  onCommitCard: (
    updatedCard: WordCard,
    logDelta: Partial<Omit<DailyLog, 'date'>>
  ) => Promise<void>;
  onUndoCard: (
    previousCard: WordCard,
    logDelta: Partial<Omit<DailyLog, 'date'>>
  ) => Promise<void>;
  onGoToReview: () => void;
  onOpenImport: () => void;
}

interface UndoEntry {
  previousCard: WordCard;
  previousQueue: LearnSessionItem[];
  graduated: boolean;
  countedAsNew: boolean;
}

export function LearnView({
  activeBook,
  bookWords,
  todayLog,
  settings,
  todayKey,
  modalOpen,
  onCommitCard,
  onUndoCard,
  onGoToReview,
  onOpenImport,
}: LearnViewProps) {
  const unseenWords = useMemo(
    () => bookWords.filter((w) => w.status === 'new'),
    [bookWords]
  );

  const [extraQuota, setExtraQuota] = useState(0);
  const [queue, setQueue] = useState<LearnSessionItem[]>([]);
  const [sessionTotal, setSessionTotal] = useState(0);
  const [sessionDone, setSessionDone] = useState(0);
  const [revealed, setRevealed] = useState(false);
  const [undoStack, setUndoStack] = useState<UndoEntry[]>([]);
  const [busy, setBusy] = useState(false);

  const wordMap = useMemo(
    () => new Map(bookWords.map((w) => [w.id, w])),
    [bookWords]
  );

  const learnRepeats = Math.max(1, settings.learnRepeats || 3);

  const startBatch = useCallback(
    (count: number) => {
      const nextItems = unseenWords
        .slice(0, count)
        .map((w) => ({ wordId: w.id, stage: 0 }));
      setQueue(nextItems);
      setSessionTotal(nextItems.length);
      setSessionDone(0);
      setRevealed(false);
      setUndoStack([]);
    },
    [unseenWords]
  );

  // Initialize queue when switching book
  useEffect(() => {
    setExtraQuota(0);
    const remainingQuota = Math.max(0, settings.dailyNewLimit - todayLog.newLearned);
    const initialItems = unseenWords
      .slice(0, remainingQuota)
      .map((w) => ({ wordId: w.id, stage: 0 }));
    setQueue(initialItems);
    setSessionTotal(initialItems.length);
    setSessionDone(0);
    setRevealed(false);
    setUndoStack([]);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeBook?.id]);

  const activeQueue = useMemo(
    () => queue.filter((item) => wordMap.has(item.wordId)),
    [queue, wordMap]
  );

  const currentItem = activeQueue[0] ?? null;
  const currentCard = currentItem ? wordMap.get(currentItem.wordId) ?? null : null;

  useEffect(() => {
    if (currentCard && settings.autoSpeak) {
      const firstText = currentCard.pronunciations[0]?.speakText || currentCard.word;
      speakWord(firstText, settings.speechLang, settings.speechRate);
    }
  }, [currentCard?.id, currentItem?.stage, settings.autoSpeak, settings.speechLang, settings.speechRate]);

  const handleStep = useCallback(
    async (outcome: 'remember' | 'again' | 'known_already') => {
      if (!currentCard || !currentItem || busy) return;

      const prevQueue = [...activeQueue];
      const result = advanceLearnQueue(
        activeQueue,
        outcome,
        learnRepeats,
        settings.intervalMultiplier
      );

      if (!result.graduated) {
        setUndoStack((prev) => [
          ...prev,
          {
            previousCard: currentCard,
            previousQueue: prevQueue,
            graduated: false,
            countedAsNew: false,
          },
        ]);
        setQueue(result.nextQueue);
        setRevealed(false);
        return;
      }

      setBusy(true);
      try {
        const action = result.graduationAction ?? 'learned';
        const updated = applyLearnAction(
          currentCard,
          action,
          todayKey,
          settings.masteryThresholdDays
        );
        const countedAsNew = action === 'learned';
        await onCommitCard(updated, countedAsNew ? { newLearned: 1 } : {});
        setUndoStack((prev) => [
          ...prev,
          {
            previousCard: currentCard,
            previousQueue: prevQueue,
            graduated: true,
            countedAsNew,
          },
        ]);
        setQueue(result.nextQueue);
        setSessionDone((n) => n + 1);
        setRevealed(false);
      } finally {
        setBusy(false);
      }
    },
    [
      activeQueue,
      busy,
      currentCard,
      currentItem,
      learnRepeats,
      onCommitCard,
      settings.intervalMultiplier,
      settings.masteryThresholdDays,
      todayKey,
    ]
  );

  const handleUndo = useCallback(async () => {
    if (undoStack.length === 0 || busy) return;
    const last = undoStack[undoStack.length - 1];
    if (!last.graduated) {
      setUndoStack((prev) => prev.slice(0, -1));
      setQueue(last.previousQueue);
      setRevealed(false);
      return;
    }

    setBusy(true);
    try {
      await onUndoCard(
        last.previousCard,
        last.countedAsNew ? { newLearned: -1 } : {}
      );
      setUndoStack((prev) => prev.slice(0, -1));
      setQueue(last.previousQueue);
      setSessionDone((n) => Math.max(0, n - 1));
      setRevealed(false);
    } finally {
      setBusy(false);
    }
  }, [busy, onUndoCard, undoStack]);

  // Desktop keyboard shortcuts
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (modalOpen) return;
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;

      if (e.key === 'z' || e.key === 'Z') {
        if (undoStack.length > 0) {
          e.preventDefault();
          void handleUndo();
        }
        return;
      }

      if (!currentCard) return;

      if (e.key === 'r' || e.key === 'R') {
        e.preventDefault();
        const firstText = currentCard.pronunciations[0]?.speakText || currentCard.word;
        speakWord(firstText, settings.speechLang, settings.speechRate);
        return;
      }

      if (!revealed) {
        if (e.code === 'Space' || e.key === 'Enter') {
          e.preventDefault();
          setRevealed(true);
        }
        return;
      }

      if (e.key === '1') {
        e.preventDefault();
        void handleStep('again');
      } else if (e.key === '2' || e.key === 'Enter') {
        e.preventDefault();
        void handleStep('remember');
      } else if (e.key === '3') {
        e.preventDefault();
        void handleStep('known_already');
      }
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    currentCard,
    handleStep,
    handleUndo,
    modalOpen,
    revealed,
    settings.speechLang,
    settings.speechRate,
    undoStack.length,
  ]);

  if (!activeBook) {
    return (
      <div className="card empty-state">
        <GraduationCap size={40} color="var(--learn)" />
        <div style={{ fontSize: 18, fontWeight: 700 }}>请先导入或选择一本词书</div>
        <button type="button" className="btn btn-learn" onClick={onOpenImport}>
          导入词书
        </button>
      </div>
    );
  }

  const progressPct =
    sessionTotal > 0 ? Math.min(100, Math.round((sessionDone / sessionTotal) * 100)) : 100;

  const isFinalPass = currentItem ? currentItem.stage + 1 >= learnRepeats : false;
  const nextGap = currentItem
    ? calcLearnSessionGap(currentItem.stage, settings.intervalMultiplier)
    : 2;

  return (
    <div className="study-wrap">
      <div className="row-between">
        <div>
          <span className="pill pill-learn">学习新词 · {activeBook.name}</span>
        </div>
        <div className="row-wrap">
          <span style={{ fontSize: 13, color: 'var(--muted)' }}>
            今日已学 {todayLog.newLearned} / {settings.dailyNewLimit + extraQuota}
          </span>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            disabled={undoStack.length === 0 || busy}
            onClick={() => void handleUndo()}
            title="撤销上一步 (Z)"
          >
            <Undo2 size={15} />
            撤销
          </button>
        </div>
      </div>

      {currentCard && currentItem ? (
        <>
          <div className="stack-sm">
            <div className="row-between" style={{ fontSize: 12, color: 'var(--muted)' }}>
              <span>本轮已学完 {sessionDone} / {sessionTotal} 词</span>
              <span>队列待巩固 {activeQueue.length} 次</span>
            </div>
            <div className="progress-track">
              <div className="progress-fill learn" style={{ width: `${progressPct}%` }} />
            </div>
          </div>

          <article className="flashcard">
            <div className="row-between">
              <div className="stage-indicator">
                <span className="pill pill-learn">
                  新词 · 第 {currentItem.stage + 1}/{learnRepeats} 遍
                </span>
                <div className="stage-dots" aria-hidden="true">
                  {Array.from({ length: learnRepeats }, (_, i) => (
                    <span
                      key={i}
                      className={`stage-dot ${
                        i < currentItem.stage
                          ? 'done'
                          : i === currentItem.stage
                          ? 'current'
                          : ''
                      }`}
                    />
                  ))}
                </div>
              </div>
              <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                {isFinalPass ? '本轮最后一关' : `记住后隔 ${nextGap} 词复现`}
              </span>
            </div>

            <div className="word-head">
              <h2 className="word-text">{currentCard.word}</h2>
              <PronunciationRow
                card={currentCard}
                speechLang={settings.speechLang}
                speechRate={settings.speechRate}
              />
            </div>

            {!revealed ? (
              <button
                type="button"
                className="btn btn-learn"
                style={{ width: '100%', minHeight: 50 }}
                onClick={() => setRevealed(true)}
              >
                <Eye size={18} />
                查看释义与词典详情
              </button>
            ) : (
              <div className="reveal-box">
                <WordDetails
                  card={currentCard}
                  speechLang={settings.speechLang}
                  speechRate={settings.speechRate}
                  showChineseFirst={settings.showChineseFirst}
                />

                <div className="action-grid-2" style={{ marginTop: 8 }}>
                  <button
                    type="button"
                    className="rating-btn rating-learn-again"
                    disabled={busy}
                    onClick={() => void handleStep('again')}
                  >
                    <span
                      className="rating-title"
                      style={{ display: 'flex', alignItems: 'center', gap: 6 }}
                    >
                      <RotateCcw size={15} />
                      没记住 · 重来
                    </span>
                    <span className="rating-sub">进度重置 · 隔 1 词重现</span>
                  </button>

                  <button
                    type="button"
                    className="rating-btn rating-learn-main"
                    disabled={busy}
                    onClick={() => void handleStep('remember')}
                  >
                    <span className="rating-title">
                      {isFinalPass ? '彻底记住了' : '记住了'}
                    </span>
                    <span className="rating-sub">
                      {isFinalPass
                        ? '完成学习 · 明日进入复习'
                        : `隔 ${nextGap} 词后第 ${currentItem.stage + 2} 遍巩固`}
                    </span>
                  </button>
                </div>

                <button
                  type="button"
                  className="btn btn-sm btn-subtle"
                  disabled={busy}
                  onClick={() => void handleStep('known_already')}
                  style={{ alignSelf: 'center', marginTop: 2 }}
                >
                  已熟知，直接标为掌握
                </button>
              </div>
            )}
          </article>

          <div className="kbd-hint">
            快捷键：空格 显示详情 · 1 没记住 · 2 / Enter 记住了 · 3 已熟知 · R 发音 · Z 撤销
          </div>
        </>
      ) : (
        <div className="card empty-state">
          <CheckCircle2 size={46} color="var(--ok)" />
          <div style={{ fontSize: 20, fontWeight: 800 }}>
            {unseenWords.length === 0 ? '当前词书新词已全部学完！' : '今日新词目标已完成！'}
          </div>
          <div style={{ color: 'var(--muted)', fontSize: 14, maxWidth: 420 }}>
            {unseenWords.length === 0
              ? '你可以前往复习模块巩固已学单词，或者导入一本新词书继续挑战。'
              : `当前词书还剩 ${unseenWords.length} 个未学新词。学过的新词明天起会按 ×${settings.intervalMultiplier} 间隔自动出现在复习模块。`}
          </div>

          <div className="row-wrap" style={{ justifyContent: 'center', marginTop: 6 }}>
            {unseenWords.length > 0 && (
              <>
                <button
                  type="button"
                  className="btn btn-learn"
                  onClick={() => {
                    const nextBatch = Math.min(10, unseenWords.length);
                    setExtraQuota((q) => q + nextBatch);
                    startBatch(nextBatch);
                  }}
                >
                  <PlusCircle size={16} />
                  再学 {Math.min(10, unseenWords.length)} 个新词
                </button>
                {unseenWords.length > 10 && (
                  <button
                    type="button"
                    className="btn btn-subtle"
                    onClick={() => {
                      const nextBatch = Math.min(20, unseenWords.length);
                      setExtraQuota((q) => q + nextBatch);
                      startBatch(nextBatch);
                    }}
                  >
                    再学 20 个新词
                  </button>
                )}
              </>
            )}
            <button type="button" className="btn btn-review" onClick={onGoToReview}>
              前往复习模块
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
