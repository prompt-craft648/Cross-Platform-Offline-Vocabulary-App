export type WordStatus = 'new' | 'learning' | 'review' | 'mastered';

export type ReviewRating = 'forgot' | 'fuzzy' | 'known';

export type LearnAction = 'learned' | 'again' | 'known_already';

export type ThemeMode = 'system' | 'light' | 'dark' | 'sepia' | 'forest';

export type StudyMode = 'en-to-zh' | 'listen' | 'zh-to-en' | 'spell' | 'quiz';

export type LearnOrder = 'sequential' | 'random' | 'short-first';

export type ReviewOrder = 'overdue-first' | 'hard-first' | 'random';

export type FontScale = 'normal' | 'large' | 'xlarge';

export interface PronunciationEntry {
  pos?: string;
  phonetic: string;
  phoneticUS?: string;
  phoneticUK?: string;
  speakText?: string;
}

/**
 * Return the accent-matched phonetic string for a PronunciationEntry.
 */
export function getDisplayPhonetic(
  entry: PronunciationEntry,
  speechLang: 'en-US' | 'en-GB' = 'en-US'
): string {
  if (speechLang === 'en-GB') {
    return entry.phoneticUK || entry.phonetic || entry.phoneticUS || '';
  }
  return entry.phoneticUS || entry.phonetic || entry.phoneticUK || '';
}

/**
 * Determine the optimal TTS text for a specific pronunciation entry.
 * On multi-pronunciation heteronyms (e.g. n. record vs v. record), browser Web Speech API
 * cannot take raw IPA tags; using the natural English infinitive "to <word>" on the verb
 * pronunciation reliably produces verb stress without prepending awkward articles ("a ") to nouns.
 */
export function getPronunciationSpeakText(
  word: string,
  entry: PronunciationEntry,
  totalPronunciations: number
): string {
  if (entry.speakText) return entry.speakText;
  if (totalPronunciations > 1 && entry.pos) {
    const pos = entry.pos.trim().toLowerCase();
    if (/^(?:v|vt|vi)\.$/.test(pos)) {
      return `to ${word}`;
    }
  }
  return word;
}

/**
 * Format a WordCard's phonetics for compact display matching the selected accent.
 */
export function formatCardPhonetics(
  card: Pick<WordCard, 'pronunciations' | 'phonetic'>,
  speechLang: 'en-US' | 'en-GB' = 'en-US',
  separator: string = ' / '
): string {
  if (card.pronunciations.length > 0) {
    return card.pronunciations
      .map((p) => {
        const ipa = getDisplayPhonetic(p, speechLang);
        return `${p.pos ? `${p.pos} ` : ''}${ipa}`;
      })
      .filter(Boolean)
      .join(separator);
  }
  return card.phonetic;
}

export interface ExampleSentence {
  en: string;
  zh: string;
}

export interface WordFormEntry {
  label: string;
  form: string;
}

export interface CollocationEntry {
  phrase: string;
  meaning: string;
}

export interface RelatedWordEntry {
  word: string;
  pos?: string;
  meaning: string;
}

export interface LearnSessionItem {
  wordId: string;
  stage: number;
}

export interface WordBook {
  id: string;
  name: string;
  description: string;
  createdAt: number;
  updatedAt: number;
}

export interface WordCard {
  id: string;
  bookId: string;
  word: string;
  phonetic: string;
  meaning: string;
  example: string;
  pronunciations: PronunciationEntry[];
  englishMeaning: string;
  examples: ExampleSentence[];
  wordForms: WordFormEntry[];
  collocations: CollocationEntry[];
  derivatives: RelatedWordEntry[];
  synonyms: RelatedWordEntry[];
  starred: boolean;
  note: string;
  status: WordStatus;
  intervalDays: number;
  reps: number;
  lapses: number;
  nextReviewDate: string | null;
  learnedDate: string | null;
  lastReviewedAt: number | null;
  createdAt: number;
}

export interface DailyLog {
  date: string;
  newLearned: number;
  reviewed: number;
  forgot: number;
  fuzzy: number;
  known: number;
  studySeconds?: number;
}

export interface AppSettings {
  activeBookId: string | null;
  dailyNewLimit: number;
  dailyReviewLimit: number;
  intervalMultiplier: number;
  masteryThresholdDays: number;
  learnRepeats: number;
  showChineseFirst: boolean;
  autoSpeak: boolean;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  speechVoiceURI: string;
  bluetoothKeepAlive: boolean;
  bluetoothPreRollMs: number;
  theme: ThemeMode;
  studyMode: StudyMode;
  learnOrder: LearnOrder;
  reviewOrder: ReviewOrder;
  soundEffects: boolean;
  fontScale: FontScale;
  hideExampleZhByDefault: boolean;
  lastBackupAt: number | null;
}

export interface BackupPayload {
  version: 1;
  exportedAt: number;
  settings: AppSettings;
  books: WordBook[];
  words: WordCard[];
  dailyLogs: DailyLog[];
}

export const DEFAULT_SETTINGS: AppSettings = {
  activeBookId: null,
  dailyNewLimit: 20,
  dailyReviewLimit: 100,
  intervalMultiplier: 1.5,
  masteryThresholdDays: 18,
  learnRepeats: 3,
  showChineseFirst: true,
  autoSpeak: false,
  speechLang: 'en-US',
  speechRate: 0.95,
  speechVoiceURI: '',
  bluetoothKeepAlive: true,
  bluetoothPreRollMs: 350,
  theme: 'system',
  studyMode: 'en-to-zh',
  learnOrder: 'sequential',
  reviewOrder: 'overdue-first',
  soundEffects: true,
  fontScale: 'normal',
  hideExampleZhByDefault: false,
  lastBackupAt: null,
};

/**
 * Normalize legacy or partial WordCard objects so all rich dictionary arrays are guaranteed present.
 */
export function normalizeWordCard(
  raw: WordCard | (Partial<WordCard> & Pick<WordCard, 'id' | 'bookId' | 'word' | 'meaning'>)
): WordCard {
  const rawPronunciations = Array.isArray(raw.pronunciations) ? raw.pronunciations : [];
  const legacyPhonetic = typeof raw.phonetic === 'string' ? raw.phonetic.trim() : '';
  const pronunciations: PronunciationEntry[] =
    rawPronunciations.length > 0
      ? rawPronunciations
          .filter(
            (p) =>
              p &&
              ((typeof p.phonetic === 'string' && p.phonetic.trim().length > 0) ||
                (typeof p.phoneticUS === 'string' && p.phoneticUS.trim().length > 0) ||
                (typeof p.phoneticUK === 'string' && p.phoneticUK.trim().length > 0))
          )
          .map((p) => {
            const phoneticUS = p.phoneticUS?.trim() || undefined;
            const phoneticUK = p.phoneticUK?.trim() || undefined;
            const phonetic = (p.phonetic?.trim() || phoneticUS || phoneticUK || '').trim();
            return {
              pos: p.pos?.trim() || undefined,
              phonetic,
              phoneticUS,
              phoneticUK,
              speakText: p.speakText?.trim() || undefined,
            };
          })
      : legacyPhonetic
      ? [{ phonetic: legacyPhonetic }]
      : [];

  const rawExamples = Array.isArray(raw.examples) ? raw.examples : [];
  const legacyExample = typeof raw.example === 'string' ? raw.example.trim() : '';
  const examples: ExampleSentence[] =
    rawExamples.length > 0
      ? rawExamples
          .filter((ex) => ex && typeof ex.en === 'string' && ex.en.trim().length > 0)
          .map((ex) => ({
            en: ex.en.trim(),
            zh: typeof ex.zh === 'string' ? ex.zh.trim() : '',
          }))
      : legacyExample
      ? [{ en: legacyExample, zh: '' }]
      : [];

  const phonetic = pronunciations[0]?.phonetic ?? legacyPhonetic;
  const example = examples[0]?.en ?? legacyExample;

  return {
    id: raw.id,
    bookId: raw.bookId,
    word: raw.word,
    phonetic,
    meaning: raw.meaning,
    example,
    pronunciations,
    englishMeaning: typeof raw.englishMeaning === 'string' ? raw.englishMeaning.trim() : '',
    examples,
    wordForms: Array.isArray(raw.wordForms) ? raw.wordForms : [],
    collocations: Array.isArray(raw.collocations) ? raw.collocations : [],
    derivatives: Array.isArray(raw.derivatives) ? raw.derivatives : [],
    synonyms: Array.isArray(raw.synonyms) ? raw.synonyms : [],
    starred: Boolean(raw.starred),
    note: typeof raw.note === 'string' ? raw.note.trim() : '',
    status: raw.status ?? 'new',
    intervalDays: typeof raw.intervalDays === 'number' ? raw.intervalDays : 0,
    reps: typeof raw.reps === 'number' ? raw.reps : 0,
    lapses: typeof raw.lapses === 'number' ? raw.lapses : 0,
    nextReviewDate: raw.nextReviewDate ?? null,
    learnedDate: raw.learnedDate ?? null,
    lastReviewedAt: raw.lastReviewedAt ?? null,
    createdAt: typeof raw.createdAt === 'number' ? raw.createdAt : Date.now(),
  };
}
