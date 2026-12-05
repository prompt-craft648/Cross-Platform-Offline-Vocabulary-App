import { Volume2 } from 'lucide-react';
import type { WordCard } from '../types/models';
import { speakWord } from '../utils/speech';

interface PronunciationRowProps {
  card: WordCard;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
}

export function PronunciationRow({
  card,
  speechLang,
  speechRate,
}: PronunciationRowProps) {
  const items =
    card.pronunciations.length > 0
      ? card.pronunciations
      : card.phonetic
      ? [{ phonetic: card.phonetic }]
      : [];

  if (items.length === 0) {
    return (
      <div className="word-phonetic-row">
        <button
          type="button"
          className="speak-btn"
          onClick={(e) => {
            e.stopPropagation();
            speakWord(card.word, speechLang, speechRate);
          }}
        >
          <Volume2 size={15} />
          发音
        </button>
      </div>
    );
  }

  return (
    <div className="pron-list">
      {items.map((item, idx) => {
        const textToSpeak = item.speakText || card.word;
        const tooltip =
          item.speakText && item.speakText !== card.word
            ? `点击听${item.pos ?? ''}重音发音：${item.speakText}`
            : `点击朗读 ${card.word}`;
        return (
          <button
            key={`${item.pos ?? 'p'}-${idx}`}
            type="button"
            className="pron-pill"
            title={tooltip}
            onClick={(e) => {
              e.stopPropagation();
              speakWord(textToSpeak, speechLang, speechRate);
            }}
          >
            {item.pos && <span className="pron-pos">{item.pos}</span>}
            <span>{item.phonetic}</span>
            <Volume2 size={14} />
          </button>
        );
      })}
    </div>
  );
}

interface WordDetailsProps {
  card: WordCard;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  showChineseFirst?: boolean;
}

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function renderHighlightedSentence(sentence: string, word: string) {
  if (!sentence) return null;
  const clean = word.trim();
  if (!clean) return sentence;
  try {
    const regex = new RegExp(`(${escapeRegExp(clean)}\\w*)`, 'gi');
    const parts = sentence.split(regex);
    return parts.map((part, idx) =>
      part.toLowerCase().startsWith(clean.toLowerCase()) ? (
        <mark key={idx}>{part}</mark>
      ) : (
        <span key={idx}>{part}</span>
      )
    );
  } catch {
    return sentence;
  }
}

export function WordDetails({
  card,
  speechLang,
  speechRate,
  showChineseFirst = true,
}: WordDetailsProps) {
  const examples =
    card.examples.length > 0
      ? card.examples
      : card.example
      ? [{ en: card.example, zh: '' }]
      : [];

  const chineseBlock = (
    <div key="zh-def" className="meaning-block">
      <div className="meaning-text">{card.meaning}</div>
    </div>
  );

  const englishBlock = card.englishMeaning ? (
    <div key="en-def" className="en-def-box">
      <span className="en-badge">EN</span>
      <span>{card.englishMeaning}</span>
    </div>
  ) : null;

  return (
    <div className="word-details">
      {/* Meanings */}
      <div className="stack-sm">
        {showChineseFirst ? (
          <>
            {chineseBlock}
            {englishBlock}
          </>
        ) : (
          <>
            {englishBlock}
            {chineseBlock}
          </>
        )}
      </div>

      {/* Personal Note */}
      {card.note && (
        <div className="note-banner">
          <div className="note-banner-title">个人助记笔记</div>
          <div className="note-banner-text">{card.note}</div>
        </div>
      )}

      {/* Bilingual Examples */}
      {examples.length > 0 && (
        <div className="detail-section">
          <div className="detail-title">双语例句</div>
          <div className="stack-sm">
            {examples.map((ex, idx) => (
              <div key={idx} className="example-card">
                <div className="example-en-row">
                  <div className="example-en">
                    {renderHighlightedSentence(ex.en, card.word)}
                  </div>
                  <button
                    type="button"
                    className="mini-speak-btn"
                    title="朗读例句"
                    onClick={(e) => {
                      e.stopPropagation();
                      speakWord(ex.en, speechLang, speechRate);
                    }}
                  >
                    <Volume2 size={13} />
                  </button>
                </div>
                {ex.zh && <div className="example-zh">{ex.zh}</div>}
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Word Forms */}
      {card.wordForms.length > 0 && (
        <div className="detail-section">
          <div className="detail-title">词性 / 词形变化</div>
          <div className="chip-row">
            {card.wordForms.map((wf, idx) => (
              <span key={idx} className="form-chip">
                <span className="form-label">{wf.label}</span>
                <strong>{wf.form}</strong>
              </span>
            ))}
          </div>
        </div>
      )}

      {/* Fixed Collocations */}
      {card.collocations.length > 0 && (
        <div className="detail-section">
          <div className="detail-title">常见固定搭配</div>
          <div className="collocation-grid">
            {card.collocations.map((col, idx) => (
              <button
                key={idx}
                type="button"
                className="collocation-chip"
                title="点击朗读搭配"
                onClick={(e) => {
                  e.stopPropagation();
                  speakWord(col.phrase, speechLang, speechRate);
                }}
              >
                <span className="collocation-phrase">
                  {col.phrase}
                  <Volume2 size={12} style={{ opacity: 0.65, flexShrink: 0 }} />
                </span>
                {col.meaning && (
                  <span className="collocation-meaning">{col.meaning}</span>
                )}
              </button>
            ))}
          </div>
        </div>
      )}

      {/* Derivatives & Synonyms */}
      {(card.derivatives.length > 0 || card.synonyms.length > 0) && (
        <div className="related-grid">
          {card.derivatives.length > 0 && (
            <div className="detail-section">
              <div className="detail-title">派生词</div>
              <div className="related-list">
                {card.derivatives.map((item, idx) => (
                  <button
                    key={idx}
                    type="button"
                    className="related-pill"
                    onClick={(e) => {
                      e.stopPropagation();
                      speakWord(item.word, speechLang, speechRate);
                    }}
                  >
                    <strong>{item.word}</strong>
                    {item.pos && <span className="related-pos">{item.pos}</span>}
                    {item.meaning && (
                      <span className="related-meaning">{item.meaning}</span>
                    )}
                  </button>
                ))}
              </div>
            </div>
          )}

          {card.synonyms.length > 0 && (
            <div className="detail-section">
              <div className="detail-title">近义词</div>
              <div className="related-list">
                {card.synonyms.map((item, idx) => (
                  <button
                    key={idx}
                    type="button"
                    className="related-pill synonym"
                    onClick={(e) => {
                      e.stopPropagation();
                      speakWord(item.word, speechLang, speechRate);
                    }}
                  >
                    <strong>{item.word}</strong>
                    {item.pos && <span className="related-pos">{item.pos}</span>}
                    {item.meaning && (
                      <span className="related-meaning">{item.meaning}</span>
                    )}
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
