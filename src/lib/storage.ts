import type {
  AudioClip,
  AudioClipMeta,
  DaySummary,
  PendingChunk,
  RecorderSettings,
  SpeakerProfile,
  TranscriptSegment,
} from '../types';
import { DEFAULT_SETTINGS } from '../types';

const DB_NAME = 'daglog_db';
const DB_VERSION = 2;
const SETTINGS_KEY = 'daglog_settings_v3';
const PREV_SETTINGS_KEY = 'daglog_settings_v2';
const LEGACY_SETTINGS_KEY = 'daglog_settings_v1';

const STORES = {
  segments: 'segments',
  speakers: 'speakers',
  summaries: 'summaries',
  queue: 'queue',
  audioClips: 'audioClips',
} as const;

let dbPromise: Promise<IDBDatabase> | null = null;

function openDB(): Promise<IDBDatabase> {
  if (dbPromise) return dbPromise;

  dbPromise = new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, DB_VERSION);

    request.onupgradeneeded = () => {
      const db = request.result;
      if (!db.objectStoreNames.contains(STORES.segments)) {
        const segStore = db.createObjectStore(STORES.segments, { keyPath: 'id' });
        segStore.createIndex('dateKey', 'dateKey', { unique: false });
      }
      if (!db.objectStoreNames.contains(STORES.speakers)) {
        db.createObjectStore(STORES.speakers, { keyPath: 'id' });
      }
      if (!db.objectStoreNames.contains(STORES.summaries)) {
        db.createObjectStore(STORES.summaries, { keyPath: 'dateKey' });
      }
      if (!db.objectStoreNames.contains(STORES.queue)) {
        db.createObjectStore(STORES.queue, { keyPath: 'id' });
      }
      if (!db.objectStoreNames.contains(STORES.audioClips)) {
        const clipStore = db.createObjectStore(STORES.audioClips, { keyPath: 'id' });
        clipStore.createIndex('dateKey', 'dateKey', { unique: false });
        clipStore.createIndex('hourKey', 'hourKey', { unique: false });
      }
    };

    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });

  return dbPromise;
}

function getAll<T>(storeName: string): Promise<T[]> {
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readonly');
        const store = tx.objectStore(storeName);
        const req = store.getAll();
        req.onsuccess = () => resolve((req.result as T[]) ?? []);
        req.onerror = () => reject(req.error);
      })
  );
}

function getOne<T>(storeName: string, key: string): Promise<T | undefined> {
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readonly');
        const req = tx.objectStore(storeName).get(key);
        req.onsuccess = () => resolve(req.result as T | undefined);
        req.onerror = () => reject(req.error);
      })
  );
}

function putOne<T>(storeName: string, value: T): Promise<void> {
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readwrite');
        const store = tx.objectStore(storeName);
        store.put(value);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      })
  );
}

function putMany<T>(storeName: string, values: T[]): Promise<void> {
  if (values.length === 0) return Promise.resolve();
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readwrite');
        const store = tx.objectStore(storeName);
        for (const item of values) {
          store.put(item);
        }
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      })
  );
}

function deleteOne(storeName: string, key: string): Promise<void> {
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readwrite');
        tx.objectStore(storeName).delete(key);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      })
  );
}

function clearStore(storeName: string): Promise<void> {
  return openDB().then(
    (db) =>
      new Promise((resolve, reject) => {
        const tx = db.transaction(storeName, 'readwrite');
        tx.objectStore(storeName).clear();
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      })
  );
}

export async function loadAllAudioClipMeta(): Promise<AudioClipMeta[]> {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORES.audioClips, 'readonly');
    const store = tx.objectStore(STORES.audioClips);
    const items: AudioClipMeta[] = [];
    const req = store.openCursor();
    req.onsuccess = () => {
      const cursor = req.result;
      if (cursor) {
        const val = cursor.value as AudioClip;
        items.push({
          id: val.id,
          dateKey: val.dateKey,
          hourKey: val.hourKey,
          startTimeIso: val.startTimeIso,
          durationSec: val.durationSec,
          mimeType: val.mimeType,
          sizeBytes: val.sizeBytes ?? val.blob?.size ?? 0,
          source: val.source,
        });
        cursor.continue();
      } else {
        resolve(items);
      }
    };
    req.onerror = () => reject(req.error);
  });
}

export async function loadAllData() {
  const [rawSegments, speakers, summaries, queue, audioClipMeta] = await Promise.all([
    getAll<TranscriptSegment>(STORES.segments),
    getAll<SpeakerProfile>(STORES.speakers),
    getAll<DaySummary>(STORES.summaries),
    getAll<PendingChunk>(STORES.queue),
    loadAllAudioClipMeta(),
  ]);

  // Deduplicate segments by chunkId (keeping latest) or signature (startTimeIso + text)
  const seenChunkIds = new Set<string>();
  const seenSignatures = new Set<string>();
  const dedupedSegments: TranscriptSegment[] = [];
  const sortedRaw = [...rawSegments].sort((a, b) => b.startTimeIso.localeCompare(a.startTimeIso) || b.id.localeCompare(a.id));
  for (const seg of sortedRaw) {
    const chunkKey = seg.chunkId ? seg.chunkId.trim() : '';
    const sig = `${seg.startTimeIso}|${seg.text.trim().toLowerCase()}`;
    if (chunkKey) {
      if (seenChunkIds.has(chunkKey)) continue;
      seenChunkIds.add(chunkKey);
    } else {
      if (seenSignatures.has(sig)) continue;
      seenSignatures.add(sig);
    }
    dedupedSegments.push(seg);
  }
  dedupedSegments.sort(compareSegmentsChronologically);
  const segments = dedupedSegments;

  const orderChanged = segments.length !== rawSegments.length || segments.some((s, i) => s.id !== rawSegments[i]?.id);
  if (orderChanged && segments.length > 0) {
    void saveSegments(segments).catch(() => {});
  }

  queue.sort((a, b) => Date.parse(a.startTimeIso) - Date.parse(b.startTimeIso) || a.startTimeIso.localeCompare(b.startTimeIso));
  audioClipMeta.sort((a, b) => Date.parse(a.startTimeIso) - Date.parse(b.startTimeIso) || a.startTimeIso.localeCompare(b.startTimeIso));

  return { segments, speakers, summaries, queue, audioClipMeta };
}

export const saveSegments = (segments: TranscriptSegment[]) => putMany(STORES.segments, segments);
export const saveSegment = (segment: TranscriptSegment) => putOne(STORES.segments, segment);
export const removeSegment = (id: string) => deleteOne(STORES.segments, id);

export const saveSpeakers = (speakers: SpeakerProfile[]) => putMany(STORES.speakers, speakers);
export const saveSpeaker = (speaker: SpeakerProfile) => putOne(STORES.speakers, speaker);
export const removeSpeaker = (id: string) => deleteOne(STORES.speakers, id);

export const saveSummary = (summary: DaySummary) => putOne(STORES.summaries, summary);
export const removeSummary = (dateKey: string) => deleteOne(STORES.summaries, dateKey);

export const savePendingChunk = (chunk: PendingChunk) => putOne(STORES.queue, chunk);
export const removePendingChunk = (id: string) => deleteOne(STORES.queue, id);

export const saveAudioClip = (clip: AudioClip) => putOne(STORES.audioClips, clip);
export const getAudioClip = (id: string) => getOne<AudioClip>(STORES.audioClips, id);
export const removeAudioClip = (id: string) => deleteOne(STORES.audioClips, id);
export const clearAudioClips = () => clearStore(STORES.audioClips);

export async function clearAllData() {
  await Promise.all([
    clearStore(STORES.segments),
    clearStore(STORES.speakers),
    clearStore(STORES.summaries),
    clearStore(STORES.queue),
    clearStore(STORES.audioClips),
  ]);
}

export function loadSettings(): RecorderSettings {
  try {
    const rawV3 = localStorage.getItem(SETTINGS_KEY);
    if (rawV3) {
      const parsed = JSON.parse(rawV3) as Partial<RecorderSettings>;
      return {
        ...DEFAULT_SETTINGS,
        ...parsed,
        chunkDurationSec: 900,
      };
    }
    const rawV2 = localStorage.getItem(PREV_SETTINGS_KEY);
    if (rawV2) {
      const parsed = JSON.parse(rawV2) as Partial<RecorderSettings>;
      return {
        ...DEFAULT_SETTINGS,
        ...parsed,
        chunkDurationSec: 900,
      };
    }
    const rawV1 = localStorage.getItem(LEGACY_SETTINGS_KEY);
    if (rawV1) {
      const parsed = JSON.parse(rawV1) as Partial<RecorderSettings>;
      return {
        ...DEFAULT_SETTINGS,
        ...parsed,
        chunkDurationSec: 900,
        darkMode: true,
      };
    }
    return { ...DEFAULT_SETTINGS };
  } catch {
    return { ...DEFAULT_SETTINGS };
  }
}

export function saveSettings(settings: RecorderSettings) {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify({ ...settings, chunkDurationSec: 900 }));
  } catch {
    // Ignore storage quota errors
  }
}

export function getLocalDateKey(isoOrDate: string | Date = new Date()): string {
  const d = typeof isoOrDate === 'string' ? new Date(isoOrDate) : isoOrDate;
  const year = d.getFullYear();
  const month = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function getLocalHourKey(isoOrDate: string | Date = new Date()): string {
  const d = typeof isoOrDate === 'string' ? new Date(isoOrDate) : isoOrDate;
  const dateKey = getLocalDateKey(d);
  const hour = String(d.getHours()).padStart(2, '0');
  return `${dateKey}T${hour}`;
}

export function getSegmentHourKey(seg: TranscriptSegment): string {
  return getLocalHourKey(seg.startTimeIso) || seg.hourKey || '';
}

function extractSegmentSequenceIndex(id: string): number {
  const m = id.match(/(?:^|-)seg-(\d+)(?:-|$)/);
  if (!m) return Number.MAX_SAFE_INTEGER;
  const n = Number(m[1]);
  return Number.isFinite(n) ? n : Number.MAX_SAFE_INTEGER;
}

export function compareSegmentsChronologically(a: TranscriptSegment, b: TranscriptSegment): number {
  const ta = Date.parse(a.startTimeIso);
  const tb = Date.parse(b.startTimeIso);
  if (Number.isFinite(ta) && Number.isFinite(tb) && ta !== tb) {
    return ta - tb;
  }
  const oa: number = typeof a.offsetStartSec === 'number' && Number.isFinite(a.offsetStartSec) ? a.offsetStartSec : 0;
  const ob: number = typeof b.offsetStartSec === 'number' && Number.isFinite(b.offsetStartSec) ? b.offsetStartSec : 0;
  if (oa !== ob) return oa - ob;
  const ia = extractSegmentSequenceIndex(a.id);
  const ib = extractSegmentSequenceIndex(b.id);
  if (ia !== ib) return ia - ib;
  const isoCmp = a.startTimeIso.localeCompare(b.startTimeIso);
  if (isoCmp !== 0) return isoCmp;
  return a.id.localeCompare(b.id);
}

export function formatHourRange(hourKey: string): string {
  const parts = hourKey.split('T');
  const hh = Number(parts[1] ?? '0');
  const start = String(hh).padStart(2, '0');
  const end = String((hh + 1) % 24).padStart(2, '0');
  return `${start}:00 – ${end}:00`;
}

export function formatHourFileTag(hourKey: string): string {
  const [datePart, hh = '00'] = hourKey.split('T');
  return `${datePart}-${hh}u`;
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatDutchDate(dateKey: string): string {
  const today = getLocalDateKey();
  if (dateKey === today) return 'Vandaag';
  const yesterdayDate = new Date();
  yesterdayDate.setDate(yesterdayDate.getDate() - 1);
  if (dateKey === getLocalDateKey(yesterdayDate)) return 'Gisteren';

  const [y, m, d] = dateKey.split('-').map(Number);
  const dateObj = new Date(y, (m || 1) - 1, d || 1);
  return dateObj.toLocaleDateString('nl-NL', {
    weekday: 'short',
    day: 'numeric',
    month: 'long',
  });
}

export function formatClockTime(iso: string): string {
  return new Date(iso).toLocaleTimeString('nl-NL', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export function formatShortTime(iso: string): string {
  return new Date(iso).toLocaleTimeString('nl-NL', {
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function formatDuration(seconds: number): string {
  const total = Math.max(0, Math.round(seconds));
  const hrs = Math.floor(total / 3600);
  const mins = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  if (hrs > 0) {
    return `${hrs}u ${String(mins).padStart(2, '0')}m`;
  }
  if (mins > 0) {
    return `${mins}m ${String(secs).padStart(2, '0')}s`;
  }
  return `${secs}s`;
}

export function formatTimer(seconds: number): string {
  const total = Math.max(0, Math.floor(seconds));
  const hrs = Math.floor(total / 3600);
  const mins = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}
