import type {
  DailyLog,
  LearnOrder,
  LearnSessionItem,
  ReviewOrder,
  ReviewRating,
  WordBook,
  WordCard,
} from '../types/models';
import { addLocalDays, formatShortDate } from '../utils/date';

/**
 * Calculate the next interval using multiplier (default x1.5, rounded up).
 * Sequence for multiplier=1.5 from 1: 1 -> 2 -> 3 -> 5 -> 8 -> 12 -> 18 -> 27 -> 41 -> 62.
 */
export function calcNextInterval(currentInterval: number, multiplier: number = 1.5): number {
  const base = Math.max(1, currentInterval);
  const safeMultiplier = multiplier > 1 ? multiplier : 1.5;
  return Math.ceil(base * safeMultiplier);
}

/**
 * Preview the interval progression sequence for N steps starting from day 1.
 */
export function getIntervalSequencePreview(multiplier: number = 1.5, steps: number = 8): number[] {
  const seq: number[] = [1];
  for (let i = 1; i < steps; i++) {
    seq.push(calcNextInterval(seq[i - 1], multiplier));
  }
  return seq;
}

/**
 * Calculate expanding in-session card gap when learning new words.
 * For multiplier=1.5: stage 0 -> 2, stage 1 -> 4, stage 2 -> 7, stage 3 -> 12, stage 4 -> 19.
 */
export function calcLearnSessionGap(stage: number, multiplier: number = 1.5): number {
  const safeMultiplier = multiplier > 1 ? multiplier : 1.5;
  let gap = 2;
  for (let i = 0; i < Math.max(0, stage); i++) {
    gap = Math.ceil(gap * safeMultiplier) + 1;
  }
  return gap;
}

/**
 * Preview expanding gaps across all intermediate passes for learnRepeats.
 */
export function getLearnGapPreview(
  learnRepeats: number = 3,
  multiplier: number = 1.5
): number[] {
  const repeats = Math.max(1, learnRepeats);
  const gaps: number[] = [];
  for (let s = 0; s < repeats - 1; s++) {
    gaps.push(calcLearnSessionGap(s, multiplier));
  }
  return gaps;
}

/**
 * Advance the Learn New Words in-session queue with expanding gaps.
 */
export function advanceLearnQueue(
  queue: LearnSessionItem[],
  outcome: 'remember' | 'again' | 'known_already',
  learnRepeats: number = 3,
  multiplier: number = 1.5
): {
  nextQueue: LearnSessionItem[];
  graduated: boolean;
  graduationAction?: 'learned' | 'known_already';
  nextStage: number;
  insertedGap: number | null;
} {
  if (queue.length === 0) {
    return {
      nextQueue: [],
      graduated: false,
      nextStage: 0,
      insertedGap: null,
    };
  }

  const [head, ...rest] = queue;
  const requiredRepeats = Math.max(1, learnRepeats);

  if (outcome === 'known_already') {
    return {
      nextQueue: rest,
      graduated: true,
      graduationAction: 'known_already',
      nextStage: requiredRepeats,
      insertedGap: null,
    };
  }

  if (outcome === 'again') {
    const insertAt = Math.min(1, rest.length);
    return {
      nextQueue: [
        ...rest.slice(0, insertAt),
        { wordId: head.wordId, stage: 0 },
        ...rest.slice(insertAt),
      ],
      graduated: false,
      nextStage: 0,
      insertedGap: insertAt,
    };
  }

  const nextStage = head.stage + 1;
  if (nextStage >= requiredRepeats) {
    return {
      nextQueue: rest,
      graduated: true,
      graduationAction: 'learned',
      nextStage,
      insertedGap: null,
    };
  }

  const gap = calcLearnSessionGap(head.stage, multiplier);
  const insertAt = Math.min(gap, rest.length);
  return {
    nextQueue: [
      ...rest.slice(0, insertAt),
      { wordId: head.wordId, stage: nextStage },
      ...rest.slice(insertAt),
    ],
    graduated: false,
    nextStage,
    insertedGap: gap,
  };
}

/**
 * Apply an action in the Learn New Words module when a word graduates.
 * - 'learned': schedules first review tomorrow (interval = 1 day).
 * - 'known_already': marks as mastered immediately with interval >= 30 days.
 */
export function applyLearnAction(
  card: WordCard,
  action: 'learned' | 'known_already',
  todayKey: string,
  masteryThresholdDays: number = 18
): WordCard {
  const now = Date.now();
  if (action === 'known_already') {
    const interval = Math.max(30, masteryThresholdDays);
    return {
      ...card,
      status: 'mastered',
      intervalDays: interval,
      reps: Math.max(card.reps, 6),
      learnedDate: card.learnedDate ?? todayKey,
      nextReviewDate: addLocalDays(todayKey, interval),
      lastReviewedAt: now,
    };
  }

  return {
    ...card,
    status: 'learning',
    intervalDays: 1,
    reps: 1,
    learnedDate: card.learnedDate ?? todayKey,
    nextReviewDate: addLocalDays(todayKey, 1),
    lastReviewedAt: now,
  };
}

/**
 * Apply a rating in the Review module.
 * - 'forgot': reset interval to 1 day, increment lapses, requeue in current session.
 * - 'fuzzy': keep current interval (>= 1 day), requeue in current session.
 * - 'known': multiply interval by multiplier (default x1.5), increment reps.
 */
export function applyReviewRating(
  card: WordCard,
  rating: ReviewRating,
  todayKey: string,
  multiplier: number = 1.5,
  masteryThresholdDays: number = 18
): { updatedCard: WordCard; shouldRequeueInSession: boolean } {
  const now = Date.now();

  if (rating === 'forgot') {
    return {
      updatedCard: {
        ...card,
        status: 'learning',
        intervalDays: 1,
        reps: 0,
        lapses: card.lapses + 1,
        nextReviewDate: addLocalDays(todayKey, 1),
        lastReviewedAt: now,
      },
      shouldRequeueInSession: true,
    };
  }

  if (rating === 'fuzzy') {
    const nextInterval = Math.max(1, card.intervalDays);
    return {
      updatedCard: {
        ...card,
        status: nextInterval >= masteryThresholdDays ? 'mastered' : 'review',
        intervalDays: nextInterval,
        nextReviewDate: addLocalDays(todayKey, nextInterval),
        lastReviewedAt: now,
      },
      shouldRequeueInSession: true,
    };
  }

  const nextInterval = calcNextInterval(card.intervalDays, multiplier);
  return {
    updatedCard: {
      ...card,
      status: nextInterval >= masteryThresholdDays ? 'mastered' : 'review',
      intervalDays: nextInterval,
      reps: card.reps + 1,
      nextReviewDate: addLocalDays(todayKey, nextInterval),
      lastReviewedAt: now,
    },
    shouldRequeueInSession: false,
  };
}

/**
 * Determine whether a learned word is due for review on todayKey.
 */
export function isDueForReview(card: WordCard, todayKey: string): boolean {
  return card.status !== 'new' && card.nextReviewDate !== null && card.nextReviewDate <= todayKey;
}

/**
 * Compute upcoming due review counts for the next N days starting from todayKey.
 * Overdue cards (nextReviewDate < todayKey) are counted on day 0 (today).
 */
export function computeReviewForecast(
  words: WordCard[],
  todayKey: string,
  days: number = 7
): Array<{ date: string; label: string; count: number }> {
  const buckets = new Map<string, number>();
  const dates: string[] = [];
  for (let i = 0; i < days; i++) {
    const key = addLocalDays(todayKey, i);
    dates.push(key);
    buckets.set(key, 0);
  }

  for (const w of words) {
    if (w.status === 'new' || !w.nextReviewDate) continue;
    const effectiveDate = w.nextReviewDate <= todayKey ? todayKey : w.nextReviewDate;
    if (buckets.has(effectiveDate)) {
      buckets.set(effectiveDate, (buckets.get(effectiveDate) ?? 0) + 1);
    }
  }

  return dates.map((date) => ({
    date,
    label: formatShortDate(date, todayKey),
    count: buckets.get(date) ?? 0,
  }));
}

/**
 * Compute consecutive active study days ending on todayKey (or yesterday if today hasn't started yet).
 */
export function computeStreak(logs: DailyLog[], todayKey: string): number {
  const activeDates = new Set(
    logs.filter((l) => l.newLearned > 0 || l.reviewed > 0).map((l) => l.date)
  );
  if (activeDates.size === 0) return 0;

  let cursor = activeDates.has(todayKey) ? todayKey : addLocalDays(todayKey, -1);
  if (!activeDates.has(cursor)) return 0;

  let streak = 0;
  while (activeDates.has(cursor)) {
    streak++;
    cursor = addLocalDays(cursor, -1);
  }
  return streak;
}

/**
 * Determine whether a word is considered a hard/starred word for focused drilling.
 */
export function isHardWord(card: WordCard): boolean {
  return Boolean(card.starred) || (card.lapses >= 2 && card.status !== 'mastered');
}

/**
 * Compute daily activity heatmap entries for the last N days ending on todayKey.
 */
export function computeActivityHeatmap(
  logs: DailyLog[],
  todayKey: string,
  days: number = 30
): Array<{
  date: string;
  newLearned: number;
  reviewed: number;
  total: number;
  level: 0 | 1 | 2 | 3 | 4;
}> {
  const byDate = new Map(logs.map((l) => [l.date, l]));
  const result: Array<{
    date: string;
    newLearned: number;
    reviewed: number;
    total: number;
    level: 0 | 1 | 2 | 3 | 4;
  }> = [];

  for (let i = days - 1; i >= 0; i--) {
    const date = addLocalDays(todayKey, -i);
    const log = byDate.get(date);
    const newLearned = log?.newLearned ?? 0;
    const reviewed = log?.reviewed ?? 0;
    const total = newLearned + reviewed;
    let level: 0 | 1 | 2 | 3 | 4 = 0;
    if (total > 30) level = 4;
    else if (total >= 16) level = 3;
    else if (total >= 6) level = 2;
    else if (total >= 1) level = 1;
    result.push({ date, newLearned, reviewed, total, level });
  }
  return result;
}

/**
 * Compute review accuracy (known / (known + fuzzy + forgot)) over the last N days ending on todayKey.
 * If days <= 0, aggregates across all logs.
 */
export function computeReviewAccuracy(
  logs: DailyLog[],
  todayKey: string,
  days: number = 7
): {
  total: number;
  known: number;
  fuzzy: number;
  forgot: number;
  ratePct: number | null;
} {
  const startKey = days > 0 ? addLocalDays(todayKey, -(days - 1)) : '';
  let known = 0;
  let fuzzy = 0;
  let forgot = 0;

  for (const log of logs) {
    if (days > 0 && (log.date < startKey || log.date > todayKey)) continue;
    known += log.known ?? 0;
    fuzzy += log.fuzzy ?? 0;
    forgot += log.forgot ?? 0;
  }

  const total = known + fuzzy + forgot;
  const ratePct = total > 0 ? Math.round((known / total) * 100) : null;
  return { total, known, fuzzy, forgot, ratePct };
}

function shuffleArray<T>(items: T[]): T[] {
  const arr = [...items];
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [arr[i], arr[j]] = [arr[j], arr[i]];
  }
  return arr;
}

/**
 * Order unseen words according to user preference.
 */
export function orderNewWords(words: WordCard[], order: LearnOrder): WordCard[] {
  if (order === 'random') {
    return shuffleArray(words);
  }
  if (order === 'short-first') {
    return [...words].sort(
      (a, b) => a.word.length - b.word.length || a.createdAt - b.createdAt
    );
  }
  return [...words].sort((a, b) => a.createdAt - b.createdAt);
}

/**
 * Order due review words according to user preference.
 */
export function orderDueWords(words: WordCard[], order: ReviewOrder): WordCard[] {
  if (order === 'random') {
    return shuffleArray(words);
  }
  if (order === 'hard-first') {
    return [...words].sort(
      (a, b) =>
        Number(b.starred) - Number(a.starred) ||
        b.lapses - a.lapses ||
        a.intervalDays - b.intervalDays ||
        (a.nextReviewDate ?? '').localeCompare(b.nextReviewDate ?? '')
    );
  }
  return [...words].sort(
    (a, b) =>
      (a.nextReviewDate ?? '').localeCompare(b.nextReviewDate ?? '') ||
      a.intervalDays - b.intervalDays
  );
}

function extractPrimaryPos(meaning: string): string {
  const m = meaning.trim().match(/^(n\.|v\.|vt\.|vi\.|adj\.|adv\.|prep\.|conj\.)/i);
  return m ? m[1].toLowerCase() : '';
}

/**
 * Generate smart multiple-choice options for a target word (prioritizing matching part-of-speech distractors).
 */
export function generateQuizChoices(
  target: WordCard,
  pool: WordCard[],
  count: number = 4
): WordCard[] {
  const targetPos = extractPrimaryPos(target.meaning);
  const seenWords = new Set<string>([target.word.toLowerCase()]);
  const seenMeanings = new Set<string>([target.meaning.trim().toLowerCase()]);

  const samePos: WordCard[] = [];
  const otherPos: WordCard[] = [];

  for (const w of pool) {
    if (w.id === target.id) continue;
    const wKey = w.word.toLowerCase();
    const mKey = w.meaning.trim().toLowerCase();
    if (seenWords.has(wKey) || seenMeanings.has(mKey)) continue;
    seenWords.add(wKey);
    seenMeanings.add(mKey);

    if (targetPos && extractPrimaryPos(w.meaning) === targetPos) {
      samePos.push(w);
    } else {
      otherPos.push(w);
    }
  }

  const distractors: WordCard[] = [
    ...shuffleArray(samePos),
    ...shuffleArray(otherPos),
  ].slice(0, Math.max(0, count - 1));

  return shuffleArray([target, ...distractors]);
}

export interface SpellingDiffCell {
  char: string;
  state: 'ok' | 'err' | 'miss';
}

/**
 * Compute LCS-aligned per-character spelling diff so one missing or extra letter
 * does not mark the entire tail of the target word wrong.
 */
export function computeSpellingDiff(
  targetWord: string,
  typedWord: string
): SpellingDiffCell[] {
  const target = targetWord.trim();
  const typed = typedWord.trim();
  const n = target.length;
  const m = typed.length;

  if (m === 0) {
    return target.split('').map((char) => ({ char, state: 'miss' }));
  }

  const tLow = target.toLowerCase();
  const yLow = typed.toLowerCase();

  // LCS table
  const dp: number[][] = Array.from({ length: n + 1 }, () =>
    new Array<number>(m + 1).fill(0)
  );
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      if (tLow[i] === yLow[j]) {
        dp[i][j] = dp[i + 1][j + 1] + 1;
      } else {
        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
  }

  const matchedTargetIndices = new Set<number>();
  let i = 0;
  let j = 0;
  while (i < n && j < m) {
    if (tLow[i] === yLow[j]) {
      matchedTargetIndices.add(i);
      i++;
      j++;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      i++;
    } else {
      j++;
    }
  }

  return target.split('').map((char, idx) => {
    if (matchedTargetIndices.has(idx)) {
      return { char, state: 'ok' as const };
    }
    if (idx < m) {
      return { char, state: 'err' as const };
    }
    return { char, state: 'miss' as const };
  });
}

export function computeEstimatedFinishDays(
  unseenCount: number,
  dailyNewLimit: number
): number | null {
  if (unseenCount <= 0 || dailyNewLimit <= 0) return null;
  return Math.ceil(unseenCount / dailyNewLimit);
}

export function computeTotalStudySeconds(logs: DailyLog[]): number {
  return logs.reduce((acc, log) => acc + Math.max(0, log.studySeconds ?? 0), 0);
}

export interface AchievementBadge {
  id: string;
  title: string;
  description: string;
  unlocked: boolean;
  progressText: string;
}

export function computeAchievements(
  words: WordCard[],
  logs: DailyLog[],
  books: WordBook[],
  todayKey: string
): AchievementBadge[] {
  const learnedCount = words.filter((w) => w.status !== 'new').length;
  const masteredCount = words.filter((w) => w.status === 'mastered').length;
  const totalReviews = logs.reduce((sum, l) => sum + l.reviewed, 0);
  const streak = computeStreak(logs, todayKey);
  const noteCount = words.filter((w) => w.note.trim().length > 0).length;

  return [
    {
      id: 'first-10',
      title: '初露锋芒',
      description: '累计学习 10 个新词',
      unlocked: learnedCount >= 10,
      progressText: `${Math.min(learnedCount, 10)} / 10`,
    },
    {
      id: 'centurion',
      title: '百词里程碑',
      description: '累计学习 100 个新词',
      unlocked: learnedCount >= 100,
      progressText: `${Math.min(learnedCount, 100)} / 100`,
    },
    {
      id: 'master-20',
      title: '长时记忆官',
      description: '20 个词进入「已掌握」',
      unlocked: masteredCount >= 20,
      progressText: `${Math.min(masteredCount, 20)} / 20`,
    },
    {
      id: 'streak-7',
      title: '七日连击',
      description: '连续 7 天保持学习打卡',
      unlocked: streak >= 7,
      progressText: `${Math.min(streak, 7)} / 7 天`,
    },
    {
      id: 'review-100',
      title: '复习践行者',
      description: '累计完成 100 次间隔复习',
      unlocked: totalReviews >= 100,
      progressText: `${Math.min(totalReviews, 100)} / 100`,
    },
    {
      id: 'collector',
      title: '笔记与词书家',
      description: '拥有 ≥ 2 本词书或记下 ≥ 5 条笔记',
      unlocked: books.length >= 2 || noteCount >= 5,
      progressText: `${books.length} 词书 · ${noteCount} 笔记`,
    },
  ];
}
