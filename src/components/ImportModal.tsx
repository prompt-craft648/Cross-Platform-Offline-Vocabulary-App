import { useMemo, useState, type DragEvent } from 'react';
import { AlertTriangle, Download, FileUp, Upload, X } from 'lucide-react';
import {
  decodeTextFileSmart,
  generateSampleCsv,
  generateSampleJson,
  generateSampleTxt,
  parseWordbookContent,
  type ColumnMapping,
  type DelimiterOption,
  type ParsedWordEntry,
} from '../core/parser';
import { validateBackupPayload } from '../db/storage';
import type { BackupPayload, WordBook, WordCard } from '../types/models';

export interface ImportSubmitPayload {
  targetMode: 'new' | 'existing';
  newBookName: string;
  existingBookId: string;
  duplicateStrategy: 'skip' | 'overwrite';
  entries: ParsedWordEntry[];
}

interface ImportModalProps {
  books: WordBook[];
  words: WordCard[];
  defaultBookId: string | null;
  onClose: () => void;
  onImport: (payload: ImportSubmitPayload) => Promise<void>;
  onRestoreBackupPayload?: (payload: BackupPayload) => Promise<void>;
}

function downloadTextFile(filename: string, content: string, mime: string) {
  const blob = new Blob(['\uFEFF' + content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

export function ImportModal({
  books,
  words,
  defaultBookId,
  onClose,
  onImport,
  onRestoreBackupPayload,
}: ImportModalProps) {
  const [rawText, setRawText] = useState('');
  const [fileName, setFileName] = useState('');
  const [dragging, setDragging] = useState(false);

  const [targetMode, setTargetMode] = useState<'new' | 'existing'>('new');
  const [newBookName, setNewBookName] = useState('');
  const [existingBookId, setExistingBookId] = useState(
    defaultBookId ?? books[0]?.id ?? ''
  );
  const [duplicateStrategy, setDuplicateStrategy] = useState<'skip' | 'overwrite'>('skip');

  const [delimiter, setDelimiter] = useState<DelimiterOption>('auto');
  const [hasHeaderMode, setHasHeaderMode] = useState<'auto' | 'yes' | 'no'>('auto');
  const [useCustomMapping, setUseCustomMapping] = useState(false);
  const [mapping, setMapping] = useState<ColumnMapping>({
    word: 0,
    phonetic: null,
    meaning: 1,
    example: null,
  });

  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');

  // Detect if user accidentally dropped a full BackupPayload JSON
  const detectedBackup = useMemo<BackupPayload | null>(() => {
    const trimmed = rawText.trim();
    if (!trimmed.startsWith('{')) return null;
    try {
      const obj = JSON.parse(trimmed) as unknown;
      return validateBackupPayload(obj) ? obj : null;
    } catch {
      return null;
    }
  }, [rawText]);

  const parsed = useMemo(() => {
    if (!rawText.trim() || detectedBackup) return null;
    return parseWordbookContent(rawText, {
      fileName: fileName || undefined,
      delimiter,
      hasHeader: hasHeaderMode === 'auto' ? undefined : hasHeaderMode === 'yes',
      mapping: useCustomMapping ? mapping : undefined,
    });
  }, [delimiter, detectedBackup, fileName, hasHeaderMode, mapping, rawText, useCustomMapping]);

  const duplicatePreview = useMemo(() => {
    if (!parsed || targetMode !== 'existing' || !existingBookId) return null;
    const existingSet = new Set(
      words
        .filter((w) => w.bookId === existingBookId)
        .map((w) => w.word.toLowerCase())
    );
    let dup = 0;
    const seenNew = new Set<string>();
    for (const e of parsed.entries) {
      const key = e.word.toLowerCase();
      if (existingSet.has(key) || seenNew.has(key)) {
        dup++;
      } else {
        seenNew.add(key);
      }
    }
    return { fresh: parsed.entries.length - dup, duplicate: dup };
  }, [existingBookId, parsed, targetMode, words]);

  const loadFile = async (file: File) => {
    const text = await decodeTextFileSmart(file);
    setFileName(file.name);
    setRawText(text);
    if (!newBookName.trim()) {
      const base = file.name.replace(/\.[^.]+$/, '');
      setNewBookName(base);
    }
    setErrorMsg('');
  };

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    const file = e.dataTransfer.files?.[0];
    if (file) void loadFile(file);
  };

  const handleSubmit = async () => {
    if (!parsed || parsed.entries.length === 0) {
      setErrorMsg('没有识别到有效单词，请检查格式或分隔符。');
      return;
    }
    if (targetMode === 'new' && !newBookName.trim()) {
      setErrorMsg('请输入新词书名称。');
      return;
    }
    if (targetMode === 'existing' && !existingBookId) {
      setErrorMsg('请选择目标词书。');
      return;
    }

    setSubmitting(true);
    setErrorMsg('');
    try {
      await onImport({
        targetMode,
        newBookName: newBookName.trim(),
        existingBookId,
        duplicateStrategy,
        entries: parsed.entries,
      });
      onClose();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : '导入失败，请重试');
    } finally {
      setSubmitting(false);
    }
  };

  const handleRestoreDetectedBackup = async () => {
    if (!detectedBackup || !onRestoreBackupPayload) return;
    if (
      !window.confirm(
        `检测到整库备份（含 ${detectedBackup.books.length} 本词书、${detectedBackup.words.length} 词）。恢复将覆盖当前设备数据，确定继续吗？`
      )
    ) {
      return;
    }
    setSubmitting(true);
    try {
      await onRestoreBackupPayload(detectedBackup);
      onClose();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : '备份恢复失败');
    } finally {
      setSubmitting(false);
    }
  };

  const maxCols = useMemo(() => {
    if (!parsed || parsed.sampleRows.length === 0) return 4;
    return Math.max(2, ...parsed.sampleRows.map((r) => r.length));
  }, [parsed]);

  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label="导入词书"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="modal-panel stack-md">
        <div className="row-between">
          <div>
            <h2 style={{ margin: 0, fontSize: 20, fontWeight: 800 }}>导入本地词书</h2>
            <div style={{ fontSize: 12, color: 'var(--muted)' }}>
              支持 TXT、CSV、TSV、JSON，自动兼容 UTF-8 / GBK 中文编码，纯本地解析
            </div>
          </div>
          <button
            type="button"
            className="btn btn-sm btn-subtle"
            onClick={onClose}
            aria-label="关闭弹窗"
          >
            <X size={16} />
          </button>
        </div>

        {/* File picker + sample downloads */}
        <div
          className={`dropzone ${dragging ? 'dragging' : ''}`}
          onDragOver={(e) => {
            e.preventDefault();
            setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={handleDrop}
        >
          <FileUp size={26} color="var(--learn)" />
          <div style={{ fontWeight: 700, marginTop: 6 }}>
            {fileName ? `已选择文件：${fileName}` : '拖拽词书文件到此处，或点击下方选择文件'}
          </div>
          <div className="row-wrap" style={{ justifyContent: 'center', marginTop: 10 }}>
            <label className="btn btn-sm btn-learn" style={{ cursor: 'pointer' }}>
              <Upload size={14} />
              选择本地文件
              <input
                type="file"
                accept=".txt,.csv,.tsv,.json"
                style={{ display: 'none' }}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) void loadFile(file);
                }}
              />
            </label>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() =>
                downloadTextFile('词书模板.csv', generateSampleCsv(), 'text/csv;charset=utf-8')
              }
            >
              <Download size={14} />
              下载 CSV 示例
            </button>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() =>
                downloadTextFile('词书模板.txt', generateSampleTxt(), 'text/plain;charset=utf-8')
              }
            >
              <Download size={14} />
              下载 TXT 示例
            </button>
            <button
              type="button"
              className="btn btn-sm btn-subtle"
              onClick={() =>
                downloadTextFile(
                  '词书完整模板.json',
                  generateSampleJson(),
                  'application/json;charset=utf-8'
                )
              }
            >
              <Download size={14} />
              下载 JSON 完整示例
            </button>
          </div>
        </div>

        {detectedBackup && (
          <div className="backup-reminder-banner">
            <div className="row-wrap" style={{ gap: 8 }}>
              <AlertTriangle size={18} color="var(--warn)" />
              <span style={{ fontSize: 13 }}>
                检测到这是一个「倍增词典」整库备份文件（含 {detectedBackup.books.length} 本词书、
                {detectedBackup.words.length} 词与学习记录）。
              </span>
            </div>
            {onRestoreBackupPayload && (
              <button
                type="button"
                className="btn btn-sm btn-learn"
                disabled={submitting}
                onClick={() => void handleRestoreDetectedBackup()}
              >
                直接恢复此备份
              </button>
            )}
          </div>
        )}

        <div>
          <label className="field-label" htmlFor="import-paste">
            或直接粘贴词表内容（每行一个单词）
          </label>
          <textarea
            id="import-paste"
            className="textarea"
            placeholder={'例如：\nresilient\t/rɪˈzɪliənt/\tadj. 有韧性的\tShe is resilient.\npragmatic - adj. 务实的'}
            value={rawText}
            onChange={(e) => setRawText(e.target.value)}
          />
        </div>

        {/* Target book & duplicate strategy */}
        <div className="form-grid-2">
          <div>
            <span className="field-label">导入目标</span>
            <div className="segmented" style={{ marginBottom: 8 }}>
              <button
                type="button"
                className={targetMode === 'new' ? 'active' : ''}
                onClick={() => setTargetMode('new')}
              >
                新建词书
              </button>
              {books.length > 0 && (
                <button
                  type="button"
                  className={targetMode === 'existing' ? 'active' : ''}
                  onClick={() => setTargetMode('existing')}
                >
                  追加到已有词书
                </button>
              )}
            </div>

            {targetMode === 'new' ? (
              <input
                className="input"
                placeholder="输入新词书名称（如：四级核心词）"
                value={newBookName}
                onChange={(e) => setNewBookName(e.target.value)}
              />
            ) : (
              <select
                className="select"
                value={existingBookId}
                onChange={(e) => setExistingBookId(e.target.value)}
              >
                {books.map((b) => (
                  <option key={b.id} value={b.id}>
                    {b.name}
                  </option>
                ))}
              </select>
            )}
          </div>

          <div>
            <span className="field-label">重复单词处理</span>
            <select
              className="select"
              value={duplicateStrategy}
              onChange={(e) =>
                setDuplicateStrategy(e.target.value as 'skip' | 'overwrite')
              }
            >
              <option value="skip">跳过重复单词（保留原有词条）</option>
              <option value="overwrite">覆盖释义与例句（保留学习进度）</option>
            </select>
          </div>
        </div>

        {/* Delimited format options */}
        {(!parsed || parsed.detectedFormat === 'delimited') && !detectedBackup && (
          <div className="card" style={{ padding: 14, background: 'var(--surface-subtle)' }}>
            <div className="form-grid-2">
              <div>
                <label className="field-label" htmlFor="delimiter-select">
                  分隔符
                </label>
                <select
                  id="delimiter-select"
                  className="select"
                  value={delimiter}
                  onChange={(e) => setDelimiter(e.target.value as DelimiterOption)}
                >
                  <option value="auto">
                    自动识别
                    {parsed?.detectedDelimiter ? `（当前：${parsed.detectedDelimiter}）` : ''}
                  </option>
                  <option value="tab">Tab 制表符 (\t)</option>
                  <option value="comma">逗号 (,)</option>
                  <option value="pipe">竖线 (|)</option>
                  <option value="dash">短横线 ( - )</option>
                  <option value="space">空格</option>
                </select>
              </div>

              <div>
                <label className="field-label" htmlFor="header-select">
                  首行表头
                </label>
                <select
                  id="header-select"
                  className="select"
                  value={hasHeaderMode}
                  onChange={(e) =>
                    setHasHeaderMode(e.target.value as 'auto' | 'yes' | 'no')
                  }
                >
                  <option value="auto">自动识别表头</option>
                  <option value="yes">第一行是表头（跳过）</option>
                  <option value="no">第一行就是单词（不跳过）</option>
                </select>
              </div>
            </div>

            <div style={{ marginTop: 10 }}>
              <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
                <input
                  type="checkbox"
                  checked={useCustomMapping}
                  onChange={(e) => setUseCustomMapping(e.target.checked)}
                />
                手动指定各列对应字段
              </label>

              {useCustomMapping && (
                <div className="mapping-grid">
                  {(
                    [
                      { key: 'word', label: '单词列', required: true },
                      { key: 'meaning', label: '中文释义列', required: true },
                      { key: 'phonetic', label: '音标列', required: false },
                      { key: 'englishMeaning', label: '英英释义列', required: false },
                      { key: 'example', label: '英文例句列', required: false },
                      { key: 'exampleZh', label: '例句翻译列', required: false },
                      { key: 'wordForms', label: '词形变化列', required: false },
                      { key: 'collocations', label: '固定搭配列', required: false },
                      { key: 'derivatives', label: '派生词列', required: false },
                      { key: 'synonyms', label: '近义词列', required: false },
                    ] as const
                  ).map((field) => {
                    const currentVal = mapping[field.key];
                    return (
                      <div key={field.key}>
                        <span className="field-label">{field.label}</span>
                        <select
                          className="select"
                          value={
                            currentVal === null || currentVal === undefined
                              ? 'none'
                              : String(currentVal)
                          }
                          onChange={(e) => {
                            const val =
                              e.target.value === 'none' ? null : Number(e.target.value);
                            setMapping((m) => ({
                              ...m,
                              [field.key]: field.required ? val ?? 0 : val,
                            }));
                          }}
                        >
                          {!field.required && <option value="none">无</option>}
                          {Array.from({ length: maxCols }, (_, i) => (
                            <option key={i} value={i}>
                              第 {i + 1} 列
                            </option>
                          ))}
                        </select>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        )}

        {/* Live Preview */}
        {parsed && (
          <div className="stack-sm">
            <div className="row-between" style={{ flexWrap: 'wrap' }}>
              <span style={{ fontSize: 13, fontWeight: 700 }}>
                解析预览：共识别 <span style={{ color: 'var(--learn)' }}>{parsed.entries.length}</span> 个单词
                {parsed.skippedCount > 0 && (
                  <span style={{ color: 'var(--muted)', fontWeight: 400 }}>
                    （跳过 {parsed.skippedCount} 行不完整数据）
                  </span>
                )}
              </span>
              {duplicatePreview && (
                <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                  预计新增 <strong style={{ color: 'var(--learn)' }}>{duplicatePreview.fresh}</strong> 词 ·
                  重复 <strong style={{ color: 'var(--warn)' }}>{duplicatePreview.duplicate}</strong> 词
                </span>
              )}
            </div>

            {parsed.entries.length > 0 && (
              <div className="table-wrap">
                <table className="preview-table">
                  <thead>
                    <tr>
                      <th>单词 / 音标</th>
                      <th>中英释义</th>
                      <th>双语例句</th>
                      <th>拓展词典字段</th>
                    </tr>
                  </thead>
                  <tbody>
                    {parsed.entries.slice(0, 6).map((item, idx) => (
                      <tr key={`${item.word}-${idx}`}>
                        <td>
                          <div style={{ fontWeight: 700 }}>{item.word}</div>
                          <div style={{ fontSize: 11, color: 'var(--muted)' }}>
                            {item.pronunciations.length > 0
                              ? item.pronunciations
                                  .map((p) => `${p.pos ? `${p.pos} ` : ''}${p.phonetic}`)
                                  .join(' / ')
                              : item.phonetic || '-'}
                          </div>
                        </td>
                        <td>
                          <div>{item.meaning}</div>
                          {item.englishMeaning && (
                            <div style={{ fontSize: 11, color: 'var(--muted)', marginTop: 2 }}>
                              EN: {item.englishMeaning}
                            </div>
                          )}
                        </td>
                        <td style={{ color: 'var(--muted)' }}>
                          {item.examples[0] ? (
                            <>
                              <div>{item.examples[0].en}</div>
                              {item.examples[0].zh && (
                                <div style={{ fontSize: 11 }}>{item.examples[0].zh}</div>
                              )}
                            </>
                          ) : (
                            '-'
                          )}
                        </td>
                        <td style={{ fontSize: 11, color: 'var(--muted)' }}>
                          {[
                            item.wordForms.length > 0 && `词形(${item.wordForms.length})`,
                            item.collocations.length > 0 && `搭配(${item.collocations.length})`,
                            item.derivatives.length > 0 && `派生(${item.derivatives.length})`,
                            item.synonyms.length > 0 && `近义(${item.synonyms.length})`,
                          ]
                            .filter(Boolean)
                            .join(' · ') || '基础字段'}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}

        {errorMsg && (
          <div
            style={{
              padding: '10px 12px',
              borderRadius: 10,
              background: 'var(--danger-soft)',
              color: 'var(--danger)',
              fontSize: 13,
              fontWeight: 600,
            }}
          >
            {errorMsg}
          </div>
        )}

        <div className="row-wrap" style={{ justifyContent: 'flex-end' }}>
          <button type="button" className="btn btn-subtle" onClick={onClose}>
            取消
          </button>
          <button
            type="button"
            className="btn btn-learn"
            disabled={submitting || !parsed || parsed.entries.length === 0}
            onClick={() => void handleSubmit()}
          >
            {submitting
              ? '正在导入...'
              : `确认导入 ${parsed?.entries.length ?? 0} 个单词`}
          </button>
        </div>
      </div>
    </div>
  );
}
