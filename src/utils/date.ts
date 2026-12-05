/**
 * Return local calendar date key in YYYY-MM-DD without UTC timezone shift.
 */
export function getLocalDateKey(date: Date = new Date()): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

/**
 * Parse a YYYY-MM-DD key into a local midnight Date object.
 */
export function parseLocalDateKey(dateKey: string): Date {
  const [y, m, d] = dateKey.split('-').map(Number);
  return new Date(y, (m || 1) - 1, d || 1);
}

/**
 * Add calendar days to a YYYY-MM-DD local date key.
 */
export function addLocalDays(dateKey: string, days: number): string {
  const dt = parseLocalDateKey(dateKey);
  dt.setDate(dt.getDate() + days);
  return getLocalDateKey(dt);
}

/**
 * Compute calendar day difference (toKey - fromKey).
 */
export function diffLocalDays(fromKey: string, toKey: string): number {
  const a = parseLocalDateKey(fromKey);
  const b = parseLocalDateKey(toKey);
  const msPerDay = 24 * 60 * 60 * 1000;
  return Math.round((b.getTime() - a.getTime()) / msPerDay);
}

/**
 * Format YYYY-MM-DD for compact display relative to todayKey.
 */
export function formatShortDate(dateKey: string, todayKey: string = getLocalDateKey()): string {
  const diff = diffLocalDays(todayKey, dateKey);
  if (diff === 0) return '今天';
  if (diff === 1) return '明天';
  if (diff === -1) return '昨天';
  const parts = dateKey.split('-');
  return `${Number(parts[1])}/${Number(parts[2])}`;
}
