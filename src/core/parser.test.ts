import { describe, expect, it } from 'vitest';
import { BUILT_IN_BOOK_PACKS } from '../data/builtInBooks';
import { normalizeWordCard } from '../types/models';
import {
  exportWordsToCsv,
  generateSampleCsv,
  generateSampleJson,
  parseWordbookContent,
} from './parser';

describe('Wordbook parser', () => {
  it('parses rich CSV with BOM, quoted commas, multi-POS phonetics, and dictionary columns', () => {
    const csv = '\uFEFF' + generateSampleCsv();
    const res = parseWordbookContent(csv, { fileName: 'rich.csv' });

    expect(res.detectedFormat).toBe('delimited');
    expect(res.detectedDelimiter).toBe('comma');
    expect(res.entries).toHaveLength(2);

    const record = res.entries[0];
    expect(record.word).toBe('record');
    expect(record.pronunciations).toEqual([
      { pos: 'n.', phonetic: '/ˈrekɔːd/' },
      { pos: 'v.', phonetic: '/rɪˈkɔːd/' },
    ]);
    expect(record.englishMeaning).toContain('official written account');
    expect(record.examples).toEqual([
      {
        en: 'She set a new school record in the 100m race.',
        zh: '她在百米赛跑中创下了新的校纪录。',
      },
    ]);
    expect(record.wordForms).toEqual([
      { label: '复数', form: 'records' },
      { label: '过去式', form: 'recorded' },
      { label: '现在分词', form: 'recording' },
    ]);
    expect(record.collocations).toEqual([
      { phrase: 'break a record', meaning: '打破纪录' },
      { phrase: 'keep a record of', meaning: '记录下' },
    ]);
    expect(record.derivatives).toEqual([
      { word: 'recorder', pos: 'n.', meaning: '录音机' },
      { word: 'recording', pos: 'n.', meaning: '录音' },
    ]);
    expect(record.synonyms).toEqual([
      { word: 'log', pos: 'n.', meaning: '日志' },
      { word: 'document', pos: 'v.', meaning: '记录' },
    ]);
  });

  it('parses TSV and pipe-delimited text', () => {
    const tsv = 'diligent\t/ˈdɪlɪdʒənt/\tadj. 勤奋的\nconcise\t/kənˈsaɪs/\tadj. 简洁的';
    const res1 = parseWordbookContent(tsv);
    expect(res1.detectedDelimiter).toBe('tab');
    expect(res1.entries).toHaveLength(2);
    expect(res1.entries[1].phonetic).toBe('/kənˈsaɪs/');

    const piped = 'nuance | n. 细微差别 | Subtle nuance matters.';
    const res2 = parseWordbookContent(piped);
    expect(res2.detectedDelimiter).toBe('pipe');
    expect(res2.entries[0].word).toBe('nuance');
    expect(res2.entries[0].meaning).toBe('n. 细微差别');
    expect(res2.entries[0].examples).toEqual([{ en: 'Subtle nuance matters.', zh: '' }]);
  });

  it('parses word - meaning dash lines and custom column mapping', () => {
    const dashTxt = 'feasible - adj. 可行的\nviable - adj. 可实施的';
    const res = parseWordbookContent(dashTxt);
    expect(res.detectedDelimiter).toBe('dash');
    expect(res.entries).toHaveLength(2);
    expect(res.entries[0].word).toBe('feasible');
    expect(res.entries[0].meaning).toBe('adj. 可行的');

    const custom = parseWordbookContent('中文释义\tword_col\n有韧性的\tresilient', {
      delimiter: 'tab',
      hasHeader: true,
      mapping: { word: 1, phonetic: null, meaning: 0, example: null },
    });
    expect(custom.entries[0].word).toBe('resilient');
    expect(custom.entries[0].meaning).toBe('有韧性的');
  });

  it('parses rich JSON with multi-POS speakText, bilingual examples, and alias fields', () => {
    const sampleRes = parseWordbookContent(generateSampleJson(), { fileName: 'sample.json' });
    expect(sampleRes.detectedFormat).toBe('json');
    expect(sampleRes.entries).toHaveLength(1);
    expect(sampleRes.entries[0].pronunciations).toEqual([
      { pos: 'n.', phonetic: '/ˈrekɔːd/', speakText: 'a record' },
      { pos: 'v.', phonetic: '/rɪˈkɔːd/', speakText: 'to record' },
    ]);
    expect(sampleRes.entries[0].examples).toHaveLength(2);
    expect(sampleRes.entries[0].examples[0].zh).toContain('记录下来');
    expect(sampleRes.entries[0].collocations).toHaveLength(3);

    const aliasJson = JSON.stringify({
      words: [
        {
          headWord: 'catalyst',
          usphone: '/ˈkætəlɪst/',
          translations: [{ pos: 'n.', tran: '催化剂' }],
          enDef: 'something that precipitates change',
          sentence: 'A catalyst for change.',
          exampleZh: '变革的催化剂。',
          forms: '复数:catalysts',
          phrases: 'act as a catalyst=起到催化作用',
          derived: 'catalyze (v.) 催化',
          syn: 'spark=火花',
        },
        {
          word: 'incomplete-only-word',
        },
      ],
    });

    const res = parseWordbookContent(aliasJson, { fileName: 'book.json' });
    expect(res.entries).toHaveLength(1);
    expect(res.skippedCount).toBe(1);
    expect(res.entries[0].englishMeaning).toBe('something that precipitates change');
    expect(res.entries[0].examples).toEqual([
      { en: 'A catalyst for change.', zh: '变革的催化剂。' },
    ]);
    expect(res.entries[0].wordForms).toEqual([{ label: '复数', form: 'catalysts' }]);
    expect(res.entries[0].collocations).toEqual([
      { phrase: 'act as a catalyst', meaning: '起到催化作用' },
    ]);
    expect(res.entries[0].derivatives).toEqual([
      { word: 'catalyze', pos: 'v.', meaning: '催化' },
    ]);
    expect(res.entries[0].synonyms).toEqual([{ word: 'spark', meaning: '火花' }]);
  });

  it('round-trips WordCards through exportWordsToCsv and validates built-in offline packs', () => {
    const sampleCard = normalizeWordCard({
      id: 'w-csv',
      bookId: 'b-1',
      word: 'record',
      meaning: 'n. 记录；v. 录制',
      pronunciations: [
        { pos: 'n.', phonetic: '/ˈrekɔːd/' },
        { pos: 'v.', phonetic: '/rɪˈkɔːd/' },
      ],
      englishMeaning: 'a written account, or to store audio',
      examples: [{ en: 'Keep a record, please.', zh: '请做记录。' }],
      wordForms: [{ label: '过去式', form: 'recorded' }],
      collocations: [{ phrase: 'break a record', meaning: '打破纪录' }],
      derivatives: [{ word: 'recorder', pos: 'n.', meaning: '录音机' }],
      synonyms: [{ word: 'log', pos: 'n.', meaning: '日志' }],
      note: '注意名动重音不同',
      starred: true,
    });

    const csv = exportWordsToCsv([sampleCard]);
    const parsed = parseWordbookContent(csv, { fileName: 'export.csv' });
    expect(parsed.entries).toHaveLength(1);
    expect(parsed.entries[0].word).toBe('record');
    expect(parsed.entries[0].pronunciations).toHaveLength(2);
    expect(parsed.entries[0].examples[0].zh).toBe('请做记录。');
    expect(parsed.entries[0].collocations[0]).toEqual({
      phrase: 'break a record',
      meaning: '打破纪录',
    });

    expect(BUILT_IN_BOOK_PACKS.length).toBeGreaterThanOrEqual(4);
    for (const pack of BUILT_IN_BOOK_PACKS) {
      expect(pack.items.length).toBeGreaterThanOrEqual(25);
      for (const item of pack.items) {
        expect(item.word.trim().length).toBeGreaterThan(0);
        expect(item.meaning.trim().length).toBeGreaterThan(0);
        expect(item.pronunciations.length).toBeGreaterThan(0);
        expect(item.examples.length).toBeGreaterThan(0);
      }
    }
  });
});
