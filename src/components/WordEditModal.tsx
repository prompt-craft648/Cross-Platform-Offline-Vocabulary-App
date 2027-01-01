import { useState } from 'react';
import { Award, RotateCcw, X } from 'lucide-react';
import {
  parseCollocationsString,
  parsePronunciationsString,
  parseRelatedWordsString,
  parseWordFormsString,
} from '../core/parser';
import { applyLearnAction } from '../core/srs';
import { normalizeWordCard, type PronunciationEntry, type WordCard } from '../types/models';

interface WordEditModalProps {
  card: WordCard;
  todayKey: string;
  masteryThresholdDays: number;
  onSave: (updated: WordCard) => Promise<void>;
  onClose: () => void;
}

function serializeExamples(card: WordCard): string {
  const list =
    card.examples.length > 0
      ? card.examples
      : card.example
      ? [{ en: card.example, zh: '' }]
      : [];
  return list.map((ex) => (ex.zh ? `${ex.en} | ${ex.zh}` : ex.en)).join('\n');
}

function parseExamplesLines(raw: string) {
  return raw
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const idx = line.indexOf('|');
      if (idx > 0) {
        return {
          en: line.slice(0, idx).trim(),
          zh: line.slice(idx + 1).trim(),
        };
      }
      return { en: line, zh: '' };
    })
    .filter((ex) => ex.en.length > 0);
}

function mergePronunciationsPreservingSpeakText(
  parsed: PronunciationEntry[],
  original: PronunciationEntry[]
): PronunciationEntry[] {
  return parsed.map((p, idx) => {
    const match =
      original.find(
        (o) =>
          (o.pos && p.pos && o.pos.toLowerCase() === p.pos.toLowerCase()) ||
          o.phonetic === p.phonetic
      ) ?? original[idx];
    return {
      ...p,
      phoneticUS:
        match?.phoneticUS && p.phonetic === match.phonetic ? match.phoneticUS : undefined,
      phoneticUK:
        match?.phoneticUK && p.phonetic === match.phonetic ? match.phoneticUK : undefined,
      speakText: p.speakText || match?.speakText,
    };
  });
}

export function WordEditModal({
  card,
  todayKey,
  masteryThresholdDays,
  onSave,
  onClose,
}: WordEditModalProps) {
  const [word, setWord] = useState(card.word);
  const [phonetic, setPhonetic] = useState(
    card.pronunciations.length > 0
      ? card.pronunciations
          .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
          .join('; ')
      : card.phonetic
  );
  const [meaning, setMeaning] = useState(card.meaning);
  const [englishMeaning, setEnglishMeaning] = useState(card.englishMeaning);
  const [examplesText, setExamplesText] = useState(serializeExamples(card));
  const [wordForms, setWordForms] = useState(
    card.wordForms.map((wf) => `${wf.label}:${wf.form}`).join('; ')
  );
  const [collocations, setCollocations] = useState(
    card.collocations
      .map((c) => (c.meaning ? `${c.phrase}=${c.meaning}` : c.phrase))
      .join('; ')
  );
  const [derivatives, setDerivatives] = useState(
    card.derivatives
      .map((d) => `${d.word}${d.pos ? ` (${d.pos})` : ''}${d.meaning ? ` ${d.meaning}` : ''}`)
      .join('; ')
  );
  const [synonyms, setSynonyms] = useState(
    card.synonyms
      .map((s) => `${s.word}${s.pos ? ` (${s.pos})` : ''}${s.meaning ? ` ${s.meaning}` : ''}`)
      .join('; ')
  );
  const [note, setNote] = useState(card.note);
  const [starred, setStarred] = useState(card.starred);
  const [saving, setSaving] = useState(false);

  const handleSave = async () => {
    if (!word.trim() || !meaning.trim() || saving) return;
    setSaving(true);
    try {
      const parsedProns = phonetic.trim() ? parsePronunciationsString(phonetic) : [];
      const pronunciations = mergePronunciationsPreservingSpeakText(
        parsedProns,
        card.pronunciations
      );
      const examples = parseExamplesLines(examplesText);
      const updated = normalizeWordCard({
        ...card,
        word: word.trim(),
        phonetic: pronunciations[0]?.phonetic ?? phonetic.trim(),
        meaning: meaning.trim(),
        englishMeaning: englishMeaning.trim(),
        example: examples[0]?.en ?? '',
        examples,
        pronunciations,
        wordForms: wordForms.trim() ? parseWordFormsString(wordForms) : [],
        collocations: collocations.trim() ? parseCollocationsString(collocations) : [],
        derivatives: derivatives.trim() ? parseRelatedWordsString(derivatives) : [],
        synonyms: synonyms.trim() ? parseRelatedWordsString(synonyms) : [],
        note: note.trim(),
        starred,
      });
      await onSave(updated);
      onClose();
    } finally {
      setSaving(false);
    }
  };

  const handleResetStatus = async () => {
    if (saving) return;
    setSaving(true);
    try {
      await onSave(
        normalizeWordCard({
          ...card,
          status: 'new',
          intervalDays: 0,
          reps: 0,
          lapses: 0,
          nextReviewDate: null,
          learnedDate: null,
          lastReviewedAt: null,
        })
      );
      onClose();
    } finally {
      setSaving(false);
    }
  };

  const handleMarkMastered = async () => {
    if (saving) return;
    setSaving(true);
    try {
      const updated = applyLearnAction(
        card,
        'known_already',
        todayKey,
        masteryThresholdDays
      );
      await onSave(updated);
      onClose();
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="编辑词条"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="modal-panel stack-md" style={{ maxWidth: 640 }}>
        <div className="row-between">
          <div>
            <h2 style={{ margin: 0, fontSize: 19, fontWeight: 800 }}>
              编辑词条 · {card.word}
            </h2>
            <div style={{ fontSize: 12, color: 'var(--muted)' }}>
              保存修改将保留原有复习进度与多词性重音朗读配置
            </div>
          </div>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={onClose}
            aria-label="关闭"
          >
            <X size={16} />
          </button>
        </div>

        <div className="form-grid-2">
          <div>
            <label className="field-label">单词（必填）</label>
            <input
              className="input"
              value={word}
              onChange={(e) => setWord(e.target.value)}
            />
          </div>
          <div>
            <label className="field-label">音标（多词性用分号隔开）</label>
            <input
              className="input"
              placeholder="如 n. /ˈrekɔːd/; v. /rɪˈkɔːd/"
              value={phonetic}
              onChange={(e) => setPhonetic(e.target.value)}
            />
          </div>
        </div>

        <div>
          <label className="field-label">中文释义（必填）</label>
          <input
            className="input"
            value={meaning}
            onChange={(e) => setMeaning(e.target.value)}
          />
        </div>

        <div>
          <label className="field-label">英英释义</label>
          <input
            className="input"
            placeholder="English definition..."
            value={englishMeaning}
            onChange={(e) => setEnglishMeaning(e.target.value)}
          />
        </div>

        <div>
          <label className="field-label">
            双语例句（每行一句，英文与中文之间用竖线 | 分隔）
          </label>
          <textarea
            className="textarea"
            style={{ minHeight: 82 }}
            placeholder="She is resilient. | 她很有韧性。"
            value={examplesText}
            onChange={(e) => setExamplesText(e.target.value)}
          />
        </div>

        <div className="form-grid-2">
          <div>
            <label className="field-label">词形变化</label>
            <input
              className="input"
              placeholder="过去式:recorded; 复数:records"
              value={wordForms}
              onChange={(e) => setWordForms(e.target.value)}
            />
          </div>
          <div>
            <label className="field-label">固定搭配</label>
            <input
              className="input"
              placeholder="break a record=打破纪录"
              value={collocations}
              onChange={(e) => setCollocations(e.target.value)}
            />
          </div>
          <div>
            <label className="field-label">派生词</label>
            <input
              className="input"
              placeholder="recorder (n.) 录音机"
              value={derivatives}
              onChange={(e) => setDerivatives(e.target.value)}
            />
          </div>
          <div>
            <label className="field-label">近义词</label>
            <input
              className="input"
              placeholder="document (v.) 记录"
              value={synonyms}
              onChange={(e) => setSynonyms(e.target.value)}
            />
          </div>
        </div>

        <div>
          <label className="field-label">个人助记笔记</label>
          <textarea
            className="textarea"
            style={{ minHeight: 64 }}
            placeholder="词根词缀、谐音联想、易混词对比..."
            value={note}
            onChange={(e) => setNote(e.target.value)}
          />
        </div>

        <div className="row-between" style={{ flexWrap: 'wrap' }}>
          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
            <input
              type="checkbox"
              checked={starred}
              onChange={(e) => setStarred(e.target.checked)}
            />
            标为星标难词
          </label>

          <div className="row-wrap">
            {card.status !== 'new' && (
              <button
                type="button"
                className="btn btn-sm btn-subtle"
                disabled={saving}
                onClick={() => void handleResetStatus()}
              >
                <RotateCcw size={13} />
                重置为未学
              </button>
            )}
            {card.status !== 'mastered' && (
              <button
                type="button"
                className="btn btn-sm btn-subtle"
                disabled={saving}
                onClick={() => void handleMarkMastered()}
              >
                <Award size={13} />
                标为已掌握
              </button>
            )}
          </div>
        </div>

        <div className="row-wrap" style={{ justifyContent: 'flex-end' }}>
          <button type="button" className="btn btn-subtle" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="btn btn-learn"
            disabled={saving || !word.trim() || !meaning.trim()}
            onClick={() => void handleSave()}
          >
            {saving ? '保存中...' : '保存修改'}
          </button>
        </div>
      </div>
    </div>
  );
}
