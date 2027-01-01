import { describe, expect, it } from 'vitest';
import { validateBackupPayload } from '../db/storage';
import {
  DEFAULT_SETTINGS,
  formatCardPhonetics,
  getPronunciationSpeakText,
  normalizeWordCard,
  type DailyLog,
  type LearnSessionItem,
  type WordCard,
} from '../types/models';
import { addLocalDays, diffLocalDays } from '../utils/date';
import {
  advanceLearnQueue,
  applyLearnAction,
  applyReviewRating,
  calcLearnSessionGap,
  calcNextInterval,
  computeAchievements,
  computeActivityHeatmap,
  computeEstimatedFinishDays,
  computeReviewAccuracy,
  computeReviewForecast,
  computeSpellingDiff,
  computeStreak,
  computeTotalStudySeconds,
  generateQuizChoices,
  getIntervalSequencePreview,
  getLearnGapPreview,
  isDueForReview,
  isHardWord,
  orderDueWords,
  orderNewWords,
} from './srs';

function makeWord(overrides: Partial<WordCard> = {}): WordCard {
  return normalizeWordCard({
    id: 'w-1',
    bookId: 'b-1',
    word: 'resilient',
    phonetic: '/rɪˈzɪliənt/',
    meaning: '有韧性的',
    example: '',
    status: 'new',
    intervalDays: 0,
    reps: 0,
    lapses: 0,
    nextReviewDate: null,
    learnedDate: null,
    lastReviewedAt: null,
    createdAt: 1000,
    ...overrides,
  });
}

describe('SRS x1.5 engine', () => {
  it('computes exact x1.5 progression rounded up', () => {
    expect(getIntervalSequencePreview(1.5, 9)).toEqual([1, 2, 3, 5, 8, 12, 18, 27, 41]);
    expect(calcNextInterval(1, 1.5)).toBe(2);
    expect(calcNextInterval(2, 1.5)).toBe(3);
    expect(calcNextInterval(3, 1.5)).toBe(5);
    expect(calcNextInterval(5, 1.5)).toBe(8);
  });

  it('computes expanding in-session gaps for Learn New Words', () => {
    expect(calcLearnSessionGap(0, 1.5)).toBe(2);
    expect(calcLearnSessionGap(1, 1.5)).toBe(4);
    expect(calcLearnSessionGap(2, 1.5)).toBe(7);
    expect(calcLearnSessionGap(3, 1.5)).toBe(12);
    expect(getLearnGapPreview(3, 1.5)).toEqual([2, 4]);
    expect(getLearnGapPreview(4, 1.5)).toEqual([2, 4, 7]);
    expect(getLearnGapPreview(1, 1.5)).toEqual([]);
  });

  it('advances Learn queue with expanding gaps, reset on again, and graduation', () => {
    const q0: LearnSessionItem[] = [
      { wordId: 'a', stage: 0 },
      { wordId: 'b', stage: 0 },
      { wordId: 'c', stage: 0 },
      { wordId: 'd', stage: 0 },
      { wordId: 'e', stage: 0 },
      { wordId: 'f', stage: 0 },
    ];

    const step1 = advanceLearnQueue(q0, 'remember', 3, 1.5);
    expect(step1.graduated).toBe(false);
    expect(step1.insertedGap).toBe(2);
    expect(step1.nextQueue[2]).toEqual({ wordId: 'a', stage: 1 });

    const qAtStage1: LearnSessionItem[] = [
      { wordId: 'a', stage: 1 },
      { wordId: 'b', stage: 0 },
      { wordId: 'c', stage: 0 },
      { wordId: 'd', stage: 0 },
      { wordId: 'e', stage: 0 },
      { wordId: 'f', stage: 0 },
    ];
    const step2 = advanceLearnQueue(qAtStage1, 'remember', 3, 1.5);
    expect(step2.graduated).toBe(false);
    expect(step2.insertedGap).toBe(4);
    expect(step2.nextQueue[4]).toEqual({ wordId: 'a', stage: 2 });

    const forgotStep = advanceLearnQueue(
      [
        { wordId: 'a', stage: 2 },
        { wordId: 'b', stage: 0 },
        { wordId: 'c', stage: 0 },
      ],
      'again',
      3,
      1.5
    );
    expect(forgotStep.graduated).toBe(false);
    expect(forgotStep.nextQueue[1]).toEqual({ wordId: 'a', stage: 0 });

    const gradStep = advanceLearnQueue(
      [
        { wordId: 'a', stage: 2 },
        { wordId: 'b', stage: 0 },
      ],
      'remember',
      3,
      1.5
    );
    expect(gradStep.graduated).toBe(true);
    expect(gradStep.graduationAction).toBe('learned');
    expect(gradStep.nextQueue).toEqual([{ wordId: 'b', stage: 0 }]);

    const smallStep = advanceLearnQueue(
      [{ wordId: 'only', stage: 0 }],
      'remember',
      3,
      1.5
    );
    expect(smallStep.graduated).toBe(false);
    expect(smallStep.nextQueue).toEqual([{ wordId: 'only', stage: 1 }]);

    const skipStep = advanceLearnQueue(q0, 'known_already', 3, 1.5);
    expect(skipStep.graduated).toBe(true);
    expect(skipStep.graduationAction).toBe('known_already');
    expect(skipStep.nextQueue).toHaveLength(5);
  });

  it('transitions a new word to tomorrow review on learn', () => {
    const card = makeWord();
    const learned = applyLearnAction(card, 'learned', '2026-11-29');
    expect(learned.status).toBe('learning');
    expect(learned.intervalDays).toBe(1);
    expect(learned.reps).toBe(1);
    expect(learned.learnedDate).toBe('2026-11-29');
    expect(learned.nextReviewDate).toBe('2026-11-30');
  });

  it('handles known_already in Learn module', () => {
    const card = makeWord();
    const mastered = applyLearnAction(card, 'known_already', '2026-11-29', 18);
    expect(mastered.status).toBe('mastered');
    expect(mastered.intervalDays).toBe(30);
    expect(mastered.nextReviewDate).toBe('2026-12-29');
  });

  it('applies known/fuzzy/forgot ratings in Review module', () => {
    const card = makeWord({
      status: 'review',
      intervalDays: 5,
      reps: 3,
      learnedDate: '2026-11-20',
      nextReviewDate: '2026-11-29',
    });

    const knownRes = applyReviewRating(card, 'known', '2026-11-29', 1.5, 18);
    expect(knownRes.shouldRequeueInSession).toBe(false);
    expect(knownRes.updatedCard.intervalDays).toBe(8);
    expect(knownRes.updatedCard.reps).toBe(4);
    expect(knownRes.updatedCard.nextReviewDate).toBe('2026-12-07');
    expect(knownRes.updatedCard.status).toBe('review');

    const fuzzyRes = applyReviewRating(card, 'fuzzy', '2026-11-29', 1.5, 18);
    expect(fuzzyRes.shouldRequeueInSession).toBe(true);
    expect(fuzzyRes.updatedCard.intervalDays).toBe(5);
    expect(fuzzyRes.updatedCard.nextReviewDate).toBe('2026-12-04');

    const forgotRes = applyReviewRating(card, 'forgot', '2026-11-29', 1.5, 18);
    expect(forgotRes.shouldRequeueInSession).toBe(true);
    expect(forgotRes.updatedCard.intervalDays).toBe(1);
    expect(forgotRes.updatedCard.reps).toBe(0);
    expect(forgotRes.updatedCard.lapses).toBe(1);
    expect(forgotRes.updatedCard.status).toBe('learning');
    expect(forgotRes.updatedCard.nextReviewDate).toBe('2026-11-30');
  });

  it('marks card as mastered when interval reaches threshold', () => {
    const card = makeWord({
      status: 'review',
      intervalDays: 12,
      reps: 5,
      nextReviewDate: '2026-11-29',
    });
    const res = applyReviewRating(card, 'known', '2026-11-29', 1.5, 18);
    expect(res.updatedCard.intervalDays).toBe(18);
    expect(res.updatedCard.status).toBe('mastered');
  });

  it('handles local date crossing month and year boundaries', () => {
    expect(addLocalDays('2026-12-30', 3)).toBe('2027-01-02');
    expect(diffLocalDays('2026-12-30', '2027-01-02')).toBe(3);
  });

  it('computes due status, forecast, and streak accurately', () => {
    const words = [
      makeWord({ id: '1', status: 'new', nextReviewDate: null }),
      makeWord({ id: '2', status: 'learning', nextReviewDate: '2026-11-28' }),
      makeWord({ id: '3', status: 'review', nextReviewDate: '2026-11-29' }),
      makeWord({ id: '4', status: 'review', nextReviewDate: '2026-12-01' }),
    ];

    expect(isDueForReview(words[0], '2026-11-29')).toBe(false);
    expect(isDueForReview(words[1], '2026-11-29')).toBe(true);
    expect(isDueForReview(words[2], '2026-11-29')).toBe(true);
    expect(isDueForReview(words[3], '2026-11-29')).toBe(false);

    const forecast = computeReviewForecast(words, '2026-11-29', 4);
    expect(forecast.map((f) => [f.date, f.count])).toEqual([
      ['2026-11-29', 2],
      ['2026-11-30', 0],
      ['2026-12-01', 1],
      ['2026-12-02', 0],
    ]);

    const logs: DailyLog[] = [
      { date: '2026-11-27', newLearned: 5, reviewed: 0, forgot: 0, fuzzy: 0, known: 0 },
      { date: '2026-11-28', newLearned: 0, reviewed: 8, forgot: 1, fuzzy: 1, known: 6 },
    ];
    expect(computeStreak(logs, '2026-11-29')).toBe(2);
    expect(computeStreak(logs, '2026-12-01')).toBe(0);
  });

  it('computes hard word status, 30-day heatmap, 7-day accuracy, and card defaults', () => {
    const normal = makeWord();
    expect(normal.starred).toBe(false);
    expect(normal.note).toBe('');
    expect(isHardWord(normal)).toBe(false);

    expect(isHardWord(makeWord({ starred: true }))).toBe(true);
    expect(isHardWord(makeWord({ starred: true, status: 'mastered' }))).toBe(true);
    expect(isHardWord(makeWord({ lapses: 2, status: 'review' }))).toBe(true);
    expect(isHardWord(makeWord({ lapses: 3, status: 'mastered' }))).toBe(false);

    expect(
      validateBackupPayload({
        version: 1,
        exportedAt: 1000,
        settings: DEFAULT_SETTINGS,
        books: [{ id: 'b-1', name: 'Test', description: '', createdAt: 1, updatedAt: 1 }],
        words: [normal],
        dailyLogs: [{ date: '2026-11-29', newLearned: 1, reviewed: 0, forgot: 0, fuzzy: 0, known: 0 }],
      })
    ).toBe(true);
    expect(
      validateBackupPayload({
        version: 1,
        exportedAt: 1000,
        settings: DEFAULT_SETTINGS,
        books: [{ id: 'b-1', name: 'Test' }],
        words: [{ id: 'w-1', bookId: 'b-1', word: 'a' }],
        dailyLogs: [],
      })
    ).toBe(false);
    expect(
      validateBackupPayload({
        version: 1,
        exportedAt: 1000,
        settings: DEFAULT_SETTINGS,
        books: [],
        words: [],
        dailyLogs: [{ date: 'invalid-date' }],
      })
    ).toBe(false);

    const logs: DailyLog[] = [
      { date: '2026-11-28', newLearned: 5, reviewed: 10, forgot: 2, fuzzy: 1, known: 7 },
      { date: '2026-11-29', newLearned: 20, reviewed: 15, forgot: 1, fuzzy: 2, known: 12 },
    ];
    const heatmap = computeActivityHeatmap(logs, '2026-11-29', 3);
    expect(heatmap.map((h) => [h.date, h.total, h.level])).toEqual([
      ['2026-11-27', 0, 0],
      ['2026-11-28', 15, 2],
      ['2026-11-29', 35, 4],
    ]);

    const acc = computeReviewAccuracy(logs, '2026-11-29', 7);
    expect(acc).toEqual({
      total: 25,
      known: 19,
      fuzzy: 3,
      forgot: 3,
      ratePct: 76,
    });
  });

  it('orders new and due words according to user preference', () => {
    const words = [
      makeWord({ id: '1', word: 'extraordinary', createdAt: 10, lapses: 0, intervalDays: 8, nextReviewDate: '2026-11-29' }),
      makeWord({ id: '2', word: 'act', createdAt: 20, lapses: 3, starred: true, intervalDays: 1, nextReviewDate: '2026-11-28' }),
      makeWord({ id: '3', word: 'lucid', createdAt: 30, lapses: 1, intervalDays: 3, nextReviewDate: '2026-11-27' }),
    ];

    expect(orderNewWords(words, 'sequential').map((w) => w.id)).toEqual(['1', '2', '3']);
    expect(orderNewWords(words, 'short-first').map((w) => w.id)).toEqual(['2', '3', '1']);
    expect(orderNewWords(words, 'random')).toHaveLength(3);

    expect(orderDueWords(words, 'overdue-first').map((w) => w.id)).toEqual(['3', '2', '1']);
    expect(orderDueWords(words, 'hard-first').map((w) => w.id)).toEqual(['2', '3', '1']);
  });

  it('generates smart POS-aware quiz choices without duplicates', () => {
    const target = makeWord({ id: 't', word: 'retain', meaning: 'v. 保留；记住' });
    const pool = [
      target,
      makeWord({ id: 'v1', word: 'mitigate', meaning: 'v. 减轻' }),
      makeWord({ id: 'v2', word: 'abandon', meaning: 'v. 放弃' }),
      makeWord({ id: 'v3', word: 'allocate', meaning: 'v. 分配' }),
      makeWord({ id: 'n1', word: 'catalyst', meaning: 'n. 催化剂' }),
    ];
    const choices = generateQuizChoices(target, pool, 4);
    expect(choices).toHaveLength(4);
    expect(choices.some((c) => c.id === 't')).toBe(true);
    // All 3 distractors should come from same-POS verbs before picking noun
    expect(choices.every((c) => c.meaning.startsWith('v.'))).toBe(true);
  });

  it('computes intelligent LCS spelling diffs, finish estimates, study seconds, and achievements', () => {
    // Missing one letter 'e' in "resilient" -> "rsilient" should still keep "r" and "silient" ok!
    const diff = computeSpellingDiff('resilient', 'rsilient');
    expect(diff.filter((c) => c.state === 'ok')).toHaveLength(8);
    expect(diff[1]).toEqual({ char: 'e', state: 'err' });

    const emptyDiff = computeSpellingDiff('cat', '');
    expect(emptyDiff.every((c) => c.state === 'miss')).toBe(true);

    expect(computeEstimatedFinishDays(0, 20)).toBeNull();
    expect(computeEstimatedFinishDays(45, 20)).toBe(3);

    const logs: DailyLog[] = [
      { date: '2026-11-28', newLearned: 5, reviewed: 10, forgot: 0, fuzzy: 0, known: 10, studySeconds: 120 },
      { date: '2026-11-29', newLearned: 6, reviewed: 15, forgot: 0, fuzzy: 0, known: 15, studySeconds: 185 },
    ];
    expect(computeTotalStudySeconds(logs)).toBe(305);

    const learnedWords = Array.from({ length: 12 }, (_, idx) =>
      makeWord({ id: `w-${idx}`, status: 'review' })
    );
    const badges = computeAchievements(learnedWords, logs, [], '2026-11-29');
    expect(badges.find((b) => b.id === 'first-10')?.unlocked).toBe(true);
    expect(badges.find((b) => b.id === 'centurion')?.unlocked).toBe(false);

    const dualIpaCard = makeWord({
      word: 'record',
      pronunciations: [
        { pos: 'n.', phonetic: '/ˈrekərd/', phoneticUS: '/ˈrekərd/', phoneticUK: '/ˈrekɔːd/' },
        { pos: 'v.', phonetic: '/rɪˈkɔːrd/', phoneticUS: '/rɪˈkɔːrd/', phoneticUK: '/rɪˈkɔːd/' },
      ],
    });
    expect(formatCardPhonetics(dualIpaCard, 'en-US')).toBe('n. /ˈrekərd/ / v. /rɪˈkɔːrd/');
    expect(formatCardPhonetics(dualIpaCard, 'en-GB')).toBe('n. /ˈrekɔːd/ / v. /rɪˈkɔːd/');
    expect(
      getPronunciationSpeakText('record', dualIpaCard.pronunciations[0], 2)
    ).toBe('record');
    expect(
      getPronunciationSpeakText('record', dualIpaCard.pronunciations[1], 2)
    ).toBe('to record');
    expect(
      getPronunciationSpeakText('abandon', { pos: 'v.', phonetic: '/əˈbændən/' }, 1)
    ).toBe('abandon');
  });
});
