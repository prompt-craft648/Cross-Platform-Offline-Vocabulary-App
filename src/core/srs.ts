import type {
  DailyLog,
  LearnSessionItem,
  ReviewRating,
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
