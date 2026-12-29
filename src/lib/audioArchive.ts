import type { AudioClip } from '../types';

const DUTCH_MONTHS = [
  'januari',
  'februari',
  'maart',
  'april',
  'mei',
  'juni',
  'juli',
  'augustus',
  'september',
  'oktober',
  'november',
  'december',
] as const;

export interface DutchArchivePathInfo {
  monthFolder: string; // e.g. "december 26"
  dayFolder: string; // e.g. "29-december26"
  hourPrefix: string; // e.g. "8-9U"
  fileName: string; // e.g. "8-9U_08u15.webm"
  relativeDir: string; // e.g. "Daglog/december 26/29-december26"
}

export function extensionForMimeType(mimeType: string): string {
  const lower = (mimeType || '').toLowerCase();
  if (lower.includes('mp4') || lower.includes('m4a') || lower.includes('aac')) return 'm4a';
  if (lower.includes('ogg') || lower.includes('opus')) return 'ogg';
  if (lower.includes('mpeg') || lower.includes('mp3')) return 'mp3';
  if (lower.includes('wav')) return 'wav';
  return 'webm';
}

export function getDutchArchivePathInfo(
  isoOrDate: string | Date,
  mimeType = 'audio/mp4'
): DutchArchivePathInfo {
  const d = typeof isoOrDate === 'string' ? new Date(isoOrDate) : isoOrDate;
  const monthName = DUTCH_MONTHS[d.getMonth()] ?? 'januari';
  const year2 = String(d.getFullYear() % 100).padStart(2, '0');
  const day = d.getDate();
  const startHour = d.getHours();
  const endHour = startHour + 1;
  const minute = String(d.getMinutes()).padStart(2, '0');
  const hourPad = String(startHour).padStart(2, '0');
  const ext = extensionForMimeType(mimeType);

  const monthFolder = `${monthName} ${year2}`;
  const dayFolder = `${day}-${monthName}${year2}`;
  const hourPrefix = `${startHour}-${endHour}U`;
  const fileName = `${hourPrefix}_${hourPad}u${minute}.${ext}`;
  const relativeDir = `Daglog/${monthFolder}/${dayFolder}`;

  return {
    monthFolder,
    dayFolder,
    hourPrefix,
    fileName,
    relativeDir,
  };
}

export function downloadAudioClipBlob(clip: AudioClip, customName?: string): string {
  const info = getDutchArchivePathInfo(clip.startTimeIso, clip.mimeType);
  const fileName = customName || info.fileName;
  const url = URL.createObjectURL(clip.blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  window.setTimeout(() => URL.revokeObjectURL(url), 1500);
  return fileName;
}

export interface DirectoryHandleLike {
  name: string;
  getDirectoryHandle: (
    name: string,
    options?: { create?: boolean }
  ) => Promise<DirectoryHandleLike>;
  getFileHandle: (
    name: string,
    options?: { create?: boolean }
  ) => Promise<{
    createWritable: () => Promise<{
      write: (data: Blob) => Promise<void>;
      close: () => Promise<void>;
    }>;
  }>;
}

export function supportsDirectoryArchive(): boolean {
  return typeof window !== 'undefined' && 'showDirectoryPicker' in window;
}

export async function pickAudioArchiveDirectory(): Promise<DirectoryHandleLike | null> {
  const picker = (
    window as unknown as {
      showDirectoryPicker?: (opts?: { mode?: 'readwrite' }) => Promise<DirectoryHandleLike>;
    }
  ).showDirectoryPicker;
  if (!picker) return null;
  try {
    return await picker({ mode: 'readwrite' });
  } catch {
    return null;
  }
}

async function resolveUniqueFileName(
  dir: DirectoryHandleLike,
  desiredName: string
): Promise<string> {
  const dotIdx = desiredName.lastIndexOf('.');
  const base = dotIdx >= 0 ? desiredName.slice(0, dotIdx) : desiredName;
  const ext = dotIdx >= 0 ? desiredName.slice(dotIdx) : '';

  const exists = async (name: string): Promise<boolean> => {
    try {
      await dir.getFileHandle(name, { create: false });
      return true;
    } catch {
      return false;
    }
  };

  if (!(await exists(desiredName))) return desiredName;
  for (let i = 2; i <= 99; i++) {
    const candidate = `${base}_${i}${ext}`;
    if (!(await exists(candidate))) return candidate;
  }
  return `${base}_${Date.now()}${ext}`;
}

export async function saveClipToDirectory(
  rootHandle: DirectoryHandleLike,
  clip: AudioClip
): Promise<string> {
  const info = getDutchArchivePathInfo(clip.startTimeIso, clip.mimeType);
  const daglogDir = await rootHandle.getDirectoryHandle('Daglog', { create: true });
  const monthDir = await daglogDir.getDirectoryHandle(info.monthFolder, { create: true });
  const dayDir = await monthDir.getDirectoryHandle(info.dayFolder, { create: true });
  const finalName = await resolveUniqueFileName(dayDir, info.fileName);
  const fileHandle = await dayDir.getFileHandle(finalName, { create: true });
  const writable = await fileHandle.createWritable();
  await writable.write(clip.blob);
  await writable.close();
  return `${info.relativeDir}/${finalName}`;
}
