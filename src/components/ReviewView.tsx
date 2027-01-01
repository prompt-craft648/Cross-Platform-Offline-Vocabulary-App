import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  CheckCircle2,
  Eye,
  Headphones,
  Maximize2,
  Minimize2,
  RotateCw,
  Star,
  Undo2,
  Volume1,
} from 'lucide-react';
import {
  applyReviewRating,
  calcNextInterval,
  generateQuizChoices,
  isDueForReview,
  isHardWord,
  orderDueWords,
} from '../core/srs';
import type {
  AppSettings,
  DailyLog,
  ReviewRating,
  StudyMode,
  WordBook,
  WordCard,
} from '../types/models';
import { formatShortDate } from '../utils/date';
import {
  clearReviewSession,
  loadReviewSession,
  saveReviewSession,
} from '../utils/sessionStore';
import { ensureAudioKeepAlive } from '../utils/audioKeepAlive';
import { triggerHaptic } from '../utils/haptics';
import { playSoundFx } from '../utils/soundFx';
import { speakWord } from '../utils/speech';
import { useSwipeCard } from '../utils/useSwipeCard';
import { CelebrationBurst } from './CelebrationBurst';
import {
  CardMetaBar,
  QuizPrompt,
  QuizResultBanner,
  SessionSummaryCard,
  SpellingPrompt,
  SpellingResultBanner,
  StudyModeSwitcher,
  type QuizCheckResult,
  type SpellingCheckResult,
} from './StudyCardTools';
import { PronunciationRow, WordDetails } from './WordDetails';

interface ReviewViewProps {
  activeBook: WordBook | null;
  allWords: WordCard[];
  todayLog: DailyLog;
  settings: AppSettings;
  todayKey: string;
  modalOpen: boolean;
  initialScope?: 'book' | 'all' | 'hard';
  onCommitCard: (
    updatedCard: WordCard,
    logDelta: Partial<Omit<DailyLog, 'date'>>
  ) => Promise<void>;
  onUndoCard: (
    previousCard: WordCard,
    logDelta: Partial<Omit<DailyLog, 'date'>>
  ) => Promise<void>;
  onUpdateWord: (updatedCard: WordCard) => Promise<void>;
  onEditWord: (card: WordCard) => void;
  onLookupWord: (word: string) => void;
  onChangeStudyMode: (mode: StudyMode) => void;
  onNotify?: (msg: string) => void;
  onGoToLearn: () => void;
}

interface ReviewUndoEntry {
  previousCard: WordCard;
  previousQueue: string[];
  previousRequeued: string[];
  previousMissed: string[];
  logDelta: Partial<Omit<DailyLog, 'date'>>;
  incrementedDone: boolean;
}

export function ReviewView({
  activeBook,
  allWords,
  todayLog,
  settings,
  todayKey,
  modalOpen,
  initialScope,
  onCommitCard,
  onUndoCard,
  onUpdateWord,
  onEditWord,
  onLookupWord,
  onChangeStudyMode,
  onNotify,
  onGoToLearn,
}: ReviewViewProps) {
  const [scope, setScope] = useState<'all' | 'book' | 'hard'>(
    initialScope ?? (activeBook ? 'book' : 'all')
  );
  const [queueIds, setQueueIds] = useState<string[]>([]);
  const [requeuedIds, setRequeuedIds] = useState<string[]>([]);
  const [missedWordIds, setMissedWordIds] = useState<string[]>([]);
  const [sessionTotal, setSessionTotal] = useState(0);
  const [sessionDone, setSessionDone] = useState(0);
  const [extraReviewQuota, setExtraReviewQuota] = useState(0);
  const [elapsedMs, setElapsedMs] = useState(0);
  const lastTickRef = useRef<number>(Date.now());
  const loggedSecRef = useRef<number>(0);
  const [zenMode, setZenMode] = useState(false);

  const [revealed, setRevealed] = useState(false);
  const [spellResult, setSpellResult] = useState<SpellingCheckResult | null>(null);
  const [quizResult, setQuizResult] = useState<QuizCheckResult | null>(null);
  const [turnCounter, setTurnCounter] = useState(0);
  const [undoStack, setUndoStack] = useState<ReviewUndoEntry[]>([]);
  const [busy, setBusy] = useState(false);
  const [exitAnim, setExitAnim] = useState<'good' | 'again' | 'fuzzy' | null>(null);
  const exitingRef = useRef(false);
  const hydratedKeyRef = useRef<string>('');
  const celebratedRef = useRef(false);

  useEffect(() => {
    if (initialScope) {
      setScope(initialScope);
    }
  }, [initialScope]);

  useEffect(() => {
    if (scope === 'book' && !activeBook) {
      setScope('all');
    }
  }, [activeBook, scope]);

  const wordMap = useMemo(
    () => new Map(allWords.map((w) => [w.id, w])),
    [allWords]
  );

  const libraryWords = useMemo(
    () => new Set(allWords.map((w) => w.word.toLowerCase())),
    [allWords]
  );

  const allDueWords = useMemo(
    () =>
      orderDueWords(
        allWords.filter((w) => isDueForReview(w, todayKey)),
        settings.reviewOrder
      ),
    [allWords, settings.reviewOrder, todayKey]
  );

  const bookDueWords = useMemo(
    () =>
      activeBook
        ? allDueWords.filter((w) => w.bookId === activeBook.id)
        : [],
    [activeBook, allDueWords]
  );

  const hardWords = useMemo(
    () =>
      allWords
        .filter(isHardWord)
        .sort((a, b) => Number(b.starred) - Number(a.starred) || b.lapses - a.lapses),
    [allWords]
  );

  const scopedWords =
    scope === 'hard'
      ? hardWords
      : scope === 'book' && activeBook
      ? bookDueWords
      : allDueWords;

  const bookKey = activeBook?.id ?? null;

  const bumpElapsed = useCallback((): number => {
    const now = Date.now();
    const delta = Math.min(60_000, Math.max(0, now - lastTickRef.current));
    lastTickRef.current = now;
    if (delta > 0) {
      setElapsedMs((prev) => prev + delta);
    }
    return delta;
  }, []);

  useEffect(() => {
    const onVisibility = () => {
      if (document.visibilityState === 'hidden') {
        bumpElapsed();
      } else if (document.visibilityState === 'visible') {
        lastTickRef.current = Date.now();
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => document.removeEventListener('visibilitychange', onVisibility);
  }, [bumpElapsed]);

  // Restore or initialize review queue when scope, book, or todayKey changes
  useEffect(() => {
    const sessionKey = `${scope}:${bookKey ?? 'none'}:${todayKey}`;
    hydratedKeyRef.current = sessionKey;
    setExtraReviewQuota(0);
    celebratedRef.current = false;

    const saved = loadReviewSession(scope, bookKey, todayKey);
    if (saved) {
      const validIds = saved.queueIds.filter((id) => wordMap.has(id));
      if (validIds.length > 0) {
        setQueueIds(validIds);
        setRequeuedIds(saved.requeuedIds.filter((id) => validIds.includes(id)));
        setMissedWordIds(saved.missedWordIds);
        setSessionTotal(Math.max(saved.sessionTotal, validIds.length + saved.sessionDone));
        setSessionDone(saved.sessionDone);
        setElapsedMs(saved.elapsedMs);
        loggedSecRef.current = Math.floor(saved.elapsedMs / 1000);
        lastTickRef.current = Date.now();
        setRevealed(false);
        setSpellResult(null);
        setQuizResult(null);
        setUndoStack([]);
        return;
      }
      clearReviewSession(scope, bookKey);
    }

    const limit =
      scope !== 'hard' && settings.dailyReviewLimit > 0
        ? Math.max(0, settings.dailyReviewLimit - todayLog.reviewed)
        : scopedWords.length;
    const ids = scopedWords.slice(0, limit).map((w) => w.id);
    setQueueIds(ids);
    setRequeuedIds([]);
    setMissedWordIds([]);
    setSessionTotal(ids.length);
    setSessionDone(0);
    setElapsedMs(0);
    loggedSecRef.current = 0;
    lastTickRef.current = Date.now();
    setRevealed(false);
    setSpellResult(null);
    setQuizResult(null);
    setUndoStack([]);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scope, bookKey, todayKey]);

  const activeQueue = useMemo(
    () => queueIds.filter((id) => wordMap.has(id)),
    [queueIds, wordMap]
  );

  // Persist active review session only once progress exists
  useEffect(() => {
    if (hydratedKeyRef.current !== `${scope}:${bookKey ?? 'none'}:${todayKey}`) return;

    const hasProgress =
      sessionDone > 0 ||
      requeuedIds.length > 0 ||
      missedWordIds.length > 0 ||
      extraReviewQuota > 0;

    if (activeQueue.length === 0 || !hasProgress) {
      clearReviewSession(scope, bookKey);
      return;
    }

    saveReviewSession({
      dateKey: todayKey,
      scope,
      bookId: bookKey,
      queueIds: activeQueue,
      requeuedIds,
      sessionTotal,
      sessionDone,
      missedWordIds,
      elapsedMs,
    });
  }, [
    activeQueue,
    bookKey,
    elapsedMs,
    extraReviewQuota,
    missedWordIds,
    requeuedIds,
    scope,
    sessionDone,
    sessionTotal,
    todayKey,
  ]);

  useEffect(() => {
    setSpellResult(null);
    setQuizResult(null);
  }, [settings.studyMode]);

  const currentCard = activeQueue.length > 0 ? wordMap.get(activeQueue[0]) ?? null : null;
  const isRetryPass = currentCard ? requeuedIds.includes(currentCard.id) : false;
  const isHardReinforceOnly =
    Boolean(currentCard) && scope === 'hard' && !isDueForReview(currentCard!, todayKey);

  useEffect(() => {
    if (!currentCard && sessionDone > 0 && !celebratedRef.current) {
      celebratedRef.current = true;
      playSoundFx('celebrate', settings.soundEffects);
    }
  }, [currentCard, sessionDone, settings.soundEffects]);

  const quizChoices = useMemo(() => {
    if (!currentCard || settings.studyMode !== 'quiz') return [];
    return generateQuizChoices(currentCard, allWords, 4);
  }, [allWords, currentCard?.id, turnCounter, settings.studyMode]);

  useEffect(() => {
    if (currentCard && (settings.autoSpeak || settings.studyMode === 'listen')) {
      const firstText = currentCard.pronunciations[0]?.speakText || currentCard.word;
      speakWord(firstText, settings.speechLang, settings.speechRate);
    }
  }, [
    currentCard?.id,
    turnCounter,
    settings.autoSpeak,
    settings.studyMode,
    settings.speechLang,
    settings.speechRate,
  ]);

  const startDrillMissed = useCallback(
    (ids: string[]) => {
      const validIds = ids.filter((id) => wordMap.has(id));
      if (validIds.length === 0) return;
      setQueueIds(validIds);
      setRequeuedIds(validIds);
      setMissedWordIds([]);
      setSessionTotal(validIds.length);
      setSessionDone(0);
      setElapsedMs(0);
      loggedSecRef.current = 0;
      lastTickRef.current = Date.now();
      celebratedRef.current = false;
      setRevealed(false);
      setSpellResult(null);
      setQuizResult(null);
      setTurnCounter((c) => c + 1);
      setUndoStack([]);
    },
    [wordMap]
  );

  const handleRating = useCallback(
    async (rating: ReviewRating) => {
      if (!currentCard || busy) return;
      const addedMs = bumpElapsed();

      const prevQueue = [...activeQueue];
      const prevRequeued = [...requeuedIds];
      const prevMissed = [...missedWordIds];
      const rest = activeQueue.slice(1);
      const nextMissed =
        rating !== 'known' && !missedWordIds.includes(currentCard.id)
          ? [...missedWordIds, currentCard.id]
          : missedWordIds;

      // Retry pass OR non-due hard-word drill: do not mutate SRS intervals again
      if (isRetryPass || isHardReinforceOnly) {
        if (rating === 'known') {
          setUndoStack((prev) => [
            ...prev,
            {
              previousCard: currentCard,
              previousQueue: prevQueue,
              previousRequeued: prevRequeued,
              previousMissed: prevMissed,
              logDelta: {},
              incrementedDone: true,
            },
          ]);
          setQueueIds(rest);
          setRequeuedIds((prev) => prev.filter((id) => id !== currentCard.id));
          setSessionDone((n) => n + 1);
          setRevealed(false);
          setSpellResult(null);
          setQuizResult(null);
          setTurnCounter((c) => c + 1);
        } else {
          const insertAt = Math.min(3, rest.length);
          setUndoStack((prev) => [
            ...prev,
            {
              previousCard: currentCard,
              previousQueue: prevQueue,
              previousRequeued: prevRequeued,
              previousMissed: prevMissed,
              logDelta: {},
              incrementedDone: false,
            },
          ]);
          setMissedWordIds(nextMissed);
          setQueueIds([...rest.slice(0, insertAt), currentCard.id, ...rest.slice(insertAt)]);
          if (!requeuedIds.includes(currentCard.id)) {
            setRequeuedIds((prev) => [...prev, currentCard.id]);
          }
          setRevealed(false);
          setSpellResult(null);
          setQuizResult(null);
          setTurnCounter((c) => c + 1);
        }
        return;
      }

      setBusy(true);
      try {
        const { updatedCard, shouldRequeueInSession } = applyReviewRating(
          currentCard,
          rating,
          todayKey,
          settings.intervalMultiplier,
          settings.masteryThresholdDays
        );

        const totalSecNow = Math.floor((elapsedMs + addedMs) / 1000);
        const deltaSec = Math.max(0, totalSecNow - loggedSecRef.current);
        loggedSecRef.current = totalSecNow;

        const logDelta: Partial<Omit<DailyLog, 'date'>> = {
          reviewed: 1,
          forgot: rating === 'forgot' ? 1 : 0,
          fuzzy: rating === 'fuzzy' ? 1 : 0,
          known: rating === 'known' ? 1 : 0,
          ...(deltaSec > 0 ? { studySeconds: deltaSec } : {}),
        };

        await onCommitCard(updatedCard, logDelta);

        setUndoStack((prev) => [
          ...prev,
          {
            previousCard: currentCard,
            previousQueue: prevQueue,
            previousRequeued: prevRequeued,
            previousMissed: prevMissed,
            logDelta,
            incrementedDone: !shouldRequeueInSession,
          },
        ]);

        setMissedWordIds(nextMissed);

        if (shouldRequeueInSession) {
          const insertAt = Math.min(3, rest.length);
          setQueueIds([...rest.slice(0, insertAt), currentCard.id, ...rest.slice(insertAt)]);
          setRequeuedIds((prev) => [...prev, currentCard.id]);
        } else {
          setQueueIds(rest);
          setSessionDone((n) => n + 1);
        }
        setRevealed(false);
        setSpellResult(null);
        setQuizResult(null);
        setTurnCounter((c) => c + 1);
      } finally {
        setBusy(false);
      }
    },
    [
      activeQueue,
      bumpElapsed,
      busy,
      currentCard,
      elapsedMs,
      isHardReinforceOnly,
      isRetryPass,
      missedWordIds,
      onCommitCard,
      requeuedIds,
      settings.intervalMultiplier,
      settings.masteryThresholdDays,
      todayKey,
    ]
  );

  const handleUndo = useCallback(async () => {
    if (undoStack.length === 0 || busy) return;
    setBusy(true);
    try {
      const last = undoStack[undoStack.length - 1];
      const hasLogChange = Object.values(last.logDelta).some((v) => (v ?? 0) !== 0);
      if (hasLogChange) {
        const reverseDelta: Partial<Omit<DailyLog, 'date'>> = {
          reviewed: -(last.logDelta.reviewed ?? 0),
          forgot: -(last.logDelta.forgot ?? 0),
          fuzzy: -(last.logDelta.fuzzy ?? 0),
          known: -(last.logDelta.known ?? 0),
        };
        await onUndoCard(last.previousCard, reverseDelta);
      }
      setUndoStack((prev) => prev.slice(0, -1));
      setQueueIds(last.previousQueue);
      setRequeuedIds(last.previousRequeued);
      setMissedWordIds(last.previousMissed);
      if (last.incrementedDone) {
        setSessionDone((n) => Math.max(0, n - 1));
      }
      setRevealed(false);
      setSpellResult(null);
      setQuizResult(null);
      setTurnCounter((c) => c + 1);
      onNotify?.('已撤销上一词');
    } finally {
      setBusy(false);
    }
  }, [busy, onNotify, onUndoCard, undoStack]);

  const triggerRatingWithAnim = useCallback(
    (rating: ReviewRating) => {
      if (!currentCard || busy || exitingRef.current) return;
      ensureAudioKeepAlive(settings.bluetoothKeepAlive);
      exitingRef.current = true;
      triggerHaptic(rating === 'known' ? 'success' : 'warning');
      playSoundFx(
        rating === 'known' ? 'good' : rating === 'forgot' ? 'again' : 'fuzzy',
        settings.soundEffects
      );
      setExitAnim(rating === 'known' ? 'good' : rating === 'forgot' ? 'again' : 'fuzzy');
      window.setTimeout(() => {
        setExitAnim(null);
        exitingRef.current = false;
        void handleRating(rating);
      }, 150);
    },
    [busy, currentCard, handleRating, settings.bluetoothKeepAlive, settings.soundEffects]
  );

  const swipe = useSwipeCard({
    enabled: Boolean(currentCard && revealed && !busy && !exitAnim),
    onSwipeRight: () => triggerRatingWithAnim('known'),
    onSwipeLeft: () => triggerRatingWithAnim('forgot'),
  });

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

      if (e.key === 's' || e.key === 'S') {
        e.preventDefault();
        const firstText = currentCard.pronunciations[0]?.speakText || currentCard.word;
        speakWord(firstText, settings.speechLang, settings.speechRate, { slow: true });
        return;
      }

      if (!revealed) {
        if (
          settings.studyMode !== 'spell' &&
          settings.studyMode !== 'quiz' &&
          (e.code === 'Space' || e.key === 'Enter')
        ) {
          e.preventDefault();
          ensureAudioKeepAlive(settings.bluetoothKeepAlive);
          playSoundFx('flip', settings.soundEffects);
          setRevealed(true);
        }
        return;
      }

      if (e.key === '1') {
        e.preventDefault();
        triggerRatingWithAnim('forgot');
      } else if (e.key === '2') {
        e.preventDefault();
        triggerRatingWithAnim('fuzzy');
      } else if (e.key === '3' || e.key === 'Enter') {
        e.preventDefault();
        triggerRatingWithAnim('known');
      }
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    currentCard,
    handleUndo,
    modalOpen,
    revealed,
    settings.soundEffects,
    settings.speechLang,
    settings.speechRate,
    settings.studyMode,
    triggerRatingWithAnim,
    undoStack.length,
  ]);

  const upcomingSummary = useMemo(() => {
    const future = allWords
      .filter((w) => w.status !== 'new' && w.nextReviewDate && w.nextReviewDate > todayKey)
      .sort((a, b) => (a.nextReviewDate ?? '').localeCompare(b.nextReviewDate ?? ''));
    if (future.length === 0) return null;
    const nextDate = future[0].nextReviewDate!;
    const count = future.filter((w) => w.nextReviewDate === nextDate).length;
    return { nextDate, count };
  }, [allWords, todayKey]);

  const missedWords = useMemo(
    () =>
      missedWordIds
        .map((id) => wordMap.get(id))
        .filter((w): w is WordCard => Boolean(w)),
    [missedWordIds, wordMap]
  );

  const progressPct =
    sessionTotal > 0 ? Math.min(100, Math.round((sessionDone / sessionTotal) * 100)) : 100;

  const studyMode = settings.studyMode;
  const showWordOnFront = revealed || studyMode === 'en-to-zh';
  const hideStickyUnrevealed = !revealed && (studyMode === 'spell' || studyMode === 'quiz');

  return (
    <div className={`study-wrap ${zenMode ? 'zen-mode' : ''}`}>
      <div className="row-between" style={{ flexWrap: 'wrap' }}>
        {!zenMode ? (
          <div className="segmented" role="tablist" aria-label="复习范围">
            {activeBook && (
              <button
                type="button"
                className={scope === 'book' ? 'active' : ''}
                onClick={() => setScope('book')}
              >
                当前词书 ({bookDueWords.length})
              </button>
            )}
            <button
              type="button"
              className={scope === 'all' ? 'active' : ''}
              onClick={() => setScope('all')}
            >
              全部到期 ({allDueWords.length})
            </button>
            <button
              type="button"
              className={scope === 'hard' ? 'active' : ''}
              onClick={() => setScope('hard')}
            >
              <Star size={12} style={{ marginRight: 3, verticalAlign: '-1px' }} />
              难词 ({hardWords.length})
            </button>
          </div>
        ) : (
          <span className="pill pill-review">专注复习模式</span>
        )}

        <div className="row-wrap">
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={() => setZenMode((v) => !v)}
            title={zenMode ? '退出专注模式' : '开启专注模式'}
          >
            {zenMode ? <Minimize2 size={14} /> : <Maximize2 size={14} />}
            <span>{zenMode ? '退出专注' : '专注'}</span>
          </button>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            disabled={undoStack.length === 0 || busy}
            onClick={() => void handleUndo()}
            title="撤销上一词 (Z)"
          >
            <Undo2 size={15} />
            撤销
          </button>
        </div>
      </div>

      {!zenMode && (
        <StudyModeSwitcher value={studyMode} onChange={onChangeStudyMode} />
      )}

      {currentCard ? (
        <>
          <div className="stack-sm">
            <div className="row-between" style={{ fontSize: 12, color: 'var(--muted)' }}>
              <span>已完成 {sessionDone} / {sessionTotal}</span>
              <span>队列剩余 {activeQueue.length} 词</span>
            </div>
            <div className="progress-track">
              <div className="progress-fill review" style={{ width: `${progressPct}%` }} />
            </div>
          </div>

          <div className={`flashcard-deck ${activeQueue.length > 1 ? 'has-stack' : ''}`}>
            <article
              key={`${currentCard.id}-${turnCounter}`}
              {...swipe.bind}
              className={`flashcard card-enter ${
                !revealed && studyMode !== 'spell' && studyMode !== 'quiz'
                  ? 'tap-reveal'
                  : ''
              } ${exitAnim ? `card-exit-${exitAnim}` : ''}`}
              style={
                swipe.dragX !== 0
                  ? {
                      transform: `translate3d(${swipe.dragX}px, 0, 0) rotate(${
                        swipe.dragX * 0.03
                      }deg)`,
                      transition: swipe.isDragging ? 'none' : undefined,
                    }
                  : undefined
              }
              onClick={() => {
                if (
                  !revealed &&
                  studyMode !== 'spell' &&
                  studyMode !== 'quiz' &&
                  !swipe.isDragging &&
                  !swipe.wasJustSwiped()
                ) {
                  ensureAudioKeepAlive(settings.bluetoothKeepAlive);
                  triggerHaptic('light');
                  playSoundFx('flip', settings.soundEffects);
                  bumpElapsed();
                  setRevealed(true);
                }
              }}
            >
              {swipe.swipeDirection === 'right' && (
                <div
                  className="swipe-stamp right"
                  style={{ opacity: Math.min(1, swipe.swipeProgress * 1.15) }}
                >
                  认识
                </div>
              )}
              {swipe.swipeDirection === 'left' && (
                <div
                  className="swipe-stamp left"
                  style={{ opacity: Math.min(1, swipe.swipeProgress * 1.15) }}
                >
                  忘记
                </div>
              )}

              <div className="row-between">
                {isRetryPass ? (
                  <span className="pill pill-warn">本轮重背巩固</span>
                ) : isHardReinforceOnly ? (
                  <span className="pill pill-warn">难词专项强化 · 不改原定间隔</span>
                ) : (
                  <span className="pill pill-review">
                    当前间隔 {Math.max(1, currentCard.intervalDays)} 天 · 记牢 {currentCard.reps} 次
                  </span>
                )}
                <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                  倍率 ×{settings.intervalMultiplier}
                </span>
              </div>

              {!zenMode && (
                <CardMetaBar
                  card={currentCard}
                  onUpdateWord={onUpdateWord}
                  onEditCard={() => onEditWord(currentCard)}
                />
              )}

              {showWordOnFront ? (
                <div className="word-head">
                  <h2 className="word-text">{currentCard.word}</h2>
                  <PronunciationRow
                    card={currentCard}
                    speechLang={settings.speechLang}
                    speechRate={settings.speechRate}
                  />
                </div>
              ) : studyMode === 'quiz' ? (
                <QuizPrompt
                  card={currentCard}
                  choices={quizChoices}
                  speechLang={settings.speechLang}
                  speechRate={settings.speechRate}
                  soundEffects={settings.soundEffects}
                  modalOpen={modalOpen}
                  onAnswered={(res) => {
                    bumpElapsed();
                    setQuizResult(res);
                    setRevealed(true);
                  }}
                  onSkip={() => {
                    bumpElapsed();
                    playSoundFx('flip', settings.soundEffects);
                    setRevealed(true);
                  }}
                />
              ) : studyMode === 'listen' ? (
                <div className="listen-hero" onClick={(e) => e.stopPropagation()}>
                  <button
                    type="button"
                    className="listen-play-btn"
                    onClick={() => {
                      const firstText =
                        currentCard.pronunciations[0]?.speakText || currentCard.word;
                      speakWord(firstText, settings.speechLang, settings.speechRate);
                    }}
                  >
                    <Headphones size={28} />
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-subtle"
                    onClick={() => {
                      const firstText =
                        currentCard.pronunciations[0]?.speakText || currentCard.word;
                      speakWord(firstText, settings.speechLang, settings.speechRate, {
                        slow: true,
                      });
                    }}
                  >
                    <Volume1 size={14} />
                    慢速重听 (S)
                  </button>
                  <div style={{ fontWeight: 700, fontSize: 15 }}>听发音回忆单词与词义</div>
                  <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                    点击上方喇叭播放发音，想好后点下方查看详情
                  </div>
                </div>
              ) : studyMode === 'zh-to-en' ? (
                <div className="word-head">
                  <div className="meaning-text">{currentCard.meaning}</div>
                  {currentCard.englishMeaning && (
                    <div style={{ fontSize: 13, color: 'var(--muted)' }}>
                      {currentCard.englishMeaning}
                    </div>
                  )}
                  <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                    请先在脑中拼出对应英文单词，再点击查看详情
                  </div>
                </div>
              ) : (
                <SpellingPrompt
                  card={currentCard}
                  resetKey={turnCounter}
                  speechLang={settings.speechLang}
                  speechRate={settings.speechRate}
                  soundEffects={settings.soundEffects}
                  onChecked={(res) => {
                    bumpElapsed();
                    setSpellResult(res);
                    setRevealed(true);
                  }}
                  onSkip={() => {
                    bumpElapsed();
                    playSoundFx('flip', settings.soundEffects);
                    setRevealed(true);
                  }}
                />
              )}

              {revealed && (
                <div className="reveal-box" onClick={(e) => e.stopPropagation()}>
                  {spellResult && (
                    <SpellingResultBanner targetWord={currentCard.word} result={spellResult} />
                  )}
                  {quizResult && <QuizResultBanner result={quizResult} />}
                  <WordDetails
                    card={currentCard}
                    speechLang={settings.speechLang}
                    speechRate={settings.speechRate}
                    showChineseFirst={settings.showChineseFirst}
                    hideExampleZhByDefault={settings.hideExampleZhByDefault}
                    libraryWords={libraryWords}
                    onLookupWord={onLookupWord}
                  />
                </div>
              )}

              {!revealed && studyMode !== 'spell' && studyMode !== 'quiz' && (
                <div className="tap-hint">轻触卡片空白处或下方按钮显示答案</div>
              )}
            </article>
          </div>

          {!hideStickyUnrevealed && (
            <div className="study-sticky-bar">
              {!revealed ? (
                <button
                  type="button"
                  className="btn btn-review"
                  style={{ width: '100%', minHeight: 48 }}
                  onClick={() => {
                    ensureAudioKeepAlive(settings.bluetoothKeepAlive);
                    triggerHaptic('light');
                    playSoundFx('flip', settings.soundEffects);
                    bumpElapsed();
                    setRevealed(true);
                  }}
                >
                  <Eye size={18} />
                  显示答案与词典详情
                </button>
              ) : (
                <div className="action-grid-3">
                  <button
                    type="button"
                    className="rating-btn rating-forgot"
                    disabled={busy || Boolean(exitAnim)}
                    onClick={() => triggerRatingWithAnim('forgot')}
                  >
                    <span className="rating-title">忘记</span>
                    <span className="rating-sub">
                      {isRetryPass || isHardReinforceOnly ? '本轮继续重背' : '重背 · 明日 1天'}
                    </span>
                  </button>

                  <button
                    type="button"
                    className="rating-btn rating-fuzzy"
                    disabled={busy || Boolean(exitAnim)}
                    onClick={() => triggerRatingWithAnim('fuzzy')}
                  >
                    <span className="rating-title">模糊</span>
                    <span className="rating-sub">
                      {isRetryPass || isHardReinforceOnly
                        ? '本轮继续巩固'
                        : `重背 · 保持 ${Math.max(1, currentCard.intervalDays)} 天`}
                    </span>
                  </button>

                  <button
                    type="button"
                    className="rating-btn rating-known"
                    disabled={busy || Boolean(exitAnim)}
                    onClick={() => triggerRatingWithAnim('known')}
                  >
                    <span className="rating-title">认识</span>
                    <span className="rating-sub">
                      {isRetryPass || isHardReinforceOnly
                        ? '完成本轮巩固'
                        : `${calcNextInterval(
                            currentCard.intervalDays,
                            settings.intervalMultiplier
                          )} 天后复习`}
                    </span>
                  </button>
                </div>
              )}
            </div>
          )}

          {!zenMode && (
            <div className="kbd-hint">
              快捷键：空格 显示详情 · 1 忘记 · 2 模糊 · 3 / Enter 认识 · A-D 四选一 · R 发音 · S 慢读 · Z 撤销
            </div>
          )}
        </>
      ) : (
        <div className="card empty-state" style={{ position: 'relative', overflow: 'hidden' }}>
          {sessionDone > 0 && <CelebrationBurst />}
          <CheckCircle2 size={46} color="var(--review)" />
          <div style={{ fontSize: 20, fontWeight: 800 }}>
            {scope === 'hard'
              ? hardWords.length === 0
                ? '暂无星标或高频遗忘难词'
                : '本轮难词强化已完成！'
              : scopedWords.length > 0 && settings.dailyReviewLimit > 0
              ? `今日复习上限已完成（还有 ${scopedWords.length} 个到期词）`
              : scope === 'book' && allDueWords.length > 0
              ? '当前词书今日复习已清空'
              : '今日到期复习已全部完成！'}
          </div>
          <div style={{ color: 'var(--muted)', fontSize: 14, maxWidth: 440 }}>
            {scope === 'hard'
              ? '背单词时点击「星标难词」，或复习遗忘 ≥ 2 次且未掌握的词会自动进入这里。'
              : scopedWords.length > 0 && settings.dailyReviewLimit > 0
              ? `你已达成今日 ${settings.dailyReviewLimit + extraReviewQuota} 次复习上限，可点击下方按钮继续加练，或明天再继续。`
              : upcomingSummary
              ? `下次复习安排在 ${formatShortDate(upcomingSummary.nextDate, todayKey)}（${upcomingSummary.nextDate}），届时有 ${upcomingSummary.count} 个单词到期。`
              : '你还没有已学过的复习卡片，先去「学新词」模块背几个单词吧！'}
          </div>

          <SessionSummaryCard
            title="本轮复习小结"
            doneCount={sessionDone}
            elapsedMs={elapsedMs}
            missedWords={missedWords}
            speechLang={settings.speechLang}
            speechRate={settings.speechRate}
            onDrillMissed={
              missedWords.length > 0
                ? () => startDrillMissed(missedWords.map((w) => w.id))
                : undefined
            }
          />

          <div className="row-wrap" style={{ justifyContent: 'center', marginTop: 6 }}>
            {scope !== 'hard' && scopedWords.length > 0 && settings.dailyReviewLimit > 0 && (
              <>
                <button
                  type="button"
                  className="btn btn-review"
                  onClick={() => {
                    const batch = scopedWords.slice(0, 20).map((w) => w.id);
                    setExtraReviewQuota((q) => q + batch.length);
                    setQueueIds(batch);
                    setRequeuedIds([]);
                    setMissedWordIds([]);
                    setSessionTotal(batch.length);
                    setSessionDone(0);
                    setElapsedMs(0);
                    loggedSecRef.current = 0;
                    lastTickRef.current = Date.now();
                    celebratedRef.current = false;
                  }}
                >
                  <RotateCw size={16} />
                  继续多复习 {Math.min(20, scopedWords.length)} 词
                </button>
                {scopedWords.length > 20 && (
                  <button
                    type="button"
                    className="btn btn-subtle"
                    onClick={() => {
                      const batch = scopedWords.map((w) => w.id);
                      setExtraReviewQuota((q) => q + batch.length);
                      setQueueIds(batch);
                      setRequeuedIds([]);
                      setMissedWordIds([]);
                      setSessionTotal(batch.length);
                      setSessionDone(0);
                      setElapsedMs(0);
                      loggedSecRef.current = 0;
                      lastTickRef.current = Date.now();
                      celebratedRef.current = false;
                    }}
                  >
                    全部刷完 ({scopedWords.length})
                  </button>
                )}
              </>
            )}
            {scope === 'book' && scopedWords.length === 0 && allDueWords.length > 0 && (
              <button
                type="button"
                className="btn btn-review"
                onClick={() => setScope('all')}
              >
                <RotateCw size={16} />
                复习其他词书 ({allDueWords.length})
              </button>
            )}
            <button type="button" className="btn btn-learn" onClick={onGoToLearn}>
              前往学习新词
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
