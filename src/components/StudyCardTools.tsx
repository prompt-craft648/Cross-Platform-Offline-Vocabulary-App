import { useEffect, useRef, useState } from 'react';
import {
  CheckCircle2,
  Edit3,
  Eye,
  Lightbulb,
  RotateCw,
  Star,
  StickyNote,
  Volume1,
  Volume2,
  XCircle,
} from 'lucide-react';
import { computeSpellingDiff } from '../core/srs';
import type { StudyMode, WordCard } from '../types/models';
import { triggerHaptic } from '../utils/haptics';
import { playSoundFx } from '../utils/soundFx';
import { speakWord } from '../utils/speech';
import { PronunciationRow } from './WordDetails';

const STUDY_MODE_OPTIONS: Array<{ value: StudyMode; label: string }> = [
  { value: 'en-to-zh', label: '看词想义' },
  { value: 'quiz', label: '四选一' },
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
  onEditCard,
}: {
  card: WordCard;
  onUpdateWord: (updated: WordCard) => Promise<void>;
  onEditCard?: () => void;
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

        {onEditCard && (
          <button
            type="button"
            className="meta-chip-btn"
            onClick={onEditCard}
            title="编辑词条释义与例句"
          >
            <Edit3 size={14} />
            <span>编辑词条</span>
          </button>
        )}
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

function buildProgressiveMask(word: string, level: number): string {
  const clean = word.trim();
  if (clean.length <= 2) return clean;
  const revealFront = Math.min(clean.length - 1, level);
  const chars = clean.split('').map((ch, idx) => {
    if (ch === ' ' || ch === '-') return ch;
    if (idx < revealFront || idx === clean.length - 1) return ch;
    return '_';
  });
  return `${chars.join(' ')} (${clean.length} 字母)`;
}

export function SpellingPrompt({
  card,
  resetKey,
  speechLang,
  speechRate,
  soundEffects = true,
  onChecked,
  onSkip,
}: {
  card: WordCard;
  resetKey?: string | number;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  soundEffects?: boolean;
  onChecked: (result: SpellingCheckResult) => void;
  onSkip: () => void;
}) {
  const [typed, setTyped] = useState('');
  const [hintLevel, setHintLevel] = useState(0);
  const [showPhonetic, setShowPhonetic] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setTyped('');
    setHintLevel(0);
    setShowPhonetic(false);
    const timer = window.setTimeout(() => {
      inputRef.current?.focus({ preventScroll: true });
    }, 50);
    return () => window.clearTimeout(timer);
  }, [card.id, resetKey]);

  const firstText = card.pronunciations[0]?.speakText || card.word;
  const maxHintLevel = Math.max(1, Math.min(4, card.word.trim().length - 1));
  const phoneticStr =
    card.pronunciations.length > 0
      ? card.pronunciations.map((p) => p.phonetic).join(' / ')
      : card.phonetic;

  const submit = () => {
    const cleanTyped = typed.trim();
    const cleanTarget = card.word.trim();
    const correct = cleanTyped.toLowerCase() === cleanTarget.toLowerCase();
    triggerHaptic(correct ? 'success' : 'warning');
    playSoundFx(correct ? 'good' : 'again', soundEffects);
    onChecked({ correct, typed: cleanTyped });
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
          title="朗读发音 (Alt+R)"
        >
          <Volume2 size={14} />
          听发音
        </button>
        <button
          type="button"
          className="btn btn-sm btn-subtle"
          onClick={() => speakWord(firstText, speechLang, speechRate, { slow: true })}
          title="慢速清晰朗读"
        >
          <Volume1 size={14} />
          慢读
        </button>
        <button
          type="button"
          className="btn btn-sm btn-subtle"
          onClick={() => setHintLevel((lvl) => (lvl >= maxHintLevel ? 0 : lvl + 1))}
        >
          <Lightbulb size={14} />
          {hintLevel === 0
            ? '字母提示'
            : hintLevel < maxHintLevel
            ? '再提示 1 字母'
            : '隐藏提示'}
        </button>
        {phoneticStr && (
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={() => setShowPhonetic((v) => !v)}
          >
            <Eye size={14} />
            {showPhonetic ? phoneticStr : '看音标'}
          </button>
        )}
      </div>

      {hintLevel > 0 && (
        <div className="spell-hint-pill">
          {buildProgressiveMask(card.word, hintLevel)}
        </div>
      )}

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
            if (e.altKey && (e.key === 'r' || e.key === 'R')) {
              e.preventDefault();
              speakWord(firstText, speechLang, speechRate);
              return;
            }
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

  const diffCells = computeSpellingDiff(targetWord, result.typed);

  return (
    <div className="spell-feedback err">
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontWeight: 700 }}>
        <XCircle size={17} />
        <span>拼写有偏差，智能逐字对照：</span>
      </div>
      <div className="spell-diff">
        {diffCells.map((cell, idx) => (
          <span
            key={idx}
            className={
              cell.state === 'ok'
                ? 'spell-char-ok'
                : cell.state === 'miss'
                ? 'spell-char-miss'
                : 'spell-char-err'
            }
          >
            {cell.char}
          </span>
        ))}
        {result.typed && (
          <span style={{ fontSize: 12, color: 'var(--muted)', marginLeft: 8 }}>
            （你输入了：{result.typed}）
          </span>
        )}
      </div>
    </div>
  );
}

export interface QuizCheckResult {
  correct: boolean;
  chosenWord: string;
  chosenMeaning: string;
}

const CHOICE_KEYS = ['A', 'B', 'C', 'D'];

export function QuizPrompt({
  card,
  choices,
  speechLang,
  speechRate,
  soundEffects = true,
  modalOpen = false,
  onAnswered,
  onSkip,
}: {
  card: WordCard;
  choices: WordCard[];
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  soundEffects?: boolean;
  modalOpen?: boolean;
  onAnswered: (result: QuizCheckResult) => void;
  onSkip: () => void;
}) {
  const handlePick = (opt: WordCard) => {
    const correct = opt.id === card.id;
    triggerHaptic(correct ? 'success' : 'warning');
    playSoundFx(correct ? 'good' : 'again', soundEffects);
    onAnswered({
      correct,
      chosenWord: opt.word,
      chosenMeaning: opt.meaning,
    });
  };

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (modalOpen) return;
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
      const lower = e.key.toLowerCase();
      let idx = -1;
      if (lower === 'a' || lower === '1') idx = 0;
      else if (lower === 'b' || lower === '2') idx = 1;
      else if (lower === 'c' || lower === '3') idx = 2;
      else if (lower === 'd' || lower === '4') idx = 3;
      if (idx >= 0 && idx < choices.length) {
        e.preventDefault();
        e.stopPropagation();
        handlePick(choices[idx]);
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [choices, modalOpen, card.id]);

  return (
    <div className="quiz-box" onClick={(e) => e.stopPropagation()}>
      <div className="word-head">
        <h2 className="word-text">{card.word}</h2>
        <PronunciationRow
          card={card}
          speechLang={speechLang}
          speechRate={speechRate}
        />
      </div>

      {choices.length < 2 ? (
        <div style={{ textAlign: 'center', fontSize: 13, color: 'var(--muted)' }}>
          当前词库词数少于 2 个，无法生成干扰项。
        </div>
      ) : (
        <div className="quiz-options">
          {choices.map((opt, idx) => (
            <button
              key={opt.id}
              type="button"
              className="quiz-option-btn"
              onClick={() => handlePick(opt)}
            >
              <span className="quiz-option-key">{CHOICE_KEYS[idx] ?? idx + 1}</span>
              <span className="quiz-option-text">{opt.meaning}</span>
            </button>
          ))}
        </div>
      )}

      <div style={{ display: 'flex', justifyContent: 'center', marginTop: 4 }}>
        <button type="button" className="btn btn-sm btn-subtle" onClick={onSkip}>
          不认识 · 直接看详情
        </button>
      </div>
    </div>
  );
}

export function QuizResultBanner({ result }: { result: QuizCheckResult }) {
  if (result.correct) {
    return (
      <div className="spell-feedback ok">
        <CheckCircle2 size={18} />
        <span>选择正确！可直接确认「记住了 / 认识」</span>
      </div>
    );
  }
  return (
    <div className="spell-feedback err">
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontWeight: 700 }}>
        <XCircle size={17} />
        <span>选错了，建议点击「没记住 / 忘记」巩固</span>
      </div>
      <div style={{ fontSize: 12, color: 'var(--muted)' }}>
        你选的是 <strong>{result.chosenWord}</strong>：{result.chosenMeaning}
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
