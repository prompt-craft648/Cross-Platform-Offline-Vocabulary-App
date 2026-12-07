import type {
  CollocationEntry,
  ExampleSentence,
  PronunciationEntry,
  RelatedWordEntry,
  WordCard,
  WordFormEntry,
} from '../types/models';

export interface ParsedWordEntry {
  word: string;
  phonetic: string;
  meaning: string;
  example: string;
  pronunciations: PronunciationEntry[];
  englishMeaning: string;
  examples: ExampleSentence[];
  wordForms: WordFormEntry[];
  collocations: CollocationEntry[];
  derivatives: RelatedWordEntry[];
  synonyms: RelatedWordEntry[];
}

export type DelimiterOption = 'auto' | 'tab' | 'comma' | 'pipe' | 'dash' | 'space';

export interface ColumnMapping {
  word: number;
  phonetic: number | null;
  meaning: number;
  englishMeaning?: number | null;
  example: number | null;
  exampleZh?: number | null;
  wordForms?: number | null;
  collocations?: number | null;
  derivatives?: number | null;
  synonyms?: number | null;
}

export interface ParseOptions {
  fileName?: string;
  delimiter?: DelimiterOption;
  hasHeader?: boolean;
  mapping?: ColumnMapping;
}

export interface ParseResult {
  entries: ParsedWordEntry[];
  skippedCount: number;
  detectedFormat: 'json' | 'delimited';
  detectedDelimiter?: Exclude<DelimiterOption, 'auto'>;
  sampleRows: string[][];
}

const DELIMITER_CHARS: Record<Exclude<DelimiterOption, 'auto' | 'dash' | 'space'>, string> = {
  tab: '\t',
  comma: ',',
  pipe: '|',
};

function normalizeText(raw: string): string {
  return raw.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
}

function splitMulti(str: string): string[] {
  return str
    .split(/[;；\n]+/)
    .map((s) => s.trim())
    .filter(Boolean);
}

/**
 * Parse shorthand like "n. /ˈrekɔːd/; v. /rɪˈkɔːd/" or "/rɪˈzɪliənt/".
 */
export function parsePronunciationsString(str: string): PronunciationEntry[] {
  const parts = splitMulti(str);
  const results: PronunciationEntry[] = [];
  for (const part of parts) {
    const m = part.match(
      /^(?:(n\.\/v\.|v\.\/n\.|n\.|v\.|vt\.|vi\.|adj\.|adv\.|prep\.|conj\.|pron\.|num\.|art\.|int\.|abbr\.)\s*)?(\/[^/]+\/|\[[^\]]+\]|.+)$/i
    );
    if (!m) continue;
    const pos = m[1]?.trim() || undefined;
    const phonetic = (m[2] ?? part).trim();
    if (phonetic) {
      results.push({ pos, phonetic });
    }
  }
  return results;
}

/**
 * Parse shorthand like "过去式:recorded; 复数:records".
 */
export function parseWordFormsString(str: string): WordFormEntry[] {
  const parts = splitMulti(str);
  const results: WordFormEntry[] = [];
  for (const part of parts) {
    const idx = part.search(/[:：=]/);
    if (idx > 0) {
      const label = part.slice(0, idx).trim();
      const form = part.slice(idx + 1).trim();
      if (label && form) results.push({ label, form });
    } else if (part) {
      results.push({ label: '变形', form: part });
    }
  }
  return results;
}

/**
 * Parse shorthand like "break a record=打破纪录; set a record=创造纪录".
 */
export function parseCollocationsString(str: string): CollocationEntry[] {
  const parts = splitMulti(str);
  const results: CollocationEntry[] = [];
  for (const part of parts) {
    const idx = part.search(/[=:：]/);
    if (idx > 0) {
      const phrase = part.slice(0, idx).trim();
      const meaning = part.slice(idx + 1).trim();
      if (phrase) results.push({ phrase, meaning });
    } else if (part) {
      results.push({ phrase: part, meaning: '' });
    }
  }
  return results;
}

/**
 * Parse shorthand like "recorder (n.) 录音机; recording n. 录音; log=日志; tough".
 */
export function parseRelatedWordsString(str: string): RelatedWordEntry[] {
  const parts = splitMulti(str);
  const results: RelatedWordEntry[] = [];
  for (const part of parts) {
    const eqIdx = part.search(/[=:：]/);
    if (eqIdx > 0) {
      const left = part.slice(0, eqIdx).trim();
      const meaning = part.slice(eqIdx + 1).trim();
      const m = left.match(/^([A-Za-z-]+(?:\s+[A-Za-z-]+)*)\s*(?:\(([^)]+)\)|([a-z]+\.))?$/i);
      if (m) {
        results.push({
          word: m[1].trim(),
          pos: (m[2] ?? m[3])?.trim() || undefined,
          meaning,
        });
      } else {
        results.push({ word: left, meaning });
      }
      continue;
    }

    const parenMatch = part.match(/^([A-Za-z-]+)\s*\(([^)]+)\)\s*(.*)$/);
    if (parenMatch) {
      results.push({
        word: parenMatch[1].trim(),
        pos: parenMatch[2].trim(),
        meaning: parenMatch[3].trim(),
      });
      continue;
    }

    const posMatch = part.match(
      /^([A-Za-z-]+)\s+(n\.|v\.|vt\.|vi\.|adj\.|adv\.|prep\.|conj\.)\s*(.*)$/i
    );
    if (posMatch) {
      results.push({
        word: posMatch[1].trim(),
        pos: posMatch[2].trim(),
        meaning: posMatch[3].trim(),
      });
      continue;
    }

    const spaceMatch = part.match(/^([A-Za-z-]+)\s+(.+)$/);
    if (spaceMatch) {
      results.push({
        word: spaceMatch[1].trim(),
        meaning: spaceMatch[2].trim(),
      });
    } else {
      results.push({ word: part, meaning: '' });
    }
  }
  return results;
}

export function detectFormat(content: string, fileName?: string): 'json' | 'delimited' {
  if (fileName && fileName.toLowerCase().endsWith('.json')) {
    return 'json';
  }
  const trimmed = normalizeText(content).trimStart();
  if (trimmed.startsWith('[') || trimmed.startsWith('{')) {
    return 'json';
  }
  return 'delimited';
}

export function parseCsvLine(line: string, sep: string): string[] {
  const result: string[] = [];
  let current = '';
  let inQuotes = false;

  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (inQuotes) {
      if (ch === '"') {
        if (i + 1 < line.length && line[i + 1] === '"') {
          current += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        current += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === sep) {
      result.push(current.trim());
      current = '';
    } else {
      current += ch;
    }
  }
  result.push(current.trim());
  return result;
}

function splitLine(line: string, delimiter: Exclude<DelimiterOption, 'auto'>): string[] {
  if (delimiter === 'dash') {
    const idx = line.indexOf(' - ');
    if (idx !== -1) {
      return [line.slice(0, idx).trim(), line.slice(idx + 3).trim()];
    }
    const bareIdx = line.indexOf('-');
    if (bareIdx > 0) {
      return [line.slice(0, bareIdx).trim(), line.slice(bareIdx + 1).trim()];
    }
    return [line.trim()];
  }
  if (delimiter === 'space') {
    const match = line.trim().match(/^(\S+)\s+(.+)$/);
    if (!match) return [line.trim()];
    return [match[1].trim(), match[2].trim()];
  }
  return parseCsvLine(line, DELIMITER_CHARS[delimiter]);
}

export function detectDelimiter(lines: string[]): Exclude<DelimiterOption, 'auto'> {
  const sample = lines.slice(0, 12);
  let tabHits = 0;
  let pipeHits = 0;
  let commaHits = 0;
  let dashHits = 0;

  for (const line of sample) {
    if (line.includes('\t')) tabHits++;
    if (line.includes('|')) pipeHits++;
    if (parseCsvLine(line, ',').length >= 2) commaHits++;
    if (/\s+-\s+/.test(line)) dashHits++;
  }

  if (tabHits >= Math.max(1, sample.length * 0.4)) return 'tab';
  if (pipeHits >= Math.max(1, sample.length * 0.4)) return 'pipe';
  if (commaHits >= Math.max(1, sample.length * 0.4)) return 'comma';
  if (dashHits >= Math.max(1, sample.length * 0.4)) return 'dash';
  return 'space';
}

function inferDefaultMapping(rows: string[][]): { hasHeader: boolean; mapping: ColumnMapping } {
  if (rows.length === 0) {
    return { hasHeader: false, mapping: { word: 0, phonetic: null, meaning: 1, example: null } };
  }

  const first = rows[0].map((c) => c.toLowerCase());
  const headerKeywords = [
    'word',
    'term',
    '单词',
    '词汇',
    'meaning',
    'trans',
    '释义',
    '中文',
    '翻译',
    'phonetic',
    'pronunciations',
    '音标',
    '发音',
    'example',
    '例句',
    'englishmeaning',
    '英英',
    '英译英',
    'wordforms',
    '词性变化',
    '词形',
    'collocations',
    '固定搭配',
    '搭配',
    'derivatives',
    '派生词',
    'synonyms',
    '近义词',
  ];
  const looksLikeHeader = first.some((cell) =>
    headerKeywords.some((kw) => cell === kw || cell.includes(kw))
  );

  if (looksLikeHeader) {
    const findExactOrIncludes = (exact: string[], includes: string[]) => {
      const eIdx = first.findIndex((c) => exact.includes(c));
      if (eIdx !== -1) return eIdx;
      return first.findIndex((c) => includes.some((k) => c.includes(k)));
    };

    const wordIdx = findExactOrIncludes(['word', 'term', 'english', '单词', '词汇'], ['word', '单词']);
    const phoneticIdx = findExactOrIncludes(
      ['phonetic', 'pronunciations', 'ipa', '音标', '发音'],
      ['phonetic', 'pronunciation', '音标', '发音']
    );
    const englishMeaningIdx = findExactOrIncludes(
      ['englishmeaning', 'enmeaning', 'endef', '英英释义', '英译英'],
      ['englishmeaning', '英英', '英译英']
    );
    const meaningIdx = first.findIndex(
      (c, idx) =>
        idx !== englishMeaningIdx &&
        ['meaning', 'translation', 'trans', 'definition', '释义', '中文', '翻译'].some(
          (k) => c === k || c.includes(k)
        )
    );
    const exampleZhIdx = findExactOrIncludes(
      ['examplezh', 'example_zh', 'exampletranslation', '例句翻译', '例句中文'],
      ['examplezh', '例句翻译', '例句中文']
    );
    const exampleIdx = first.findIndex(
      (c, idx) =>
        idx !== exampleZhIdx &&
        ['example', 'sentence', 'sample', '例句'].some((k) => c === k || c.includes(k))
    );
    const wordFormsIdx = findExactOrIncludes(
      ['wordforms', 'word_forms', 'forms', '词性变化', '词形变化'],
      ['wordform', '词性变化', '词形']
    );
    const collocationsIdx = findExactOrIncludes(
      ['collocations', 'phrases', '固定搭配', '搭配'],
      ['collocation', '搭配']
    );
    const derivativesIdx = findExactOrIncludes(
      ['derivatives', 'derived', '派生词'],
      ['derivative', '派生']
    );
    const synonymsIdx = findExactOrIncludes(
      ['synonyms', 'syn', '近义词'],
      ['synonym', '近义']
    );

    if (wordIdx !== -1 && meaningIdx !== -1) {
      return {
        hasHeader: true,
        mapping: {
          word: wordIdx,
          phonetic: phoneticIdx !== -1 ? phoneticIdx : null,
          meaning: meaningIdx,
          englishMeaning: englishMeaningIdx !== -1 ? englishMeaningIdx : null,
          example: exampleIdx !== -1 ? exampleIdx : null,
          exampleZh: exampleZhIdx !== -1 ? exampleZhIdx : null,
          wordForms: wordFormsIdx !== -1 ? wordFormsIdx : null,
          collocations: collocationsIdx !== -1 ? collocationsIdx : null,
          derivatives: derivativesIdx !== -1 ? derivativesIdx : null,
          synonyms: synonymsIdx !== -1 ? synonymsIdx : null,
        },
      };
    }
  }

  const dataRow = looksLikeHeader && rows.length > 1 ? rows[1] : rows[0];
  const colCount = dataRow.length;
  if (colCount >= 4) {
    return {
      hasHeader: looksLikeHeader,
      mapping: { word: 0, phonetic: 1, meaning: 2, example: 3 },
    };
  }
  if (colCount === 3) {
    const second = dataRow[1] || '';
    const looksLikePhonetic = /^[\/\[].*[\/\]]$/.test(second.trim()) || /[\/\[].+[\/\]]/.test(second);
    return {
      hasHeader: looksLikeHeader,
      mapping: looksLikePhonetic
        ? { word: 0, phonetic: 1, meaning: 2, example: null }
        : { word: 0, phonetic: null, meaning: 1, example: 2 },
    };
  }
  return {
    hasHeader: looksLikeHeader,
    mapping: { word: 0, phonetic: null, meaning: 1, example: null },
  };
}

function pickField(obj: Record<string, unknown>, keys: string[]): string {
  for (const key of keys) {
    const val = obj[key];
    if (typeof val === 'string' && val.trim()) {
      return val.trim();
    }
    if (Array.isArray(val) && val.length > 0) {
      const parts = val
        .map((item) => {
          if (typeof item === 'string') return item.trim();
          if (item && typeof item === 'object') {
            const rec = item as Record<string, unknown>;
            const pos = typeof rec.pos === 'string' ? `${rec.pos} ` : '';
            const txt =
              (typeof rec.tran === 'string' && rec.tran) ||
              (typeof rec.meaning === 'string' && rec.meaning) ||
              (typeof rec.cn === 'string' && rec.cn) ||
              (typeof rec.sContent === 'string' && rec.sContent) ||
              '';
            return `${pos}${txt}`.trim();
          }
          return '';
        })
        .filter(Boolean);
      if (parts.length > 0) return parts.join('；');
    }
  }
  return '';
}

function pickPronunciations(obj: Record<string, unknown>): PronunciationEntry[] {
  const raw = obj.pronunciations ?? obj.phonetics;
  if (Array.isArray(raw)) {
    const arr: PronunciationEntry[] = [];
    for (const item of raw) {
      if (typeof item === 'string') {
        arr.push(...parsePronunciationsString(item));
      } else if (item && typeof item === 'object') {
        const rec = item as Record<string, unknown>;
        const phonetic = typeof rec.phonetic === 'string' ? rec.phonetic.trim() : '';
        if (phonetic) {
          arr.push({
            pos: typeof rec.pos === 'string' && rec.pos.trim() ? rec.pos.trim() : undefined,
            phonetic,
            speakText:
              typeof rec.speakText === 'string' && rec.speakText.trim()
                ? rec.speakText.trim()
                : undefined,
          });
        }
      }
    }
    if (arr.length > 0) return arr;
  } else if (typeof raw === 'string' && raw.trim()) {
    return parsePronunciationsString(raw);
  }

  const single = pickField(obj, ['phonetic', 'usphone', 'ukphone', 'ipa', 'pronunciation']);
  return single ? parsePronunciationsString(single) : [];
}

function pickExamples(obj: Record<string, unknown>): ExampleSentence[] {
  const raw = obj.examples ?? obj.sentences;
  if (Array.isArray(raw)) {
    const arr: ExampleSentence[] = [];
    for (const item of raw) {
      if (typeof item === 'string' && item.trim()) {
        arr.push({ en: item.trim(), zh: '' });
      } else if (item && typeof item === 'object') {
        const rec = item as Record<string, unknown>;
        const en =
          (typeof rec.en === 'string' && rec.en.trim()) ||
          (typeof rec.sContent === 'string' && rec.sContent.trim()) ||
          (typeof rec.sentence === 'string' && rec.sentence.trim()) ||
          '';
        const zh =
          (typeof rec.zh === 'string' && rec.zh.trim()) ||
          (typeof rec.sCn === 'string' && rec.sCn.trim()) ||
          (typeof rec.translation === 'string' && rec.translation.trim()) ||
          '';
        if (en) arr.push({ en, zh });
      }
    }
    if (arr.length > 0) return arr;
  }

  const en = pickField(obj, ['example', 'sentence', 'sample', 'ex']);
  if (!en) return [];
  const zh = pickField(obj, ['exampleZh', 'example_zh', 'exampleTranslation', 'exZh']);
  return [{ en, zh }];
}

function pickWordForms(obj: Record<string, unknown>): WordFormEntry[] {
  const raw = obj.wordForms ?? obj.forms ?? obj.inflections;
  if (Array.isArray(raw)) {
    const arr: WordFormEntry[] = [];
    for (const item of raw) {
      if (typeof item === 'string') {
        arr.push(...parseWordFormsString(item));
      } else if (item && typeof item === 'object') {
        const rec = item as Record<string, unknown>;
        const label = typeof rec.label === 'string' ? rec.label.trim() : '';
        const form = typeof rec.form === 'string' ? rec.form.trim() : '';
        if (label && form) arr.push({ label, form });
      }
    }
    return arr;
  }
  if (typeof raw === 'string' && raw.trim()) {
    return parseWordFormsString(raw);
  }
  return [];
}

function pickCollocations(obj: Record<string, unknown>): CollocationEntry[] {
  const raw = obj.collocations ?? obj.phrases;
  if (Array.isArray(raw)) {
    const arr: CollocationEntry[] = [];
    for (const item of raw) {
      if (typeof item === 'string') {
        arr.push(...parseCollocationsString(item));
      } else if (item && typeof item === 'object') {
        const rec = item as Record<string, unknown>;
        const phrase =
          (typeof rec.phrase === 'string' && rec.phrase.trim()) ||
          (typeof rec.pContent === 'string' && rec.pContent.trim()) ||
          '';
        const meaning =
          (typeof rec.meaning === 'string' && rec.meaning.trim()) ||
          (typeof rec.pCn === 'string' && rec.pCn.trim()) ||
          '';
        if (phrase) arr.push({ phrase, meaning });
      }
    }
    return arr;
  }
  if (typeof raw === 'string' && raw.trim()) {
    return parseCollocationsString(raw);
  }
  return [];
}

function pickRelatedWords(obj: Record<string, unknown>, keys: string[]): RelatedWordEntry[] {
  for (const key of keys) {
    const raw = obj[key];
    if (Array.isArray(raw)) {
      const arr: RelatedWordEntry[] = [];
      for (const item of raw) {
        if (typeof item === 'string') {
          arr.push(...parseRelatedWordsString(item));
        } else if (item && typeof item === 'object') {
          const rec = item as Record<string, unknown>;
          const word =
            (typeof rec.word === 'string' && rec.word.trim()) ||
            (typeof rec.hwd === 'string' && rec.hwd.trim()) ||
            '';
          const pos = typeof rec.pos === 'string' && rec.pos.trim() ? rec.pos.trim() : undefined;
          const meaning =
            (typeof rec.meaning === 'string' && rec.meaning.trim()) ||
            (typeof rec.tran === 'string' && rec.tran.trim()) ||
            '';
          if (word) arr.push({ word, pos, meaning });
        }
      }
      if (arr.length > 0) return arr;
    } else if (typeof raw === 'string' && raw.trim()) {
      return parseRelatedWordsString(raw);
    }
  }
  return [];
}

function parseJsonContent(text: string): ParseResult {
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch {
    return { entries: [], skippedCount: 1, detectedFormat: 'json', sampleRows: [] };
  }

  let items: unknown[] = [];
  if (Array.isArray(raw)) {
    items = raw;
  } else if (raw && typeof raw === 'object') {
    const rec = raw as Record<string, unknown>;
    const candidate = rec.words ?? rec.items ?? rec.list ?? rec.data;
    if (Array.isArray(candidate)) {
      items = candidate;
    }
  }

  const entries: ParsedWordEntry[] = [];
  let skippedCount = 0;

  for (const item of items) {
    if (!item || typeof item !== 'object') {
      skippedCount++;
      continue;
    }
    const obj = item as Record<string, unknown>;
    const word = pickField(obj, ['word', 'term', 'en', 'headWord', 'english']);
    const meaning = pickField(obj, [
      'meaning',
      'translation',
      'trans',
      'translations',
      'definition',
      'cn',
      'zh',
      'chinese',
    ]);
    if (!word || !meaning) {
      skippedCount++;
      continue;
    }

    const pronunciations = pickPronunciations(obj);
    const englishMeaning = pickField(obj, [
      'englishMeaning',
      'enMeaning',
      'enDef',
      'definitionEn',
    ]);
    const examples = pickExamples(obj);
    const wordForms = pickWordForms(obj);
    const collocations = pickCollocations(obj);
    const derivatives = pickRelatedWords(obj, ['derivatives', 'derived']);
    const synonyms = pickRelatedWords(obj, ['synonyms', 'syn']);

    entries.push({
      word,
      phonetic: pronunciations[0]?.phonetic ?? '',
      meaning,
      example: examples[0]?.en ?? '',
      pronunciations,
      englishMeaning,
      examples,
      wordForms,
      collocations,
      derivatives,
      synonyms,
    });
  }

  const sampleRows = entries
    .slice(0, 8)
    .map((e) => [e.word, e.phonetic, e.meaning, e.example]);

  return {
    entries,
    skippedCount,
    detectedFormat: 'json',
    sampleRows,
  };
}

export function parseWordbookContent(content: string, options: ParseOptions = {}): ParseResult {
  const normalized = normalizeText(content).trim();
  if (!normalized) {
    return { entries: [], skippedCount: 0, detectedFormat: 'delimited', sampleRows: [] };
  }

  const format = detectFormat(normalized, options.fileName);
  if (format === 'json') {
    return parseJsonContent(normalized);
  }

  const lines = normalized
    .split('\n')
    .map((l) => l.trim())
    .filter((l) => l.length > 0 && !l.startsWith('#') && !l.startsWith('//'));

  if (lines.length === 0) {
    return { entries: [], skippedCount: 0, detectedFormat: 'delimited', sampleRows: [] };
  }

  const delimiter: Exclude<DelimiterOption, 'auto'> =
    !options.delimiter || options.delimiter === 'auto'
      ? detectDelimiter(lines)
      : options.delimiter;

  const rows = lines.map((line) => splitLine(line, delimiter));
  const inferred = inferDefaultMapping(rows);
  const hasHeader = options.hasHeader ?? inferred.hasHeader;
  const mapping = options.mapping ?? inferred.mapping;

  const startIndex = hasHeader ? 1 : 0;
  const entries: ParsedWordEntry[] = [];
  let skippedCount = 0;

  for (let i = startIndex; i < rows.length; i++) {
    const row = rows[i];
    const word = (row[mapping.word] ?? '').trim();
    const meaning = (row[mapping.meaning] ?? '').trim();
    if (!word || !meaning) {
      skippedCount++;
      continue;
    }

    const phoneticRaw =
      mapping.phonetic !== null ? (row[mapping.phonetic] ?? '').trim() : '';
    const pronunciations = phoneticRaw ? parsePronunciationsString(phoneticRaw) : [];

    const englishMeaning =
      mapping.englishMeaning != null ? (row[mapping.englishMeaning] ?? '').trim() : '';

    const exampleEn =
      mapping.example !== null ? (row[mapping.example] ?? '').trim() : '';
    const exampleZh =
      mapping.exampleZh != null ? (row[mapping.exampleZh] ?? '').trim() : '';
    const examples: ExampleSentence[] = exampleEn ? [{ en: exampleEn, zh: exampleZh }] : [];

    const wordFormsRaw =
      mapping.wordForms != null ? (row[mapping.wordForms] ?? '').trim() : '';
    const collocationsRaw =
      mapping.collocations != null ? (row[mapping.collocations] ?? '').trim() : '';
    const derivativesRaw =
      mapping.derivatives != null ? (row[mapping.derivatives] ?? '').trim() : '';
    const synonymsRaw =
      mapping.synonyms != null ? (row[mapping.synonyms] ?? '').trim() : '';

    entries.push({
      word,
      phonetic: pronunciations[0]?.phonetic ?? phoneticRaw,
      meaning,
      example: exampleEn,
      pronunciations,
      englishMeaning,
      examples,
      wordForms: wordFormsRaw ? parseWordFormsString(wordFormsRaw) : [],
      collocations: collocationsRaw ? parseCollocationsString(collocationsRaw) : [],
      derivatives: derivativesRaw ? parseRelatedWordsString(derivativesRaw) : [],
      synonyms: synonymsRaw ? parseRelatedWordsString(synonymsRaw) : [],
    });
  }

  return {
    entries,
    skippedCount,
    detectedFormat: 'delimited',
    detectedDelimiter: delimiter,
    sampleRows: rows.slice(0, 8),
  };
}

export function generateSampleCsv(): string {
  return [
    'word,phonetic,meaning,englishMeaning,example,exampleZh,wordForms,collocations,derivatives,synonyms',
    'record,"n. /ˈrekɔːd/; v. /rɪˈkɔːd/","n. 记录；唱片 v. 记录；录制","n. an official written account or music disc; v. to write down or store sound/video",She set a new school record in the 100m race.,她在百米赛跑中创下了新的校纪录。,复数:records; 过去式:recorded; 现在分词:recording,break a record=打破纪录; keep a record of=记录下,recorder (n.) 录音机; recording (n.) 录音,log (n.) 日志; document (v.) 记录',
    'pragmatic,/præɡˈmætɪk/,adj. 务实的；实用主义的,dealing with things sensibly and realistically based on practical considerations,"We need a pragmatic approach, not just theory.",我们需要务实的方法，而不仅仅是理论。,副词:pragmatically,a pragmatic approach=务实的方法; pragmatic solution=实用方案,pragmatism (n.) 实用主义; pragmatist (n.) 实用主义者,practical (adj.) 实际的; realistic (adj.) 现实的',
  ].join('\n');
}

export function generateSampleTxt(): string {
  return [
    '# 格式说明：支持 Tab / 逗号 / 竖线 | / 短横线 - 分隔',
    'word\tphonetic\tmeaning\tenglishMeaning\texample\texampleZh\tcollocations',
    'present\tn. /ˈpreznt/; v. /prɪˈzent/\tn. 礼物；现在 v. 赠送；展示\tn. a gift or the current time; v. to give or show formally\tShe will present her research tomorrow.\t她明天将展示她的研究成果。\tat present=目前；现在; present sth to sb=向某人赠送/呈交',
    'diligent\t/ˈdɪlɪdʒənt/\tadj. 勤奋的；用功的\thaving or showing care and conscientiousness in one\'s work\tDiligent practice leads to steady progress.\t勤奋的练习会带来稳步进步。\tdiligent effort=不懈努力',
  ].join('\n');
}

export function generateSampleJson(): string {
  return JSON.stringify(
    [
      {
        word: 'record',
        pronunciations: [
          { pos: 'n.', phonetic: '/ˈrekɔːd/', speakText: 'a record' },
          { pos: 'v.', phonetic: '/rɪˈkɔːd/', speakText: 'to record' },
        ],
        meaning: 'n. 记录；最高纪录；唱片 v. 记录；录制',
        englishMeaning:
          'n. an official account or best achievement; v. to write down information or capture audio/video.',
        examples: [
          {
            en: 'Please keep a record of every word you learn today.',
            zh: '请把你今天学过的每个单词都记录下来。',
          },
          {
            en: 'The studio will record her new album next month.',
            zh: '录音室下个月将录制她的新专辑。',
          },
        ],
        wordForms: [
          { label: '复数', form: 'records' },
          { label: '过去式', form: 'recorded' },
          { label: '现在分词', form: 'recording' },
        ],
        collocations: [
          { phrase: 'break a record', meaning: '打破纪录' },
          { phrase: 'keep a record of', meaning: '把……记录下来' },
          { phrase: 'on the record', meaning: '公开记录在案的' },
        ],
        derivatives: [
          { word: 'recorder', pos: 'n.', meaning: '录音机；记录员' },
          { word: 'recording', pos: 'n.', meaning: '录音；录像' },
        ],
        synonyms: [
          { word: 'document', pos: 'v./n.', meaning: '记录；文献' },
          { word: 'register', pos: 'v./n.', meaning: '登记；记录' },
        ],
      },
    ],
    null,
    2
  );
}

function escapeCsvCell(val: string): string {
  const s = val ?? '';
  if (/[",\r\n]/.test(s)) {
    return `"${s.replace(/"/g, '""')}"`;
  }
  return s;
}

/**
 * Export an array of WordCards to Excel-compatible RFC-4180 CSV with full dictionary fields.
 */
export function exportWordsToCsv(words: WordCard[]): string {
  const headers = [
    'word',
    'phonetic',
    'meaning',
    'englishMeaning',
    'example',
    'exampleZh',
    'wordForms',
    'collocations',
    'derivatives',
    'synonyms',
    'note',
    'starred',
  ];
  const lines = [headers.join(',')];

  for (const w of words) {
    const phonetic =
      w.pronunciations.length > 0
        ? w.pronunciations
            .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
            .join('; ')
        : w.phonetic;
    const ex = w.examples[0] ?? (w.example ? { en: w.example, zh: '' } : null);
    const wordForms = w.wordForms.map((wf) => `${wf.label}:${wf.form}`).join('; ');
    const collocations = w.collocations
      .map((c) => (c.meaning ? `${c.phrase}=${c.meaning}` : c.phrase))
      .join('; ');
    const derivatives = w.derivatives
      .map((d) => `${d.word}${d.pos ? ` (${d.pos})` : ''}${d.meaning ? ` ${d.meaning}` : ''}`)
      .join('; ');
    const synonyms = w.synonyms
      .map((s) => `${s.word}${s.pos ? ` (${s.pos})` : ''}${s.meaning ? ` ${s.meaning}` : ''}`)
      .join('; ');

    const row = [
      w.word,
      phonetic,
      w.meaning,
      w.englishMeaning,
      ex?.en ?? '',
      ex?.zh ?? '',
      wordForms,
      collocations,
      derivatives,
      synonyms,
      w.note,
      w.starred ? '1' : '0',
    ].map(escapeCsvCell);

    lines.push(row.join(','));
  }

  return lines.join('\n');
}

/**
 * Decode a local text file as UTF-8 first, automatically falling back to GBK/GB18030
 * when Chinese Windows ANSI/CSV files contain replacement characters (\uFFFD).
 */
export async function decodeTextFileSmart(file: File): Promise<string> {
  if (typeof file.arrayBuffer !== 'function' || typeof TextDecoder === 'undefined') {
    return file.text();
  }
  const buffer = await file.arrayBuffer();
  const utf8 = new TextDecoder('utf-8', { fatal: false }).decode(buffer);
  if (!utf8.includes('\uFFFD')) {
    return utf8;
  }
  for (const enc of ['gb18030', 'gbk']) {
    try {
      const decoded = new TextDecoder(enc, { fatal: false }).decode(buffer);
      if (decoded && !decoded.includes('\uFFFD')) {
        return decoded;
      }
    } catch {
      // Encoding unsupported in this environment; try next
    }
  }
  return utf8;
}
