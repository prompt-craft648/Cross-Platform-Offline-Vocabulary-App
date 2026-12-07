import type { LearnSessionItem } from '../types/models';

export interface LearnSessionSnapshot {
  dateKey: string;
  bookId: string;
  queue: LearnSessionItem[];
  sessionTotal: number;
  sessionDone: number;
  extraQuota: number;
  hardWordIds: string[];
  elapsedMs: number;
}

export interface ReviewSessionSnapshot {
  dateKey: string;
  scope: 'book' | 'all' | 'hard';
  bookId: string | null;
  queueIds: string[];
  requeuedIds: string[];
  sessionTotal: number;
  sessionDone: number;
  missedWordIds: string[];
  elapsedMs: number;
}

const LEARN_KEY_PREFIX = 'word-app:learn-session:';
const REVIEW_KEY_PREFIX = 'word-app:review-session:';

function learnStorageKey(bookId: string): string {
  return `${LEARN_KEY_PREFIX}${bookId}`;
}

function reviewStorageKey(scope: 'book' | 'all' | 'hard', bookId: string | null): string {
  return `${REVIEW_KEY_PREFIX}${scope}:${scope === 'book' ? bookId ?? 'none' : 'global'}`;
}

export function loadLearnSession(
  bookId: string,
  todayKey: string
): LearnSessionSnapshot | null {
  try {
    const raw = window.localStorage.getItem(learnStorageKey(bookId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<LearnSessionSnapshot>;
    if (
      parsed.dateKey !== todayKey ||
      parsed.bookId !== bookId ||
      !Array.isArray(parsed.queue)
    ) {
      return null;
    }
    return {
      dateKey: parsed.dateKey,
      bookId: parsed.bookId,
      queue: parsed.queue,
      sessionTotal: typeof parsed.sessionTotal === 'number' ? parsed.sessionTotal : parsed.queue.length,
      sessionDone: typeof parsed.sessionDone === 'number' ? parsed.sessionDone : 0,
      extraQuota: typeof parsed.extraQuota === 'number' ? parsed.extraQuota : 0,
      hardWordIds: Array.isArray(parsed.hardWordIds) ? parsed.hardWordIds : [],
      elapsedMs: typeof parsed.elapsedMs === 'number' && parsed.elapsedMs >= 0 ? parsed.elapsedMs : 0,
    };
  } catch {
    return null;
  }
}

export function saveLearnSession(snapshot: LearnSessionSnapshot): void {
  try {
    window.localStorage.setItem(
      learnStorageKey(snapshot.bookId),
      JSON.stringify(snapshot)
    );
  } catch {
    // Ignore quota or private-mode errors
  }
}

export function clearLearnSession(bookId: string): void {
  try {
    window.localStorage.removeItem(learnStorageKey(bookId));
  } catch {
    // Ignore storage errors
  }
}

export function loadReviewSession(
  scope: 'book' | 'all' | 'hard',
  bookId: string | null,
  todayKey: string
): ReviewSessionSnapshot | null {
  try {
    const raw = window.localStorage.getItem(reviewStorageKey(scope, bookId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<ReviewSessionSnapshot>;
    if (
      parsed.dateKey !== todayKey ||
      parsed.scope !== scope ||
      !Array.isArray(parsed.queueIds)
    ) {
      return null;
    }
    return {
      dateKey: parsed.dateKey,
      scope: parsed.scope,
      bookId: parsed.bookId ?? null,
      queueIds: parsed.queueIds,
      requeuedIds: Array.isArray(parsed.requeuedIds) ? parsed.requeuedIds : [],
      sessionTotal: typeof parsed.sessionTotal === 'number' ? parsed.sessionTotal : parsed.queueIds.length,
      sessionDone: typeof parsed.sessionDone === 'number' ? parsed.sessionDone : 0,
      missedWordIds: Array.isArray(parsed.missedWordIds) ? parsed.missedWordIds : [],
      elapsedMs: typeof parsed.elapsedMs === 'number' && parsed.elapsedMs >= 0 ? parsed.elapsedMs : 0,
    };
  } catch {
    return null;
  }
}

export function saveReviewSession(snapshot: ReviewSessionSnapshot): void {
  try {
    window.localStorage.setItem(
      reviewStorageKey(snapshot.scope, snapshot.bookId),
      JSON.stringify(snapshot)
    );
  } catch {
    // Ignore storage errors
  }
}

export function clearReviewSession(
  scope: 'book' | 'all' | 'hard',
  bookId: string | null
): void {
  try {
    window.localStorage.removeItem(reviewStorageKey(scope, bookId));
  } catch {
    // Ignore storage errors
  }
}

export function clearBookSessions(bookId: string): void {
  clearLearnSession(bookId);
  clearReviewSession('book', bookId);
  clearReviewSession('all', null);
  clearReviewSession('hard', null);
}

export function clearAllSessions(): void {
  try {
    const keysToRemove: string[] = [];
    for (let i = 0; i < window.localStorage.length; i++) {
      const k = window.localStorage.key(i);
      if (k && (k.startsWith(LEARN_KEY_PREFIX) || k.startsWith(REVIEW_KEY_PREFIX))) {
        keysToRemove.push(k);
      }
    }
    for (const k of keysToRemove) {
      window.localStorage.removeItem(k);
    }
  } catch {
    // Ignore storage errors
  }
}
