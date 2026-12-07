import { useEffect, useRef, useState } from 'react';
import {
  CheckCircle2,
  Eye,
  RotateCw,
  Star,
  StickyNote,
  Volume2,
  XCircle,
} from 'lucide-react';
import type { StudyMode, WordCard } from '../types/models';
import { triggerHaptic } from '../utils/haptics';
import { speakWord } from '../utils/speech';

const STUDY_MODE_OPTIONS: Array<{ value: StudyMode; label: string }> = [
  { value: 'en-to-zh', label: '看词想义' },
  { value: 'listen', label: '听音辨词' },
  { value: 'zh-to-en', label: '看义想词' },
  { value: 'spell', label: '拼写默写' },
];

export function StudyModeSwitcher({
  value,
  onChange,
}: {
  value: StudyMode;
  onChange: (mode: StudyMode) => void;
}) {
  return (
    <div className="mode-switcher" role="tablist" aria-label="记忆模式">
      {STUDY_MODE_OPTIONS.map((opt) => (
        <button
          key={opt.value}
          type="button"
          className={value === opt.value ? 'active' : ''}
          onClick={() => onChange(opt.value)}
        >
          {opt.label}
        </button>
      ))}
    </div>
  );
}

export function CardMetaBar({
  card,
  onUpdateWord,
}: {
  card: WordCard;
  onUpdateWord: (updated: WordCard) => Promise<void>;
}) {
  const [editingNote, setEditingNote] = useState(false);
  const [noteDraft, setNoteDraft] = useState(card.note);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    setEditingNote(false);
    setNoteDraft(card.note);
  }, [card.id, card.note]);

  const toggleStar = async () => {
    if (saving) return;
    triggerHaptic('light');
    setSaving(true);
    try {
      await onUpdateWord({ ...card, starred: !card.starred });
    } finally {
      setSaving(false);
    }
  };

  const saveNote = async () => {
    if (saving) return;
    setSaving(true);
    try {
      await onUpdateWord({ ...card, note: noteDraft.trim() });
      setEditingNote(false);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="stack-sm" onClick={(e) => e.stopPropagation()}>
      <div className="card-meta-bar">
        <button
          type="button"
          className={`meta-chip-btn ${card.starred ? 'starred star-pop' : ''}`}
          disabled={saving}
          onClick={() => void toggleStar()}
          title={card.starred ? '取消星标难词' : '标为星标难词'}
        >
          <Star size={14} fill={card.starred ? 'currentColor' : 'none'} />
          <span>{card.starred ? '已星标难词' : '星标难词'}</span>
        </button>

        <button
          type="button"
          className={`meta-chip-btn ${card.note ? 'has-note' : ''}`}
          onClick={() => {
            setNoteDraft(card.note);
            setEditingNote((v) => !v);
          }}
        >
          <StickyNote size={14} />
          <span>{card.note ? '编辑助记笔记' : '记笔记'}</span>
        </button>
      </div>

      {editingNote && (
        <div className="note-editor-box">
          <textarea
            className="textarea"
            style={{ minHeight: 72 }}
            placeholder="写下词根词缀、谐音联想、易混词对比..."
            value={noteDraft}
            onChange={(e) => setNoteDraft(e.target.value)}
          />
          <div className="row-wrap" style={{ justifyContent: 'flex-end', marginTop: 8 }}>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() => setEditingNote(false)}
            >
              取消
            </button>
            <button
              type="button"
              className="btn btn-sm btn-learn"
              disabled={saving}
              onClick={() => void saveNote()}
            >
              保存笔记
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

export interface SpellingCheckResult {
  correct: boolean;
  typed: string;
}

export function SpellingPrompt({
  card,
  speechLang,
  speechRate,
  onChecked,
  onSkip,
}: {
  card: WordCard;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  onChecked: (result: SpellingCheckResult) => void;
  onSkip: () => void;
}) {
  const [typed, setTyped] = useState('');
  const [showHint, setShowHint] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setTyped('');
    setShowHint(false);
    const timer = window.setTimeout(() => {
      inputRef.current?.focus({ preventScroll: true });
    }, 50);
    return () => window.clearTimeout(timer);
  }, [card.id]);

  const firstText = card.pronunciations[0]?.speakText || card.word;
  const maskedHint =
    card.word.length <= 2
      ? card.word
      : `${card.word[0]}${'_'.repeat(Math.max(1, card.word.length - 2))}${
          card.word[card.word.length - 1]
        } (${card.word.length} 字母)`;

  const submit = () => {
    const cleanTyped = typed.trim();
    const cleanTarget = card.word.trim();
    onChecked({
      correct: cleanTyped.toLowerCase() === cleanTarget.toLowerCase(),
      typed: cleanTyped,
    });
  };

  return (
    <div className="spell-box" onClick={(e) => e.stopPropagation()}>
      <div className="meaning-text">{card.meaning}</div>
      {card.englishMeaning && (
        <div style={{ fontSize: 13, color: 'var(--muted)', textAlign: 'center' }}>
          {card.englishMeaning}
        </div>
      )}

      <div className="row-wrap" style={{ justifyContent: 'center' }}>
        <button
          type="button"
          className="btn btn-sm btn-subtle"
          onClick={() => speakWord(firstText, speechLang, speechRate)}
        >
          <Volume2 size={14} />
          听发音提示
        </button>
        <button
          type="button"
          className="btn btn-sm btn-subtle"
          onClick={() => setShowHint((v) => !v)}
        >
          <Eye size={14} />
          {showHint ? maskedHint : '首尾字母提示'}
        </button>
      </div>

      <div className="spell-input-row">
        <input
          ref={inputRef}
          className="input spell-input"
          autoCapitalize="none"
          autoCorrect="off"
          autoComplete="off"
          spellCheck={false}
          placeholder="输入英文拼写，按回车核对..."
          value={typed}
          onChange={(e) => setTyped(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              e.preventDefault();
              e.stopPropagation();
              submit();
            }
          }}
        />
        <button type="button" className="btn btn-learn" onClick={submit}>
          核对
        </button>
      </div>
      <div style={{ display: 'flex', justifyContent: 'center' }}>
        <button type="button" className="btn btn-sm btn-subtle" onClick={onSkip}>
          不会 · 直接看答案
        </button>
      </div>
    </div>
  );
}

export function SpellingResultBanner({
  targetWord,
  result,
}: {
  targetWord: string;
  result: SpellingCheckResult;
}) {
  if (result.correct) {
    return (
      <div className="spell-feedback ok">
        <CheckCircle2 size={18} />
        <span>拼写完全正确！</span>
      </div>
    );
  }

  const targetChars = targetWord.split('');
  const typedChars = result.typed.split('');

  return (
    <div className="spell-feedback err">
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontWeight: 700 }}>
        <XCircle size={17} />
        <span>拼写有偏差，对照看看：</span>
      </div>
      <div className="spell-diff">
        {targetChars.map((ch, idx) => {
          const typedCh = typedChars[idx];
          const match =
            typedCh !== undefined && typedCh.toLowerCase() === ch.toLowerCase();
          return (
            <span
              key={idx}
              className={
                match
                  ? 'spell-char-ok'
                  : typedCh === undefined
                  ? 'spell-char-miss'
                  : 'spell-char-err'
              }
            >
              {ch}
            </span>
          );
        })}
        {result.typed && (
          <span style={{ fontSize: 12, color: 'var(--muted)', marginLeft: 8 }}>
            （你输入了：{result.typed}）
          </span>
        )}
      </div>
    </div>
  );
}

function formatDuration(ms: number): string {
  const totalSec = Math.max(1, Math.round(ms / 1000));
  if (totalSec < 60) return `${totalSec} 秒`;
  const min = Math.floor(totalSec / 60);
  const sec = totalSec % 60;
  return sec > 0 ? `${min} 分 ${sec} 秒` : `${min} 分钟`;
}

export function SessionSummaryCard({
  title,
  doneCount,
  elapsedMs,
  missedWords,
  speechLang,
  speechRate,
  onDrillMissed,
}: {
  title: string;
  doneCount: number;
  elapsedMs: number;
  missedWords: WordCard[];
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  onDrillMissed?: () => void;
}) {
  if (doneCount <= 0) return null;

  return (
    <div className="session-summary">
      <div className="row-between">
        <span style={{ fontWeight: 800, fontSize: 15 }}>{title}</span>
        <span style={{ fontSize: 12, color: 'var(--muted)' }}>
          用时 {formatDuration(elapsedMs)}
        </span>
      </div>

      <div className="summary-metrics">
        <div className="summary-metric">
          <div className="summary-num">{doneCount}</div>
          <div className="summary-label">本轮完成</div>
        </div>
        <div className="summary-metric">
          <div className="summary-num" style={{ color: 'var(--warn)' }}>
            {missedWords.length}
          </div>
          <div className="summary-label">本轮易错词</div>
        </div>
      </div>

      {missedWords.length > 0 && (
        <div className="stack-sm">
          <div style={{ fontSize: 12, fontWeight: 700, color: 'var(--muted)' }}>
            本轮卡壳/遗忘词汇：
          </div>
          <div className="missed-word-list">
            {missedWords.map((w) => (
              <button
                key={w.id}
                type="button"
                className="missed-word-chip"
                onClick={() =>
                  speakWord(
                    w.pronunciations[0]?.speakText || w.word,
                    speechLang,
                    speechRate
                  )
                }
              >
                <strong>{w.word}</strong>
                <span>{w.meaning}</span>
                <Volume2 size={12} />
              </button>
            ))}
          </div>

          {onDrillMissed && (
            <button
              type="button"
              className="btn btn-sm btn-review"
              style={{ alignSelf: 'flex-start', marginTop: 4 }}
              onClick={onDrillMissed}
            >
              <RotateCw size={14} />
              重刷本轮易错词 ({missedWords.length})
            </button>
          )}
        </div>
      )}
    </div>
  );
}
