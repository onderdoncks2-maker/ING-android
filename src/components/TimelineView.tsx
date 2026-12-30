import React, { useMemo, useRef, useState } from 'react';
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
  MapPin,
  RotateCcw,
  ExternalLink,
  UserCheck,
  Mic,
  ArrowRight,
  Play,
  Lock,
} from 'lucide-react';
import type { DaySummary, SpeakerProfile, TranscriptSegment } from '../types';
import {
  compareSegmentsChronologically,
  formatClockTime,
  formatDuration,
  formatDutchDate,
  formatHourRange,
  getSegmentHourKey,
} from '../lib/storage';
import {
  buildOpenStreetMapEmbedUrl,
  buildOpenStreetMapUrl,
  formatCoords,
} from '../lib/location';
import { auditTimelineSpeakers, type SpeakerAuditSuggestionDTO } from '../lib/api';
import { InlineAudioButton, type ActivePlaybackTarget } from './AudioFragmentPlayer';
import { SpeakerAvatar } from './SpeakerAvatar';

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
  onReassignSegmentSpeaker: (segmentId: string, targetName: string, explicitTargetId?: string) => void;
  onApplyAuditSuggestions: (suggestions: SpeakerAuditSuggestionDTO[]) => Promise<number>;
  onRediarizeClip: (chunkId: string) => Promise<number>;
  onQuickExportTxt: () => void;
  onExportHourTxt: (dateKey: string, hourKey: string) => void;
  audioHourKeys?: Set<string>;
  loadingHourAudioKey?: string | null;
  onPlayHourAudio?: (hourKey: string) => void;
  compactTitle?: boolean;
}

const SEARCH_CONNECTORS = new Set(['en', 'of', '&']);
const OPTIONAL_COMPANY_SUFFIXES = new Set(['bv', 'nv', 'bvba', 'vof', 'cv', 'cvba', 'vzw']);

function getSearchTerms(query: string): string[] {
  const raw = query
    .split(/[\s,;]+/)
    .map((t) => t.replace(/^[.!?]+|[.!?]+$/g, '').trim())
    .filter(Boolean);
  if (raw.length <= 1) return raw;
  const withoutConnectors = raw.filter((t) => !SEARCH_CONNECTORS.has(normalizeSearch(t)));
  return withoutConnectors.length > 0 ? withoutConnectors : raw;
}

function normalizeSearch(value: string): string {
  return value
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

function compactSearch(value: string): string {
  return normalizeSearch(value).replace(/[\s\-_.'’]+/g, '');
}

function damerauLevenshteinWithin(a: string, b: string, maxDist: number): boolean {
  if (Math.abs(a.length - b.length) > maxDist) return false;
  const lenA = a.length;
  const lenB = b.length;
  const dp: number[][] = Array.from({ length: lenA + 1 }, () => Array(lenB + 1).fill(0));
  for (let i = 0; i <= lenA; i++) dp[i][0] = i;
  for (let j = 0; j <= lenB; j++) dp[0][j] = j;
  for (let i = 1; i <= lenA; i++) {
    let rowMin = maxDist + 1;
    for (let j = 1; j <= lenB; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      let val = Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost);
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) {
        val = Math.min(val, dp[i - 2][j - 2] + 1);
      }
      dp[i][j] = val;
      if (val < rowMin) rowMin = val;
    }
    if (rowMin > maxDist) return false;
  }
  return dp[lenA][lenB] <= maxDist;
}

function termMatchesText(term: string, normHaystack: string, compactHaystack: string, words: string[]): boolean {
  const normTerm = normalizeSearch(term);
  if (!normTerm) return true;
  if (normHaystack.includes(normTerm)) return true;

  const compTerm = compactSearch(term);
  if (compTerm.length >= 4 && compactHaystack.includes(compTerm)) return true;

  if (normTerm.length >= 5) {
    const maxDist = normTerm.length >= 8 ? 2 : 1;
    for (const w of words) {
      if (w.length >= 4 && damerauLevenshteinWithin(normTerm, w, maxDist)) return true;
      if (w.length >= normTerm.length && w.startsWith(normTerm.slice(0, Math.max(4, normTerm.length - 2)))) {
        if (damerauLevenshteinWithin(normTerm, w.slice(0, normTerm.length), maxDist)) return true;
      }
    }
  }
  return false;
}

function buildFlexiblePattern(term: string): string {
  const chars = term.replace(/[\s\-_.'’]/g, '').split('');
  if (chars.length === 0) return '';
  return chars
    .map((ch) => ch.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
    .join('[\\s\\-]*');
}

function renderHighlightedText(text: string, query: string): React.ReactNode {
  const terms = getSearchTerms(query);
  if (terms.length === 0 || !text) return text;

  const ranges: Array<[number, number]> = [];
  const normText = normalizeSearch(text);

  for (const rawTerm of terms) {
    const normTerm = normalizeSearch(rawTerm);
    if (!normTerm) continue;

    // Direct or hyphen/space-insensitive match (e.g. sintpietersnieuwstraat -> Sint-Pietersnieuwstraat)
    const flexPattern = normTerm.length >= 4 ? buildFlexiblePattern(normTerm) : normTerm.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    try {
      const rx = new RegExp(flexPattern, 'gi');
      let m: RegExpExecArray | null;
      while ((m = rx.exec(normText)) !== null) {
        if (m[0].length === 0) {
          rx.lastIndex++;
          continue;
        }
        ranges.push([m.index, m.index + m[0].length]);
      }
    } catch {
      // ignore invalid regex
    }

    // Typo-tolerant highlight for single words (e.g. evergme -> Evergem)
    if (normTerm.length >= 5) {
      const maxDist = normTerm.length >= 8 ? 2 : 1;
      const wordRx = /[\p{L}\p{N}]+/gu;
      let wm: RegExpExecArray | null;
      while ((wm = wordRx.exec(normText)) !== null) {
        const word = wm[0];
        if (word.length >= 4 && damerauLevenshteinWithin(normTerm, word, maxDist)) {
          ranges.push([wm.index, wm.index + word.length]);
        }
      }
    }
  }

  if (ranges.length === 0) return text;

  // Merge overlapping ranges
  ranges.sort((a, b) => a[0] - b[0] || b[1] - a[1]);
  const merged: Array<[number, number]> = [ranges[0]];
  for (let i = 1; i < ranges.length; i++) {
    const prev = merged[merged.length - 1];
    const curr = ranges[i];
    if (curr[0] <= prev[1]) {
      prev[1] = Math.max(prev[1], curr[1]);
    } else {
      merged.push(curr);
    }
  }

  const out: React.ReactNode[] = [];
  let cursor = 0;
  merged.forEach(([start, end], idx) => {
    if (start > cursor) {
      out.push(<React.Fragment key={`t-${idx}`}>{text.slice(cursor, start)}</React.Fragment>);
    }
    out.push(
      <mark
        key={`m-${idx}`}
        className="bg-[#E6FF00] text-zinc-950 font-medium rounded-sm px-0.5"
      >
        {text.slice(start, end)}
      </mark>
    );
    cursor = end;
  });
  if (cursor < text.length) {
    out.push(<React.Fragment key="t-end">{text.slice(cursor)}</React.Fragment>);
  }
  return out;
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
  onReassignSegmentSpeaker,
  onApplyAuditSuggestions,
  onRediarizeClip,
  onQuickExportTxt,
  onExportHourTxt,
  audioHourKeys,
  loadingHourAudioKey,
  onPlayHourAudio,
  compactTitle = false,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [searchScope, setSearchScope] = useState<'all' | 'day'>('all');
  const [speakerFilter, setSpeakerFilter] = useState<string>('all');
  const [sourceFilter, setSourceFilter] = useState<'all' | 'live' | 'upload'>('all');
  const [collapsedHours, setCollapsedHours] = useState<Set<string>>(() => new Set());
  const [editingId, setEditingId] = useState<string | null>(null);
  const [draftText, setDraftText] = useState('');
  const [renamingSpeakerId, setRenamingSpeakerId] = useState<string | null>(null);
  const [draftSpeakerName, setDraftSpeakerName] = useState('');
  const [flippedIds, setFlippedIds] = useState<Set<string>>(() => new Set());
  const [blurredIds, setBlurredIds] = useState<Set<string>>(() => new Set());
  const [tempRevealedIds, setTempRevealedIds] = useState<Set<string>>(() => new Set());
  const touchStartXRef = useRef<number>(0);
  const [speakerModalSeg, setSpeakerModalSeg] = useState<TranscriptSegment | null>(null);
  const [modalDraftName, setModalDraftName] = useState('');
  const [modalSelectedId, setModalSelectedId] = useState<string | null>(null);
  const [modalApplyAll, setModalApplyAll] = useState(true);

  const [auditOpen, setAuditOpen] = useState(false);
  const [auditScanning, setAuditScanning] = useState(false);
  const [auditApplying, setAuditApplying] = useState(false);
  const [auditSummary, setAuditSummary] = useState<string | null>(null);
  const [auditError, setAuditError] = useState<string | null>(null);
  const [auditSuggestions, setAuditSuggestions] = useState<SpeakerAuditSuggestionDTO[]>([]);
  const [selectedSuggestionIds, setSelectedSuggestionIds] = useState<Set<string>>(() => new Set());
  const [rediarizeRunning, setRediarizeRunning] = useState(false);
  const [rediarizeDone, setRediarizeDone] = useState(0);
  const [rediarizeTotal, setRediarizeTotal] = useState(0);
  const [rediarizeStatus, setRediarizeStatus] = useState<string | null>(null);

  const openSpeakerModal = (seg: TranscriptSegment) => {
    const sp = speakerById.get(seg.speakerId);
    setSpeakerModalSeg(seg);
    setModalDraftName(sp?.name || seg.speakerId);
    setModalSelectedId(null);
    setModalApplyAll(true);
  };

  const toggleFlip = (id: string) => {
    setFlippedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const speakerById = useMemo(
    () => new Map(speakers.map((s) => [s.id, s])),
    [speakers]
  );

  const isSearchingAll = searchQuery.trim().length > 0 && searchScope === 'all';

  const baseSegments = useMemo(() => {
    let source = isSearchingAll
      ? segments
      : segments.filter((seg) => seg.dateKey === selectedDate);
    if (sourceFilter === 'live') {
      source = source.filter((seg) => seg.source !== 'upload');
    } else if (sourceFilter === 'upload') {
      source = source.filter((seg) => seg.source === 'upload');
    }
    return [...source].sort(compareSegmentsChronologically);
  }, [segments, selectedDate, isSearchingAll, sourceFilter]);

  const availableSpeakers = useMemo(() => {
    const ids = new Set(baseSegments.map((s) => s.speakerId));
    return speakers.filter((s) => ids.has(s.id));
  }, [baseSegments, speakers]);

  const filtered = useMemo(() => {
    const terms = getSearchTerms(searchQuery);
    if (terms.length === 0) {
      return baseSegments.filter((seg) => speakerFilter === 'all' || seg.speakerId === speakerFilter);
    }

    const knownSpeakerNames = new Set(
      speakers.map((s) => normalizeSearch(s.name).trim()).filter(Boolean)
    );
    // Also recognize common speaker self/pronoun reference "ik" if used alongside another speaker
    const speakerTerms: string[] = [];
    const nonSpeakerTerms: string[] = [];

    for (const term of terms) {
      const norm = normalizeSearch(term);
      if (knownSpeakerNames.has(norm) || norm === 'ik') {
        speakerTerms.push(term);
      } else {
        nonSpeakerTerms.push(term);
      }
    }

    const useSpeakerOr = speakerTerms.length >= 2;
    const requiredOtherTerms = nonSpeakerTerms.filter((t) => {
      const norm = normalizeSearch(t);
      return !(nonSpeakerTerms.length > 1 && OPTIONAL_COMPANY_SUFFIXES.has(norm));
    });
    const finalOtherTerms = requiredOtherTerms.length > 0 ? requiredOtherTerms : nonSpeakerTerms;

    return baseSegments.filter((seg) => {
      if (speakerFilter !== 'all' && seg.speakerId !== speakerFilter) return false;
      const speakerName = speakerById.get(seg.speakerId)?.name || seg.speakerId;
      const rawHaystack = `${seg.text} ${speakerName} ${seg.topic || ''} ${seg.locationLabel || ''}`;
      const normHaystack = normalizeSearch(rawHaystack);
      const compactHaystack = compactSearch(rawHaystack);
      const words = normHaystack.split(/[^\p{L}\p{N}]+/u).filter(Boolean);

      if (useSpeakerOr) {
        const normSp = normalizeSearch(speakerName);
        const matchesSpeakerOr = speakerTerms.some((st) => {
          const nst = normalizeSearch(st);
          return normSp.includes(nst) || termMatchesText(st, normHaystack, compactHaystack, words);
        });
        if (!matchesSpeakerOr) return false;
        return finalOtherTerms.every((term) => termMatchesText(term, normHaystack, compactHaystack, words));
      }

      const combinedRequired = [...speakerTerms, ...finalOtherTerms];
      return combinedRequired.every((term) => termMatchesText(term, normHaystack, compactHaystack, words));
    });
  }, [baseSegments, searchQuery, speakerFilter, speakerById, speakers]);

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
    for (const grp of groups) {
      grp.items.sort((a, b) => compareSegmentsChronologically(b, a));
    }
    groups.sort((a, b) => {
      if (a.dateKey !== b.dateKey) {
        return b.dateKey.localeCompare(a.dateKey);
      }
      return b.hourKey.localeCompare(a.hourKey);
    });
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

  const clipIdsInFiltered = useMemo(() => {
    const ordered: string[] = [];
    const seen = new Set<string>();
    const chrono = [...filtered].sort(compareSegmentsChronologically);
    for (const seg of chrono) {
      if (seg.chunkId && availableClipIds.has(seg.chunkId) && !seen.has(seg.chunkId)) {
        seen.add(seg.chunkId);
        ordered.push(seg.chunkId);
      }
    }
    return ordered;
  }, [filtered, availableClipIds]);

  const segmentById = useMemo(() => new Map(segments.map((s) => [s.id, s])), [segments]);

  const openAuditModal = () => {
    setAuditError(null);
    setAuditSummary(null);
    setAuditSuggestions([]);
    setSelectedSuggestionIds(new Set());
    setRediarizeStatus(null);
    setAuditOpen(true);
  };

  const handleRunTextAudit = async () => {
    const targetSegs = [...filtered].sort(compareSegmentsChronologically).slice(-240);
    if (targetSegs.length === 0) return;
    setAuditScanning(true);
    setAuditError(null);
    setAuditSummary(null);
    setAuditSuggestions([]);
    setSelectedSuggestionIds(new Set());

    try {
      const batches: TranscriptSegment[][] = [];
      for (let i = 0; i < targetSegs.length; i += 120) {
        batches.push(targetSegs.slice(i, i + 120));
      }

      const allSuggestions: SpeakerAuditSuggestionDTO[] = [];
      let totalChecked = 0;
      let lastSummary = '';

      for (const batch of batches) {
        const res = await auditTimelineSpeakers({
          segments: batch.map((seg) => ({
            id: seg.id,
            time: formatClockTime(seg.startTimeIso),
            speakerId: seg.speakerId,
            speakerName: speakerById.get(seg.speakerId)?.name || seg.speakerId,
            text: seg.text,
            locationLabel: seg.locationLabel,
            chunkId: seg.chunkId,
          })),
          knownSpeakers: speakers,
        });
        totalChecked += res.checkedCount;
        if (res.summary) lastSummary = res.summary;
        for (const s of res.suggestions) {
          if (!allSuggestions.some((x) => x.segmentId === s.segmentId)) {
            allSuggestions.push(s);
          }
        }
      }

      setAuditSuggestions(allSuggestions);
      setSelectedSuggestionIds(new Set(allSuggestions.map((s) => s.segmentId)));
      setAuditSummary(
        allSuggestions.length === 0
          ? `${totalChecked} fragmenten gecontroleerd — alle sprekers lijken te kloppen.`
          : lastSummary ||
              `${totalChecked} fragmenten gecontroleerd: ${allSuggestions.length} mogelijke verbeteringen gevonden.`
      );
    } catch (err) {
      setAuditError(err instanceof Error ? err.message : 'Kon sprekers niet controleren.');
    } finally {
      setAuditScanning(false);
    }
  };

  const handleApplySelectedAudit = async () => {
    const chosen = auditSuggestions.filter((s) => selectedSuggestionIds.has(s.segmentId));
    if (chosen.length === 0) return;
    setAuditApplying(true);
    setAuditError(null);
    try {
      const updated = await onApplyAuditSuggestions(chosen);
      setAuditSuggestions([]);
      setSelectedSuggestionIds(new Set());
      setAuditSummary(
        updated === 1
          ? '1 fragment in je tijdlijn aangepast.'
          : `${updated} fragmenten in je tijdlijn aangepast.`
      );
    } catch (err) {
      setAuditError(err instanceof Error ? err.message : 'Kon wijzigingen niet toepassen.');
    } finally {
      setAuditApplying(false);
    }
  };

  const handleRunAudioRediarize = async (clipIds: string[]) => {
    if (clipIds.length === 0) return;
    setRediarizeRunning(true);
    setRediarizeDone(0);
    setRediarizeTotal(clipIds.length);
    setRediarizeStatus(null);
    setAuditError(null);

    let okCount = 0;
    let totalSegs = 0;
    let failCount = 0;

    for (let i = 0; i < clipIds.length; i++) {
      try {
        const written = await onRediarizeClip(clipIds[i]);
        okCount += 1;
        totalSegs += written;
      } catch {
        failCount += 1;
      }
      setRediarizeDone(i + 1);
    }

    setRediarizeRunning(false);
    setRediarizeStatus(
      failCount > 0
        ? `${okCount} van ${clipIds.length} opnames opnieuw herkend (${totalSegs} regels, ${failCount} mislukt).`
        : `${okCount} ${okCount === 1 ? 'opname' : 'opnames'} opnieuw beluisterd en ${totalSegs} regels bijgewerkt.`
    );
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

        <div className="flex items-center gap-2 flex-wrap justify-end">
          <button
            type="button"
            onClick={openAuditModal}
            disabled={filtered.length === 0}
            className="liquid-glass min-h-[40px] inline-flex items-center gap-1.5 px-3 py-2 rounded-2xl text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:brightness-95 dark:hover:brightness-110 disabled:opacity-40 cursor-pointer whitespace-nowrap"
          >
            <UserCheck className="w-3.5 h-3.5" />
            <span>Controleer sprekers</span>
          </button>
          <button
            type="button"
            onClick={onQuickExportTxt}
            disabled={daySegments.length === 0}
            className="liquid-glass min-h-[40px] inline-flex items-center gap-1.5 px-3 py-2 rounded-2xl text-xs font-medium text-[#1D1D1F] dark:text-[#F5F5F7] hover:brightness-95 dark:hover:brightness-110 disabled:opacity-40 cursor-pointer whitespace-nowrap"
          >
            <Download className="w-3.5 h-3.5" />
            <span>Dag .txt</span>
          </button>
          <button
            type="button"
            onClick={onGenerateSummary}
            disabled={daySegments.length === 0 || isSummarizing}
            className="min-h-[40px] inline-flex items-center gap-1.5 px-3 py-2 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 disabled:opacity-40 cursor-pointer whitespace-nowrap"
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
              className={`min-h-[40px] px-3.5 py-1.5 rounded-2xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                dk === selectedDate
                  ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                  : 'liquid-glass text-black/70 dark:text-white/75'
              }`}
            >
              {formatDutchDate(dk)}
            </button>
          ))}
        </div>
      )}

      {/* Source Filter Tabs (All / Live / Imported) */}
      <div className="flex items-center gap-1.5 p-1 rounded-2xl liquid-glass w-fit">
        <button
          type="button"
          onClick={() => setSourceFilter('all')}
          className={`min-h-[36px] px-3 rounded-xl text-xs font-medium cursor-pointer whitespace-nowrap transition-colors ${
            sourceFilter === 'all'
              ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
              : 'text-zinc-600 dark:text-zinc-400'
          }`}
        >
          Alle Tijdlijn
        </button>
        <button
          type="button"
          onClick={() => setSourceFilter('live')}
          className={`min-h-[36px] px-3 rounded-xl text-xs font-medium cursor-pointer whitespace-nowrap transition-colors ${
            sourceFilter === 'live'
              ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
              : 'text-zinc-600 dark:text-zinc-400'
          }`}
        >
          Live Opnames
        </button>
        <button
          type="button"
          onClick={() => setSourceFilter('upload')}
          className={`min-h-[36px] px-3 rounded-xl text-xs font-medium cursor-pointer whitespace-nowrap transition-colors ${
            sourceFilter === 'upload'
              ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
              : 'text-zinc-600 dark:text-zinc-400'
          }`}
        >
          Geïmporteerde Bestanden
        </button>
      </div>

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
                placeholder="Zoek op tekst, spreker of locatie (bv. aandelen, dorpsplein, brecht)..."
                className="liquid-glass w-full min-h-[44px] pl-10 pr-4 rounded-2xl text-sm text-[#1D1D1F] dark:text-[#F5F5F7] placeholder:text-black/40 dark:placeholder:text-white/40 focus:outline-none focus:ring-2 focus:ring-[#007AFF]/40 dark:focus:ring-[#0A84FF]/50"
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
                className={`min-h-[36px] px-3 rounded-2xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                  speakerFilter === 'all'
                    ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                    : 'liquid-glass text-black/65 dark:text-white/70'
                }`}
              >
                Alle sprekers
              </button>
              {availableSpeakers.map((sp) => (
                <button
                  key={sp.id}
                  type="button"
                  onClick={() => setSpeakerFilter(sp.id)}
                  className={`min-h-[36px] inline-flex items-center gap-1.5 px-3 rounded-2xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                    speakerFilter === sp.id
                      ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                      : 'liquid-glass text-black/70 dark:text-white/75'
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
        <section className="liquid-glass rounded-[28px] p-5 space-y-3">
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
        <section className="liquid-glass rounded-[28px] px-6 py-14 text-center">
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
                className="liquid-glass rounded-[28px] overflow-hidden"
              >
                {/* Hour Block Header */}
                <div className="px-5 py-3.5 bg-black/[0.025] dark:bg-white/[0.03] border-b border-black/[0.06] dark:border-white/[0.08] flex items-center justify-between gap-3">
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
                    {onPlayHourAudio && audioHourKeys?.has(group.hourKey) && (
                      <button
                        type="button"
                        disabled={loadingHourAudioKey === group.hourKey}
                        onClick={() => onPlayHourAudio(group.hourKey)}
                        title={`Beluister onbewerkte opname van ${formatHourRange(group.hourKey)} (heel uur)`}
                        className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-[#007AFF]/35 dark:border-[#0A84FF]/40 bg-[#007AFF]/10 dark:bg-[#0A84FF]/15 text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:bg-[#007AFF]/20 dark:hover:bg-[#0A84FF]/25 disabled:opacity-50 cursor-pointer whitespace-nowrap"
                      >
                        {loadingHourAudioKey === group.hourKey ? (
                          <Loader2 className="w-3 h-3 animate-spin" />
                        ) : (
                          <Play className="w-3 h-3 fill-current" />
                        )}
                        <span>Heel uur</span>
                      </button>
                    )}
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
                      const isFlipped = flippedIds.has(seg.id) && !isEditing && !isRenaming;
                      const hasCoords =
                        typeof seg.latitude === 'number' &&
                        typeof seg.longitude === 'number' &&
                        Number.isFinite(seg.latitude) &&
                        Number.isFinite(seg.longitude);
                      const hasLocation = Boolean(seg.locationLabel?.trim()) || hasCoords;
                      const mapUrl = hasLocation
                        ? buildOpenStreetMapUrl(seg.latitude, seg.longitude, seg.locationLabel)
                        : '';

                      return (
                        <div
                          key={seg.id}
                          className="flip-scene"
                          onTouchStart={(e) => {
                            touchStartXRef.current = e.touches[0].clientX;
                          }}
                          onTouchEnd={(e) => {
                            const deltaX = e.changedTouches[0].clientX - touchStartXRef.current;
                            if (deltaX < -70) {
                              onDeleteSegment(seg.id);
                            } else if (deltaX > 70 && blurredIds.has(seg.id)) {
                              setTempRevealedIds((prev) => new Set(prev).add(seg.id));
                              window.setTimeout(() => {
                                setTempRevealedIds((prev) => {
                                  const next = new Set(prev);
                                  next.delete(seg.id);
                                  return next;
                                });
                              }, 10000);
                            }
                          }}
                        >
                          <div className={`flip-card ${isFlipped ? 'flip-card-flipped' : ''}`}>
                            {/* Front Face: Clean Script */}
                            <article
                              onClick={() => {
                                if (!isEditing && !isRenaming) toggleFlip(seg.id);
                              }}
                              title="Tik om te draaien en de locatie te zien"
                              className={`flip-face px-5 py-4 transition-colors cursor-pointer hover:bg-zinc-50/70 dark:hover:bg-zinc-800/30 ${
                                isFlipped ? 'pointer-events-none' : ''
                              }`}
                            >
                              <div className="flex items-center justify-between gap-2">
                                <div className="flex items-center gap-2 min-w-0 flex-wrap">
                                  <SpeakerAvatar speaker={speaker} size="dot-or-sm" />
                                  {isRenaming ? (
                                    <div
                                      className="flex items-center gap-1"
                                      onClick={(e) => e.stopPropagation()}
                                    >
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
                                      onClick={(e) => {
                                        e.stopPropagation();
                                        startRename(speaker);
                                      }}
                                      title="Tik om spreker te hernoemen"
                                      className="text-sm font-semibold text-zinc-900 dark:text-zinc-100 hover:underline cursor-pointer truncate"
                                    >
                                      {renderHighlightedText(speaker.name, searchQuery)}
                                    </button>
                                  )}

                                  <span className="text-xs text-zinc-400 font-mono tabular-nums">
                                    {formatClockTime(seg.startTimeIso)}
                                  </span>
                                  {hasLocation && (
                                    <MapPin
                                      className="w-3 h-3 text-[#007AFF]/70 dark:text-[#0A84FF]/80 shrink-0"
                                      aria-label="Locatie beschikbaar"
                                    />
                                  )}
                                  {seg.topic && (
                                    <span className="text-xs text-zinc-500 dark:text-zinc-400 truncate max-w-[160px]">
                                      <span aria-hidden="true">· </span>
                                      {renderHighlightedText(seg.topic, searchQuery)}
                                    </span>
                                  )}
                                </div>

                                <div
                                  className="flex items-center gap-1 shrink-0"
                                  onClick={(e) => e.stopPropagation()}
                                >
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
                                <div
                                  className="mt-2.5 space-y-2.5"
                                  onClick={(e) => e.stopPropagation()}
                                >
                                  <textarea
                                    value={draftText}
                                    onChange={(e) => setDraftText(e.target.value)}
                                    rows={3}
                                    className="w-full rounded-xl border border-black/[0.1] dark:border-white/[0.14] bg-black/[0.03] dark:bg-white/[0.05] p-3 text-sm text-[#1D1D1F] dark:text-[#F5F5F7] focus:outline-none focus:ring-2 focus:ring-[#007AFF]/40 dark:focus:ring-[#0A84FF]/50"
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
                                <p
                                  onClick={(e) => {
                                    if (blurredIds.has(seg.id)) {
                                      e.stopPropagation();
                                      setTempRevealedIds((prev) => new Set(prev).add(seg.id));
                                      window.setTimeout(() => {
                                        setTempRevealedIds((prev) => {
                                          const next = new Set(prev);
                                          next.delete(seg.id);
                                          return next;
                                        });
                                      }, 10000);
                                    }
                                  }}
                                  className={`mt-1.5 text-[15px] leading-relaxed text-zinc-800 dark:text-zinc-200 ${
                                    speaker.avatarDataUrl ? 'pl-8' : 'pl-4.5'
                                  } ${blurredIds.has(seg.id) && !tempRevealedIds.has(seg.id) ? 'blur-sm select-none filter transition-all duration-300 cursor-pointer' : ''}`}
                                  title={blurredIds.has(seg.id) && !tempRevealedIds.has(seg.id) ? 'Gebelurd (tik of swipe rechts om 10s te lezen)' : undefined}
                                >
                                  {renderHighlightedText(seg.text, searchQuery)}
                                  {blurredIds.has(seg.id) && !tempRevealedIds.has(seg.id) && (
                                    <span className="ml-2 text-xs font-medium text-amber-600 dark:text-amber-400 no-blur not-italic">
                                      🔒 [Gevoelige info gebelurd]
                                    </span>
                                  )}
                                </p>
                              )}
                            </article>

                            {/* Back Face: Location & Map Preview */}
                            <div
                              onClick={() => toggleFlip(seg.id)}
                              className={`flip-face flip-face-back px-5 py-4 bg-black/[0.02] dark:bg-white/[0.03] cursor-pointer flex flex-col justify-between gap-3 ${
                                !isFlipped ? 'pointer-events-none' : ''
                              }`}
                            >
                              <div className="flex items-center justify-between gap-2">
                                <div className="flex items-center gap-2 min-w-0">
                                  <MapPin className="w-4 h-4 text-[#007AFF] dark:text-[#0A84FF] shrink-0" />
                                  <span className="text-sm font-semibold text-zinc-900 dark:text-zinc-100 truncate">
                                    {seg.locationLabel?.trim()
                                      ? renderHighlightedText(seg.locationLabel.trim(), searchQuery)
                                      : 'Opnamelocatie'}
                                  </span>
                                </div>
                                <div className="flex items-center gap-1.5 shrink-0">
                                  <button
                                    type="button"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      setBlurredIds((prev) => {
                                        const next = new Set(prev);
                                        if (next.has(seg.id)) next.delete(seg.id);
                                        else next.add(seg.id);
                                        return next;
                                      });
                                    }}
                                    title="Blur gevoelige info zoals pincodes (swipe rechts om 10s te lezen)"
                                    className={`min-h-[32px] inline-flex items-center gap-1 px-2.5 rounded-lg border text-xs font-medium cursor-pointer shrink-0 ${
                                      blurredIds.has(seg.id)
                                        ? 'bg-amber-500/25 border-amber-500/40 text-amber-700 dark:text-amber-300'
                                        : 'bg-black/[0.05] dark:bg-white/[0.08] border-transparent text-zinc-700 dark:text-zinc-200'
                                    }`}
                                  >
                                    <Lock className="w-3 h-3" />
                                    <span>{blurredIds.has(seg.id) ? 'Gebelurd' : 'Blur info'}</span>
                                  </button>
                                  <button
                                    type="button"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      openSpeakerModal(seg);
                                    }}
                                    title="Wijzig de naam van de spreker zodat Mike Drop alles aanpast"
                                    className="min-h-[32px] inline-flex items-center gap-1 px-2.5 rounded-lg bg-[#007AFF]/12 dark:bg-[#0A84FF]/18 border border-[#007AFF]/25 dark:border-[#0A84FF]/35 text-xs font-medium text-[#007AFF] dark:text-[#64B5FF] hover:brightness-95 dark:hover:brightness-110 cursor-pointer shrink-0"
                                  >
                                    <Pencil className="w-3 h-3" />
                                    <span>Spreker</span>
                                  </button>
                                  <button
                                    type="button"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      toggleFlip(seg.id);
                                    }}
                                    className="min-h-[32px] inline-flex items-center gap-1 px-2.5 rounded-lg bg-black/[0.05] dark:bg-white/[0.08] text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-black/[0.1] dark:hover:bg-white/[0.14] cursor-pointer shrink-0"
                                  >
                                    <RotateCcw className="w-3 h-3" />
                                    <span>Terug</span>
                                  </button>
                                </div>
                              </div>

                              {hasCoords && isFlipped ? (
                                <div
                                  className="space-y-2.5"
                                  onClick={(e) => e.stopPropagation()}
                                >
                                  <div className="relative h-40 w-full overflow-hidden rounded-2xl border border-black/[0.08] dark:border-white/[0.12] bg-zinc-200 dark:bg-zinc-900">
                                    <iframe
                                      title={`Kaart van ${seg.locationLabel || 'opnamelocatie'}`}
                                      src={buildOpenStreetMapEmbedUrl(seg.latitude!, seg.longitude!)}
                                      loading="lazy"
                                      className="h-full w-full border-0"
                                    />
                                  </div>
                                  <div className="flex items-center justify-between gap-2 flex-wrap">
                                    <span className="font-mono text-[11px] text-zinc-500 dark:text-zinc-400 tabular-nums">
                                      {formatCoords(seg.latitude!, seg.longitude!)} · {formatClockTime(seg.startTimeIso)}
                                    </span>
                                    <a
                                      href={mapUrl}
                                      target="_blank"
                                      rel="noopener noreferrer"
                                      className="inline-flex items-center gap-1 text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:underline"
                                    >
                                      <span>Open op kaart</span>
                                      <ExternalLink className="w-3 h-3" />
                                    </a>
                                  </div>
                                </div>
                              ) : hasLocation ? (
                                <div
                                  className="flex items-center justify-between gap-2 flex-wrap"
                                  onClick={(e) => e.stopPropagation()}
                                >
                                  <span className="text-xs text-zinc-500 dark:text-zinc-400">
                                    Opgenomen om {formatClockTime(seg.startTimeIso)} ({speaker.name})
                                  </span>
                                  <a
                                    href={mapUrl}
                                    target="_blank"
                                    rel="noopener noreferrer"
                                    className="inline-flex items-center gap-1 text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:underline"
                                  >
                                    <span>Zoek op kaart</span>
                                    <ExternalLink className="w-3 h-3" />
                                  </a>
                                </div>
                              ) : (
                                <p className="text-xs text-zinc-500 dark:text-zinc-400">
                                  Geen locatie opgeslagen voor dit fragment. Tik om terug te draaien.
                                </p>
                              )}
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>
            );
          })}
        </div>
      )}

      {/* Speaker Correction Modal from Card Back Face */}
      {speakerModalSeg && (() => {
        const currentSp = speakerById.get(speakerModalSeg.speakerId);
        const currentName = currentSp?.name || speakerModalSeg.speakerId;
        const speakerSegCount = segments.filter((s) => s.speakerId === speakerModalSeg.speakerId).length;
        const otherSpeakers = speakers.filter((s) => s.id !== speakerModalSeg.speakerId);
        const trimmed = modalDraftName.trim();
        const matchedOther = otherSpeakers.find(
          (s) =>
            (modalSelectedId && s.id === modalSelectedId && s.name.trim().toLowerCase() === trimmed.toLowerCase()) ||
            s.name.trim().toLowerCase() === trimmed.toLowerCase()
        );

        const handleSaveModal = () => {
          if (!trimmed) return;
          if (modalApplyAll) {
            onRenameSpeaker(speakerModalSeg.speakerId, trimmed);
          } else {
            onReassignSegmentSpeaker(speakerModalSeg.id, trimmed, matchedOther?.id);
          }
          setSpeakerModalSeg(null);
        };

        return (
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-black/55 backdrop-blur-sm p-4"
            onClick={() => setSpeakerModalSeg(null)}
          >
            <div
              className="liquid-glass-strong w-full max-w-md rounded-[28px] p-5 space-y-4 shadow-2xl"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h3 className="text-base font-semibold text-zinc-900 dark:text-zinc-50">
                    Spreker aanpassen
                  </h3>
                  <p className="text-xs text-zinc-500 dark:text-zinc-400 mt-0.5">
                    Huidige spreker: {currentName} ({speakerSegCount}{' '}
                    {speakerSegCount === 1 ? 'fragment' : 'fragmenten'})
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setSpeakerModalSeg(null)}
                  className="min-w-[34px] min-h-[34px] flex items-center justify-center rounded-xl text-zinc-500 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] cursor-pointer"
                  aria-label="Sluiten"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>

              <div className="space-y-1.5">
                <label className="text-xs font-medium text-zinc-600 dark:text-zinc-300">
                  Naam van spreker
                </label>
                <input
                  type="text"
                  value={modalDraftName}
                  onChange={(e) => {
                    setModalDraftName(e.target.value);
                    setModalSelectedId(null);
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') handleSaveModal();
                    if (e.key === 'Escape') setSpeakerModalSeg(null);
                  }}
                  placeholder="bv. Stijn, Brecht..."
                  autoFocus
                  className="w-full min-h-[42px] px-3.5 rounded-xl border border-black/[0.1] dark:border-white/[0.14] bg-white/80 dark:bg-zinc-950/70 text-sm text-zinc-900 dark:text-zinc-100 focus:outline-none focus:ring-2 focus:ring-[#007AFF]/45 dark:focus:ring-[#0A84FF]/55"
                />
              </div>

              {otherSpeakers.length > 0 && (
                <div className="space-y-1.5">
                  <div className="text-xs text-zinc-500 dark:text-zinc-400">
                    Of kies een bekende spreker:
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {otherSpeakers.map((sp) => {
                      const isChosen = matchedOther?.id === sp.id;
                      return (
                        <button
                          key={sp.id}
                          type="button"
                          onClick={() => {
                            setModalDraftName(sp.name);
                            setModalSelectedId(sp.id);
                          }}
                          className={`min-h-[32px] inline-flex items-center gap-1.5 px-2.5 rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                            isChosen
                              ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                              : 'bg-black/[0.05] dark:bg-white/[0.08] text-zinc-800 dark:text-zinc-200 hover:bg-black/[0.1] dark:hover:bg-white/[0.14]'
                          }`}
                        >
                          <span
                            className="w-2 h-2 rounded-full shrink-0"
                            style={{ backgroundColor: isChosen ? '#FFFFFF' : sp.color }}
                          />
                          <span>{sp.name}</span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}

              <div className="space-y-2">
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Wat moet Mike Drop aanpassen?
                </div>
                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    onClick={() => setModalApplyAll(true)}
                    className={`min-h-[38px] px-3 rounded-xl text-xs font-medium transition-colors cursor-pointer ${
                      modalApplyAll
                        ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                        : 'bg-black/[0.05] dark:bg-white/[0.08] text-zinc-700 dark:text-zinc-200'
                    }`}
                  >
                    Alles van spreker
                  </button>
                  <button
                    type="button"
                    onClick={() => setModalApplyAll(false)}
                    className={`min-h-[38px] px-3 rounded-xl text-xs font-medium transition-colors cursor-pointer ${
                      !modalApplyAll
                        ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                        : 'bg-black/[0.05] dark:bg-white/[0.08] text-zinc-700 dark:text-zinc-200'
                    }`}
                  >
                    Alleen dit blok
                  </button>
                </div>
                <p className="text-[11px] leading-relaxed text-zinc-500 dark:text-zinc-400">
                  {!trimmed
                    ? 'Vul een naam in om op te slaan.'
                    : modalApplyAll && matchedOther
                    ? `Voegt alle ${speakerSegCount} fragmenten van '${currentName}' samen met bestaande spreker '${matchedOther.name}'.`
                    : modalApplyAll
                    ? `Past alle ${speakerSegCount} fragmenten van '${currentName}' én het stemprofiel aan naar '${trimmed}'.`
                    : matchedOther
                    ? `Koppelt alleen dit fragment aan bestaande spreker '${matchedOther.name}'.`
                    : `Koppelt alleen dit fragment aan '${trimmed}'.`}
                </p>
              </div>

              <div className="flex items-center justify-end gap-2 pt-1">
                <button
                  type="button"
                  onClick={() => setSpeakerModalSeg(null)}
                  className="min-h-[38px] px-3.5 rounded-xl text-xs font-medium text-zinc-600 dark:text-zinc-300 hover:bg-black/[0.05] dark:hover:bg-white/[0.08] cursor-pointer"
                >
                  Annuleer
                </button>
                <button
                  type="button"
                  disabled={!trimmed}
                  onClick={handleSaveModal}
                  className="min-h-[38px] px-4 rounded-xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-semibold hover:brightness-105 disabled:opacity-40 cursor-pointer"
                >
                  Opslaan
                </button>
              </div>
            </div>
          </div>
        );
      })()}
      {auditOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-xs p-4"
          onClick={() => {
            if (!auditScanning && !auditApplying && !rediarizeRunning) setAuditOpen(false);
          }}
        >
          <div
            className="liquid-glass-strong w-full max-w-lg max-h-[85vh] overflow-y-auto rounded-3xl p-5 shadow-2xl space-y-4"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-3">
              <div>
                <h3 className="text-base font-semibold text-zinc-900 dark:text-zinc-50">
                  Controleer sprekers in tijdlijn
                </h3>
                <p className="text-xs text-zinc-500 dark:text-zinc-400 mt-0.5">
                  Spoor fout ingestelde sprekers op via tekst &amp; info-fiches, of herluister opgeslagen audio op stemklank.
                </p>
              </div>
              <button
                type="button"
                disabled={auditScanning || auditApplying || rediarizeRunning}
                onClick={() => setAuditOpen(false)}
                className="min-w-[34px] min-h-[34px] inline-flex items-center justify-center rounded-xl text-zinc-500 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] disabled:opacity-40 cursor-pointer"
                aria-label="Sluiten"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Section 1: Quick text/dialogue/info-card audit */}
            <div className="rounded-2xl border border-black/[0.08] dark:border-white/[0.1] bg-black/[0.025] dark:bg-white/[0.03] p-3.5 space-y-3">
              <div className="flex items-start justify-between gap-3">
                <div>
                  <div className="text-xs font-semibold text-zinc-900 dark:text-zinc-100">
                    1. Snelle controle (tekst, dialoog &amp; info-fiches)
                  </div>
                  <p className="text-[11px] text-zinc-500 dark:text-zinc-400 mt-0.5">
                    Controleert {Math.min(filtered.length, 240)} fragmenten op sprekerwissels, voorstellingen en info-fiches.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={auditScanning || rediarizeRunning || filtered.length === 0}
                  onClick={handleRunTextAudit}
                  className="min-h-[36px] inline-flex items-center gap-1.5 px-3 rounded-xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-semibold hover:brightness-105 disabled:opacity-40 cursor-pointer whitespace-nowrap shrink-0"
                >
                  {auditScanning ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <UserCheck className="w-3.5 h-3.5" />}
                  <span>{auditScanning ? 'Scannen...' : 'Start scan'}</span>
                </button>
              </div>

              {auditSummary && (
                <p className="text-xs text-zinc-700 dark:text-zinc-200 bg-black/[0.04] dark:bg-white/[0.06] rounded-xl px-3 py-2">
                  {auditSummary}
                </p>
              )}

              {auditSuggestions.length > 0 && (
                <div className="space-y-2">
                  <div className="flex items-center justify-between text-[11px] text-zinc-500 dark:text-zinc-400">
                    <span>
                      {selectedSuggestionIds.size} van {auditSuggestions.length} geselecteerd
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        if (selectedSuggestionIds.size === auditSuggestions.length) {
                          setSelectedSuggestionIds(new Set());
                        } else {
                          setSelectedSuggestionIds(new Set(auditSuggestions.map((s) => s.segmentId)));
                        }
                      }}
                      className="text-[#007AFF] dark:text-[#0A84FF] font-medium hover:underline cursor-pointer"
                    >
                      {selectedSuggestionIds.size === auditSuggestions.length ? 'Alles uit' : 'Alles aan'}
                    </button>
                  </div>

                  <div className="max-h-60 overflow-y-auto space-y-2 pr-0.5">
                    {auditSuggestions.map((sug) => {
                      const checked = selectedSuggestionIds.has(sug.segmentId);
                      const seg = segmentById.get(sug.segmentId);
                      return (
                        <label
                          key={sug.segmentId}
                          className={`block rounded-xl border p-2.5 cursor-pointer transition-colors ${
                            checked
                              ? 'border-[#007AFF]/50 dark:border-[#0A84FF]/55 bg-[#007AFF]/[0.06] dark:bg-[#0A84FF]/[0.1]'
                              : 'border-black/[0.08] dark:border-white/[0.08] bg-white/50 dark:bg-zinc-900/40'
                          }`}
                        >
                          <div className="flex items-start gap-2.5">
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={() => {
                                setSelectedSuggestionIds((prev) => {
                                  const next = new Set(prev);
                                  if (next.has(sug.segmentId)) next.delete(sug.segmentId);
                                  else next.add(sug.segmentId);
                                  return next;
                                });
                              }}
                              className="mt-0.5 accent-[#007AFF]"
                            />
                            <div className="min-w-0 flex-1 space-y-1">
                              <div className="flex items-center flex-wrap gap-1.5 text-xs">
                                {seg && (
                                  <span className="font-mono text-[11px] text-zinc-500 dark:text-zinc-400 tabular-nums">
                                    {formatClockTime(seg.startTimeIso)}
                                  </span>
                                )}
                                <span className="line-through text-zinc-500 dark:text-zinc-400">
                                  {sug.currentSpeakerName}
                                </span>
                                <ArrowRight className="w-3 h-3 text-zinc-400 shrink-0" />
                                <span className="font-semibold text-[#007AFF] dark:text-[#0A84FF]">
                                  {sug.suggestedSpeakerName}
                                </span>
                                <span className="text-[10px] uppercase tracking-wide text-zinc-500 dark:text-zinc-400">
                                  ({sug.confidence})
                                </span>
                              </div>
                              {seg && (
                                <p className="text-xs text-zinc-800 dark:text-zinc-200 line-clamp-2">
                                  “{seg.text}”
                                </p>
                              )}
                              <p className="text-[11px] text-zinc-500 dark:text-zinc-400">
                                {sug.reason}
                              </p>
                            </div>
                          </div>
                        </label>
                      );
                    })}
                  </div>

                  <div className="flex justify-end pt-1">
                    <button
                      type="button"
                      disabled={selectedSuggestionIds.size === 0 || auditApplying}
                      onClick={handleApplySelectedAudit}
                      className="min-h-[38px] inline-flex items-center gap-1.5 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-semibold disabled:opacity-40 cursor-pointer"
                    >
                      {auditApplying ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Check className="w-3.5 h-3.5" />}
                      <span>Pas {selectedSuggestionIds.size} aan</span>
                    </button>
                  </div>
                </div>
              )}
            </div>

            {/* Section 2: Re-analyze saved audio clips acoustically */}
            <div className="rounded-2xl border border-black/[0.08] dark:border-white/[0.1] bg-black/[0.025] dark:bg-white/[0.03] p-3.5 space-y-2.5">
              <div>
                <div className="text-xs font-semibold text-zinc-900 dark:text-zinc-100 flex items-center gap-1.5">
                  <Mic className="w-3.5 h-3.5 text-[#007AFF] dark:text-[#0A84FF]" />
                  <span>2. Herluister opgeslagen audio (stemklank)</span>
                </div>
                <p className="text-[11px] text-zinc-500 dark:text-zinc-400 mt-0.5">
                  {clipIdsInFiltered.length > 0
                    ? `${clipIdsInFiltered.length} opgeslagen ${clipIdsInFiltered.length === 1 ? 'opname' : 'opnames'} beschikbaar in deze weergave. Scheidt stemmen opnieuw op echte stemklank.`
                    : 'Geen opgeslagen audioclips gevonden voor deze weergave.'}
                </p>
              </div>

              {clipIdsInFiltered.length > 0 && (
                <div className="flex items-center gap-2 flex-wrap">
                  {clipIdsInFiltered.length > 5 && (
                    <button
                      type="button"
                      disabled={rediarizeRunning || auditScanning}
                      onClick={() => handleRunAudioRediarize(clipIdsInFiltered.slice(-5))}
                      className="min-h-[36px] inline-flex items-center gap-1.5 px-3 rounded-xl bg-black/[0.06] dark:bg-white/[0.1] text-zinc-800 dark:text-zinc-100 text-xs font-medium hover:bg-black/[0.1] dark:hover:bg-white/[0.15] disabled:opacity-40 cursor-pointer"
                    >
                      <span>Laatste 5 opnames</span>
                    </button>
                  )}
                  <button
                    type="button"
                    disabled={rediarizeRunning || auditScanning}
                    onClick={() => handleRunAudioRediarize(clipIdsInFiltered)}
                    className="min-h-[36px] inline-flex items-center gap-1.5 px-3 rounded-xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-semibold hover:brightness-105 disabled:opacity-40 cursor-pointer"
                  >
                    {rediarizeRunning ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Mic className="w-3.5 h-3.5" />}
                    <span>
                      {rediarizeRunning
                        ? `Bezig (${rediarizeDone}/${rediarizeTotal})...`
                        : clipIdsInFiltered.length === 1
                        ? 'Herluister 1 opname'
                        : `Herluister alle ${clipIdsInFiltered.length}`}
                    </span>
                  </button>
                </div>
              )}

              {rediarizeRunning && rediarizeTotal > 0 && (
                <div className="w-full h-1.5 rounded-full bg-black/[0.08] dark:bg-white/[0.1] overflow-hidden">
                  <div
                    className="h-full bg-[#007AFF] dark:bg-[#0A84FF] transition-all duration-300"
                    style={{ width: `${Math.round((rediarizeDone / rediarizeTotal) * 100)}%` }}
                  />
                </div>
              )}

              {rediarizeStatus && (
                <p className="text-xs text-emerald-700 dark:text-emerald-300 bg-emerald-500/10 rounded-xl px-3 py-2">
                  {rediarizeStatus}
                </p>
              )}
            </div>

            {auditError && (
              <p className="text-xs text-rose-700 dark:text-rose-300 bg-rose-500/10 rounded-xl px-3 py-2">
                {auditError}
              </p>
            )}

            <div className="flex justify-end">
              <button
                type="button"
                disabled={auditScanning || auditApplying || rediarizeRunning}
                onClick={() => setAuditOpen(false)}
                className="min-h-[38px] px-4 rounded-xl text-xs font-medium text-zinc-600 dark:text-zinc-300 hover:bg-black/[0.05] dark:hover:bg-white/[0.08] disabled:opacity-40 cursor-pointer"
              >
                Sluiten
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
