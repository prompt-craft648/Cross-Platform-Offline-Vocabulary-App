import { useEffect, useState } from 'react';
import { ArrowUpRight, Eye, EyeOff, Volume1, Volume2 } from 'lucide-react';
import {
  getDisplayPhonetic,
  getPronunciationSpeakText,
  type WordCard,
} from '../types/models';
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
  const [pulseKey, setPulseKey] = useState<string | null>(null);

  const items =
    card.pronunciations.length > 0
      ? card.pronunciations
      : card.phonetic
      ? [{ phonetic: card.phonetic }]
      : [];

  const firstSpeakText = card.word;

  const triggerSpeak = (text: string, key: string, slow: boolean = false) => {
    setPulseKey(key);
    speakWord(text, speechLang, speechRate, { slow });
    window.setTimeout(() => {
      setPulseKey((cur) => (cur === key ? null : cur));
    }, 650);
  };

  if (items.length === 0) {
    return (
      <div className="word-phonetic-row">
        <button
          type="button"
          className={`speak-btn ${pulseKey === 'default' ? 'speaking' : ''}`}
          onClick={(e) => {
            e.stopPropagation();
            triggerSpeak(card.word, 'default', false);
          }}
        >
          <Volume2 size={15} />
          发音
        </button>
        <button
          type="button"
          className={`speak-btn slow-speak-btn ${pulseKey === 'slow' ? 'speaking' : ''}`}
          title="慢速清晰朗读 (快捷键 S)"
          onClick={(e) => {
            e.stopPropagation();
            triggerSpeak(card.word, 'slow', true);
          }}
        >
          <Volume1 size={14} />
          慢读
        </button>
      </div>
    );
  }

  return (
    <div className="pron-list">
      {items.map((item, idx) => {
        const textToSpeak = getPronunciationSpeakText(card.word, item, items.length);
        const key = `${item.pos ?? 'p'}-${idx}`;
        const ipa = getDisplayPhonetic(item, speechLang);
        const hasDualAccent = Boolean(
          item.phoneticUS && item.phoneticUK && item.phoneticUS !== item.phoneticUK
        );
        const accentTag = hasDualAccent ? (speechLang === 'en-GB' ? '英' : '美') : '';
        const tooltip =
          textToSpeak !== card.word
            ? `点击听${item.pos ?? '动词'}重音读法（${textToSpeak}）`
            : `点击朗读 ${card.word} (快捷键 R)`;
        return (
          <button
            key={key}
            type="button"
            className={`pron-pill ${pulseKey === key ? 'speaking' : ''}`}
            title={tooltip}
            onClick={(e) => {
              e.stopPropagation();
              triggerSpeak(textToSpeak, key, false);
            }}
          >
            {accentTag && <span className="pron-pos">{accentTag}</span>}
            {item.pos && <span className="pron-pos">{item.pos}</span>}
            <span>{ipa}</span>
            <Volume2 size={14} />
          </button>
        );
      })}
      <button
        type="button"
        className={`pron-pill slow-speak-btn ${pulseKey === 'slow' ? 'speaking' : ''}`}
        title="慢速清晰跟读 (快捷键 S)"
        onClick={(e) => {
          e.stopPropagation();
          triggerSpeak(firstSpeakText, 'slow', true);
        }}
      >
        <Volume1 size={14} />
        <span>慢读</span>
      </button>
    </div>
  );
}

interface WordDetailsProps {
  card: WordCard;
  speechLang: 'en-US' | 'en-GB';
  speechRate: number;
  showChineseFirst?: boolean;
  hideExampleZhByDefault?: boolean;
  libraryWords?: Set<string>;
  onLookupWord?: (word: string) => void;
}

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function renderHighlightedSentence(sentence: string, card: WordCard) {
  if (!sentence) return null;
  const targets = new Set<string>();
  const base = card.word.trim();
  if (base) targets.add(base);
  for (const wf of card.wordForms) {
    const f = wf.form.trim();
    if (f.length >= 2) targets.add(f);
  }
  if (targets.size === 0) return sentence;

  // Sort longer tokens first so e.g. "recorded" matches before "record"
  const sorted = Array.from(targets).sort((a, b) => b.length - a.length);
  try {
    const pattern = sorted
      .map((t) =>
        /^[a-zA-Z]/.test(t)
          ? `\\b${escapeRegExp(t)}[a-zA-Z']*`
          : escapeRegExp(t)
      )
      .join('|');
    const regex = new RegExp(`(${pattern})`, 'gi');
    const parts = sentence.split(regex);
    return parts.map((part, idx) =>
      idx % 2 === 1 ? <mark key={idx}>{part}</mark> : <span key={idx}>{part}</span>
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
  hideExampleZhByDefault = false,
  libraryWords,
  onLookupWord,
}: WordDetailsProps) {
  const [hideZh, setHideZh] = useState(hideExampleZhByDefault);

  useEffect(() => {
    setHideZh(hideExampleZhByDefault);
  }, [card.id, hideExampleZhByDefault]);

  const examples =
    card.examples.length > 0
      ? card.examples
      : card.example
      ? [{ en: card.example, zh: '' }]
      : [];

  const hasAnyExampleZh = examples.some((ex) => Boolean(ex.zh));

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
          <div className="row-between">
            <div className="detail-title">双语例句</div>
            {hasAnyExampleZh && (
              <button
                type="button"
                className="detail-inline-toggle"
                onClick={(e) => {
                  e.stopPropagation();
                  setHideZh((v) => !v);
                }}
              >
                {hideZh ? <Eye size={12} /> : <EyeOff size={12} />}
                <span>{hideZh ? '显示中译' : '隐藏中译'}</span>
              </button>
            )}
          </div>
          <div className="stack-sm">
            {examples.map((ex, idx) => (
              <div key={idx} className="example-card">
                <div className="example-en-row">
                  <div className="example-en">
                    {renderHighlightedSentence(ex.en, card)}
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
                {ex.zh &&
                  (hideZh ? (
                    <button
                      type="button"
                      className="example-zh-hidden"
                      onClick={(e) => {
                        e.stopPropagation();
                        setHideZh(false);
                      }}
                    >
                      点击显示例句中文翻译
                    </button>
                  ) : (
                    <div className="example-zh">{ex.zh}</div>
                  ))}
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
                {card.derivatives.map((item, idx) => {
                  const inLib = libraryWords?.has(item.word.toLowerCase());
                  return (
                    <span key={idx} className="related-pill-group">
                      <button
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
                      {inLib && onLookupWord && (
                        <button
                          type="button"
                          className="related-jump-btn"
                          title={`在词库中查看「${item.word}」`}
                          onClick={(e) => {
                            e.stopPropagation();
                            onLookupWord(item.word);
                          }}
                        >
                          <ArrowUpRight size={12} />
                        </button>
                      )}
                    </span>
                  );
                })}
              </div>
            </div>
          )}

          {card.synonyms.length > 0 && (
            <div className="detail-section">
              <div className="detail-title">近义词</div>
              <div className="related-list">
                {card.synonyms.map((item, idx) => {
                  const inLib = libraryWords?.has(item.word.toLowerCase());
                  return (
                    <span key={idx} className="related-pill-group">
                      <button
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
                      {inLib && onLookupWord && (
                        <button
                          type="button"
                          className="related-jump-btn"
                          title={`在词库中查看「${item.word}」`}
                          onClick={(e) => {
                            e.stopPropagation();
                            onLookupWord(item.word);
                          }}
                        >
                          <ArrowUpRight size={12} />
                        </button>
                      )}
                    </span>
                  );
                })}
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
