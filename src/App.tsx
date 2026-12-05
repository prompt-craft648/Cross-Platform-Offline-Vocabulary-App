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
  type WordBook,
  type WordCard,
} from './types/models';
import { getLocalDateKey } from './utils/date';
import { subscribePwaStatus, type PwaOfflineStatus } from './utils/pwaStatus';

function createId(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

export function App() {
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState<TabId>('home');
  const [showImport, setShowImport] = useState(false);
  const [toast, setToast] = useState('');
  const [pwaStatus, setPwaStatus] = useState<PwaOfflineStatus>('checking');

  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
  const [books, setBooks] = useState<WordBook[]>([]);
  const [words, setWords] = useState<WordCard[]>([]);
  const [dailyLogs, setDailyLogs] = useState<DailyLog[]>([]);

  const todayKey = getLocalDateKey();

  const notify = useCallback((msg: string) => {
    setToast(msg);
  }, []);

  useEffect(() => {
    let prev: PwaOfflineStatus | null = null;
    return subscribePwaStatus((next) => {
      setPwaStatus(next);
      if (prev === 'checking' && next === 'ready') {
        notify('离线缓存已就绪，添加到主屏幕后可彻底断网使用');
      }
      prev = next;
    });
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
  }, [reloadAll]);

  // Apply light/dark/system theme
  useEffect(() => {
    const root = document.documentElement;
    if (settings.theme === 'dark') {
      root.setAttribute('data-theme', 'dark');
    } else if (settings.theme === 'light') {
      root.removeAttribute('data-theme');
    } else {
      const media = window.matchMedia('(prefers-color-scheme: dark)');
      const applySystem = () => {
        if (media.matches) root.setAttribute('data-theme', 'dark');
        else root.removeAttribute('data-theme');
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

  const reviewBadge = useMemo(
    () => words.filter((w) => isDueForReview(w, todayKey)).length,
    [todayKey, words]
  );

  const handleUpdateSettings = useCallback(
    async (patch: Partial<AppSettings>) => {
      const next = { ...settings, ...patch };
      setSettings(next);
      await saveSettings(next);
    },
    [settings]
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
    },
    [todayKey]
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
      await saveBook(book);
      setBooks((prev) => [...prev, book]);
      await handleUpdateSettings({ activeBookId: book.id });
      notify(`已创建词书：${name}`);
      return book;
    },
    [handleUpdateSettings, notify]
  );

  const handleResetBook = useCallback(
    async (bookId: string) => {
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
    },
    [notify]
  );

  const handleDeleteBook = useCallback(
    async (bookId: string) => {
      await deleteBook(bookId);
      const nextBooks = books.filter((b) => b.id !== bookId);
      setBooks(nextBooks);
      setWords((prev) => prev.filter((w) => w.bookId !== bookId));
      if (settings.activeBookId === bookId) {
        await handleUpdateSettings({ activeBookId: nextBooks[0]?.id ?? null });
      }
      notify('已删除词书');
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
      await saveWord(card);
      setWords((prev) => [...prev, card]);
      notify(`已添加单词：${entry.word}`);
    },
    [notify]
  );

  const handleDeleteWord = useCallback(
    async (wordId: string) => {
      await deleteWord(wordId);
      setWords((prev) => prev.filter((w) => w.id !== wordId));
      notify('已删除单词');
    },
    [notify]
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
  }, [notify, todayKey]);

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
      onChangeTab={setActiveTab}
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
          onNavigate={setActiveTab}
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
          onGoToReview={() => setActiveTab('review')}
          onOpenImport={() => setShowImport(true)}
        />
      )}

      {activeTab === 'review' && (
        <ReviewView
          activeBook={activeBook}
          allWords={words}
          settings={settings}
          todayKey={todayKey}
          modalOpen={showImport}
          onCommitCard={handleCommitCard}
          onUndoCard={handleCommitCard}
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
          onResetBook={handleResetBook}
          onDeleteBook={handleDeleteBook}
          onAddWord={handleAddWord}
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

      {toast && <div className="toast">{toast}</div>}
    </Layout>
  );
}

export default App;
