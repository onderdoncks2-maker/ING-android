import React, { useMemo, useState } from 'react';
import {
  Search,
  Pencil,
  Trash2,
  Check,
  X,
  FileText,
  Loader2,
  Download,
  ChevronDown,
  ChevronUp,
} from 'lucide-react';
import type { DaySummary, SpeakerProfile, TranscriptSegment } from '../types';
import {
  formatClockTime,
  formatDuration,
  formatDutchDate,
  formatHourRange,
  getSegmentHourKey,
} from '../lib/storage';
import { InlineAudioButton, type ActivePlaybackTarget } from './AudioFragmentPlayer';

interface TimelineViewProps {
  dateKeys: string[];
  selectedDate: string;
  onSelectDate: (dateKey: string) => void;
  segments: TranscriptSegment[];
  speakers: SpeakerProfile[];
  availableClipIds: Set<string>;
  activePlayback: ActivePlaybackTarget | null;
  onPlayFragment: (target: ActivePlaybackTarget) => void;
  onStopFragment: () => void;
  summary?: DaySummary;
  isSummarizing: boolean;
  onGenerateSummary: () => void;
  onUpdateSegmentText: (id: string, text: string) => void;
  onDeleteSegment: (id: string) => void;
  onRenameSpeaker: (speakerId: string, newName: string) => void;
  onChangeSegmentSpeaker: (segmentId: string, speakerId: string) => void;
  onQuickExportTxt: () => void;
  onExportHourTxt: (dateKey: string, hourKey: string) => void;
  compactTitle?: boolean;
}

function renderHighlightedText(text: string, query: string): React.ReactNode {
  const trimmed = query.trim();
  if (!trimmed) return text;
  const escaped = trimmed.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const regex = new RegExp(`(${escaped})`, 'gi');
  const parts = text.split(regex);
  if (parts.length <= 1) return text;
  return parts.map((part, idx) =>
    part.toLowerCase() === trimmed.toLowerCase() ? (
      <mark
        key={idx}
        className="bg-orange-200/80 dark:bg-orange-500/35 text-zinc-900 dark:text-zinc-50 rounded px-0.5"
      >
        {part}
      </mark>
    ) : (
      <React.Fragment key={idx}>{part}</React.Fragment>
    )
  );
}

export const TimelineView: React.FC<TimelineViewProps> = ({
  dateKeys,
  selectedDate,
  onSelectDate,
  segments,
  speakers,
  availableClipIds,
  activePlayback,
  onPlayFragment,
  onStopFragment,
  summary,
  isSummarizing,
  onGenerateSummary,
  onUpdateSegmentText,
  onDeleteSegment,
  onRenameSpeaker,
  onChangeSegmentSpeaker,
  onQuickExportTxt,
  onExportHourTxt,
  compactTitle = false,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [searchScope, setSearchScope] = useState<'all' | 'day'>('all');
  const [speakerFilter, setSpeakerFilter] = useState<string>('all');
  const [collapsedHours, setCollapsedHours] = useState<Set<string>>(() => new Set());
  const [editingId, setEditingId] = useState<string | null>(null);
  const [draftText, setDraftText] = useState('');
  const [renamingSpeakerId, setRenamingSpeakerId] = useState<string | null>(null);
  const [draftSpeakerName, setDraftSpeakerName] = useState('');

  const speakerById = useMemo(
    () => new Map(speakers.map((s) => [s.id, s])),
    [speakers]
  );

  const isSearchingAll = searchQuery.trim().length > 0 && searchScope === 'all';

  const baseSegments = useMemo(() => {
    const source = isSearchingAll
      ? segments
      : segments.filter((seg) => seg.dateKey === selectedDate);
    return [...source].sort((a, b) => a.startTimeIso.localeCompare(b.startTimeIso));
  }, [segments, selectedDate, isSearchingAll]);

  const availableSpeakers = useMemo(() => {
    const ids = new Set(baseSegments.map((s) => s.speakerId));
    return speakers.filter((s) => ids.has(s.id));
  }, [baseSegments, speakers]);

  const filtered = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return baseSegments.filter((seg) => {
      if (speakerFilter !== 'all' && seg.speakerId !== speakerFilter) return false;
      if (!q) return true;
      const speakerName = speakerById.get(seg.speakerId)?.name || seg.speakerId;
      return (
        seg.text.toLowerCase().includes(q) ||
        speakerName.toLowerCase().includes(q) ||
        (seg.topic || '').toLowerCase().includes(q)
      );
    });
  }, [baseSegments, searchQuery, speakerFilter, speakerById]);

  const hourGroups = useMemo(() => {
    const groups: Array<{
      hourKey: string;
      dateKey: string;
      items: TranscriptSegment[];
      totalSec: number;
    }> = [];
    const byKey = new Map<string, { hourKey: string; dateKey: string; items: TranscriptSegment[]; totalSec: number }>();
    for (const seg of filtered) {
      const hk = getSegmentHourKey(seg);
      let grp = byKey.get(hk);
      if (!grp) {
        grp = { hourKey: hk, dateKey: seg.dateKey, items: [], totalSec: 0 };
        byKey.set(hk, grp);
        groups.push(grp);
      }
      grp.items.push(seg);
      grp.totalSec += seg.durationSec;
    }
    return groups;
  }, [filtered]);

  const daySegments = useMemo(
    () => segments.filter((seg) => seg.dateKey === selectedDate),
    [segments, selectedDate]
  );

  const totalDaySeconds = useMemo(
    () => daySegments.reduce((acc, s) => acc + s.durationSec, 0),
    [daySegments]
  );

  const toggleHour = (hourKey: string) => {
    setCollapsedHours((prev) => {
      const next = new Set(prev);
      if (next.has(hourKey)) next.delete(hourKey);
      else next.add(hourKey);
      return next;
    });
  };

  const startEdit = (seg: TranscriptSegment) => {
    setEditingId(seg.id);
    setDraftText(seg.text);
  };

  const commitEdit = () => {
    if (editingId && draftText.trim()) {
      onUpdateSegmentText(editingId, draftText.trim());
    }
    setEditingId(null);
    setDraftText('');
  };

  const startRename = (speaker: SpeakerProfile) => {
    setRenamingSpeakerId(speaker.id);
    setDraftSpeakerName(speaker.name);
  };

  const commitRename = () => {
    if (renamingSpeakerId && draftSpeakerName.trim()) {
      onRenameSpeaker(renamingSpeakerId, draftSpeakerName.trim());
    }
    setRenamingSpeakerId(null);
    setDraftSpeakerName('');
  };

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex items-center justify-between gap-3">
        <div>
          <h2 className={`${compactTitle ? 'text-lg' : 'text-xl'} font-semibold tracking-tight text-zinc-900 dark:text-zinc-50`}>
            {isSearchingAll ? 'Zoekresultaten' : formatDutchDate(selectedDate)}
          </h2>
          <p className="text-xs text-zinc-500 dark:text-zinc-400 tabular-nums">
            {isSearchingAll ? (
              <>
                {filtered.length} {filtered.length === 1 ? 'treffer' : 'treffers'} in{' '}
                {hourGroups.length} {hourGroups.length === 1 ? 'uurblok' : 'uurblokken'}
              </>
            ) : (
              <>
                {daySegments.length} {daySegments.length === 1 ? 'regel' : 'regels'}
                <span aria-hidden="true"> · </span>
                {formatDuration(totalDaySeconds)}
                <span aria-hidden="true"> · </span>
                {hourGroups.length} {hourGroups.length === 1 ? 'uurblok' : 'uurblokken'}
              </>
            )}
          </p>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onQuickExportTxt}
            disabled={daySegments.length === 0}
            className="min-h-[40px] inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-zinc-200 dark:border-zinc-800 bg-white dark:bg-zinc-900 text-xs font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-50 dark:hover:bg-zinc-800 disabled:opacity-40 cursor-pointer whitespace-nowrap"
          >
            <Download className="w-3.5 h-3.5" />
            <span>Dag .txt</span>
          </button>
          <button
            type="button"
            onClick={onGenerateSummary}
            disabled={daySegments.length === 0 || isSummarizing}
            className="min-h-[40px] inline-flex items-center gap-1.5 px-3 py-2 rounded-xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium hover:bg-zinc-800 dark:hover:bg-zinc-200 disabled:opacity-40 cursor-pointer whitespace-nowrap"
          >
            {isSummarizing ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <FileText className="w-3.5 h-3.5" />}
            <span>{summary ? 'Vernieuw overzicht' : 'Dagoverzicht'}</span>
          </button>
        </div>
      </div>

      {/* Horizontal Date Scroller */}
      {dateKeys.length > 1 && !isSearchingAll && (
        <div className="flex items-center gap-2 overflow-x-auto pb-1">
          {dateKeys.map((dk) => (
            <button
              key={dk}
              type="button"
              onClick={() => {
                onSelectDate(dk);
                setSpeakerFilter('all');
              }}
              className={`min-h-[40px] px-3.5 py-1.5 rounded-xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                dk === selectedDate
                  ? 'bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-900'
                  : 'bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 text-zinc-700 dark:text-zinc-300 hover:bg-zinc-50 dark:hover:bg-zinc-800'
              }`}
            >
              {formatDutchDate(dk)}
            </button>
          ))}
        </div>
      )}

      {/* Search & Scope Bar (always visible when any recording exists) */}
      {segments.length > 0 && (
        <div className="space-y-2.5">
          <div className="flex items-center gap-2">
            <div className="relative flex-1">
              <Search className="w-4 h-4 text-zinc-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
              <input
                type="search"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Zoek in alle gesprekken, onderwerpen of sprekers..."
                className="w-full min-h-[44px] pl-10 pr-4 rounded-2xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 text-sm text-zinc-900 dark:text-zinc-100 placeholder:text-zinc-400 focus:outline-none focus:ring-2 focus:ring-orange-600/30"
              />
            </div>
            {searchQuery.trim().length > 0 && dateKeys.length > 1 && (
              <div className="flex items-center gap-0.5 p-1 rounded-xl bg-zinc-200/70 dark:bg-zinc-800 shrink-0">
                <button
                  type="button"
                  onClick={() => setSearchScope('all')}
                  className={`min-h-[34px] px-2.5 rounded-lg text-xs font-medium cursor-pointer whitespace-nowrap ${
                    searchScope === 'all'
                      ? 'bg-white dark:bg-zinc-950 text-zinc-900 dark:text-zinc-100 shadow-xs'
                      : 'text-zinc-600 dark:text-zinc-400'
                  }`}
                >
                  Alles
                </button>
                <button
                  type="button"
                  onClick={() => setSearchScope('day')}
                  className={`min-h-[34px] px-2.5 rounded-lg text-xs font-medium cursor-pointer whitespace-nowrap ${
                    searchScope === 'day'
                      ? 'bg-white dark:bg-zinc-950 text-zinc-900 dark:text-zinc-100 shadow-xs'
                      : 'text-zinc-600 dark:text-zinc-400'
                  }`}
                >
                  Dag
                </button>
              </div>
            )}
          </div>

          {availableSpeakers.length > 1 && (
            <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
              <button
                type="button"
                onClick={() => setSpeakerFilter('all')}
                className={`min-h-[36px] px-3 rounded-xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                  speakerFilter === 'all'
                    ? 'bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-900'
                    : 'bg-zinc-100 dark:bg-zinc-800/80 text-zinc-600 dark:text-zinc-300'
                }`}
              >
                Alle sprekers
              </button>
              {availableSpeakers.map((sp) => (
                <button
                  key={sp.id}
                  type="button"
                  onClick={() => setSpeakerFilter(sp.id)}
                  className={`min-h-[36px] inline-flex items-center gap-1.5 px-3 rounded-xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                    speakerFilter === sp.id
                      ? 'bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-900'
                      : 'bg-zinc-100 dark:bg-zinc-800/80 text-zinc-700 dark:text-zinc-300'
                  }`}
                >
                  <span
                    className="w-2 h-2 rounded-full shrink-0"
                    style={{ backgroundColor: sp.color }}
                  />
                  <span>{sp.name}</span>
                </button>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Daily Summary Card */}
      {summary && !isSearchingAll && (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-3">
          <div className="flex items-baseline justify-between gap-3">
            <h3 className="text-base font-semibold text-zinc-900 dark:text-zinc-50">
              {summary.title}
            </h3>
            <span className="text-xs text-zinc-400 tabular-nums shrink-0">
              {formatClockTime(summary.generatedAt).slice(0, 5)}
            </span>
          </div>
          <p className="text-sm text-zinc-700 dark:text-zinc-300 leading-relaxed">
            {summary.summary}
          </p>
          {summary.keyPoints.length > 0 && (
            <div className="pt-2 border-t border-zinc-100 dark:border-zinc-800">
              <div className="text-xs font-medium text-zinc-500 dark:text-zinc-400 mb-1.5">
                Belangrijkste punten
              </div>
              <ul className="space-y-1 text-sm text-zinc-700 dark:text-zinc-300">
                {summary.keyPoints.map((pt, i) => (
                  <li key={i}>• {pt}</li>
                ))}
              </ul>
            </div>
          )}
          {summary.actionItems.length > 0 && (
            <div className="pt-2 border-t border-zinc-100 dark:border-zinc-800">
              <div className="text-xs font-medium text-zinc-500 dark:text-zinc-400 mb-1.5">
                Actiepunten
              </div>
              <ul className="space-y-1 text-sm text-zinc-800 dark:text-zinc-200">
                {summary.actionItems.map((item, i) => (
                  <li key={i}>☐ {item}</li>
                ))}
              </ul>
            </div>
          )}
        </section>
      )}

      {/* Hourly Grouped Transcript Stream */}
      {hourGroups.length === 0 ? (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 px-6 py-14 text-center">
          <p className="text-sm font-medium text-zinc-800 dark:text-zinc-200">
            {segments.length === 0
              ? 'Nog geen gesprekken opgeslagen'
              : 'Geen resultaten voor je zoekopdracht'}
          </p>
          <p className="mt-1.5 text-xs text-zinc-500 dark:text-zinc-400 max-w-xs mx-auto leading-relaxed">
            {segments.length === 0
              ? 'Start een opname of upload een audiofragment. Uitgeschreven gesprekken worden automatisch per uur gegroepeerd en zijn direct terug te luisteren.'
              : 'Wis de zoekterm of kies een andere spreker of dag.'}
          </p>
        </section>
      ) : (
        <div className="space-y-4">
          {hourGroups.map((group) => {
            const isCollapsed = !searchQuery.trim() && collapsedHours.has(group.hourKey);

            return (
              <section
                key={group.hourKey}
                className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 overflow-hidden"
              >
                {/* Hour Block Header */}
                <div className="px-5 py-3.5 bg-zinc-50/80 dark:bg-zinc-900/80 border-b border-zinc-100 dark:border-zinc-800 flex items-center justify-between gap-3">
                  <button
                    type="button"
                    onClick={() => toggleHour(group.hourKey)}
                    className="flex items-center gap-2.5 min-w-0 text-left cursor-pointer"
                  >
                    <span className="font-mono tabular-nums text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                      {formatHourRange(group.hourKey)}
                    </span>
                    <span className="text-xs text-zinc-500 dark:text-zinc-400 tabular-nums truncate">
                      {isSearchingAll ? `${formatDutchDate(group.dateKey)} · ` : ''}
                      {group.items.length} {group.items.length === 1 ? 'regel' : 'regels'} · {formatDuration(group.totalSec)}
                    </span>
                  </button>

                  <div className="flex items-center gap-1.5 shrink-0">
                    <button
                      type="button"
                      onClick={() => onExportHourTxt(group.dateKey, group.hourKey)}
                      title={`Download ${formatHourRange(group.hourKey)} als .txt`}
                      className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-zinc-200 dark:border-zinc-700 bg-white dark:bg-zinc-800 text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-700 cursor-pointer"
                    >
                      <Download className="w-3 h-3" />
                      <span>.txt</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => toggleHour(group.hourKey)}
                      className="min-w-[34px] min-h-[34px] flex items-center justify-center rounded-lg text-zinc-500 hover:bg-zinc-200/70 dark:hover:bg-zinc-800 cursor-pointer"
                      aria-label={isCollapsed ? 'Toon uurblok' : 'Verberg uurblok'}
                    >
                      {isCollapsed ? <ChevronDown className="w-4 h-4" /> : <ChevronUp className="w-4 h-4" />}
                    </button>
                  </div>
                </div>

                {!isCollapsed && (
                  <div className="divide-y divide-zinc-100 dark:divide-zinc-800">
                    {group.items.map((seg) => {
                      const speaker = speakerById.get(seg.speakerId) || {
                        id: seg.speakerId,
                        name: seg.speakerId,
                        color: '#71717A',
                        voiceProfile: '',
                        createdAt: seg.startTimeIso,
                      };
                      const isEditing = editingId === seg.id;
                      const isRenaming = renamingSpeakerId === speaker.id;
                      const hasAudio = availableClipIds.has(seg.chunkId);
                      const offsetStart = seg.offsetStartSec ?? 0;
                      const offsetEnd = seg.offsetEndSec ?? Math.max(offsetStart + 1, seg.durationSec);

                      return (
                        <article
                          key={seg.id}
                          className="px-5 py-4 hover:bg-zinc-50/70 dark:hover:bg-zinc-800/30 transition-colors"
                        >
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2 min-w-0 flex-wrap">
                              <span
                                className="w-2.5 h-2.5 rounded-full shrink-0"
                                style={{ backgroundColor: speaker.color }}
                              />
                              {isRenaming ? (
                                <div className="flex items-center gap-1">
                                  <input
                                    type="text"
                                    value={draftSpeakerName}
                                    onChange={(e) => setDraftSpeakerName(e.target.value)}
                                    onKeyDown={(e) => {
                                      if (e.key === 'Enter') commitRename();
                                      if (e.key === 'Escape') setRenamingSpeakerId(null);
                                    }}
                                    autoFocus
                                    className="h-7 w-32 px-2 rounded-lg border border-zinc-300 dark:border-zinc-700 bg-white dark:bg-zinc-950 text-xs font-medium text-zinc-900 dark:text-zinc-100"
                                  />
                                  <button
                                    type="button"
                                    onClick={commitRename}
                                    className="p-1 text-zinc-700 dark:text-zinc-200 cursor-pointer"
                                    aria-label="Naam opslaan"
                                  >
                                    <Check className="w-3.5 h-3.5" />
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => setRenamingSpeakerId(null)}
                                    className="p-1 text-zinc-400 cursor-pointer"
                                    aria-label="Annuleren"
                                  >
                                    <X className="w-3.5 h-3.5" />
                                  </button>
                                </div>
                              ) : (
                                <button
                                  type="button"
                                  onClick={() => startRename(speaker)}
                                  title="Tik om spreker te hernoemen"
                                  className="text-sm font-semibold text-zinc-900 dark:text-zinc-100 hover:underline cursor-pointer truncate"
                                >
                                  {renderHighlightedText(speaker.name, searchQuery)}
                                </button>
                              )}

                              <span className="text-xs text-zinc-400 font-mono tabular-nums">
                                {formatClockTime(seg.startTimeIso)}
                              </span>
                              {seg.topic && (
                                <span className="text-xs text-zinc-500 dark:text-zinc-400 truncate max-w-[160px]">
                                  <span aria-hidden="true">· </span>
                                  {renderHighlightedText(seg.topic, searchQuery)}
                                </span>
                              )}
                            </div>

                            <div className="flex items-center gap-1 shrink-0">
                              <InlineAudioButton
                                segmentId={seg.id}
                                chunkId={seg.chunkId}
                                offsetStartSec={offsetStart}
                                offsetEndSec={offsetEnd}
                                hasAudio={hasAudio}
                                activeTarget={activePlayback}
                                onPlay={onPlayFragment}
                                onStop={onStopFragment}
                              />
                              <button
                                type="button"
                                onClick={() => startEdit(seg)}
                                className="min-w-[34px] min-h-[34px] flex items-center justify-center rounded-lg text-zinc-400 hover:text-zinc-800 dark:hover:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                                aria-label="Bewerk regel"
                              >
                                <Pencil className="w-3.5 h-3.5" />
                              </button>
                              <button
                                type="button"
                                onClick={() => onDeleteSegment(seg.id)}
                                className="min-w-[34px] min-h-[34px] flex items-center justify-center rounded-lg text-zinc-400 hover:text-red-600 dark:hover:text-red-400 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                                aria-label="Verwijder regel"
                              >
                                <Trash2 className="w-3.5 h-3.5" />
                              </button>
                            </div>
                          </div>

                          {isEditing ? (
                            <div className="mt-2.5 space-y-2.5">
                              <textarea
                                value={draftText}
                                onChange={(e) => setDraftText(e.target.value)}
                                rows={3}
                                className="w-full rounded-xl border border-zinc-300 dark:border-zinc-700 bg-zinc-50 dark:bg-zinc-950 p-3 text-sm text-zinc-900 dark:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-orange-600/30"
                              />
                              <div className="flex flex-wrap items-center justify-between gap-2">
                                {speakers.length > 1 ? (
                                  <select
                                    value={seg.speakerId}
                                    onChange={(e) => onChangeSegmentSpeaker(seg.id, e.target.value)}
                                    className="h-9 rounded-lg border border-zinc-200 dark:border-zinc-700 bg-white dark:bg-zinc-900 px-2.5 text-xs text-zinc-700 dark:text-zinc-200"
                                  >
                                    {speakers.map((s) => (
                                      <option key={s.id} value={s.id}>
                                        {s.name}
                                      </option>
                                    ))}
                                  </select>
                                ) : (
                                  <span />
                                )}
                                <div className="flex items-center gap-2">
                                  <button
                                    type="button"
                                    onClick={() => setEditingId(null)}
                                    className="min-h-[36px] px-3 rounded-lg text-xs font-medium text-zinc-600 dark:text-zinc-300 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                                  >
                                    Annuleer
                                  </button>
                                  <button
                                    type="button"
                                    onClick={commitEdit}
                                    className="min-h-[36px] px-3.5 rounded-lg bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium cursor-pointer"
                                  >
                                    Opslaan
                                  </button>
                                </div>
                              </div>
                            </div>
                          ) : (
                            <p className="mt-1.5 text-[15px] leading-relaxed text-zinc-800 dark:text-zinc-200 pl-4.5">
                              {renderHighlightedText(seg.text, searchQuery)}
                            </p>
                          )}
                        </article>
                      );
                    })}
                  </div>
                )}
              </section>
            );
          })}
        </div>
      )}
    </div>
  );
};
