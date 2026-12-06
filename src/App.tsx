import { useCallback, useEffect, useMemo, useState } from 'react';
import { BooksView } from './components/BooksView';
import { DashboardView } from './components/DashboardView';
import { ImportModal, type ImportSubmitPayload } from './components/ImportModal';
import { Layout, type TabId } from './components/Layout';
import { LearnView } from './components/LearnView';
import { ReviewView } from './components/ReviewView';
import { SettingsView } from './components/SettingsView';
import type { ParsedWordEntry } from './core/parser';
import { isDueForReview } from './core/srs';
import {
  deleteBook,
  deleteWord,
  exportAllData,
  importAllData,
  incrementDailyLog,
  initDatabase,
  requestPersistentStorage,
  resetBookProgress,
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
  type DailyLog,
  type StudyMode,
  type WordBook,
  type WordCard,
} from './types/models';
import { getLocalDateKey } from './utils/date';
import {
  applyPwaUpdate,
  subscribePwaStatus,
  subscribePwaUpdate,
  type PwaOfflineStatus,
} from './utils/pwaStatus';

function createId(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

export function App() {
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState<TabId>('home');
  const [reviewInitialScope, setReviewInitialScope] = useState<'book' | 'all' | 'hard' | undefined>(
    undefined
  );
  const [showImport, setShowImport] = useState(false);
  const [toast, setToast] = useState('');
  const [pwaStatus, setPwaStatus] = useState<PwaOfflineStatus>('checking');
  const [pwaNeedRefresh, setPwaNeedRefresh] = useState(false);

  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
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
    return () => {
      unsubStatus();
      unsubUpdate();
    };
  }, [notify]);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(''), 2800);
    return () => window.clearTimeout(timer);
  }, [toast]);

  const reloadAll = useCallback(async () => {
    const data = await initDatabase();
    setSettings(data.settings);
    setBooks(data.books);
    setWords(data.words);
    setDailyLogs(data.dailyLogs);
  }, []);

  useEffect(() => {
    void reloadAll().finally(() => setLoading(false));
    void requestPersistentStorage(true);
  }, [reloadAll]);

  // Apply light/dark/system theme and sync theme-color meta
  useEffect(() => {
    const root = document.documentElement;
    const syncMetaColor = (isDark: boolean) => {
      const meta = document.getElementById('theme-color-meta') as HTMLMetaElement | null;
      if (meta) {
        meta.content = isDark ? '#141413' : '#F7F7F4';
      }
    };

    if (settings.theme === 'dark') {
      root.setAttribute('data-theme', 'dark');
      syncMetaColor(true);
    } else if (settings.theme === 'light') {
      root.removeAttribute('data-theme');
      syncMetaColor(false);
    } else {
      const media = window.matchMedia('(prefers-color-scheme: dark)');
      const applySystem = () => {
        if (media.matches) {
          root.setAttribute('data-theme', 'dark');
          syncMetaColor(true);
        } else {
          root.removeAttribute('data-theme');
          syncMetaColor(false);
        }
      };
      applySystem();
      media.addEventListener('change', applySystem);
      return () => media.removeEventListener('change', applySystem);
    }
  }, [settings.theme]);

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
      const next = { ...settings, ...patch };
      setSettings(next);
      try {
        await saveSettings(next);
      } catch {
        notify('本地设置保存失败，请检查设备存储空间');
      }
    },
    [notify, settings]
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

  const handleResetBook = useCallback(
    async (bookId: string) => {
      try {
        await resetBookProgress(bookId);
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
        const nextBooks = books.filter((b) => b.id !== bookId);
        setBooks(nextBooks);
        setWords((prev) => prev.filter((w) => w.bookId !== bookId));
        if (settings.activeBookId === bookId) {
          await handleUpdateSettings({ activeBookId: nextBooks[0]?.id ?? null });
        }
        notify('已删除词书');
      } catch {
        notify('删除词书失败，请重试');
      }
    },
    [books, handleUpdateSettings, notify, settings.activeBookId]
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

  const handleExportBook = useCallback(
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
      const json = JSON.stringify(list, null, 2);
      const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${book.name}-${todayKey}.json`;
      a.click();
      URL.revokeObjectURL(url);
      notify(`已导出词书「${book.name}」`);
    },
    [books, notify, todayKey, words]
  );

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
      const nextSettings: AppSettings = { ...settings, lastBackupAt: Date.now() };
      await saveSettings(nextSettings);
      setSettings(nextSettings);
      const payload = await exportAllData();
      const json = JSON.stringify(payload, null, 2);
      const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `倍增词典备份-${todayKey}.json`;
      a.click();
      URL.revokeObjectURL(url);
      notify('已导出本地备份文件');
    } catch {
      notify('导出备份失败，请重试');
    }
  }, [notify, settings, todayKey]);

  const handleImportBackup = useCallback(
    async (file: File) => {
      const text = await file.text();
      const parsed = JSON.parse(text) as unknown;
      if (!validateBackupPayload(parsed)) {
        throw new Error('备份文件格式不匹配，请选择从本应用导出的 JSON 备份。');
      }
      await importAllData(parsed);
      await reloadAll();
      notify('备份恢复成功');
    },
    [notify, reloadAll]
  );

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
    <Layout
      activeTab={activeTab}
      onChangeTab={(tab) => {
        if (tab !== 'review') setReviewInitialScope(undefined);
        setActiveTab(tab);
      }}
      learnBadge={learnBadge}
      reviewBadge={reviewBadge}
      activeBookName={activeBook?.name ?? ''}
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
          onExportBackup={handleExportBackup}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'learn' && (
        <LearnView
          activeBook={activeBook}
          bookWords={activeBookWords}
          todayLog={todayLog}
          settings={settings}
          todayKey={todayKey}
          modalOpen={showImport}
          onCommitCard={handleCommitCard}
          onUndoCard={handleCommitCard}
          onUpdateWord={handleUpdateWord}
          onChangeStudyMode={(studyMode: StudyMode) =>
            void handleUpdateSettings({ studyMode })
          }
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
          modalOpen={showImport}
          initialScope={reviewInitialScope}
          onCommitCard={handleCommitCard}
          onUndoCard={handleCommitCard}
          onUpdateWord={handleUpdateWord}
          onChangeStudyMode={(studyMode: StudyMode) =>
            void handleUpdateSettings({ studyMode })
          }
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
          onRenameBook={handleRenameBook}
          onExportBook={handleExportBook}
          onResetBook={handleResetBook}
          onDeleteBook={handleDeleteBook}
          onAddWord={handleAddWord}
          onUpdateWord={handleUpdateWord}
          onDeleteWord={handleDeleteWord}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'settings' && (
        <SettingsView
          settings={settings}
          pwaStatus={pwaStatus}
          onUpdateSettings={handleUpdateSettings}
          onExportBackup={handleExportBackup}
          onImportBackup={handleImportBackup}
        />
      )}

      {showImport && (
        <ImportModal
          books={books}
          defaultBookId={activeBook?.id ?? null}
          onClose={() => setShowImport(false)}
          onImport={handleImportSubmit}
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
    </Layout>
  );
}

export default App;
