import { BUILT_IN_BOOK_PACKS } from '../data/builtInBooks';
import {
  createStarterData,
  STARTER_BOOK_ID,
  STARTER_BOOK_VERSION,
  STARTER_ITEMS,
} from '../data/starterBook';
import {
  DEFAULT_SETTINGS,
  normalizeWordCard,
  type AppSettings,
  type BackupPayload,
  type DailyLog,
  type WordBook,
  type WordCard,
} from '../types/models';

const DB_NAME = 'WordAppDB';
const DB_VERSION = 1;

const STORE_BOOKS = 'books';
const STORE_WORDS = 'words';
const STORE_LOGS = 'dailyLogs';
const STORE_SETTINGS = 'settings';

let dbPromise: Promise<IDBDatabase> | null = null;

function openDb(): Promise<IDBDatabase> {
  if (dbPromise) return dbPromise;

  dbPromise = new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);

    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_BOOKS)) {
        db.createObjectStore(STORE_BOOKS, { keyPath: 'id' });
      }
      if (!db.objectStoreNames.contains(STORE_WORDS)) {
        const wordStore = db.createObjectStore(STORE_WORDS, { keyPath: 'id' });
        wordStore.createIndex('bookId', 'bookId', { unique: false });
        wordStore.createIndex('nextReviewDate', 'nextReviewDate', { unique: false });
      }
      if (!db.objectStoreNames.contains(STORE_LOGS)) {
        db.createObjectStore(STORE_LOGS, { keyPath: 'date' });
      }
      if (!db.objectStoreNames.contains(STORE_SETTINGS)) {
        db.createObjectStore(STORE_SETTINGS, { keyPath: 'key' });
      }
    };

    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB'));
  });

  return dbPromise;
}

function reqToPromise<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('IndexedDB request failed'));
  });
}

function txComplete(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error('IndexedDB transaction failed'));
    tx.onabort = () => reject(tx.error ?? new Error('IndexedDB transaction aborted'));
  });
}

export async function getSettings(): Promise<AppSettings> {
  const db = await openDb();
  const tx = db.transaction(STORE_SETTINGS, 'readonly');
  const record = await reqToPromise<{ key: string; value: AppSettings } | undefined>(
    tx.objectStore(STORE_SETTINGS).get('app')
  );
  return record ? { ...DEFAULT_SETTINGS, ...record.value } : { ...DEFAULT_SETTINGS };
}

export async function saveSettings(settings: AppSettings): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(STORE_SETTINGS, 'readwrite');
  tx.objectStore(STORE_SETTINGS).put({ key: 'app', value: settings });
  await txComplete(tx);
}

export async function getAllBooks(): Promise<WordBook[]> {
  const db = await openDb();
  const tx = db.transaction(STORE_BOOKS, 'readonly');
  const books = await reqToPromise<WordBook[]>(tx.objectStore(STORE_BOOKS).getAll());
  return books.sort((a, b) => a.createdAt - b.createdAt);
}

export async function saveBook(book: WordBook): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(STORE_BOOKS, 'readwrite');
  tx.objectStore(STORE_BOOKS).put(book);
  await txComplete(tx);
}

export async function deleteBook(bookId: string): Promise<void> {
  const db = await openDb();
  const tx = db.transaction([STORE_BOOKS, STORE_WORDS], 'readwrite');
  tx.objectStore(STORE_BOOKS).delete(bookId);

  const wordStore = tx.objectStore(STORE_WORDS);
  const index = wordStore.index('bookId');
  const keys = await reqToPromise<IDBValidKey[]>(index.getAllKeys(bookId));
  for (const key of keys) {
    wordStore.delete(key);
  }
  await txComplete(tx);
}

export async function getAllWords(): Promise<WordCard[]> {
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readonly');
  const words = await reqToPromise<WordCard[]>(tx.objectStore(STORE_WORDS).getAll());
  return words.map((w) => normalizeWordCard(w)).sort((a, b) => a.createdAt - b.createdAt);
}

export async function saveWord(word: WordCard): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  tx.objectStore(STORE_WORDS).put(normalizeWordCard(word));
  await txComplete(tx);
}

export async function saveWordsBulk(words: WordCard[]): Promise<void> {
  if (words.length === 0) return;
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  const store = tx.objectStore(STORE_WORDS);
  for (const word of words) {
    store.put(normalizeWordCard(word));
  }
  await txComplete(tx);
}

export async function deleteWord(wordId: string): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  tx.objectStore(STORE_WORDS).delete(wordId);
  await txComplete(tx);
}

export async function deleteWordsBulk(wordIds: string[]): Promise<void> {
  if (wordIds.length === 0) return;
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  const store = tx.objectStore(STORE_WORDS);
  for (const id of wordIds) {
    store.delete(id);
  }
  await txComplete(tx);
}

export async function moveWordsToBook(
  wordIds: string[],
  targetBookId: string
): Promise<void> {
  if (wordIds.length === 0) return;
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  const store = tx.objectStore(STORE_WORDS);
  for (const id of wordIds) {
    const word = await reqToPromise<WordCard | undefined>(store.get(id));
    if (word) {
      store.put(normalizeWordCard({ ...word, bookId: targetBookId }));
    }
  }
  await txComplete(tx);
}

export async function resetWordsProgressBulk(wordIds: string[]): Promise<void> {
  if (wordIds.length === 0) return;
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  const store = tx.objectStore(STORE_WORDS);
  for (const id of wordIds) {
    const word = await reqToPromise<WordCard | undefined>(store.get(id));
    if (word) {
      store.put(
        normalizeWordCard({
          ...word,
          status: 'new',
          intervalDays: 0,
          reps: 0,
          lapses: 0,
          nextReviewDate: null,
          learnedDate: null,
          lastReviewedAt: null,
        })
      );
    }
  }
  await txComplete(tx);
}

export async function resetBookProgress(bookId: string): Promise<void> {
  const db = await openDb();
  const tx = db.transaction(STORE_WORDS, 'readwrite');
  const store = tx.objectStore(STORE_WORDS);
  const index = store.index('bookId');
  const words = await reqToPromise<WordCard[]>(index.getAll(bookId));
  for (const w of words) {
    store.put(
      normalizeWordCard({
        ...w,
        status: 'new',
        intervalDays: 0,
        reps: 0,
        lapses: 0,
        nextReviewDate: null,
        learnedDate: null,
        lastReviewedAt: null,
      })
    );
  }
  await txComplete(tx);
}

export async function getAllDailyLogs(): Promise<DailyLog[]> {
  const db = await openDb();
  const tx = db.transaction(STORE_LOGS, 'readonly');
  const logs = await reqToPromise<DailyLog[]>(tx.objectStore(STORE_LOGS).getAll());
  return logs.sort((a, b) => a.date.localeCompare(b.date));
}

export async function incrementDailyLog(
  dateKey: string,
  delta: Partial<Omit<DailyLog, 'date'>>
): Promise<DailyLog> {
  const db = await openDb();
  const tx = db.transaction(STORE_LOGS, 'readwrite');
  const store = tx.objectStore(STORE_LOGS);
  const existing = await reqToPromise<DailyLog | undefined>(store.get(dateKey));
  const next: DailyLog = {
    date: dateKey,
    newLearned: Math.max(0, (existing?.newLearned ?? 0) + (delta.newLearned ?? 0)),
    reviewed: Math.max(0, (existing?.reviewed ?? 0) + (delta.reviewed ?? 0)),
    forgot: Math.max(0, (existing?.forgot ?? 0) + (delta.forgot ?? 0)),
    fuzzy: Math.max(0, (existing?.fuzzy ?? 0) + (delta.fuzzy ?? 0)),
    known: Math.max(0, (existing?.known ?? 0) + (delta.known ?? 0)),
    studySeconds: Math.max(0, (existing?.studySeconds ?? 0) + (delta.studySeconds ?? 0)),
  };
  store.put(next);
  await txComplete(tx);
  return next;
}

/**
 * Initialize IndexedDB, seed starter book on first launch, and upgrade starter book dictionary fields if needed.
 */
export async function initDatabase(): Promise<{
  settings: AppSettings;
  books: WordBook[];
  words: WordCard[];
  dailyLogs: DailyLog[];
}> {
  const db = await openDb();
  const tx = db.transaction(
    [STORE_SETTINGS, STORE_BOOKS, STORE_WORDS, STORE_LOGS],
    'readwrite'
  );

  const settingsStore = tx.objectStore(STORE_SETTINGS);
  const seededFlag = await reqToPromise<{ key: string; value: boolean } | undefined>(
    settingsStore.get('seeded')
  );
  const starterVerRec = await reqToPromise<{ key: string; value: number } | undefined>(
    settingsStore.get('starterVersion')
  );
  const storedSettings = await reqToPromise<{ key: string; value: AppSettings } | undefined>(
    settingsStore.get('app')
  );

  let settings: AppSettings = storedSettings
    ? { ...DEFAULT_SETTINGS, ...storedSettings.value }
    : { ...DEFAULT_SETTINGS };

  if (!seededFlag) {
    const { book, words } = createStarterData();
    tx.objectStore(STORE_BOOKS).put(book);
    const wordStore = tx.objectStore(STORE_WORDS);
    for (const w of words) {
      wordStore.put(w);
    }
    settings = { ...settings, activeBookId: book.id };
    settingsStore.put({ key: 'seeded', value: true });
    settingsStore.put({ key: 'starterVersion', value: STARTER_BOOK_VERSION });
    settingsStore.put({ key: 'app', value: settings });
  } else {
    if (!storedSettings) {
      settingsStore.put({ key: 'app', value: settings });
    }
    const currentStarterVer = starterVerRec?.value ?? 1;
    if (currentStarterVer < STARTER_BOOK_VERSION) {
      const bookStore = tx.objectStore(STORE_BOOKS);
      const starterBook = await reqToPromise<WordBook | undefined>(
        bookStore.get(STARTER_BOOK_ID)
      );
      if (starterBook) {
        const wordStore = tx.objectStore(STORE_WORDS);
        const existingWords = await reqToPromise<WordCard[]>(
          wordStore.index('bookId').getAll(STARTER_BOOK_ID)
        );
        const existingByWord = new Map(
          existingWords.map((w) => [w.word.toLowerCase(), w])
        );
        const { book: freshBook, words: freshWords } = createStarterData(starterBook.createdAt);
        bookStore.put({
          ...starterBook,
          description: freshBook.description,
          updatedAt: Date.now(),
        });

        for (let i = 0; i < freshWords.length; i++) {
          const fresh = freshWords[i];
          const prev =
            existingWords.find((w) => w.id === fresh.id) ??
            existingByWord.get(fresh.word.toLowerCase());
          const richTemplate = STARTER_ITEMS[i];
          if (prev && richTemplate) {
            wordStore.put(
              normalizeWordCard({
                ...prev,
                word: richTemplate.word,
                pronunciations: richTemplate.pronunciations,
                meaning: richTemplate.meaning,
                englishMeaning: richTemplate.englishMeaning,
                examples: richTemplate.examples,
                wordForms: richTemplate.wordForms,
                collocations: richTemplate.collocations,
                derivatives: richTemplate.derivatives,
                synonyms: richTemplate.synonyms,
              })
            );
          } else if (!prev) {
            wordStore.put(fresh);
          }
        }
      }

      // Also upgrade dual US/UK phonetics for any previously installed built-in packs (preserving user progress)
      const allBooksInDb = await reqToPromise<WordBook[]>(bookStore.getAll());
      const wordStore = tx.objectStore(STORE_WORDS);
      for (const pack of BUILT_IN_BOOK_PACKS) {
        const matchingBooks = allBooksInDb.filter((b) => b.name === pack.name);
        if (matchingBooks.length === 0) continue;
        const packByWord = new Map(pack.items.map((it) => [it.word.toLowerCase(), it]));
        for (const mb of matchingBooks) {
          const bookWords = await reqToPromise<WordCard[]>(
            wordStore.index('bookId').getAll(mb.id)
          );
          for (const bw of bookWords) {
            const tmpl = packByWord.get(bw.word.toLowerCase());
            if (tmpl) {
              wordStore.put(
                normalizeWordCard({
                  ...bw,
                  pronunciations: tmpl.pronunciations,
                  examples:
                    tmpl.examples.length > bw.examples.length
                      ? tmpl.examples
                      : bw.examples,
                })
              );
            }
          }
        }
      }

      settingsStore.put({ key: 'starterVersion', value: STARTER_BOOK_VERSION });
    }
  }

  await txComplete(tx);

  const [books, words, dailyLogs] = await Promise.all([
    getAllBooks(),
    getAllWords(),
    getAllDailyLogs(),
  ]);

  if (books.length > 0 && (!settings.activeBookId || !books.some((b) => b.id === settings.activeBookId))) {
    settings = { ...settings, activeBookId: books[0].id };
    await saveSettings(settings);
  }

  return { settings, books, words, dailyLogs };
}

export async function exportAllData(): Promise<BackupPayload> {
  const [settings, books, words, dailyLogs] = await Promise.all([
    getSettings(),
    getAllBooks(),
    getAllWords(),
    getAllDailyLogs(),
  ]);
  return {
    version: 1,
    exportedAt: Date.now(),
    settings,
    books,
    words,
    dailyLogs,
  };
}

export function validateBackupPayload(raw: unknown): raw is BackupPayload {
  if (!raw || typeof raw !== 'object') return false;
  const obj = raw as Record<string, unknown>;
  if (obj.version !== 1) return false;
  if (!Array.isArray(obj.books) || !Array.isArray(obj.words) || !Array.isArray(obj.dailyLogs)) {
    return false;
  }
  if (!obj.settings || typeof obj.settings !== 'object') return false;

  for (const b of obj.books) {
    if (!b || typeof b !== 'object') return false;
    const rec = b as Record<string, unknown>;
    if (typeof rec.id !== 'string' || !rec.id.trim() || typeof rec.name !== 'string' || !rec.name.trim()) {
      return false;
    }
  }

  for (const w of obj.words) {
    if (!w || typeof w !== 'object') return false;
    const rec = w as Record<string, unknown>;
    if (
      typeof rec.id !== 'string' ||
      !rec.id.trim() ||
      typeof rec.bookId !== 'string' ||
      !rec.bookId.trim() ||
      typeof rec.word !== 'string' ||
      !rec.word.trim() ||
      typeof rec.meaning !== 'string' ||
      !rec.meaning.trim()
    ) {
      return false;
    }
  }

  for (const l of obj.dailyLogs) {
    if (!l || typeof l !== 'object') return false;
    const rec = l as Record<string, unknown>;
    if (typeof rec.date !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(rec.date)) {
      return false;
    }
  }

  return true;
}

export async function importAllData(payload: BackupPayload): Promise<void> {
  if (!validateBackupPayload(payload)) {
    throw new Error('备份文件格式无效');
  }
  // Pre-normalize before clearing existing database stores
  const normalizedWords = payload.words.map((w) => normalizeWordCard(w));

  const db = await openDb();
  const tx = db.transaction(
    [STORE_BOOKS, STORE_WORDS, STORE_LOGS, STORE_SETTINGS],
    'readwrite'
  );

  const bookStore = tx.objectStore(STORE_BOOKS);
  const wordStore = tx.objectStore(STORE_WORDS);
  const logStore = tx.objectStore(STORE_LOGS);
  const settingsStore = tx.objectStore(STORE_SETTINGS);

  bookStore.clear();
  wordStore.clear();
  logStore.clear();

  for (const b of payload.books) bookStore.put(b);
  for (const w of normalizedWords) wordStore.put(w);
  for (const l of payload.dailyLogs) logStore.put(l);

  const mergedSettings: AppSettings = { ...DEFAULT_SETTINGS, ...payload.settings };
  settingsStore.put({ key: 'app', value: mergedSettings });
  settingsStore.put({ key: 'seeded', value: true });

  await txComplete(tx);
}

export interface StoragePersistenceInfo {
  supported: boolean;
  persisted: boolean;
  usageBytes: number | null;
  quotaBytes: number | null;
}

export async function getStorageStatus(): Promise<StoragePersistenceInfo> {
  if (typeof navigator === 'undefined' || !navigator.storage) {
    return { supported: false, persisted: false, usageBytes: null, quotaBytes: null };
  }
  try {
    const persisted =
      typeof navigator.storage.persisted === 'function'
        ? await navigator.storage.persisted()
        : false;
    const estimate =
      typeof navigator.storage.estimate === 'function'
        ? await navigator.storage.estimate()
        : null;
    return {
      supported: true,
      persisted,
      usageBytes: typeof estimate?.usage === 'number' ? estimate.usage : null,
      quotaBytes: typeof estimate?.quota === 'number' ? estimate.quota : null,
    };
  } catch {
    return { supported: false, persisted: false, usageBytes: null, quotaBytes: null };
  }
}

export async function requestPersistentStorage(
  promptPersist: boolean = true
): Promise<StoragePersistenceInfo> {
  if (typeof navigator === 'undefined' || !navigator.storage) {
    return { supported: false, persisted: false, usageBytes: null, quotaBytes: null };
  }
  try {
    let persisted =
      typeof navigator.storage.persisted === 'function'
        ? await navigator.storage.persisted()
        : false;
    if (!persisted && promptPersist && typeof navigator.storage.persist === 'function') {
      persisted = await navigator.storage.persist();
    }
    const estimate =
      typeof navigator.storage.estimate === 'function'
        ? await navigator.storage.estimate()
        : null;
    return {
      supported: true,
      persisted,
      usageBytes: typeof estimate?.usage === 'number' ? estimate.usage : null,
      quotaBytes: typeof estimate?.quota === 'number' ? estimate.quota : null,
    };
  } catch {
    return { supported: false, persisted: false, usageBytes: null, quotaBytes: null };
  }
}
