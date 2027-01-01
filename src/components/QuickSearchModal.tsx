import { useEffect, useMemo, useRef, useState } from 'react';
import {
  CalendarPlus,
  Edit3,
  Search,
  Star,
  Volume2,
  X,
} from 'lucide-react';
import { isDueForReview } from '../core/srs';
import type { AppSettings, WordBook, WordCard } from '../types/models';
import { formatShortDate } from '../utils/date';
import { speakWord } from '../utils/speech';
import { PronunciationRow, WordDetails } from './WordDetails';

interface QuickSearchModalProps {
  books: WordBook[];
  words: WordCard[];
  settings: AppSettings;
  todayKey: string;
  initialQuery?: string;
  onUpdateWord: (updated: WordCard) => Promise<void>;
  onEditWord: (card: WordCard) => void;
  onNotify?: (msg: string) => void;
  onClose: () => void;
}

const STATUS_LABEL: Record<WordCard['status'], string> = {
  new: '未学',
  learning: '初记',
  review: '复习中',
  mastered: '已掌握',
};

export function QuickSearchModal({
  books,
  words,
  settings,
  todayKey,
  initialQuery = '',
  onUpdateWord,
  onEditWord,
  onNotify,
  onClose,
}: QuickSearchModalProps) {
  const [query, setQuery] = useState(initialQuery);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  const bookMap = useMemo(
    () => new Map(books.map((b) => [b.id, b.name])),
    [books]
  );

  const libraryWordSet = useMemo(
    () => new Set(words.map((w) => w.word.toLowerCase())),
    [words]
  );

  useEffect(() => {
    setQuery(initialQuery);
  }, [initialQuery]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      inputRef.current?.focus();
    }, 30);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('keydown', onKey);
    };
  }, [onClose]);

  const matches = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) {
      return words.slice(0, 20);
    }
    const exact: WordCard[] = [];
    const prefix: WordCard[] = [];
    const contains: WordCard[] = [];

    for (const w of words) {
      const wl = w.word.toLowerCase();
      if (wl === q) {
        exact.push(w);
      } else if (wl.startsWith(q)) {
        prefix.push(w);
      } else if (
        wl.includes(q) ||
        w.meaning.toLowerCase().includes(q) ||
        w.englishMeaning.toLowerCase().includes(q) ||
        w.note.toLowerCase().includes(q) ||
        w.collocations.some(
          (c) => c.phrase.toLowerCase().includes(q) || c.meaning.toLowerCase().includes(q)
        ) ||
        w.derivatives.some((d) => d.word.toLowerCase().includes(q)) ||
        w.synonyms.some((s) => s.word.toLowerCase().includes(q))
      ) {
        contains.push(w);
      }
    }
    return [...exact, ...prefix, ...contains].slice(0, 40);
  }, [query, words]);

  const selectedCard = useMemo(() => {
    if (selectedId) {
      const found = matches.find((m) => m.id === selectedId);
      if (found) return found;
    }
    return matches[0] ?? null;
  }, [matches, selectedId]);

  const scheduleReviewToday = async (card: WordCard) => {
    if (isDueForReview(card, todayKey)) {
      onNotify?.(`「${card.word}」已在今日复习队列中`);
      return;
    }
    await onUpdateWord({
      ...card,
      status: card.status === 'new' ? 'learning' : card.status,
      intervalDays: Math.max(1, card.intervalDays),
      learnedDate: card.learnedDate ?? todayKey,
      nextReviewDate: todayKey,
    });
    onNotify?.(`已将「${card.word}」加入今日复习队列`);
  };

  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="全局离线查词"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="modal-panel quick-search-panel">
        <div className="quick-search-bar">
          <Search size={18} color="var(--muted)" />
          <input
            ref={inputRef}
            className="quick-search-input"
            placeholder="搜索全部词书中的单词、中英释义、搭配、派生词或笔记..."
            value={query}
            onChange={(e) => {
              setQuery(e.target.value);
              setSelectedId(null);
            }}
          />
          {query && (
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() => setQuery('')}
            >
              清空
            </button>
          )}
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={onClose}
            aria-label="关闭搜索"
          >
            <X size={16} />
          </button>
        </div>

        <div className="quick-search-body">
          <div className="quick-search-list">
            {matches.length === 0 ? (
              <div style={{ padding: 24, textAlign: 'center', color: 'var(--muted)', fontSize: 13 }}>
                本地词库中未找到「{query}」
              </div>
            ) : (
              matches.map((w) => {
                const isSelected = selectedCard?.id === w.id;
                return (
                  <button
                    key={w.id}
                    type="button"
                    className={`quick-search-item ${isSelected ? 'active' : ''}`}
                    onClick={() => setSelectedId(w.id)}
                  >
                    <div className="row-between" style={{ width: '100%' }}>
                      <strong style={{ fontSize: 15 }}>{w.word}</strong>
                      <span className="pill" style={{ fontSize: 10 }}>
                        {STATUS_LABEL[w.status]}
                      </span>
                    </div>
                    <div className="quick-search-meaning">{w.meaning}</div>
                    <div style={{ fontSize: 11, color: 'var(--muted)' }}>
                      {bookMap.get(w.bookId) ?? '词书'}
                    </div>
                  </button>
                );
              })
            )}
          </div>

          <div className="quick-search-detail">
            {selectedCard ? (
              <div className="stack-md">
                <div className="row-between" style={{ flexWrap: 'wrap' }}>
                  <div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                      <h2
                        style={{
                          margin: 0,
                          fontSize: 28,
                          fontWeight: 800,
                          fontFamily: "'New York', Georgia, serif",
                        }}
                      >
                        {selectedCard.word}
                      </h2>
                      <button
                        type="button"
                        className="mini-speak-btn"
                        title="朗读"
                        onClick={() =>
                          speakWord(
                            selectedCard.pronunciations[0]?.speakText || selectedCard.word,
                            settings.speechLang,
                            settings.speechRate
                          )
                        }
                      >
                        <Volume2 size={14} />
                      </button>
                    </div>
                    <div style={{ fontSize: 12, color: 'var(--muted)', marginTop: 2 }}>
                      {bookMap.get(selectedCard.bookId) ?? '未知词书'} ·{' '}
                      {selectedCard.nextReviewDate
                        ? `下次复习：${formatShortDate(selectedCard.nextReviewDate, todayKey)}`
                        : '尚未进入复习'}
                    </div>
                  </div>

                  <div className="row-wrap">
                    <button
                      type="button"
                      className={`meta-chip-btn ${selectedCard.starred ? 'starred' : ''}`}
                      onClick={() =>
                        void onUpdateWord({
                          ...selectedCard,
                          starred: !selectedCard.starred,
                        })
                      }
                    >
                      <Star
                        size={13}
                        fill={selectedCard.starred ? 'currentColor' : 'none'}
                      />
                      <span>{selectedCard.starred ? '已星标' : '星标'}</span>
                    </button>
                    <button
                      type="button"
                      className={`meta-chip-btn ${
                        isDueForReview(selectedCard, todayKey) ? 'has-note' : ''
                      }`}
                      onClick={() => void scheduleReviewToday(selectedCard)}
                      title="将该词加入今日复习队列"
                    >
                      <CalendarPlus size={13} />
                      <span>
                        {isDueForReview(selectedCard, todayKey)
                          ? '已在今日复习'
                          : '加入今日复习'}
                      </span>
                    </button>
                    <button
                      type="button"
                      className="meta-chip-btn"
                      onClick={() => onEditWord(selectedCard)}
                    >
                      <Edit3 size={13} />
                      <span>编辑</span>
                    </button>
                  </div>
                </div>

                <PronunciationRow
                  card={selectedCard}
                  speechLang={settings.speechLang}
                  speechRate={settings.speechRate}
                />

                <WordDetails
                  card={selectedCard}
                  speechLang={settings.speechLang}
                  speechRate={settings.speechRate}
                  showChineseFirst={settings.showChineseFirst}
                  hideExampleZhByDefault={false}
                  libraryWords={libraryWordSet}
                  onLookupWord={(w) => {
                    setQuery(w);
                    setSelectedId(null);
                  }}
                />
              </div>
            ) : (
              <div style={{ padding: 32, textAlign: 'center', color: 'var(--muted)', fontSize: 13 }}>
                在左侧选择词条查看完整词典详情
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
