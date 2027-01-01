import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AudioPlayerModal } from './components/AudioPlayerModal';
import { BooksView } from './components/BooksView';
import { DashboardView } from './components/DashboardView';
import { ImportModal, type ImportSubmitPayload } from './components/ImportModal';
import { Layout, type TabId } from './components/Layout';
import { LearnView } from './components/LearnView';
import { QuickSearchModal } from './components/QuickSearchModal';
import { ReviewView } from './components/ReviewView';
import { SettingsView } from './components/SettingsView';
import { WordEditModal } from './components/WordEditModal';
import { exportWordsToCsv, type ParsedWordEntry } from './core/parser';
import { isDueForReview, isHardWord } from './core/srs';
import type { BuiltInBookPack } from './data/builtInBooks';
import {
  deleteBook,
  deleteWord,
  deleteWordsBulk,
  exportAllData,
  importAllData,
  incrementDailyLog,
  initDatabase,
  moveWordsToBook,
  requestPersistentStorage,
  resetBookProgress,
  resetWordsProgressBulk,
  saveBook,
  saveSettings,
  saveWord,
  saveWordsBulk,
  validateBackupPayload,
} from './db/storage';
import {
  DEFAULT_SETTINGS,
  normalizeWordCard,
  type AppSettings,
  type BackupPayload,
  type DailyLog,
  type StudyMode,
  type WordBook,
  type WordCard,
} from './types/models';
import { getLocalDateKey } from './utils/date';
import {
  applyPwaUpdate,
  subscribeInstallPrompt,
  subscribePwaStatus,
  subscribePwaUpdate,
  type PwaOfflineStatus,
} from './utils/pwaStatus';
import { clearAllSessions, clearBookSessions } from './utils/sessionStore';
import { configureSpeechRuntime } from './utils/speech';

function createId(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

function downloadBlob(filename: string, content: string, mime: string, bom: boolean = false) {
  const blob = new Blob([bom ? '\uFEFF' + content : content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

const THEME_META_COLORS: Record<'light' | 'dark' | 'sepia' | 'forest', string> = {
  light: '#f5f4ef',
  dark: '#0e1013',
  sepia: '#f3ebd8',
  forest: '#0d1513',
};

export function App() {
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState<TabId>('home');
  const [reviewInitialScope, setReviewInitialScope] = useState<'book' | 'all' | 'hard' | undefined>(
    undefined
  );
  const [showImport, setShowImport] = useState(false);
  const [showSearch, setShowSearch] = useState(false);
  const [searchInitialQuery, setSearchInitialQuery] = useState('');
  const [showAudio, setShowAudio] = useState(false);
  const [customAudioList, setCustomAudioList] = useState<{
    title: string;
    words: WordCard[];
  } | null>(null);
  const [editingWord, setEditingWord] = useState<WordCard | null>(null);

  const [toast, setToast] = useState('');
  const [pwaStatus, setPwaStatus] = useState<PwaOfflineStatus>('checking');
  const [pwaNeedRefresh, setPwaNeedRefresh] = useState(false);
  const [canInstallPwa, setCanInstallPwa] = useState(false);

  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
  const settingsRef = useRef<AppSettings>(DEFAULT_SETTINGS);
  settingsRef.current = settings;

  const [books, setBooks] = useState<WordBook[]>([]);
  const [words, setWords] = useState<WordCard[]>([]);
  const [dailyLogs, setDailyLogs] = useState<DailyLog[]>([]);

  const [todayKey, setTodayKey] = useState(() => getLocalDateKey());

  useEffect(() => {
    const syncToday = () => {
      const next = getLocalDateKey();
      setTodayKey((prev) => (prev === next ? prev : next));
    };
    const onVisibility = () => {
      if (document.visibilityState === 'visible') syncToday();
    };
    window.addEventListener('focus', syncToday);
    document.addEventListener('visibilitychange', onVisibility);
    const timer = window.setInterval(syncToday, 60_000);
    return () => {
      window.removeEventListener('focus', syncToday);
      document.removeEventListener('visibilitychange', onVisibility);
      window.clearInterval(timer);
    };
  }, []);

  // Global Ctrl+K / Cmd+K quick dictionary search
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setSearchInitialQuery('');
        setShowSearch((v) => !v);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const notify = useCallback((msg: string) => {
    setToast(msg);
  }, []);

  useEffect(() => {
    let prev: PwaOfflineStatus | null = null;
    const unsubStatus = subscribePwaStatus((next) => {
      setPwaStatus(next);
      if (prev === 'checking' && next === 'ready') {
        notify('离线缓存已就绪，添加到主屏幕后可彻底断网使用');
      }
      prev = next;
    });
    const unsubUpdate = subscribePwaUpdate((need) => {
      setPwaNeedRefresh(need);
    });
    const unsubInstall = subscribeInstallPrompt((can) => {
      setCanInstallPwa(can);
    });
    return () => {
      unsubStatus();
      unsubUpdate();
      unsubInstall();
    };
  }, [notify]);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(''), 2800);
    return () => window.clearTimeout(timer);
  }, [toast]);

  const reloadAll = useCallback(async () => {
    const data = await initDatabase();
    settingsRef.current = data.settings;
    setSettings(data.settings);
    setBooks(data.books);
    setWords(data.words);
    setDailyLogs(data.dailyLogs);
  }, []);

  useEffect(() => {
    void reloadAll().finally(() => setLoading(false));
    void requestPersistentStorage(true);
  }, [reloadAll]);

  // Sync speech voice & Bluetooth keep-alive runtime settings
  useEffect(() => {
    configureSpeechRuntime({
      voiceURI: settings.speechVoiceURI,
      bluetoothKeepAlive: settings.bluetoothKeepAlive,
      bluetoothPreRollMs: settings.bluetoothPreRollMs,
    });
  }, [
    settings.bluetoothKeepAlive,
    settings.bluetoothPreRollMs,
    settings.speechVoiceURI,
  ]);

  // Apply multi-theme palette + fontScale + theme-color meta
  useEffect(() => {
    const root = document.documentElement;
    root.setAttribute('data-font-scale', settings.fontScale || 'normal');

    const applyPalette = (palette: 'light' | 'dark' | 'sepia' | 'forest') => {
      if (palette === 'light') {
        root.removeAttribute('data-theme');
      } else {
        root.setAttribute('data-theme', palette);
      }
      const meta = document.getElementById('theme-color-meta') as HTMLMetaElement | null;
      if (meta) {
        meta.content = THEME_META_COLORS[palette];
      }
    };

    if (settings.theme === 'system') {
      const media = window.matchMedia('(prefers-color-scheme: dark)');
      const applySystem = () => applyPalette(media.matches ? 'dark' : 'light');
      applySystem();
      media.addEventListener('change', applySystem);
      return () => media.removeEventListener('change', applySystem);
    }

    applyPalette(settings.theme);
  }, [settings.fontScale, settings.theme]);

  const activeBook = useMemo(
    () => books.find((b) => b.id === settings.activeBookId) ?? books[0] ?? null,
    [books, settings.activeBookId]
  );

  const activeBookWords = useMemo(
    () => (activeBook ? words.filter((w) => w.bookId === activeBook.id) : []),
    [activeBook, words]
  );

  const todayLog = useMemo(
    () =>
      dailyLogs.find((l) => l.date === todayKey) ?? {
        date: todayKey,
        newLearned: 0,
        reviewed: 0,
        forgot: 0,
        fuzzy: 0,
        known: 0,
        studySeconds: 0,
      },
    [dailyLogs, todayKey]
  );

  const learnBadge = useMemo(() => {
    const unseen = activeBookWords.filter((w) => w.status === 'new').length;
    return Math.max(0, Math.min(unseen, settings.dailyNewLimit - todayLog.newLearned));
  }, [activeBookWords, settings.dailyNewLimit, todayLog.newLearned]);

  const reviewBadge = useMemo(() => {
    const due = words.filter((w) => isDueForReview(w, todayKey)).length;
    if (settings.dailyReviewLimit > 0) {
      return Math.max(0, Math.min(due, settings.dailyReviewLimit - todayLog.reviewed));
    }
    return due;
  }, [settings.dailyReviewLimit, todayKey, todayLog.reviewed, words]);

  const handleUpdateSettings = useCallback(
    async (patch: Partial<AppSettings>) => {
      const next = { ...settingsRef.current, ...patch };
      settingsRef.current = next;
      setSettings(next);
      try {
        await saveSettings(next);
      } catch {
        notify('本地设置保存失败，请检查设备存储空间');
      }
    },
    [notify]
  );

  const handleSelectBook = useCallback(
    async (bookId: string) => {
      await handleUpdateSettings({ activeBookId: bookId });
      const target = books.find((b) => b.id === bookId);
      if (target) notify(`已切换词书：${target.name}`);
    },
    [books, handleUpdateSettings, notify]
  );

  const handleCommitCard = useCallback(
    async (updatedCard: WordCard, logDelta: Partial<Omit<DailyLog, 'date'>>) => {
      try {
        await saveWord(updatedCard);
        setWords((prev) => prev.map((w) => (w.id === updatedCard.id ? updatedCard : w)));

        const hasDelta = Object.values(logDelta).some((v) => (v ?? 0) !== 0);
        if (hasDelta) {
          const updatedLog = await incrementDailyLog(todayKey, logDelta);
          setDailyLogs((prev) => {
            const exists = prev.some((l) => l.date === todayKey);
            return exists
              ? prev.map((l) => (l.date === todayKey ? updatedLog : l))
              : [...prev, updatedLog];
          });
        }
      } catch (err) {
        notify('本地数据保存失败，请检查设备存储空间');
        throw err;
      }
    },
    [notify, todayKey]
  );

  const handleCreateBook = useCallback(
    async (name: string): Promise<WordBook> => {
      const now = Date.now();
      const book: WordBook = {
        id: createId('book'),
        name,
        description: '',
        createdAt: now,
        updatedAt: now,
      };
      try {
        await saveBook(book);
        setBooks((prev) => [...prev, book]);
        await handleUpdateSettings({ activeBookId: book.id });
        notify(`已创建词书：${name}`);
        return book;
      } catch (err) {
        notify('创建词书失败，请检查本地存储空间');
        throw err;
      }
    },
    [handleUpdateSettings, notify]
  );

  const handleInstallBuiltInPack = useCallback(
    async (pack: BuiltInBookPack): Promise<WordBook | null> => {
      const now = Date.now();
      const bookId = createId('book');
      const book: WordBook = {
        id: bookId,
        name: pack.name,
        description: pack.description,
        createdAt: now,
        updatedAt: now,
      };
      const cards: WordCard[] = pack.items.map((item, idx) =>
        normalizeWordCard({
          id: createId('word'),
          bookId,
          word: item.word,
          pronunciations: item.pronunciations,
          meaning: item.meaning,
          englishMeaning: item.englishMeaning,
          examples: item.examples,
          wordForms: item.wordForms,
          collocations: item.collocations,
          derivatives: item.derivatives,
          synonyms: item.synonyms,
          status: 'new',
          intervalDays: 0,
          reps: 0,
          lapses: 0,
          nextReviewDate: null,
          learnedDate: null,
          lastReviewedAt: null,
          createdAt: now + idx,
        })
      );
      try {
        await saveBook(book);
        await saveWordsBulk(cards);
        setBooks((prev) => [...prev, book]);
        setWords((prev) => [...prev, ...cards]);
        await handleUpdateSettings({ activeBookId: bookId });
        notify(`已离线安装「${pack.name}」（共 ${cards.length} 词）`);
        return book;
      } catch {
        notify('安装词书失败，请检查本地存储空间');
        return null;
      }
    },
    [handleUpdateSettings, notify]
  );

  const handleResetBook = useCallback(
    async (bookId: string) => {
      try {
        await resetBookProgress(bookId);
        clearBookSessions(bookId);
        setWords((prev) =>
          prev.map((w) =>
            w.bookId === bookId
              ? {
                  ...w,
                  status: 'new',
                  intervalDays: 0,
                  reps: 0,
                  lapses: 0,
                  nextReviewDate: null,
                  learnedDate: null,
                  lastReviewedAt: null,
                }
              : w
          )
        );
        notify('已重置该词书进度');
      } catch {
        notify('重置进度失败，请重试');
      }
    },
    [notify]
  );

  const handleDeleteBook = useCallback(
    async (bookId: string) => {
      try {
        await deleteBook(bookId);
        clearBookSessions(bookId);
        const nextBooks = books.filter((b) => b.id !== bookId);
        setBooks(nextBooks);
        setWords((prev) => prev.filter((w) => w.bookId !== bookId));
        if (settingsRef.current.activeBookId === bookId) {
          await handleUpdateSettings({ activeBookId: nextBooks[0]?.id ?? null });
        }
        notify('已删除词书');
      } catch {
        notify('删除词书失败，请重试');
      }
    },
    [books, handleUpdateSettings, notify]
  );

  const handleAddWord = useCallback(
    async (bookId: string, entry: ParsedWordEntry) => {
      const card = normalizeWordCard({
        id: createId('word'),
        bookId,
        word: entry.word,
        phonetic: entry.phonetic,
        meaning: entry.meaning,
        example: entry.example,
        pronunciations: entry.pronunciations,
        englishMeaning: entry.englishMeaning,
        examples: entry.examples,
        wordForms: entry.wordForms,
        collocations: entry.collocations,
        derivatives: entry.derivatives,
        synonyms: entry.synonyms,
        status: 'new',
        intervalDays: 0,
        reps: 0,
        lapses: 0,
        nextReviewDate: null,
        learnedDate: null,
        lastReviewedAt: null,
        createdAt: Date.now(),
      });
      try {
        await saveWord(card);
        setWords((prev) => [...prev, card]);
        notify(`已添加单词：${entry.word}`);
      } catch {
        notify('添加单词失败，请检查本地存储空间');
      }
    },
    [notify]
  );

  const handleDeleteWord = useCallback(
    async (wordId: string) => {
      try {
        await deleteWord(wordId);
        setWords((prev) => prev.filter((w) => w.id !== wordId));
        notify('已删除单词');
      } catch {
        notify('删除单词失败，请重试');
      }
    },
    [notify]
  );

  const handleBulkDeleteWords = useCallback(
    async (wordIds: string[]) => {
      if (wordIds.length === 0) return;
      try {
        await deleteWordsBulk(wordIds);
        const idSet = new Set(wordIds);
        setWords((prev) => prev.filter((w) => !idSet.has(w.id)));
        notify(`已批量删除 ${wordIds.length} 个单词`);
      } catch {
        notify('批量删除失败，请重试');
      }
    },
    [notify]
  );

  const handleBulkMoveWords = useCallback(
    async (wordIds: string[], targetBookId: string) => {
      if (wordIds.length === 0) return;
      try {
        await moveWordsToBook(wordIds, targetBookId);
        const idSet = new Set(wordIds);
        setWords((prev) =>
          prev.map((w) => (idSet.has(w.id) ? { ...w, bookId: targetBookId } : w))
        );
        const target = books.find((b) => b.id === targetBookId);
        notify(`已移动 ${wordIds.length} 词到「${target?.name ?? '目标词书'}」`);
      } catch {
        notify('批量移动失败，请重试');
      }
    },
    [books, notify]
  );

  const handleBulkResetWords = useCallback(
    async (wordIds: string[]) => {
      if (wordIds.length === 0) return;
      try {
        await resetWordsProgressBulk(wordIds);
        const idSet = new Set(wordIds);
        setWords((prev) =>
          prev.map((w) =>
            idSet.has(w.id)
              ? {
                  ...w,
                  status: 'new',
                  intervalDays: 0,
                  reps: 0,
                  lapses: 0,
                  nextReviewDate: null,
                  learnedDate: null,
                  lastReviewedAt: null,
                }
              : w
          )
        );
        clearAllSessions();
        notify(`已重置 ${wordIds.length} 个单词为未学`);
      } catch {
        notify('批量重置失败，请重试');
      }
    },
    [notify]
  );

  const handleBulkStarWords = useCallback(
    async (wordIds: string[], starred: boolean) => {
      if (wordIds.length === 0) return;
      const idSet = new Set(wordIds);
      const updatedCards = words
        .filter((w) => idSet.has(w.id))
        .map((w) => normalizeWordCard({ ...w, starred }));
      try {
        await saveWordsBulk(updatedCards);
        setWords((prev) =>
          prev.map((w) => (idSet.has(w.id) ? { ...w, starred } : w))
        );
        notify(starred ? `已标星 ${wordIds.length} 个单词` : `已取消 ${wordIds.length} 个星标`);
      } catch {
        notify('批量更新星标失败');
      }
    },
    [notify, words]
  );

  const handleUpdateWord = useCallback(
    async (updated: WordCard) => {
      const normalized = normalizeWordCard(updated);
      try {
        await saveWord(normalized);
        setWords((prev) => prev.map((w) => (w.id === normalized.id ? normalized : w)));
      } catch (err) {
        notify('更新单词失败，请检查本地存储空间');
        throw err;
      }
    },
    [notify]
  );

  const handleRenameBook = useCallback(
    async (bookId: string, name: string) => {
      const target = books.find((b) => b.id === bookId);
      if (!target) return;
      const updated = { ...target, name, updatedAt: Date.now() };
      try {
        await saveBook(updated);
        setBooks((prev) => prev.map((b) => (b.id === bookId ? updated : b)));
        notify(`已重命名为：${name}`);
      } catch {
        notify('重命名失败，请重试');
      }
    },
    [books, notify]
  );

  const handleExportBookJson = useCallback(
    (bookId: string) => {
      const book = books.find((b) => b.id === bookId);
      if (!book) return;
      const list = words
        .filter((w) => w.bookId === bookId)
        .map((w) => ({
          word: w.word,
          pronunciations: w.pronunciations,
          meaning: w.meaning,
          englishMeaning: w.englishMeaning,
          examples: w.examples,
          wordForms: w.wordForms,
          collocations: w.collocations,
          derivatives: w.derivatives,
          synonyms: w.synonyms,
        }));
      downloadBlob(
        `${book.name}-${todayKey}.json`,
        JSON.stringify(list, null, 2),
        'application/json;charset=utf-8'
      );
      notify(`已导出词书 JSON「${book.name}」`);
    },
    [books, notify, todayKey, words]
  );

  const handleExportBookCsv = useCallback(
    (bookId: string) => {
      const book = books.find((b) => b.id === bookId);
      if (!book) return;
      const list = words.filter((w) => w.bookId === bookId);
      downloadBlob(
        `${book.name}-${todayKey}.csv`,
        exportWordsToCsv(list),
        'text/csv;charset=utf-8',
        true
      );
      notify(`已导出 Excel 表格 CSV「${book.name}」`);
    },
    [books, notify, todayKey, words]
  );

  const handleExportHardWordsCsv = useCallback(() => {
    const hard = words.filter(isHardWord);
    if (hard.length === 0) {
      notify('暂无星标或高频遗忘难词');
      return;
    }
    downloadBlob(
      `难词错题本-${todayKey}.csv`,
      exportWordsToCsv(hard),
      'text/csv;charset=utf-8',
      true
    );
    notify(`已导出难词错题本（共 ${hard.length} 词）`);
  }, [notify, todayKey, words]);

  const handleImportSubmit = useCallback(
    async (payload: ImportSubmitPayload) => {
      const now = Date.now();
      let targetBookId = payload.existingBookId;

      if (payload.targetMode === 'new') {
        const newBook: WordBook = {
          id: createId('book'),
          name: payload.newBookName,
          description: `导入于 ${todayKey}`,
          createdAt: now,
          updatedAt: now,
        };
        await saveBook(newBook);
        setBooks((prev) => [...prev, newBook]);
        targetBookId = newBook.id;
      }

      const existingInBook = new Map<string, WordCard>();
      for (const w of words) {
        if (w.bookId === targetBookId) {
          existingInBook.set(w.word.toLowerCase(), w);
        }
      }

      const toSave: WordCard[] = [];
      let addedCount = 0;
      let updatedCount = 0;
      let skippedCount = 0;

      payload.entries.forEach((entry, idx) => {
        const key = entry.word.toLowerCase();
        const existing = existingInBook.get(key);
        if (existing) {
          if (payload.duplicateStrategy === 'overwrite') {
            const updated = normalizeWordCard({
              ...existing,
              word: entry.word,
              phonetic: entry.phonetic || existing.phonetic,
              meaning: entry.meaning,
              example: entry.example || existing.example,
              pronunciations:
                entry.pronunciations.length > 0
                  ? entry.pronunciations
                  : existing.pronunciations,
              englishMeaning: entry.englishMeaning || existing.englishMeaning,
              examples: entry.examples.length > 0 ? entry.examples : existing.examples,
              wordForms: entry.wordForms.length > 0 ? entry.wordForms : existing.wordForms,
              collocations:
                entry.collocations.length > 0 ? entry.collocations : existing.collocations,
              derivatives:
                entry.derivatives.length > 0 ? entry.derivatives : existing.derivatives,
              synonyms: entry.synonyms.length > 0 ? entry.synonyms : existing.synonyms,
            });
            existingInBook.set(key, updated);
            toSave.push(updated);
            updatedCount++;
          } else {
            skippedCount++;
          }
          return;
        }

        const fresh = normalizeWordCard({
          id: createId('word'),
          bookId: targetBookId,
          word: entry.word,
          phonetic: entry.phonetic,
          meaning: entry.meaning,
          example: entry.example,
          pronunciations: entry.pronunciations,
          englishMeaning: entry.englishMeaning,
          examples: entry.examples,
          wordForms: entry.wordForms,
          collocations: entry.collocations,
          derivatives: entry.derivatives,
          synonyms: entry.synonyms,
          status: 'new',
          intervalDays: 0,
          reps: 0,
          lapses: 0,
          nextReviewDate: null,
          learnedDate: null,
          lastReviewedAt: null,
          createdAt: now + idx,
        });
        existingInBook.set(key, fresh);
        toSave.push(fresh);
        addedCount++;
      });

      await saveWordsBulk(toSave);
      await reloadAll();
      await handleUpdateSettings({ activeBookId: targetBookId });

      notify(
        `导入完成：新增 ${addedCount} 词` +
          (updatedCount > 0 ? `，更新 ${updatedCount} 词` : '') +
          (skippedCount > 0 ? `，跳过重复 ${skippedCount} 词` : '')
      );
    },
    [handleUpdateSettings, notify, reloadAll, todayKey, words]
  );

  const handleExportBackup = useCallback(async () => {
    try {
      const nextSettings: AppSettings = { ...settingsRef.current, lastBackupAt: Date.now() };
      await saveSettings(nextSettings);
      settingsRef.current = nextSettings;
      setSettings(nextSettings);
      const payload = await exportAllData();
      downloadBlob(
        `倍增词典备份-${todayKey}.json`,
        JSON.stringify(payload, null, 2),
        'application/json;charset=utf-8'
      );
      notify('已导出本地备份文件');
    } catch {
      notify('导出备份失败，请重试');
    }
  }, [notify, todayKey]);

  const handleCopyBackupJson = useCallback(async () => {
    try {
      const nextSettings: AppSettings = { ...settingsRef.current, lastBackupAt: Date.now() };
      await saveSettings(nextSettings);
      settingsRef.current = nextSettings;
      setSettings(nextSettings);
      const payload = await exportAllData();
      const text = JSON.stringify(payload);
      await navigator.clipboard.writeText(text);
      notify('完整备份 JSON 已复制到剪贴板');
    } catch {
      notify('复制失败，请使用「导出本地备份」按钮');
    }
  }, [notify]);

  const handleRestoreBackupPayload = useCallback(
    async (payload: BackupPayload) => {
      await importAllData(payload);
      clearAllSessions();
      await reloadAll();
      notify('备份恢复成功');
    },
    [notify, reloadAll]
  );

  const handleImportBackupText = useCallback(
    async (text: string) => {
      const parsed = JSON.parse(text) as unknown;
      if (!validateBackupPayload(parsed)) {
        throw new Error('备份格式不匹配，请使用从本应用导出的完整 JSON 备份。');
      }
      await handleRestoreBackupPayload(parsed);
    },
    [handleRestoreBackupPayload]
  );

  const handleImportBackup = useCallback(
    async (file: File) => {
      const text = await file.text();
      await handleImportBackupText(text);
    },
    [handleImportBackupText]
  );

  const openLookupWord = useCallback((wordText: string) => {
    setSearchInitialQuery(wordText);
    setShowSearch(true);
  }, []);

  const anyModalOpen = showImport || showSearch || showAudio || editingWord !== null;

  // Lock background page scroll while any modal overlay is open
  useEffect(() => {
    if (!anyModalOpen) return;
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      document.body.style.overflow = prevOverflow;
    };
  }, [anyModalOpen]);

  if (loading) {
    return (
      <div
        style={{
          minHeight: '100vh',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          color: 'var(--muted)',
          fontWeight: 600,
        }}
      >
        正在加载本地词库...
      </div>
    );
  }

  return (
    <>
      <Layout
        activeTab={activeTab}
        onChangeTab={(tab) => {
          if (tab !== 'review') setReviewInitialScope(undefined);
          setActiveTab(tab);
        }}
        learnBadge={learnBadge}
        reviewBadge={reviewBadge}
        activeBookName={activeBook?.name ?? ''}
        onOpenSearch={() => {
          setSearchInitialQuery('');
          setShowSearch(true);
        }}
        onOpenAudio={() => {
          setCustomAudioList(null);
          setShowAudio(true);
        }}
      >
      {activeTab === 'home' && (
        <DashboardView
          books={books}
          words={words}
          dailyLogs={dailyLogs}
          settings={settings}
          todayKey={todayKey}
          onSelectBook={(id) => void handleSelectBook(id)}
          onNavigate={(tab) => {
            setReviewInitialScope(undefined);
            setActiveTab(tab);
          }}
          onStartHardReview={() => {
            setReviewInitialScope('hard');
            setActiveTab('review');
          }}
          onOpenAudio={() => {
            setCustomAudioList(null);
            setShowAudio(true);
          }}
          onExportBackup={handleExportBackup}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'learn' && (
        <LearnView
          activeBook={activeBook}
          bookWords={activeBookWords}
          allWords={words}
          todayLog={todayLog}
          settings={settings}
          todayKey={todayKey}
          modalOpen={anyModalOpen}
          onCommitCard={handleCommitCard}
          onUndoCard={handleCommitCard}
          onUpdateWord={handleUpdateWord}
          onEditWord={(card) => setEditingWord(card)}
          onLookupWord={openLookupWord}
          onChangeStudyMode={(studyMode: StudyMode) =>
            void handleUpdateSettings({ studyMode })
          }
          onNotify={notify}
          onGoToReview={() => {
            setReviewInitialScope(undefined);
            setActiveTab('review');
          }}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'review' && (
        <ReviewView
          activeBook={activeBook}
          allWords={words}
          todayLog={todayLog}
          settings={settings}
          todayKey={todayKey}
          modalOpen={anyModalOpen}
          initialScope={reviewInitialScope}
          onCommitCard={handleCommitCard}
          onUndoCard={handleCommitCard}
          onUpdateWord={handleUpdateWord}
          onEditWord={(card) => setEditingWord(card)}
          onLookupWord={openLookupWord}
          onChangeStudyMode={(studyMode: StudyMode) =>
            void handleUpdateSettings({ studyMode })
          }
          onNotify={notify}
          onGoToLearn={() => setActiveTab('learn')}
        />
      )}

      {activeTab === 'books' && (
        <BooksView
          books={books}
          words={words}
          settings={settings}
          todayKey={todayKey}
          onSelectBook={(id) => void handleSelectBook(id)}
          onCreateBook={handleCreateBook}
          onInstallBuiltInPack={handleInstallBuiltInPack}
          onRenameBook={handleRenameBook}
          onExportBookJson={handleExportBookJson}
          onExportBookCsv={handleExportBookCsv}
          onExportHardWordsCsv={handleExportHardWordsCsv}
          onResetBook={handleResetBook}
          onDeleteBook={handleDeleteBook}
          onAddWord={handleAddWord}
          onUpdateWord={handleUpdateWord}
          onEditWord={(card) => setEditingWord(card)}
          onDeleteWord={handleDeleteWord}
          onBulkDeleteWords={handleBulkDeleteWords}
          onBulkMoveWords={handleBulkMoveWords}
          onBulkResetWords={handleBulkResetWords}
          onBulkStarWords={handleBulkStarWords}
          onPlayAudioList={(title, list) => {
            setCustomAudioList({ title, words: list });
            setShowAudio(true);
          }}
          onLookupWord={openLookupWord}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'settings' && (
        <SettingsView
          settings={settings}
          pwaStatus={pwaStatus}
          canInstallPwa={canInstallPwa}
          onUpdateSettings={handleUpdateSettings}
          onExportBackup={handleExportBackup}
          onCopyBackupJson={handleCopyBackupJson}
          onImportBackup={handleImportBackup}
          onImportBackupText={handleImportBackupText}
        />
      )}
      </Layout>

      {showImport && (
        <ImportModal
          books={books}
          words={words}
          defaultBookId={activeBook?.id ?? null}
          onClose={() => setShowImport(false)}
          onImport={handleImportSubmit}
          onRestoreBackupPayload={handleRestoreBackupPayload}
        />
      )}

      {showSearch && (
        <QuickSearchModal
          books={books}
          words={words}
          settings={settings}
          todayKey={todayKey}
          initialQuery={searchInitialQuery}
          onUpdateWord={handleUpdateWord}
          onEditWord={(card) => setEditingWord(card)}
          onNotify={notify}
          onClose={() => setShowSearch(false)}
        />
      )}

      {showAudio && (
        <AudioPlayerModal
          books={books}
          words={words}
          activeBookId={activeBook?.id ?? null}
          todayKey={todayKey}
          settings={settings}
          customPlaylist={customAudioList}
          onClose={() => {
            setShowAudio(false);
            setCustomAudioList(null);
          }}
        />
      )}

      {editingWord && (
        <WordEditModal
          card={editingWord}
          todayKey={todayKey}
          masteryThresholdDays={settings.masteryThresholdDays}
          onSave={async (updated) => {
            await handleUpdateWord(updated);
            if (updated.status !== editingWord.status) {
              clearAllSessions();
            }
            notify(`已更新词条：${updated.word}`);
          }}
          onClose={() => setEditingWord(null)}
        />
      )}

      {pwaNeedRefresh && (
        <div className="pwa-update-banner" role="status">
          <span>发现新版本，更新不影响本地词书与学习记录</span>
          <div className="row-wrap" style={{ gap: 6 }}>
            <button
              type="button"
              className="btn btn-sm btn-learn"
              onClick={() => applyPwaUpdate()}
            >
              立即更新
            </button>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() => setPwaNeedRefresh(false)}
            >
              稍后
            </button>
          </div>
        </div>
      )}

      {toast && <div className="toast">{toast}</div>}
    </>
  );
}

export default App;
