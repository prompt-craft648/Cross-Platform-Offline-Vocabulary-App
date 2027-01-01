import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Headphones,
  Pause,
  Play,
  Repeat,
  Shuffle,
  SkipBack,
  SkipForward,
  Timer,
  X,
} from 'lucide-react';
import { isDueForReview, isHardWord } from '../core/srs';
import {
  getDisplayPhonetic,
  getPronunciationSpeakText,
  type AppSettings,
  type WordBook,
  type WordCard,
} from '../types/models';
import { ensureAudioKeepAlive, stopAudioKeepAlive } from '../utils/audioKeepAlive';
import {
  isSpeechSupported,
  speakUtteranceAsync,
  stopSpeaking,
} from '../utils/speech';

type PlaylistSource = 'activeBook' | 'due' | 'learned' | 'hard' | 'mastered' | 'custom';

interface AudioPlayerModalProps {
  books: WordBook[];
  words: WordCard[];
  activeBookId: string | null;
  todayKey: string;
  settings: AppSettings;
  customPlaylist?: { title: string; words: WordCard[] } | null;
  onClose: () => void;
}

function abortableSleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve) => {
    if (signal.aborted) {
      resolve();
      return;
    }
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      window.clearTimeout(timer);
      resolve();
    };
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

function shuffleWords(list: WordCard[]): WordCard[] {
  const arr = [...list];
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [arr[i], arr[j]] = [arr[j], arr[i]];
  }
  return arr;
}

function formatCountdown(sec: number): string {
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

export function AudioPlayerModal({
  books,
  words,
  activeBookId,
  todayKey,
  settings,
  customPlaylist,
  onClose,
}: AudioPlayerModalProps) {
  const [source, setSource] = useState<PlaylistSource>(
    customPlaylist ? 'custom' : 'activeBook'
  );
  const [playing, setPlaying] = useState(false);
  const [currentIndex, setCurrentIndex] = useState(0);
  const [activePronIdx, setActivePronIdx] = useState<number | null>(null);
  const [activeExampleIdx, setActiveExampleIdx] = useState(0);
  const [stageLabel, setStageLabel] = useState('就绪 · 点击播放开始离线磨耳朵');

  const [wordRepeats, setWordRepeats] = useState(2);
  const [readChinese, setReadChinese] = useState(false);
  const [readExample, setReadExample] = useState(true);
  const [pauseSec, setPauseSec] = useState(1.5);
  const [rate, setRate] = useState(settings.speechRate);
  const [shuffle, setShuffle] = useState(false);
  const [loop, setLoop] = useState(true);
  const [sleepMinutes, setSleepMinutes] = useState(0);
  const [sleepRemainingSec, setSleepRemainingSec] = useState(0);

  const abortRef = useRef<AbortController | null>(null);
  const wakeLockRef = useRef<{ release: () => Promise<void> } | null>(null);
  const playbackOptsRef = useRef({
    wordRepeats,
    readChinese,
    readExample,
    pauseSec,
    rate,
    loop,
  });
  playbackOptsRef.current = {
    wordRepeats,
    readChinese,
    readExample,
    pauseSec,
    rate,
    loop,
  };

  const activeBookName =
    books.find((b) => b.id === activeBookId)?.name ?? '当前词书';

  const baseList = useMemo(() => {
    if (source === 'custom' && customPlaylist) {
      return customPlaylist.words;
    }
    if (source === 'due') {
      return words.filter((w) => isDueForReview(w, todayKey));
    }
    if (source === 'learned') {
      return words.filter((w) => w.status !== 'new');
    }
    if (source === 'hard') {
      return words.filter(isHardWord);
    }
    if (source === 'mastered') {
      return words.filter((w) => w.status === 'mastered');
    }
    return activeBookId ? words.filter((w) => w.bookId === activeBookId) : words;
  }, [activeBookId, customPlaylist, source, todayKey, words]);

  const playlist = useMemo(
    () => (shuffle ? shuffleWords(baseList) : baseList),
    [baseList, shuffle]
  );

  // Reset index when source or shuffle changes
  useEffect(() => {
    setCurrentIndex(0);
    setActivePronIdx(null);
    setActiveExampleIdx(0);
    setPlaying(false);
    setStageLabel('就绪 · 点击播放开始离线磨耳朵');
  }, [source, shuffle]);

  // Wake Lock management while playing
  useEffect(() => {
    const nav = navigator as Navigator & {
      wakeLock?: { request: (type: 'screen') => Promise<{ release: () => Promise<void> }> };
    };
    if (playing && nav.wakeLock) {
      void nav.wakeLock
        .request('screen')
        .then((sentinel) => {
          wakeLockRef.current = sentinel;
        })
        .catch(() => {});
    } else if (!playing && wakeLockRef.current) {
      void wakeLockRef.current.release().catch(() => {});
      wakeLockRef.current = null;
    }
    return () => {
      if (wakeLockRef.current) {
        void wakeLockRef.current.release().catch(() => {});
        wakeLockRef.current = null;
      }
    };
  }, [playing]);

  // Sleep timer countdown
  useEffect(() => {
    if (sleepMinutes <= 0) {
      setSleepRemainingSec(0);
      return;
    }
    setSleepRemainingSec(sleepMinutes * 60);
  }, [sleepMinutes]);

  useEffect(() => {
    if (!playing || sleepRemainingSec <= 0) return;
    const timer = window.setInterval(() => {
      setSleepRemainingSec((prev) => {
        if (prev <= 1) {
          setPlaying(false);
          setSleepMinutes(0);
          setStageLabel('定时休眠已到，已自动暂停播放');
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [playing, sleepRemainingSec]);

  // Main sequential TTS playback engine
  useEffect(() => {
    if (!playing || playlist.length === 0) {
      abortRef.current?.abort();
      stopSpeaking();
      return;
    }

    const card = playlist[currentIndex];
    if (!card) {
      setPlaying(false);
      return;
    }

    const controller = new AbortController();
    abortRef.current = controller;
    const { signal } = controller;

    const run = async () => {
      setActivePronIdx(0);
      setActiveExampleIdx(0);
      const repeats = playbackOptsRef.current.wordRepeats;

      const pronEntries =
        card.pronunciations.length > 0
          ? card.pronunciations
          : [{ phonetic: card.phonetic }];

      for (let pi = 0; pi < pronEntries.length; pi++) {
        const entry = pronEntries[pi];
        const speakText = getPronunciationSpeakText(
          card.word,
          entry,
          pronEntries.length
        );
        const posLabel = entry.pos ? ` ${entry.pos}` : '';
        setActivePronIdx(pi);

        for (let i = 0; i < repeats; i++) {
          if (signal.aborted) return;
          setStageLabel(
            pronEntries.length > 1
              ? `朗读读音 ${pi + 1}/${pronEntries.length}${posLabel} (${i + 1}/${repeats})`
              : `朗读单词 (${i + 1}/${repeats})`
          );
          await speakUtteranceAsync(
            speakText,
            settings.speechLang,
            playbackOptsRef.current.rate,
            signal
          );
          if (signal.aborted) return;
          await abortableSleep(500, signal);
        }
      }
      setActivePronIdx(null);

      if (playbackOptsRef.current.readChinese && card.meaning) {
        if (signal.aborted) return;
        setStageLabel('朗读中文释义');
        // Strip English POS abbreviations and normalize semicolons for natural Chinese phrasing
        const cleanZh = card.meaning
          .replace(/\b(?:n|v|vt|vi|adj|adv|prep|conj|pron|num|art|int)\.(?:\/(?:n|v|vt|vi|adj|adv)\.)?\s*/gi, '')
          .replace(/[;；]+/g, '，')
          .trim();
        if (cleanZh) {
          await speakUtteranceAsync(
            cleanZh,
            'zh-CN',
            Math.min(1.15, playbackOptsRef.current.rate + 0.05),
            signal
          );
          if (signal.aborted) return;
          await abortableSleep(500, signal);
        }
      }

      const examplesList =
        card.examples.length > 0
          ? card.examples
          : card.example
          ? [{ en: card.example, zh: '' }]
          : [];

      if (playbackOptsRef.current.readExample && examplesList.length > 0) {
        for (let ei = 0; ei < examplesList.length; ei++) {
          if (signal.aborted) return;
          setActiveExampleIdx(ei);
          setStageLabel(
            examplesList.length > 1
              ? `朗读语境例句 (${ei + 1}/${examplesList.length})`
              : '朗读语境例句'
          );
          await speakUtteranceAsync(
            examplesList[ei].en,
            settings.speechLang,
            playbackOptsRef.current.rate,
            signal
          );
          if (signal.aborted) return;
          if (ei + 1 < examplesList.length) {
            await abortableSleep(500, signal);
          }
        }
      }

      setStageLabel('记忆停顿中...');
      await abortableSleep(Math.round(playbackOptsRef.current.pauseSec * 1000), signal);
      if (signal.aborted) return;

      setCurrentIndex((idx) => {
        if (idx + 1 < playlist.length) return idx + 1;
        if (playbackOptsRef.current.loop) return 0;
        setPlaying(false);
        setStageLabel('列表已全部播放完毕');
        return idx;
      });
    };

    void run();

    return () => {
      controller.abort();
      stopSpeaking();
    };
  }, [currentIndex, playing, playlist, settings.speechLang]);

  // Stop speech & keep-alive when closing
  useEffect(() => {
    return () => {
      abortRef.current?.abort();
      stopSpeaking();
      stopAudioKeepAlive();
    };
  }, []);

  const currentCard = playlist[currentIndex] ?? null;
  const ttsOk = isSpeechSupported();

  const handlePrev = () => {
    if (playlist.length === 0) return;
    setActivePronIdx(null);
    setActiveExampleIdx(0);
    setCurrentIndex((i) => (i - 1 + playlist.length) % playlist.length);
  };

  const handleNext = () => {
    if (playlist.length === 0) return;
    setActivePronIdx(null);
    setActiveExampleIdx(0);
    setCurrentIndex((i) => (i + 1) % playlist.length);
  };

  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="离线随身磨耳朵电台"
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          stopSpeaking();
          onClose();
        }
      }}
    >
      <div className="modal-panel stack-md" style={{ maxWidth: 560 }}>
        <div className="row-between">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <span className="stat-icon-badge learn" style={{ width: 34, height: 34 }}>
              <Headphones size={18} />
            </span>
            <div>
              <h2 style={{ margin: 0, fontSize: 18, fontWeight: 800 }}>随身磨耳朵电台</h2>
              <div style={{ fontSize: 12, color: 'var(--muted)' }}>
                100% 离线系统 TTS 连播 · 通勤 / 睡前免手听背
              </div>
            </div>
          </div>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={() => {
              stopSpeaking();
              onClose();
            }}
            aria-label="关闭播放器"
          >
            <X size={16} />
          </button>
        </div>

        {!ttsOk && (
          <div style={{ fontSize: 13, color: 'var(--warn)' }}>
            当前浏览器暂不支持离线 Web Speech 语音接口。
          </div>
        )}

        {/* Playlist Source Tabs */}
        <div className="segmented" style={{ flexWrap: 'wrap', width: '100%' }}>
          {customPlaylist && (
            <button
              type="button"
              className={source === 'custom' ? 'active' : ''}
              onClick={() => setSource('custom')}
            >
              {customPlaylist.title} ({customPlaylist.words.length})
            </button>
          )}
          <button
            type="button"
            className={source === 'activeBook' ? 'active' : ''}
            onClick={() => setSource('activeBook')}
          >
            {activeBookName}
          </button>
          <button
            type="button"
            className={source === 'due' ? 'active' : ''}
            onClick={() => setSource('due')}
          >
            今日待复习
          </button>
          <button
            type="button"
            className={source === 'hard' ? 'active' : ''}
            onClick={() => setSource('hard')}
          >
            星标难词
          </button>
          <button
            type="button"
            className={source === 'learned' ? 'active' : ''}
            onClick={() => setSource('learned')}
          >
            全部已学
          </button>
        </div>

        {/* Now Playing Stage */}
        <div className={`walkman-stage ${playing ? 'playing' : ''}`}>
          {currentCard ? (
            <>
              <div className="row-between" style={{ width: '100%', fontSize: 12 }}>
                <span className="pill pill-learn">{stageLabel}</span>
                <span style={{ color: 'var(--muted)', fontVariantNumeric: 'tabular-nums' }}>
                  {currentIndex + 1} / {playlist.length}
                </span>
              </div>

              <div className="walkman-word">{currentCard.word}</div>

              {(currentCard.pronunciations.length > 0 || currentCard.phonetic) && (
                <div className="walkman-pron-row">
                  {(currentCard.pronunciations.length > 0
                    ? currentCard.pronunciations
                    : [{ phonetic: currentCard.phonetic }]
                  ).map((p, idx) => (
                    <span
                      key={`${p.pos ?? 'p'}-${idx}`}
                      className={`walkman-pron-pill ${
                        playing && activePronIdx === idx ? 'active' : ''
                      }`}
                    >
                      {p.pos && <strong>{p.pos}</strong>}
                      <span>{getDisplayPhonetic(p, settings.speechLang)}</span>
                    </span>
                  ))}
                </div>
              )}

              <div className="walkman-meaning">{currentCard.meaning}</div>

              {(() => {
                const exList =
                  currentCard.examples.length > 0
                    ? currentCard.examples
                    : currentCard.example
                    ? [{ en: currentCard.example, zh: '' }]
                    : [];
                const activeEx = exList[activeExampleIdx] ?? exList[0];
                if (!activeEx) return null;
                return (
                  <div className="walkman-example">
                    {exList.length > 1 && (
                      <div style={{ fontSize: 11, color: 'var(--learn)', fontWeight: 700, marginBottom: 4 }}>
                        例句 {Math.min(activeExampleIdx + 1, exList.length)} / {exList.length}
                      </div>
                    )}
                    <div>{activeEx.en}</div>
                    {activeEx.zh && (
                      <div style={{ fontSize: 12, opacity: 0.78, marginTop: 3 }}>
                        {activeEx.zh}
                      </div>
                    )}
                  </div>
                );
              })()}

              <div className="progress-track" style={{ width: '100%', marginTop: 6 }}>
                <div
                  className="progress-fill learn"
                  style={{
                    width: `${Math.round(((currentIndex + 1) / playlist.length) * 100)}%`,
                  }}
                />
              </div>
            </>
          ) : (
            <div style={{ padding: '26px 12px', color: 'var(--muted)', fontSize: 14 }}>
              该分类下暂无可播放单词，请切换其他播放列表。
            </div>
          )}
        </div>

        {/* Transport Controls */}
        <div className="walkman-controls">
          <button
            type="button"
            className={`btn btn-sm ${shuffle ? 'btn-learn' : 'btn-subtle'}`}
            onClick={() => setShuffle((v) => !v)}
            title="随机播放"
          >
            <Shuffle size={15} />
          </button>

          <button
            type="button"
            className="btn btn-subtle"
            disabled={playlist.length === 0}
            onClick={handlePrev}
            aria-label="上一词"
          >
            <SkipBack size={18} />
          </button>

          <button
            type="button"
            className="walkman-play-main"
            disabled={!ttsOk || playlist.length === 0}
            onClick={() => {
              setPlaying((p) => {
                const next = !p;
                if (next) {
                  ensureAudioKeepAlive(settings.bluetoothKeepAlive);
                } else {
                  stopAudioKeepAlive();
                }
                return next;
              });
            }}
            aria-label={playing ? '暂停' : '开始播放'}
          >
            {playing ? <Pause size={24} /> : <Play size={24} style={{ marginLeft: 2 }} />}
          </button>

          <button
            type="button"
            className="btn btn-subtle"
            disabled={playlist.length === 0}
            onClick={handleNext}
            aria-label="下一词"
          >
            <SkipForward size={18} />
          </button>

          <button
            type="button"
            className={`btn btn-sm ${loop ? 'btn-learn' : 'btn-subtle'}`}
            onClick={() => setLoop((v) => !v)}
            title="列表循环"
          >
            <Repeat size={15} />
          </button>
        </div>

        {/* Playback Settings */}
        <div
          className="card stack-sm"
          style={{ padding: 14, background: 'var(--surface-subtle)' }}
        >
          <div className="form-grid-2">
            <div>
              <label className="field-label">单词连读遍数</label>
              <select
                className="select"
                value={String(wordRepeats)}
                onChange={(e) => setWordRepeats(Number(e.target.value))}
              >
                <option value="1">朗读 1 遍</option>
                <option value="2">朗读 2 遍（推荐）</option>
                <option value="3">朗读 3 遍</option>
              </select>
            </div>
            <div>
              <label className="field-label">词间记忆停顿</label>
              <select
                className="select"
                value={String(pauseSec)}
                onChange={(e) => setPauseSec(Number(e.target.value))}
              >
                <option value="1">1.0 秒（快节奏）</option>
                <option value="1.5">1.5 秒（默认）</option>
                <option value="2.5">2.5 秒（思考缓冲）</option>
                <option value="4">4.0 秒（慢速跟读）</option>
              </select>
            </div>
            <div>
              <label className="field-label">播放语速：{rate.toFixed(1)}x</label>
              <input
                type="range"
                min="0.7"
                max="1.3"
                step="0.1"
                value={rate}
                onChange={(e) => setRate(Number(e.target.value))}
                style={{ width: '100%', accentColor: 'var(--learn)' }}
              />
            </div>
            <div>
              <label className="field-label">
                <Timer size={12} style={{ verticalAlign: '-2px', marginRight: 4 }} />
                定时休眠
                {sleepRemainingSec > 0 ? `（剩余 ${formatCountdown(sleepRemainingSec)}）` : ''}
              </label>
              <select
                className="select"
                value={String(sleepMinutes)}
                onChange={(e) => setSleepMinutes(Number(e.target.value))}
              >
                <option value="0">不定时</option>
                <option value="5">5 分钟后暂停</option>
                <option value="10">10 分钟后暂停</option>
                <option value="15">15 分钟后暂停</option>
                <option value="30">30 分钟后暂停</option>
              </select>
            </div>
          </div>

          <div className="row-wrap" style={{ gap: 16, marginTop: 4 }}>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
              <input
                type="checkbox"
                checked={readChinese}
                onChange={(e) => setReadChinese(e.target.checked)}
              />
              朗读中文释义
            </label>
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
              <input
                type="checkbox"
                checked={readExample}
                onChange={(e) => setReadExample(e.target.checked)}
              />
              朗读英文例句
            </label>
          </div>
        </div>
      </div>
    </div>
  );
}
