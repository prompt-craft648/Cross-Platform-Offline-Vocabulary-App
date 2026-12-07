import { Fragment, useEffect, useMemo, useState } from 'react';
import {
  BookOpen,
  Check,
  ChevronDown,
  ChevronRight,
  Download,
  Edit3,
  Plus,
  RotateCcw,
  Search,
  Star,
  Trash2,
  Volume2,
} from 'lucide-react';
import {
  parseCollocationsString,
  parsePronunciationsString,
  parseRelatedWordsString,
  parseWordFormsString,
  type ParsedWordEntry,
} from '../core/parser';
import { isDueForReview, isHardWord } from '../core/srs';
import {
  normalizeWordCard,
  type AppSettings,
  type WordBook,
  type WordCard,
  type WordStatus,
} from '../types/models';
import { formatShortDate } from '../utils/date';
import { speakWord } from '../utils/speech';
import { WordDetails } from './WordDetails';

interface BooksViewProps {
  books: WordBook[];
  words: WordCard[];
  settings: AppSettings;
  todayKey: string;
  onSelectBook: (bookId: string) => void;
  onCreateBook: (name: string) => Promise<WordBook>;
  onRenameBook: (bookId: string, name: string) => Promise<void>;
  onExportBook: (bookId: string) => void;
  onResetBook: (bookId: string) => Promise<void>;
  onDeleteBook: (bookId: string) => Promise<void>;
  onAddWord: (bookId: string, entry: ParsedWordEntry) => Promise<void>;
  onUpdateWord: (card: WordCard) => Promise<void>;
  onDeleteWord: (wordId: string) => Promise<void>;
  onOpenImport: () => void;
}

const STATUS_LABELS: Record<WordStatus, string> = {
  new: '未学',
  learning: '初记',
  review: '复习中',
  mastered: '已掌握',
};

interface WordFormState {
  word: string;
  phonetic: string;
  meaning: string;
  englishMeaning: string;
  example: string;
  exampleZh: string;
  wordForms: string;
  collocations: string;
  derivatives: string;
  synonyms: string;
  note: string;
  starred: boolean;
}

const EMPTY_FORM: WordFormState = {
  word: '',
  phonetic: '',
  meaning: '',
  englishMeaning: '',
  example: '',
  exampleZh: '',
  wordForms: '',
  collocations: '',
  derivatives: '',
  synonyms: '',
  note: '',
  starred: false,
};

function cardToForm(w: WordCard): WordFormState {
  const phonetic =
    w.pronunciations.length > 0
      ? w.pronunciations
          .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
          .join('; ')
      : w.phonetic;
  const ex = w.examples[0] ?? (w.example ? { en: w.example, zh: '' } : null);
  return {
    word: w.word,
    phonetic,
    meaning: w.meaning,
    englishMeaning: w.englishMeaning,
    example: ex?.en ?? '',
    exampleZh: ex?.zh ?? '',
    wordForms: w.wordForms.map((wf) => `${wf.label}:${wf.form}`).join('; '),
    collocations: w.collocations
      .map((c) => (c.meaning ? `${c.phrase}=${c.meaning}` : c.phrase))
      .join('; '),
    derivatives: w.derivatives
      .map((d) => `${d.word}${d.pos ? ` (${d.pos})` : ''}${d.meaning ? ` ${d.meaning}` : ''}`)
      .join('; '),
    synonyms: w.synonyms
      .map((s) => `${s.word}${s.pos ? ` (${s.pos})` : ''}${s.meaning ? ` ${s.meaning}` : ''}`)
      .join('; '),
    note: w.note,
    starred: w.starred,
  };
}

export function BooksView({
  books,
  words,
  settings,
  todayKey,
  onSelectBook,
  onCreateBook,
  onRenameBook,
  onExportBook,
  onResetBook,
  onDeleteBook,
  onAddWord,
  onUpdateWord,
  onDeleteWord,
  onOpenImport,
}: BooksViewProps) {
  const [inspectBookId, setInspectBookId] = useState<string>(
    settings.activeBookId ?? books[0]?.id ?? ''
  );
  const [expandedWordId, setExpandedWordId] = useState<string | null>(null);
  const [editingWordId, setEditingWordId] = useState<string | null>(null);
  const [editForm, setEditForm] = useState<WordFormState>(EMPTY_FORM);

  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | WordStatus | 'starred'>('all');
  const [visibleCount, setVisibleCount] = useState(60);

  const [showAddWord, setShowAddWord] = useState(false);
  const [showMoreFields, setShowMoreFields] = useState(false);
  const [newWordForm, setNewWordForm] = useState<WordFormState>(EMPTY_FORM);
  const [newEmptyBookName, setNewEmptyBookName] = useState('');
  const [showCreateEmpty, setShowCreateEmpty] = useState(false);

  const selectedBook =
    books.find((b) => b.id === inspectBookId) ??
    books.find((b) => b.id === settings.activeBookId) ??
    books[0] ??
    null;

  useEffect(() => {
    setVisibleCount(60);
    setEditingWordId(null);
  }, [selectedBook?.id, statusFilter, searchQuery]);

  const bookStats = useMemo(() => {
    const map = new Map<
      string,
      { total: number; unseen: number; due: number; mastered: number }
    >();
    for (const b of books) {
      map.set(b.id, { total: 0, unseen: 0, due: 0, mastered: 0 });
    }
    for (const w of words) {
      const s = map.get(w.bookId);
      if (!s) continue;
      s.total++;
      if (w.status === 'new') s.unseen++;
      if (w.status === 'mastered') s.mastered++;
      if (isDueForReview(w, todayKey)) s.due++;
    }
    return map;
  }, [books, todayKey, words]);

  const filteredWords = useMemo(() => {
    if (!selectedBook) return [];
    const q = searchQuery.trim().toLowerCase();
    return words.filter((w) => {
      if (w.bookId !== selectedBook.id) return false;
      if (statusFilter === 'starred') {
        if (!isHardWord(w)) return false;
      } else if (statusFilter !== 'all' && w.status !== statusFilter) {
        return false;
      }
      if (!q) return true;
      return (
        w.word.toLowerCase().includes(q) ||
        w.meaning.toLowerCase().includes(q) ||
        w.englishMeaning.toLowerCase().includes(q) ||
        w.note.toLowerCase().includes(q)
      );
    });
  }, [searchQuery, selectedBook, statusFilter, words]);

  const displayedWords = filteredWords.slice(0, visibleCount);

  const handleAddSingleWord = async () => {
    if (!selectedBook) return;
    if (!newWordForm.word.trim() || !newWordForm.meaning.trim()) return;

    const pronunciations = newWordForm.phonetic.trim()
      ? parsePronunciationsString(newWordForm.phonetic)
      : [];
    const exampleEn = newWordForm.example.trim();
    const exampleZh = newWordForm.exampleZh.trim();
    const examples = exampleEn ? [{ en: exampleEn, zh: exampleZh }] : [];

    await onAddWord(selectedBook.id, {
      word: newWordForm.word.trim(),
      phonetic: pronunciations[0]?.phonetic ?? newWordForm.phonetic.trim(),
      meaning: newWordForm.meaning.trim(),
      example: exampleEn,
      pronunciations,
      englishMeaning: newWordForm.englishMeaning.trim(),
      examples,
      wordForms: newWordForm.wordForms.trim()
        ? parseWordFormsString(newWordForm.wordForms)
        : [],
      collocations: newWordForm.collocations.trim()
        ? parseCollocationsString(newWordForm.collocations)
        : [],
      derivatives: newWordForm.derivatives.trim()
        ? parseRelatedWordsString(newWordForm.derivatives)
        : [],
      synonyms: newWordForm.synonyms.trim()
        ? parseRelatedWordsString(newWordForm.synonyms)
        : [],
    });

    setNewWordForm(EMPTY_FORM);
    setShowAddWord(false);
  };

  const handleSaveEditWord = async (original: WordCard) => {
    if (!editForm.word.trim() || !editForm.meaning.trim()) return;
    const pronunciations = editForm.phonetic.trim()
      ? parsePronunciationsString(editForm.phonetic)
      : [];
    const exampleEn = editForm.example.trim();
    const exampleZh = editForm.exampleZh.trim();
    const restExamples = original.examples.slice(1);
    const examples = exampleEn
      ? [{ en: exampleEn, zh: exampleZh }, ...restExamples]
      : restExamples;

    const updated = normalizeWordCard({
      ...original,
      word: editForm.word.trim(),
      phonetic: pronunciations[0]?.phonetic ?? editForm.phonetic.trim(),
      meaning: editForm.meaning.trim(),
      englishMeaning: editForm.englishMeaning.trim(),
      example: exampleEn,
      examples,
      pronunciations,
      wordForms: editForm.wordForms.trim()
        ? parseWordFormsString(editForm.wordForms)
        : [],
      collocations: editForm.collocations.trim()
        ? parseCollocationsString(editForm.collocations)
        : [],
      derivatives: editForm.derivatives.trim()
        ? parseRelatedWordsString(editForm.derivatives)
        : [],
      synonyms: editForm.synonyms.trim()
        ? parseRelatedWordsString(editForm.synonyms)
        : [],
      note: editForm.note.trim(),
      starred: editForm.starred,
    });

    await onUpdateWord(updated);
    setEditingWordId(null);
  };

  const handleCreateEmptyBook = async () => {
    if (!newEmptyBookName.trim()) return;
    const created = await onCreateBook(newEmptyBookName.trim());
    setInspectBookId(created.id);
    setNewEmptyBookName('');
    setShowCreateEmpty(false);
  };

  const confirmDeleteWord = (w: WordCard) => {
    if (window.confirm(`确定删除单词「${w.word}」吗？`)) {
      void onDeleteWord(w.id);
    }
  };

  return (
    <div className="stack-lg">
      <header className="page-header">
        <div>
          <h1 className="page-title">词书管理</h1>
          <p className="page-subtitle">导入本地词库、切换当前学习词书或编辑单词条目</p>
        </div>

        <div className="row-wrap">
          <button
            type="button"
            className="btn btn-subtle"
            onClick={() => setShowCreateEmpty((v) => !v)}
          >
            <Plus size={16} />
            新建空白词书
          </button>
          <button type="button" className="btn btn-learn" onClick={onOpenImport}>
            <Plus size={16} />
            导入词书文件
          </button>
        </div>
      </header>

      {showCreateEmpty && (
        <div className="card row-wrap">
          <input
            className="input"
            style={{ flex: 1, minWidth: 200 }}
            placeholder="输入词书名称，如：考研生词本"
            value={newEmptyBookName}
            onChange={(e) => setNewEmptyBookName(e.target.value)}
          />
          <button
            type="button"
            className="btn btn-learn"
            onClick={() => void handleCreateEmptyBook()}
          >
            创建
          </button>
        </div>
      )}

      {books.length === 0 ? (
        <div className="card empty-state">
          <BookOpen size={40} color="var(--learn)" />
          <div style={{ fontSize: 18, fontWeight: 700 }}>暂无词书</div>
          <button type="button" className="btn btn-learn" onClick={onOpenImport}>
            导入第一本词书
          </button>
        </div>
      ) : (
        <>
          <section className="book-list">
            {books.map((book) => {
              const stats = bookStats.get(book.id) ?? {
                total: 0,
                unseen: 0,
                due: 0,
                mastered: 0,
              };
              const isActive = book.id === settings.activeBookId;
              const isInspecting = selectedBook?.id === book.id;
              const masteredPct =
                stats.total > 0 ? Math.round((stats.mastered / stats.total) * 100) : 0;
              const learningCount = Math.max(0, stats.total - stats.unseen - stats.mastered);
              const learningPct =
                stats.total > 0 ? Math.round((learningCount / stats.total) * 100) : 0;

              return (
                <article
                  key={book.id}
                  className={`card book-card stack-sm ${isActive ? 'active-book' : ''}`}
                >
                  <div className="row-between">
                    <div style={{ fontWeight: 800, fontSize: 16 }}>{book.name}</div>
                    {isActive && (
                      <span className="pill pill-learn">
                        <Check size={12} />
                        正在学习
                      </span>
                    )}
                  </div>

                  <div className="row-wrap" style={{ fontSize: 12, color: 'var(--muted)' }}>
                    <span>共 {stats.total} 词</span>
                    <span>·</span>
                    <span>未学 {stats.unseen}</span>
                    <span>·</span>
                    <span style={{ color: 'var(--review)', fontWeight: 600 }}>
                      待复习 {stats.due}
                    </span>
                    <span>·</span>
                    <span style={{ color: 'var(--ok)' }}>已掌握 {stats.mastered}</span>
                  </div>

                  <div className="book-progress-bar" aria-label={`词书掌握进度 ${masteredPct}%`}>
                    {masteredPct > 0 && (
                      <div className="book-progress-seg mastered" style={{ width: `${masteredPct}%` }} />
                    )}
                    {learningPct > 0 && (
                      <div className="book-progress-seg learning" style={{ width: `${learningPct}%` }} />
                    )}
                  </div>

                  <div className="row-wrap" style={{ marginTop: 4 }}>
                    {!isActive && (
                      <button
                        type="button"
                        className="btn btn-sm btn-learn"
                        onClick={() => {
                          onSelectBook(book.id);
                          setInspectBookId(book.id);
                        }}
                      >
                        设为当前词书
                      </button>
                    )}
                    <button
                      type="button"
                      className={`btn btn-sm ${isInspecting ? 'btn-review' : 'btn-subtle'}`}
                      onClick={() => setInspectBookId(book.id)}
                    >
                      查看词表
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-subtle"
                      onClick={() => {
                        const nextName = window.prompt('重命名词书：', book.name);
                        if (nextName && nextName.trim() && nextName.trim() !== book.name) {
                          void onRenameBook(book.id, nextName.trim());
                        }
                      }}
                      title="重命名词书"
                    >
                      <Edit3 size={14} />
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-subtle"
                      onClick={() => onExportBook(book.id)}
                      title="导出该词书 (.json)"
                    >
                      <Download size={14} />
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-subtle"
                      onClick={() => {
                        if (window.confirm(`确定重置「${book.name}」的学习进度吗？所有单词将恢复为未学状态。`)) {
                          void onResetBook(book.id);
                        }
                      }}
                      title="重置学习进度"
                    >
                      <RotateCcw size={14} />
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-danger"
                      onClick={() => {
                        if (window.confirm(`确定删除词书「${book.name}」及其所有单词吗？`)) {
                          void onDeleteBook(book.id);
                        }
                      }}
                      title="删除词书"
                    >
                      <Trash2 size={14} />
                    </button>
                  </div>
                </article>
              );
            })}
          </section>

          {selectedBook && (
            <section className="card stack-md">
              <div className="row-between" style={{ flexWrap: 'wrap' }}>
                <div>
                  <div style={{ fontWeight: 800, fontSize: 17 }}>
                    词表详情 · {selectedBook.name}
                  </div>
                  <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                    共匹配 {filteredWords.length} 个单词（点击任意单词可展开词典详情）
                  </div>
                </div>
                <button
                  type="button"
                  className="btn btn-sm btn-learn"
                  onClick={() => setShowAddWord((v) => !v)}
                >
                  <Plus size={14} />
                  手动加词
                </button>
              </div>

              {showAddWord && (
                <div
                  className="card stack-sm"
                  style={{ background: 'var(--surface-subtle)', padding: 14 }}
                >
                  <div className="form-grid-2">
                    <input
                      className="input"
                      placeholder="单词（必填）"
                      value={newWordForm.word}
                      onChange={(e) =>
                        setNewWordForm((f) => ({ ...f, word: e.target.value }))
                      }
                    />
                    <input
                      className="input"
                      placeholder="音标（支持多词性，如 n. /ˈrekɔːd/; v. /rɪˈkɔːd/）"
                      value={newWordForm.phonetic}
                      onChange={(e) =>
                        setNewWordForm((f) => ({ ...f, phonetic: e.target.value }))
                      }
                    />
                  </div>
                  <input
                    className="input"
                    placeholder="中文释义（必填）"
                    value={newWordForm.meaning}
                    onChange={(e) =>
                      setNewWordForm((f) => ({ ...f, meaning: e.target.value }))
                    }
                  />
                  <input
                    className="input"
                    placeholder="英英释义（可选）"
                    value={newWordForm.englishMeaning}
                    onChange={(e) =>
                      setNewWordForm((f) => ({ ...f, englishMeaning: e.target.value }))
                    }
                  />
                  <div className="form-grid-2">
                    <input
                      className="input"
                      placeholder="英文例句（可选）"
                      value={newWordForm.example}
                      onChange={(e) =>
                        setNewWordForm((f) => ({ ...f, example: e.target.value }))
                      }
                    />
                    <input
                      className="input"
                      placeholder="例句中文翻译（可选）"
                      value={newWordForm.exampleZh}
                      onChange={(e) =>
                        setNewWordForm((f) => ({ ...f, exampleZh: e.target.value }))
                      }
                    />
                  </div>

                  <button
                    type="button"
                    className="btn btn-sm btn-subtle"
                    style={{ alignSelf: 'flex-start' }}
                    onClick={() => setShowMoreFields((v) => !v)}
                  >
                    {showMoreFields ? '收起词形 / 搭配 / 派生 / 近义词' : '展开词形 / 搭配 / 派生 / 近义词'}
                  </button>

                  {showMoreFields && (
                    <div className="form-grid-2">
                      <input
                        className="input"
                        placeholder="词形变化（如 过去式:recorded; 复数:records）"
                        value={newWordForm.wordForms}
                        onChange={(e) =>
                          setNewWordForm((f) => ({ ...f, wordForms: e.target.value }))
                        }
                      />
                      <input
                        className="input"
                        placeholder="固定搭配（如 break a record=打破纪录）"
                        value={newWordForm.collocations}
                        onChange={(e) =>
                          setNewWordForm((f) => ({ ...f, collocations: e.target.value }))
                        }
                      />
                      <input
                        className="input"
                        placeholder="派生词（如 recorder (n.) 录音机）"
                        value={newWordForm.derivatives}
                        onChange={(e) =>
                          setNewWordForm((f) => ({ ...f, derivatives: e.target.value }))
                        }
                      />
                      <input
                        className="input"
                        placeholder="近义词（如 document (v.) 记录）"
                        value={newWordForm.synonyms}
                        onChange={(e) =>
                          setNewWordForm((f) => ({ ...f, synonyms: e.target.value }))
                        }
                      />
                    </div>
                  )}

                  <div className="row-wrap" style={{ justifyContent: 'flex-end' }}>
                    <button
                      type="button"
                      className="btn btn-sm btn-subtle"
                      onClick={() => setShowAddWord(false)}
                    >
                      取消
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-learn"
                      onClick={() => void handleAddSingleWord()}
                    >
                      保存单词
                    </button>
                  </div>
                </div>
              )}

              <div className="row-wrap">
                <div style={{ position: 'relative', flex: 1, minWidth: 200 }}>
                  <Search
                    size={15}
                    style={{
                      position: 'absolute',
                      left: 11,
                      top: '50%',
                      transform: 'translateY(-50%)',
                      color: 'var(--muted)',
                    }}
                  />
                  <input
                    className="input"
                    style={{ paddingLeft: 32 }}
                    placeholder="搜索单词、中英释义或笔记..."
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                  />
                </div>

                <div className="segmented" style={{ flexWrap: 'wrap' }}>
                  {(['all', 'starred', 'new', 'learning', 'review', 'mastered'] as const).map(
                    (st) => (
                      <button
                        key={st}
                        type="button"
                        className={statusFilter === st ? 'active' : ''}
                        onClick={() => setStatusFilter(st)}
                      >
                        {st === 'all'
                          ? '全部'
                          : st === 'starred'
                          ? '难词/星标'
                          : STATUS_LABELS[st]}
                      </button>
                    )
                  )}
                </div>
              </div>

              {/* Desktop / Tablet Table */}
              <div className="table-wrap desktop-word-table">
                <table className="preview-table">
                  <thead>
                    <tr>
                      <th>单词</th>
                      <th>释义</th>
                      <th>状态</th>
                      <th>下次复习</th>
                      <th>操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    {displayedWords.map((w) => {
                      const isExpanded = expandedWordId === w.id;
                      const isEditing = editingWordId === w.id;
                      return (
                        <Fragment key={w.id}>
                          <tr
                            className="clickable-row"
                            onClick={() =>
                              setExpandedWordId((cur) => (cur === w.id ? null : w.id))
                            }
                          >
                            <td>
                              <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                                {isExpanded ? (
                                  <ChevronDown size={14} color="var(--muted)" />
                                ) : (
                                  <ChevronRight size={14} color="var(--muted)" />
                                )}
                                <span style={{ fontWeight: 700 }}>{w.word}</span>
                                {w.starred && (
                                  <Star size={12} color="#d97706" fill="#d97706" />
                                )}
                              </div>
                              {w.pronunciations.length > 0 ? (
                                <div style={{ fontSize: 11, color: 'var(--muted)', paddingLeft: 20 }}>
                                  {w.pronunciations
                                    .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
                                    .join(' / ')}
                                </div>
                              ) : (
                                w.phonetic && (
                                  <div style={{ fontSize: 11, color: 'var(--muted)', paddingLeft: 20 }}>
                                    {w.phonetic}
                                  </div>
                                )
                              )}
                            </td>
                            <td>
                              <div>{w.meaning}</div>
                              {w.englishMeaning && (
                                <div style={{ fontSize: 11, color: 'var(--muted)', marginTop: 2 }}>
                                  {w.englishMeaning}
                                </div>
                              )}
                            </td>
                            <td>
                              <span
                                className={`pill ${
                                  w.status === 'new'
                                    ? ''
                                    : w.status === 'mastered'
                                    ? 'pill-ok'
                                    : 'pill-review'
                                }`}
                              >
                                {STATUS_LABELS[w.status]}
                                {w.intervalDays > 0 ? ` · ${w.intervalDays}天` : ''}
                              </span>
                            </td>
                            <td style={{ fontSize: 12, color: 'var(--muted)' }}>
                              {w.nextReviewDate
                                ? formatShortDate(w.nextReviewDate, todayKey)
                                : '-'}
                            </td>
                            <td>
                              <div
                                className="row-wrap"
                                style={{ gap: 6 }}
                                onClick={(e) => e.stopPropagation()}
                              >
                                <button
                                  type="button"
                                  className="btn btn-sm btn-subtle"
                                  onClick={() =>
                                    speakWord(
                                      w.pronunciations[0]?.speakText || w.word,
                                      settings.speechLang,
                                      settings.speechRate
                                    )
                                  }
                                  title="发音"
                                >
                                  <Volume2 size={14} />
                                </button>
                                <button
                                  type="button"
                                  className="btn btn-sm btn-subtle"
                                  onClick={() =>
                                    void onUpdateWord({ ...w, starred: !w.starred })
                                  }
                                  title={w.starred ? '取消星标' : '星标难词'}
                                >
                                  <Star
                                    size={14}
                                    color={w.starred ? '#d97706' : 'currentColor'}
                                    fill={w.starred ? '#d97706' : 'none'}
                                  />
                                </button>
                                <button
                                  type="button"
                                  className="btn btn-sm btn-subtle"
                                  onClick={() => {
                                    if (isEditing) {
                                      setEditingWordId(null);
                                    } else {
                                      setEditForm(cardToForm(w));
                                      setEditingWordId(w.id);
                                      setExpandedWordId(w.id);
                                    }
                                  }}
                                  title="编辑单词"
                                >
                                  <Edit3 size={14} />
                                </button>
                                <button
                                  type="button"
                                  className="btn btn-sm btn-danger"
                                  onClick={() => confirmDeleteWord(w)}
                                  title="删除单词"
                                >
                                  <Trash2 size={14} />
                                </button>
                              </div>
                            </td>
                          </tr>
                          {(isExpanded || isEditing) && (
                            <tr className="expanded-detail-row">
                              <td colSpan={5} style={{ padding: 16 }}>
                                {isEditing ? (
                                  <EditWordInlineForm
                                    form={editForm}
                                    onChange={setEditForm}
                                    onCancel={() => setEditingWordId(null)}
                                    onSave={() => void handleSaveEditWord(w)}
                                  />
                                ) : (
                                  <div className="reveal-box" style={{ borderTop: 'none', paddingTop: 0 }}>
                                    <WordDetails
                                      card={w}
                                      speechLang={settings.speechLang}
                                      speechRate={settings.speechRate}
                                      showChineseFirst={settings.showChineseFirst}
                                    />
                                  </div>
                                )}
                              </td>
                            </tr>
                          )}
                        </Fragment>
                      );
                    })}
                    {filteredWords.length === 0 && (
                      <tr>
                        <td colSpan={5} style={{ textAlign: 'center', color: 'var(--muted)', padding: 24 }}>
                          没有匹配的单词
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>

              {/* Mobile Card List */}
              <div className="mobile-word-list">
                {displayedWords.map((w) => {
                  const isExpanded = expandedWordId === w.id;
                  const isEditing = editingWordId === w.id;
                  return (
                    <div key={w.id} className="mobile-word-item">
                      <div
                        className="mobile-word-head"
                        onClick={() =>
                          setExpandedWordId((cur) => (cur === w.id ? null : w.id))
                        }
                      >
                        <div style={{ minWidth: 0, flex: 1 }}>
                          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                            <strong style={{ fontSize: 16 }}>{w.word}</strong>
                            {w.starred && <Star size={13} color="#d97706" fill="#d97706" />}
                            <span
                              className={`pill ${
                                w.status === 'new'
                                  ? ''
                                  : w.status === 'mastered'
                                  ? 'pill-ok'
                                  : 'pill-review'
                              }`}
                            >
                              {STATUS_LABELS[w.status]}
                              {w.intervalDays > 0 ? ` · ${w.intervalDays}天` : ''}
                            </span>
                          </div>
                          {(w.pronunciations.length > 0 || w.phonetic) && (
                            <div style={{ fontSize: 12, color: 'var(--muted)', marginTop: 2 }}>
                              {w.pronunciations.length > 0
                                ? w.pronunciations
                                    .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
                                    .join(' / ')
                                : w.phonetic}
                            </div>
                          )}
                          <div style={{ fontSize: 14, marginTop: 4 }}>{w.meaning}</div>
                        </div>
                        {isExpanded ? (
                          <ChevronDown size={16} color="var(--muted)" />
                        ) : (
                          <ChevronRight size={16} color="var(--muted)" />
                        )}
                      </div>

                      <div className="row-between" style={{ marginTop: 8 }}>
                        <span style={{ fontSize: 11, color: 'var(--muted)' }}>
                          {w.nextReviewDate
                            ? `下次复习：${formatShortDate(w.nextReviewDate, todayKey)}`
                            : '尚未开始复习'}
                        </span>
                        <div className="row-wrap" style={{ gap: 6 }}>
                          <button
                            type="button"
                            className="btn btn-sm btn-subtle"
                            onClick={() =>
                              speakWord(
                                w.pronunciations[0]?.speakText || w.word,
                                settings.speechLang,
                                settings.speechRate
                              )
                            }
                            aria-label="发音"
                          >
                            <Volume2 size={14} />
                          </button>
                          <button
                            type="button"
                            className="btn btn-sm btn-subtle"
                            onClick={() =>
                              void onUpdateWord({ ...w, starred: !w.starred })
                            }
                            aria-label="星标难词"
                          >
                            <Star
                              size={14}
                              color={w.starred ? '#d97706' : 'currentColor'}
                              fill={w.starred ? '#d97706' : 'none'}
                            />
                          </button>
                          <button
                            type="button"
                            className="btn btn-sm btn-subtle"
                            onClick={() => {
                              if (isEditing) {
                                setEditingWordId(null);
                              } else {
                                setEditForm(cardToForm(w));
                                setEditingWordId(w.id);
                                setExpandedWordId(w.id);
                              }
                            }}
                            aria-label="编辑"
                          >
                            <Edit3 size={14} />
                          </button>
                          <button
                            type="button"
                            className="btn btn-sm btn-danger"
                            onClick={() => confirmDeleteWord(w)}
                            aria-label="删除"
                          >
                            <Trash2 size={14} />
                          </button>
                        </div>
                      </div>

                      {(isExpanded || isEditing) && (
                        <div style={{ marginTop: 12, paddingTop: 12, borderTop: '1px dashed var(--border)' }}>
                          {isEditing ? (
                            <EditWordInlineForm
                              form={editForm}
                              onChange={setEditForm}
                              onCancel={() => setEditingWordId(null)}
                              onSave={() => void handleSaveEditWord(w)}
                            />
                          ) : (
                            <div className="reveal-box" style={{ borderTop: 'none', paddingTop: 0 }}>
                              <WordDetails
                                card={w}
                                speechLang={settings.speechLang}
                                speechRate={settings.speechRate}
                                showChineseFirst={settings.showChineseFirst}
                              />
                            </div>
                          )}
                        </div>
                      )}
                    </div>
                  );
                })}
                {filteredWords.length === 0 && (
                  <div style={{ textAlign: 'center', color: 'var(--muted)', padding: 24 }}>
                    没有匹配的单词
                  </div>
                )}
              </div>

              {filteredWords.length > visibleCount && (
                <div style={{ display: 'flex', justifyContent: 'center' }}>
                  <button
                    type="button"
                    className="btn btn-sm btn-subtle"
                    onClick={() => setVisibleCount((c) => c + 60)}
                  >
                    加载更多（已显示 {displayedWords.length} / {filteredWords.length}）
                  </button>
                </div>
              )}
            </section>
          )}
        </>
      )}
    </div>
  );
}

function EditWordInlineForm({
  form,
  onChange,
  onCancel,
  onSave,
}: {
  form: WordFormState;
  onChange: (next: WordFormState) => void;
  onCancel: () => void;
  onSave: () => void;
}) {
  return (
    <div className="stack-sm">
      <div style={{ fontWeight: 700, fontSize: 13 }}>编辑词条（保留原有复习进度）</div>
      <div className="form-grid-2">
        <input
          className="input"
          placeholder="单词"
          value={form.word}
          onChange={(e) => onChange({ ...form, word: e.target.value })}
        />
        <input
          className="input"
          placeholder="音标（支持多词性）"
          value={form.phonetic}
          onChange={(e) => onChange({ ...form, phonetic: e.target.value })}
        />
      </div>
      <input
        className="input"
        placeholder="中文释义"
        value={form.meaning}
        onChange={(e) => onChange({ ...form, meaning: e.target.value })}
      />
      <input
        className="input"
        placeholder="英英释义"
        value={form.englishMeaning}
        onChange={(e) => onChange({ ...form, englishMeaning: e.target.value })}
      />
      <div className="form-grid-2">
        <input
          className="input"
          placeholder="英文例句"
          value={form.example}
          onChange={(e) => onChange({ ...form, example: e.target.value })}
        />
        <input
          className="input"
          placeholder="例句翻译"
          value={form.exampleZh}
          onChange={(e) => onChange({ ...form, exampleZh: e.target.value })}
        />
      </div>
      <div className="form-grid-2">
        <input
          className="input"
          placeholder="词形变化（如 过去式:recorded）"
          value={form.wordForms}
          onChange={(e) => onChange({ ...form, wordForms: e.target.value })}
        />
        <input
          className="input"
          placeholder="固定搭配（如 break a record=打破纪录）"
          value={form.collocations}
          onChange={(e) => onChange({ ...form, collocations: e.target.value })}
        />
        <input
          className="input"
          placeholder="派生词"
          value={form.derivatives}
          onChange={(e) => onChange({ ...form, derivatives: e.target.value })}
        />
        <input
          className="input"
          placeholder="近义词"
          value={form.synonyms}
          onChange={(e) => onChange({ ...form, synonyms: e.target.value })}
        />
      </div>
      <textarea
        className="textarea"
        style={{ minHeight: 64 }}
        placeholder="个人助记笔记"
        value={form.note}
        onChange={(e) => onChange({ ...form, note: e.target.value })}
      />
      <div className="row-between">
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
          <input
            type="checkbox"
            checked={form.starred}
            onChange={(e) => onChange({ ...form, starred: e.target.checked })}
          />
          标为星标难词
        </label>
        <div className="row-wrap">
          <button type="button" className="btn btn-sm btn-subtle" onClick={onCancel}>
            取消
          </button>
          <button type="button" className="btn btn-sm btn-learn" onClick={onSave}>
            保存修改
          </button>
        </div>
      </div>
    </div>
  );
}
