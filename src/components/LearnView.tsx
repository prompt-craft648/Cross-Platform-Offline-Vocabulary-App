import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  CheckCircle2,
  Eye,
  GraduationCap,
  Headphones,
  Maximize2,
  Minimize2,
  PlusCircle,
  RotateCcw,
  Undo2,
  Volume1,
} from 'lucide-react';
import {
  advanceLearnQueue,
  applyLearnAction,
  calcLearnSessionGap,
  generateQuizChoices,
  orderNewWords,
} from '../core/srs';
import type {
  AppSettings,
  DailyLog,
  LearnSessionItem,
  StudyMode,
  WordBook,
  WordCard,
} from '../types/models';
import {
  clearLearnSession,
  loadLearnSession,
  saveLearnSession,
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

interface LearnViewProps {
  activeBook: WordBook | null;
  bookWords: WordCard[];
  allWords: WordCard[];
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
  onUpdateWord: (updatedCard: WordCard) => Promise<void>;
  onEditWord: (card: WordCard) => void;
  onLookupWord: (word: string) => void;
  onChangeStudyMode: (mode: StudyMode) => void;
  onNotify?: (msg: string) => void;
  onGoToReview: () => void;
  onOpenImport: () => void;
}

interface UndoEntry {
  previousCard: WordCard;
  previousQueue: LearnSessionItem[];
  previousHardWordIds: string[];
  graduated: boolean;
  countedAsNew: boolean;
}

export function LearnView({
  activeBook,
  bookWords,
  allWords,
  todayLog,
  settings,
  todayKey,
  modalOpen,
  onCommitCard,
  onUndoCard,
  onUpdateWord,
  onEditWord,
  onLookupWord,
  onChangeStudyMode,
  onNotify,
  onGoToReview,
  onOpenImport,
}: LearnViewProps) {
  const unseenWords = useMemo(
    () => orderNewWords(bookWords.filter((w) => w.status === 'new'), settings.learnOrder),
    [bookWords, settings.learnOrder]
  );

  const [extraQuota, setExtraQuota] = useState(0);
  const [queue, setQueue] = useState<LearnSessionItem[]>([]);
  const [sessionTotal, setSessionTotal] = useState(0);
  const [sessionDone, setSessionDone] = useState(0);
  const [hardWordIds, setHardWordIds] = useState<string[]>([]);
  const [elapsedMs, setElapsedMs] = useState(0);
  const lastTickRef = useRef<number>(Date.now());
  const loggedSecRef = useRef<number>(0);
  const [drillMode, setDrillMode] = useState(false);
  const [zenMode, setZenMode] = useState(false);

  const [revealed, setRevealed] = useState(false);
  const [spellResult, setSpellResult] = useState<SpellingCheckResult | null>(null);
  const [quizResult, setQuizResult] = useState<QuizCheckResult | null>(null);
  const [turnCounter, setTurnCounter] = useState(0);
  const [undoStack, setUndoStack] = useState<UndoEntry[]>([]);
  const [busy, setBusy] = useState(false);
  const [exitAnim, setExitAnim] = useState<'good' | 'again' | null>(null);
  const exitingRef = useRef(false);
  const hydratedKeyRef = useRef<string>('');
  const celebratedRef = useRef(false);

  const wordMap = useMemo(
    () => new Map(bookWords.map((w) => [w.id, w])),
    [bookWords]
  );

  const libraryWords = useMemo(
    () => new Set(allWords.map((w) => w.word.toLowerCase())),
    [allWords]
  );

  const missedWords = useMemo(
    () =>
      hardWordIds
        .map((id) => wordMap.get(id))
        .filter((w): w is WordCard => Boolean(w)),
    [hardWordIds, wordMap]
  );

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

  const learnRepeats = Math.max(1, settings.learnRepeats || 3);

  const startBatch = useCallback(
    (count: number) => {
      const nextItems = unseenWords
        .slice(0, count)
        .map((w) => ({ wordId: w.id, stage: 0 }));
      setDrillMode(false);
      setQueue(nextItems);
      setSessionTotal(nextItems.length);
      setSessionDone(0);
      setHardWordIds([]);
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
    [unseenWords]
  );

  const startDrillMissed = useCallback(
    (ids: string[]) => {
      const validIds = ids.filter((id) => wordMap.has(id));
      if (validIds.length === 0) return;
      setDrillMode(true);
      setQueue(validIds.map((wordId) => ({ wordId, stage: 0 })));
      setSessionTotal(validIds.length);
      setSessionDone(0);
      setHardWordIds([]);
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

  // Restore or initialize queue when switching book or date
  useEffect(() => {
    if (!activeBook) {
      hydratedKeyRef.current = '';
      setQueue([]);
      return;
    }

    const sessionKey = `${activeBook.id}:${todayKey}`;
    hydratedKeyRef.current = sessionKey;
    setDrillMode(false);
    celebratedRef.current = false;

    const saved = loadLearnSession(activeBook.id, todayKey);
    if (saved) {
      const validQueue = saved.queue.filter((item) => {
        const w = wordMap.get(item.wordId);
        return w && w.status === 'new';
      });
      if (validQueue.length > 0) {
        setQueue(validQueue);
        setExtraQuota(saved.extraQuota);
        setSessionTotal(Math.max(saved.sessionTotal, validQueue.length + saved.sessionDone));
        setSessionDone(saved.sessionDone);
        setHardWordIds(saved.hardWordIds);
        setElapsedMs(saved.elapsedMs);
        loggedSecRef.current = Math.floor(saved.elapsedMs / 1000);
        lastTickRef.current = Date.now();
        setRevealed(false);
        setSpellResult(null);
        setQuizResult(null);
        setUndoStack([]);
        return;
      }
      clearLearnSession(activeBook.id);
    }

    setExtraQuota(0);
    const remainingQuota = Math.max(0, settings.dailyNewLimit - todayLog.newLearned);
    const initialItems = unseenWords
      .slice(0, remainingQuota)
      .map((w) => ({ wordId: w.id, stage: 0 }));
    setQueue(initialItems);
    setSessionTotal(initialItems.length);
    setSessionDone(0);
    setHardWordIds([]);
    setElapsedMs(0);
    loggedSecRef.current = 0;
    lastTickRef.current = Date.now();
    setRevealed(false);
    setSpellResult(null);
    setQuizResult(null);
    setUndoStack([]);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeBook?.id, todayKey]);

  const activeQueue = useMemo(
    () => queue.filter((item) => wordMap.has(item.wordId)),
    [queue, wordMap]
  );

  // Persist active non-drill learn session only once progress exists
  useEffect(() => {
    if (!activeBook || drillMode) return;
    if (hydratedKeyRef.current !== `${activeBook.id}:${todayKey}`) return;

    const hasProgress =
      sessionDone > 0 ||
      extraQuota > 0 ||
      hardWordIds.length > 0 ||
      activeQueue.some((item) => item.stage > 0);

    if (activeQueue.length === 0 || !hasProgress) {
      clearLearnSession(activeBook.id);
      return;
    }

    saveLearnSession({
      dateKey: todayKey,
      bookId: activeBook.id,
      queue: activeQueue,
      sessionTotal,
      sessionDone,
      extraQuota,
      hardWordIds,
      elapsedMs,
    });
  }, [
    activeBook,
    activeQueue,
    drillMode,
    elapsedMs,
    extraQuota,
    hardWordIds,
    sessionDone,
    sessionTotal,
    todayKey,
  ]);

  // Clear stale quiz/spelling feedback when switching study mode
  useEffect(() => {
    setSpellResult(null);
    setQuizResult(null);
  }, [settings.studyMode]);

  const currentItem = activeQueue[0] ?? null;
  const currentCard = currentItem ? wordMap.get(currentItem.wordId) ?? null : null;

  // Play celebration chime once when completing a non-empty session
  useEffect(() => {
    if (!currentCard && sessionDone > 0 && !celebratedRef.current) {
      celebratedRef.current = true;
      playSoundFx('celebrate', settings.soundEffects);
    }
  }, [currentCard, sessionDone, settings.soundEffects]);

  const quizChoices = useMemo(() => {
    if (!currentCard || settings.studyMode !== 'quiz') return [];
    const pool = bookWords.length >= 4 ? bookWords : allWords;
    return generateQuizChoices(currentCard, pool, 4);
  }, [allWords, bookWords, currentCard?.id, turnCounter, settings.studyMode]);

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

  const handleStep = useCallback(
    async (outcome: 'remember' | 'again' | 'known_already') => {
      if (!currentCard || !currentItem || busy) return;
      const addedMs = bumpElapsed();

      const prevQueue = [...activeQueue];
      const prevHardIds = [...hardWordIds];
      const nextHardIds =
        outcome === 'again' && !hardWordIds.includes(currentCard.id)
          ? [...hardWordIds, currentCard.id]
          : hardWordIds;

      const requiredRepeats = drillMode ? 1 : learnRepeats;
      const result = advanceLearnQueue(
        activeQueue,
        outcome,
        requiredRepeats,
        settings.intervalMultiplier
      );

      if (!result.graduated || drillMode) {
        setUndoStack((prev) => [
          ...prev,
          {
            previousCard: currentCard,
            previousQueue: prevQueue,
            previousHardWordIds: prevHardIds,
            graduated: false,
            countedAsNew: false,
          },
        ]);
        setHardWordIds(nextHardIds);
        setQueue(result.nextQueue);
        if (drillMode && result.graduated) {
          setSessionDone((n) => n + 1);
        }
        setRevealed(false);
        setSpellResult(null);
        setQuizResult(null);
        setTurnCounter((c) => c + 1);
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
        const totalSecNow = Math.floor((elapsedMs + addedMs) / 1000);
        const deltaSec = Math.max(0, totalSecNow - loggedSecRef.current);
        loggedSecRef.current = totalSecNow;

        const logDelta: Partial<Omit<DailyLog, 'date'>> = {
          ...(countedAsNew ? { newLearned: 1 } : {}),
          ...(deltaSec > 0 ? { studySeconds: deltaSec } : {}),
        };
        await onCommitCard(updated, logDelta);
        setUndoStack((prev) => [
          ...prev,
          {
            previousCard: currentCard,
            previousQueue: prevQueue,
            previousHardWordIds: prevHardIds,
            graduated: true,
            countedAsNew,
          },
        ]);
        setHardWordIds(nextHardIds);
        setQueue(result.nextQueue);
        setSessionDone((n) => n + 1);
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
      currentItem,
      drillMode,
      elapsedMs,
      hardWordIds,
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
      setHardWordIds(last.previousHardWordIds);
      if (drillMode && last.previousQueue.length > activeQueue.length) {
        setSessionDone((n) => Math.max(0, n - 1));
      }
      setRevealed(false);
      setSpellResult(null);
      setQuizResult(null);
      setTurnCounter((c) => c + 1);
      onNotify?.('已撤销上一步');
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
      setHardWordIds(last.previousHardWordIds);
      setSessionDone((n) => Math.max(0, n - 1));
      setRevealed(false);
      setSpellResult(null);
      setQuizResult(null);
      setTurnCounter((c) => c + 1);
      onNotify?.('已撤销上一词');
    } finally {
      setBusy(false);
    }
  }, [activeQueue.length, busy, drillMode, onNotify, onUndoCard, undoStack]);

  const triggerStepWithAnim = useCallback(
    (outcome: 'remember' | 'again' | 'known_already') => {
      if (!currentCard || !currentItem || busy || exitingRef.current) return;
      ensureAudioKeepAlive(settings.bluetoothKeepAlive);
      exitingRef.current = true;
      triggerHaptic(outcome === 'again' ? 'warning' : 'success');
      playSoundFx(outcome === 'again' ? 'again' : 'good', settings.soundEffects);
      setExitAnim(outcome === 'again' ? 'again' : 'good');
      window.setTimeout(() => {
        setExitAnim(null);
        exitingRef.current = false;
        void handleStep(outcome);
      }, 150);
    },
    [busy, currentCard, currentItem, handleStep, settings.bluetoothKeepAlive, settings.soundEffects]
  );

  const swipe = useSwipeCard({
    enabled: Boolean(currentCard && revealed && !busy && !exitAnim),
    onSwipeRight: () => triggerStepWithAnim('remember'),
    onSwipeLeft: () => triggerStepWithAnim('again'),
  });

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
        triggerStepWithAnim('again');
      } else if (e.key === '2' || e.key === 'Enter') {
        e.preventDefault();
        triggerStepWithAnim('remember');
      } else if (e.key === '3' && !drillMode) {
        e.preventDefault();
        triggerStepWithAnim('known_already');
      }
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    currentCard,
    drillMode,
    handleUndo,
    modalOpen,
    revealed,
    settings.soundEffects,
    settings.speechLang,
    settings.speechRate,
    settings.studyMode,
    triggerStepWithAnim,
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

  const effectiveRepeats = drillMode ? 1 : learnRepeats;
  const isFinalPass = currentItem ? currentItem.stage + 1 >= effectiveRepeats : false;
  const nextGap = currentItem
    ? calcLearnSessionGap(currentItem.stage, settings.intervalMultiplier)
    : 2;

  const studyMode = settings.studyMode;
  const showWordOnFront = revealed || studyMode === 'en-to-zh';
  const hideStickyUnrevealed = !revealed && (studyMode === 'spell' || studyMode === 'quiz');

  return (
    <div className={`study-wrap ${zenMode ? 'zen-mode' : ''}`}>
      <div className="row-between" style={{ flexWrap: 'wrap' }}>
        <div className="row-wrap">
          <span className="pill pill-learn">
            {drillMode ? '易错词强化' : `学习新词 · ${activeBook.name}`}
          </span>
        </div>
        <div className="row-wrap">
          {!zenMode && (
            <span style={{ fontSize: 13, color: 'var(--muted)' }}>
              今日已学 {todayLog.newLearned} / {settings.dailyNewLimit + extraQuota}
            </span>
          )}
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
            title="撤销上一步 (Z)"
          >
            <Undo2 size={15} />
            撤销
          </button>
        </div>
      </div>

      {!zenMode && (
        <StudyModeSwitcher value={studyMode} onChange={onChangeStudyMode} />
      )}

      {currentCard && currentItem ? (
        <>
          <div className="stack-sm">
            <div className="row-between" style={{ fontSize: 12, color: 'var(--muted)' }}>
              <span>
                本轮已{drillMode ? '强化' : '学完'} {sessionDone} / {sessionTotal} 词
              </span>
              <span>队列待巩固 {activeQueue.length} 次</span>
            </div>
            <div className="progress-track">
              <div className="progress-fill learn" style={{ width: `${progressPct}%` }} />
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
                  记住了
                </div>
              )}
              {swipe.swipeDirection === 'left' && (
                <div
                  className="swipe-stamp left"
                  style={{ opacity: Math.min(1, swipe.swipeProgress * 1.15) }}
                >
                  重来
                </div>
              )}

              <div className="row-between">
                <div className="stage-indicator">
                  {drillMode ? (
                    <span className="pill pill-warn">易错词速刷</span>
                  ) : (
                    <>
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
                    </>
                  )}
                </div>
                <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                  {isFinalPass ? '本轮最后一关' : `记住后隔 ${nextGap} 词复现`}
                </span>
              </div>

              {!zenMode && (
                <CardMetaBar
                  card={currentCard}
                  onUpdateWord={onUpdateWord}
                  onEditCard={() => onEditWord(currentCard)}
                />
              )}

              {/* Front / Word Head */}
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
                <div className="tap-hint">轻触卡片空白处或下方按钮查看详情</div>
              )}
            </article>
          </div>

          {/* Sticky Mobile / Inline Desktop Action Bar */}
          {!hideStickyUnrevealed && (
            <div className="study-sticky-bar">
              {!revealed ? (
                <button
                  type="button"
                  className="btn btn-learn"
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
                  查看释义与词典详情
                </button>
              ) : (
                <div className="stack-sm">
                  <div className="action-grid-2">
                    <button
                      type="button"
                      className="rating-btn rating-learn-again"
                      disabled={busy || Boolean(exitAnim)}
                      onClick={() => triggerStepWithAnim('again')}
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
                      disabled={busy || Boolean(exitAnim)}
                      onClick={() => triggerStepWithAnim('remember')}
                    >
                      <span className="rating-title">
                        {isFinalPass ? (drillMode ? '本词过关' : '彻底记住了') : '记住了'}
                      </span>
                      <span className="rating-sub">
                        {isFinalPass
                          ? drillMode
                            ? '移出易错练习队列'
                            : '完成学习 · 明日进入复习'
                          : `隔 ${nextGap} 词后第 ${currentItem.stage + 2} 遍巩固`}
                      </span>
                    </button>
                  </div>

                  {!drillMode && (
                    <button
                      type="button"
                      className="btn btn-sm btn-subtle"
                      disabled={busy || Boolean(exitAnim)}
                      onClick={() => triggerStepWithAnim('known_already')}
                      style={{ alignSelf: 'center' }}
                    >
                      已熟知，直接标为掌握
                    </button>
                  )}
                </div>
              )}
            </div>
          )}

          {!zenMode && (
            <div className="kbd-hint">
              快捷键：空格 显示详情 · 1 没记住 · 2 / Enter 记住了 · 3 已熟知 · A-D 四选一 · R 发音 · S 慢读 · Z 撤销
            </div>
          )}
        </>
      ) : (
        <div className="card empty-state" style={{ position: 'relative', overflow: 'hidden' }}>
          {sessionDone > 0 && <CelebrationBurst />}
          <CheckCircle2 size={46} color="var(--ok)" />
          <div style={{ fontSize: 20, fontWeight: 800 }}>
            {drillMode
              ? '本轮易错词已全部刷完！'
              : unseenWords.length === 0
              ? '当前词书新词已全部学完！'
              : '今日新词目标已完成！'}
          </div>
          <div style={{ color: 'var(--muted)', fontSize: 14, maxWidth: 420 }}>
            {unseenWords.length === 0
              ? '你可以前往复习模块巩固已学单词，或者导入一本新词书继续挑战。'
              : `当前词书还剩 ${unseenWords.length} 个未学新词。学过的新词明天起会按 ×${settings.intervalMultiplier} 间隔自动出现在复习模块。`}
          </div>

          <SessionSummaryCard
            title={drillMode ? '易错词强化小结' : '本轮新词学习小结'}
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
