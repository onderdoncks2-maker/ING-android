import type { DaySummary, SpeakerProfile, TranscriptSegment } from '../types';
import {
  formatClockTime,
  formatDuration,
  formatDutchDate,
  formatHourFileTag,
  formatHourRange,
  getSegmentHourKey,
} from './storage';

export type ExportFormat = 'txt' | 'md' | 'srt' | 'json';

function speakerMap(speakers: SpeakerProfile[]) {
  return new Map(speakers.map((s) => [s.id, s]));
}

function toSrtTimestamp(ms: number): string {
  const safe = Math.max(0, Math.round(ms));
  const hrs = Math.floor(safe / 3600000);
  const mins = Math.floor((safe % 3600000) / 60000);
  const secs = Math.floor((safe % 60000) / 1000);
  const millis = safe % 1000;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')},${String(millis).padStart(3, '0')}`;
}

function groupByHour(ordered: TranscriptSegment[]): Array<{ hourKey: string; items: TranscriptSegment[] }> {
  const groups: Array<{ hourKey: string; items: TranscriptSegment[] }> = [];
  const map = new Map<string, TranscriptSegment[]>();
  for (const seg of ordered) {
    const hk = getSegmentHourKey(seg);
    let bucket = map.get(hk);
    if (!bucket) {
      bucket = [];
      map.set(hk, bucket);
      groups.push({ hourKey: hk, items: bucket });
    }
    bucket.push(seg);
  }
  return groups;
}

export function buildExportContent(
  format: ExportFormat,
  dateKey: string,
  segments: TranscriptSegment[],
  speakers: SpeakerProfile[],
  summary?: DaySummary,
  hourKeyFilter?: string
): { content: string; mimeType: string; filename: string } {
  const map = speakerMap(speakers);
  const ordered = [...segments].sort((a, b) => a.startTimeIso.localeCompare(b.startTimeIso));
  const baseName = hourKeyFilter ? `daglog-${formatHourFileTag(hourKeyFilter)}` : `daglog-${dateKey}`;
  const headerLabel = hourKeyFilter
    ? `${formatDutchDate(dateKey)} (${dateKey}) · ${formatHourRange(hourKeyFilter)}`
    : `${formatDutchDate(dateKey)} (${dateKey})`;
  const hourGroups = groupByHour(ordered);

  if (format === 'txt') {
    const lines: string[] = [
      `Mike Drop Transcript — ${headerLabel}`,
      `Regels: ${ordered.length}`,
      '',
    ];
    if (!hourKeyFilter && summary?.summary) {
      lines.push('--- SAMENVATTING ---', summary.summary, '');
      if (summary.actionItems.length > 0) {
        lines.push('Actiepunten:');
        for (const item of summary.actionItems) lines.push(`- ${item}`);
        lines.push('');
      }
      lines.push('--- TRANSCRIPT ---', '');
    }
    for (const group of hourGroups) {
      if (!hourKeyFilter) {
        lines.push(`=== ${formatHourRange(group.hourKey)} ===`);
      }
      let lastLocation = '';
      for (const seg of group.items) {
        const loc = (seg.locationLabel || '').trim();
        if (loc && loc !== lastLocation) {
          lines.push(`Locatie: ${loc}`);
          lastLocation = loc;
        }
        const name = map.get(seg.speakerId)?.name || seg.speakerId;
        lines.push(`[${formatClockTime(seg.startTimeIso)}] ${name}: ${seg.text}`);
      }
      lines.push('');
    }
    return {
      content: lines.join('\n').trimEnd() + '\n',
      mimeType: 'text/plain;charset=utf-8',
      filename: `${baseName}.txt`,
    };
  }

  if (format === 'md') {
    const speakerDurations = new Map<string, number>();
    for (const seg of ordered) {
      speakerDurations.set(seg.speakerId, (speakerDurations.get(seg.speakerId) || 0) + seg.durationSec);
    }

    const lines: string[] = [`# Mike Drop — ${headerLabel}`, ''];

    if (!hourKeyFilter && summary?.summary) {
      lines.push(`## ${summary.title || 'Dagoverzicht'}`, '', summary.summary, '');
      if (summary.keyPoints.length > 0) {
        lines.push('### Belangrijkste punten', ...summary.keyPoints.map((p) => `- ${p}`), '');
      }
      if (summary.actionItems.length > 0) {
        lines.push('### Actiepunten', ...summary.actionItems.map((a) => `- [ ] ${a}`), '');
      }
    }

    if (speakerDurations.size > 0) {
      lines.push('## Sprekers', '');
      for (const [id, secs] of speakerDurations.entries()) {
        const s = map.get(id);
        lines.push(`- **${s?.name || id}** — ${formatDuration(secs)}${s?.voiceProfile ? ` (${s.voiceProfile})` : ''}`);
      }
      lines.push('');
    }

    lines.push('## Transcript', '');
    for (const group of hourGroups) {
      if (!hourKeyFilter) {
        lines.push(`### ${formatHourRange(group.hourKey)}`, '');
      }
      let lastLocation = '';
      for (const seg of group.items) {
        const loc = (seg.locationLabel || '').trim();
        if (loc && loc !== lastLocation) {
          lines.push(`**Locatie:** ${loc}`, '');
          lastLocation = loc;
        }
        const name = map.get(seg.speakerId)?.name || seg.speakerId;
        lines.push(`**${name}** · \`${formatClockTime(seg.startTimeIso)}\`  \n${seg.text}`, '');
      }
    }

    return {
      content: lines.join('\n'),
      mimeType: 'text/markdown;charset=utf-8',
      filename: `${baseName}.md`,
    };
  }

  if (format === 'srt') {
    const firstMs = ordered.length > 0 ? new Date(ordered[0].startTimeIso).getTime() : 0;
    const blocks = ordered.map((seg, idx) => {
      const startMs = Math.max(0, new Date(seg.startTimeIso).getTime() - firstMs);
      const endMs = Math.max(startMs + 1000, new Date(seg.endTimeIso).getTime() - firstMs);
      const name = map.get(seg.speakerId)?.name || seg.speakerId;
      return `${idx + 1}\n${toSrtTimestamp(startMs)} --> ${toSrtTimestamp(endMs)}\n${name}: ${seg.text}`;
    });
    return {
      content: blocks.join('\n\n'),
      mimeType: 'application/x-subrip;charset=utf-8',
      filename: `${baseName}.srt`,
    };
  }

  const payload = {
    app: 'Mike Drop',
    dateKey,
    hourKey: hourKeyFilter || null,
    exportedAt: new Date().toISOString(),
    summary: !hourKeyFilter ? summary || null : null,
    speakers: speakers.filter((s) => ordered.some((seg) => seg.speakerId === s.id)),
    hours: hourGroups.map((g) => ({
      hourKey: g.hourKey,
      label: formatHourRange(g.hourKey),
      segments: g.items.map((seg) => ({
        ...seg,
        speakerName: map.get(seg.speakerId)?.name || seg.speakerId,
      })),
    })),
  };

  return {
    content: JSON.stringify(payload, null, 2),
    mimeType: 'application/json;charset=utf-8',
    filename: `${baseName}.json`,
  };
}

export function downloadExportFile(content: string, mimeType: string, filename: string) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export async function shareExportFile(content: string, mimeType: string, filename: string): Promise<boolean> {
  if (typeof navigator === 'undefined' || !navigator.share) return false;
  const file = new File([content], filename, { type: mimeType });
  if (navigator.canShare && !navigator.canShare({ files: [file] })) {
    try {
      await navigator.share({ title: filename, text: content.slice(0, 10000) });
      return true;
    } catch {
      return false;
    }
  }
  try {
    await navigator.share({ title: filename, files: [file] });
    return true;
  } catch {
    return false;
  }
}

export function formatSingleLineForAutoSave(seg: TranscriptSegment, speakers: SpeakerProfile[]): string {
  const name = speakers.find((s) => s.id === seg.speakerId)?.name || seg.speakerId;
  const loc = seg.locationLabel?.trim() ? ` (${seg.locationLabel.trim()})` : '';
  return `[${formatClockTime(seg.startTimeIso)}]${loc} ${name}: ${seg.text}\n`;
}

export interface FileWritableLike {
  write: (data: string) => Promise<void>;
  close: () => Promise<void>;
}

export interface FileHandleLike {
  name: string;
  createWritable: (options?: { keepExistingData?: boolean }) => Promise<FileWritableLike>;
  getFile: () => Promise<File>;
}

export async function appendToLocalFile(handle: FileHandleLike, text: string): Promise<void> {
  const existing = await handle.getFile();
  const prevText = await existing.text();
  const writable = await handle.createWritable();
  await writable.write(prevText + text);
  await writable.close();
}

export function supportsFileSystemAccess(): boolean {
  return typeof window !== 'undefined' && 'showSaveFilePicker' in window;
}

export async function pickAutoSaveFile(defaultName: string): Promise<FileHandleLike | null> {
  const picker = (
    window as unknown as {
      showSaveFilePicker?: (opts: {
        suggestedName: string;
        types: Array<{ description: string; accept: Record<string, string[]> }>;
      }) => Promise<FileHandleLike>;
    }
  ).showSaveFilePicker;
  if (!picker) return null;
  try {
    return await picker({
      suggestedName: defaultName,
      types: [
        {
          description: 'Tekstbestand (.txt)',
          accept: { 'text/plain': ['.txt'] },
        },
      ],
    });
  } catch {
    return null;
  }
}
