import { Fragment, useMemo, useState } from 'react';
import {
  BookOpen,
  Check,
  ChevronDown,
  ChevronRight,
  Plus,
  RotateCcw,
  Search,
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
import { isDueForReview } from '../core/srs';
import type { AppSettings, WordBook, WordCard, WordStatus } from '../types/models';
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
  onResetBook: (bookId: string) => Promise<void>;
  onDeleteBook: (bookId: string) => Promise<void>;
  onAddWord: (bookId: string, entry: ParsedWordEntry) => Promise<void>;
  onDeleteWord: (wordId: string) => Promise<void>;
  onOpenImport: () => void;
}

const STATUS_LABELS: Record<WordStatus, string> = {
  new: '未学',
  learning: '初记',
  review: '复习中',
  mastered: '已掌握',
};

export function BooksView({
  books,
  words,
  settings,
  todayKey,
  onSelectBook,
  onCreateBook,
  onResetBook,
  onDeleteBook,
  onAddWord,
  onDeleteWord,
  onOpenImport,
}: BooksViewProps) {
  const [inspectBookId, setInspectBookId] = useState<string>(
    settings.activeBookId ?? books[0]?.id ?? ''
  );
  const [expandedWordId, setExpandedWordId] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | WordStatus>('all');
  const [showAddWord, setShowAddWord] = useState(false);
  const [showMoreFields, setShowMoreFields] = useState(false);
  const [newWordForm, setNewWordForm] = useState({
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
  });
  const [newEmptyBookName, setNewEmptyBookName] = useState('');
  const [showCreateEmpty, setShowCreateEmpty] = useState(false);

  const selectedBook =
    books.find((b) => b.id === inspectBookId) ??
    books.find((b) => b.id === settings.activeBookId) ??
    books[0] ??
    null;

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
      if (statusFilter !== 'all' && w.status !== statusFilter) return false;
      if (!q) return true;
      return (
        w.word.toLowerCase().includes(q) ||
        w.meaning.toLowerCase().includes(q) ||
        w.englishMeaning.toLowerCase().includes(q)
      );
    });
  }, [searchQuery, selectedBook, statusFilter, words]);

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

    setNewWordForm({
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
    });
    setShowAddWord(false);
  };

  const handleCreateEmptyBook = async () => {
    if (!newEmptyBookName.trim()) return;
    const created = await onCreateBook(newEmptyBookName.trim());
    setInspectBookId(created.id);
    setNewEmptyBookName('');
    setShowCreateEmpty(false);
  };

  return (
    <div className="stack-lg">
      <header className="page-header">
        <div>
          <h1 className="page-title">词书管理</h1>
          <p className="page-subtitle">导入本地词库、切换当前学习词书或管理单词条目</p>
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

                  <div className="row-wrap" style={{ marginTop: 4 }}>
                    {!isActive && (
                      <button
                        type="button"
                        className="btn btn-sm btn-learn"
                        onClick={() => onSelectBook(book.id)}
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
                        if (window.confirm(`确定重置「${book.name}」的学习进度吗？所有单词将恢复为未学状态。`)) {
                          void onResetBook(book.id);
                        }
                      }}
                      title="重置学习进度"
                    >
                      <RotateCcw size={14} />
                      重置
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
              <div className="row-between">
                <div>
                  <div style={{ fontWeight: 800, fontSize: 17 }}>
                    词表详情 · {selectedBook.name}
                  </div>
                  <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                    显示 {filteredWords.length} 个单词（点击任意单词行可展开完整词典详情）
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
                    placeholder="搜索单词、中文或英英释义..."
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                  />
                </div>

                <div className="segmented">
                  {(['all', 'new', 'learning', 'review', 'mastered'] as const).map(
                    (st) => (
                      <button
                        key={st}
                        type="button"
                        className={statusFilter === st ? 'active' : ''}
                        onClick={() => setStatusFilter(st)}
                      >
                        {st === 'all' ? '全部' : STATUS_LABELS[st]}
                      </button>
                    )
                  )}
                </div>
              </div>

              <div className="table-wrap">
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
                    {filteredWords.slice(0, 120).map((w) => {
                      const isExpanded = expandedWordId === w.id;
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
                                  className="btn btn-sm btn-danger"
                                  onClick={() => void onDeleteWord(w.id)}
                                  title="删除单词"
                                >
                                  <Trash2 size={14} />
                                </button>
                              </div>
                            </td>
                          </tr>
                          {isExpanded && (
                            <tr className="expanded-detail-row">
                              <td colSpan={5} style={{ padding: 16 }}>
                                <WordDetails
                                  card={w}
                                  speechLang={settings.speechLang}
                                  speechRate={settings.speechRate}
                                  showChineseFirst={settings.showChineseFirst}
                                />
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
              {filteredWords.length > 120 && (
                <div style={{ fontSize: 12, color: 'var(--muted)', textAlign: 'center' }}>
                  当前仅展示前 120 条，请使用搜索框快速定位目标单词。
                </div>
              )}
            </section>
          )}
        </>
      )}
    </div>
  );
}
