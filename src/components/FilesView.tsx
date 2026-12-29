import React, { useMemo, useState } from 'react';
import {
  Download,
  Share2,
  FileText,
  RefreshCw,
  Trash2,
  Smartphone,
  ChevronDown,
  ChevronUp,
  Volume2,
  Lock,
  FolderOpen,
  Fingerprint,
} from 'lucide-react';
import type { AudioClipMeta, DaySummary, PendingChunk, SpeakerProfile, TranscriptSegment } from '../types';
import {
  formatBytes,
  formatDuration,
  formatDutchDate,
  formatHourRange,
  getSegmentHourKey,
} from '../lib/storage';
import {
  buildExportContent,
  downloadExportFile,
  shareExportFile,
  supportsFileSystemAccess,
  type ExportFormat,
} from '../lib/export';
import { PWAInstallButton } from './PWAInstallButton';
import { getDutchArchivePathInfo, supportsDirectoryArchive } from '../lib/audioArchive';

interface FilesViewProps {
  dateKeys: string[];
  segments: TranscriptSegment[];
  speakers: SpeakerProfile[];
  summaries: DaySummary[];
  audioClipMeta: AudioClipMeta[];
  queue: PendingChunk[];
  autoSaveFileName: string | null;
  audioArchiveDirName: string | null;
  pinEnabled: boolean;
  autoLockEnabled: boolean;
  biometricSupported: boolean;
  biometricEnabled: boolean;
  onSetupPin: () => void;
  onChangePin: () => void;
  onRemovePin: () => void;
  onToggleAutoLock: (enabled: boolean) => void;
  onToggleBiometric: () => void;
  onLockNow: () => void;
  onPickAutoSaveFile: () => void;
  onClearAutoSaveFile: () => void;
  onPickAudioArchiveDir: () => void;
  onClearAudioArchiveDir: () => void;
  onDownloadHourAudio: (hourKey: string) => void;
  onRetryQueue: () => void;
  onRemoveQueueItem: (id: string) => void;
  onClearAudioOnly: () => void;
  onClearAll: () => void;
}

export const FilesView: React.FC<FilesViewProps> = ({
  dateKeys,
  segments,
  speakers,
  summaries,
  audioClipMeta,
  queue,
  autoSaveFileName,
  audioArchiveDirName,
  pinEnabled,
  autoLockEnabled,
  biometricSupported,
  biometricEnabled,
  onSetupPin,
  onChangePin,
  onRemovePin,
  onToggleAutoLock,
  onToggleBiometric,
  onLockNow,
  onPickAutoSaveFile,
  onClearAutoSaveFile,
  onPickAudioArchiveDir,
  onClearAudioArchiveDir,
  onDownloadHourAudio,
  onRetryQueue,
  onRemoveQueueItem,
  onClearAudioOnly,
  onClearAll,
}) => {
  const [confirmClear, setConfirmClear] = useState(false);
  const [confirmAudioClear, setConfirmAudioClear] = useState(false);
  const [expandedDays, setExpandedDays] = useState<Set<string>>(() => new Set(dateKeys.slice(0, 1)));
  const [shareFeedback, setShareFeedback] = useState<string | null>(null);
  const canAutoSave = supportsFileSystemAccess();
  const canPickAudioDir = supportsDirectoryArchive();
  const canShare = typeof navigator !== 'undefined' && typeof navigator.share === 'function';
  const todayArchiveInfo = useMemo(() => getDutchArchivePathInfo(new Date(), 'audio/webm'), []);

  const summaryMap = useMemo(
    () => new Map(summaries.map((s) => [s.dateKey, s])),
    [summaries]
  );

  const totalAudioBytes = useMemo(
    () => audioClipMeta.reduce((acc, c) => acc + c.sizeBytes, 0),
    [audioClipMeta]
  );

  const audioBytesByHour = useMemo(() => {
    const map = new Map<string, number>();
    for (const c of audioClipMeta) {
      map.set(c.hourKey, (map.get(c.hourKey) || 0) + c.sizeBytes);
    }
    return map;
  }, [audioClipMeta]);

  const dayRows = useMemo(() => {
    return dateKeys.map((dk) => {
      const segs = segments.filter((s) => s.dateKey === dk);
      const spIds = new Set(segs.map((s) => s.speakerId));
      const totalSec = segs.reduce((acc, s) => acc + s.durationSec, 0);
      const wordCount = segs.reduce(
        (acc, s) => acc + s.text.trim().split(/\s+/).filter(Boolean).length,
        0
      );

      // Build hourly sub-rows
      const hourMap = new Map<string, TranscriptSegment[]>();
      for (const s of segs) {
        const hk = getSegmentHourKey(s);
        const list = hourMap.get(hk) || [];
        list.push(s);
        hourMap.set(hk, list);
      }
      const hours = Array.from(hourMap.entries())
        .sort(([a], [b]) => b.localeCompare(a))
        .map(([hourKey, items]) => ({
          hourKey,
          items,
          totalSec: items.reduce((acc, s) => acc + s.durationSec, 0),
          wordCount: items.reduce(
            (acc, s) => acc + s.text.trim().split(/\s+/).filter(Boolean).length,
            0
          ),
          audioBytes: audioBytesByHour.get(hourKey) || 0,
        }));

      return {
        dateKey: dk,
        segs,
        hours,
        speakerCount: spIds.size,
        totalSec,
        wordCount,
      };
    });
  }, [dateKeys, segments, audioBytesByHour]);

  const toggleDay = (dateKey: string) => {
    setExpandedDays((prev) => {
      const next = new Set(prev);
      if (next.has(dateKey)) next.delete(dateKey);
      else next.add(dateKey);
      return next;
    });
  };

  const handleExport = async (
    dateKey: string,
    format: ExportFormat,
    share = false,
    hourKeyFilter?: string
  ) => {
    const segs = segments.filter(
      (s) => s.dateKey === dateKey && (!hourKeyFilter || getSegmentHourKey(s) === hourKeyFilter)
    );
    if (segs.length === 0) return;
    const { content, mimeType, filename } = buildExportContent(
      format,
      dateKey,
      segs,
      speakers,
      summaryMap.get(dateKey),
      hourKeyFilter
    );
    if (share) {
      const ok = await shareExportFile(content, mimeType, filename);
      if (ok) {
        setShareFeedback(`${filename} gedeeld`);
      } else {
        downloadExportFile(content, mimeType, filename);
        setShareFeedback(`${filename} gedownload`);
      }
      window.setTimeout(() => setShareFeedback(null), 2200);
    } else {
      downloadExportFile(content, mimeType, filename);
    }
  };

  const pendingErrors = queue.filter((q) => q.status === 'error');

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-zinc-900 dark:text-zinc-50">
            Bestanden &amp; Export
          </h2>
          <p className="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
            Download volledige dagen of losse uurblokken als .txt, .md, .srt of .json.
          </p>
        </div>
        {shareFeedback && (
          <span className="text-xs font-medium text-teal-700 dark:text-teal-400">
            {shareFeedback}
          </span>
        )}
      </div>

      {/* Stored Audio Summary & Dutch Folder Structure */}
      <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-start gap-3">
            <Volume2 className="w-5 h-5 text-orange-600 dark:text-orange-500 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                Bewaard audio-archief
              </h3>
              <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400 tabular-nums">
                {audioClipMeta.length > 0
                  ? `${audioClipMeta.length} ${audioClipMeta.length === 1 ? 'fragment' : 'fragmenten'} · ${formatBytes(totalAudioBytes)} lokaal opgeslagen`
                  : 'Opgenomen audioblokken worden overzichtelijk per maand, dag en uur benoemd.'}
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            {canPickAudioDir && (
              audioArchiveDirName ? (
                <button
                  type="button"
                  onClick={onClearAudioArchiveDir}
                  className="min-h-[38px] px-3 rounded-xl bg-zinc-100 dark:bg-zinc-800 text-xs font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-200 dark:hover:bg-zinc-700 cursor-pointer"
                >
                  Ontkoppel map ({audioArchiveDirName})
                </button>
              ) : (
                <button
                  type="button"
                  onClick={onPickAudioArchiveDir}
                  className="min-h-[38px] inline-flex items-center gap-1.5 px-3 rounded-xl bg-orange-600 text-white text-xs font-medium hover:bg-orange-700 cursor-pointer"
                >
                  <FolderOpen className="w-3.5 h-3.5" />
                  <span>Kies opslagmap</span>
                </button>
              )
            )}
            {audioClipMeta.length > 0 && (
              confirmAudioClear ? (
                <div className="flex items-center gap-2 text-xs">
                  <button
                    type="button"
                    onClick={() => {
                      onClearAudioOnly();
                      setConfirmAudioClear(false);
                    }}
                    className="min-h-[38px] px-3 rounded-xl bg-red-600 text-white font-medium cursor-pointer"
                  >
                    Wis audio
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmAudioClear(false)}
                    className="min-h-[38px] px-3 rounded-xl bg-zinc-200 dark:bg-zinc-800 text-zinc-800 dark:text-zinc-200 font-medium cursor-pointer"
                  >
                    Annuleer
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  onClick={() => setConfirmAudioClear(true)}
                  className="min-h-[38px] px-3.5 rounded-xl border border-zinc-200 dark:border-zinc-700 text-xs font-medium text-zinc-700 dark:text-zinc-300 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                >
                  Ruim audio op
                </button>
              )
            )}
          </div>
        </div>

        <div className="rounded-2xl bg-[#F7F7F5] dark:bg-zinc-950/70 border border-zinc-200/70 dark:border-zinc-800 px-4 py-3 text-xs space-y-1">
          <div className="font-mono font-medium text-orange-600 dark:text-orange-400 break-all">
            {todayArchiveInfo.relativeDir}
          </div>
          <div className="font-mono text-[11px] text-zinc-500 dark:text-zinc-400">
            Bestandsnaam bv. {todayArchiveInfo.fileName} (Android: Muziek/{todayArchiveInfo.relativeDir})
          </div>
        </div>
      </section>

      {/* Live auto-append file option */}
      {canAutoSave && (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div>
            <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
              Automatisch wegschrijven naar lokaal .txt-bestand
            </h3>
            <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400 leading-relaxed">
              {autoSaveFileName
                ? `Nieuwe uitgeschreven zinnen worden direct toegevoegd aan "${autoSaveFileName}".`
                : 'Kies een bestand op je apparaat zodat elke nieuwe transcriptie er meteen bij wordt geschreven.'}
            </p>
          </div>
          {autoSaveFileName ? (
            <button
              type="button"
              onClick={onClearAutoSaveFile}
              className="min-h-[42px] px-4 rounded-xl bg-zinc-100 dark:bg-zinc-800 text-xs font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-200 dark:hover:bg-zinc-700 cursor-pointer shrink-0"
            >
              Ontkoppel bestand
            </button>
          ) : (
            <button
              type="button"
              onClick={onPickAutoSaveFile}
              className="min-h-[42px] inline-flex items-center justify-center gap-2 px-4 rounded-xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium hover:bg-zinc-800 dark:hover:bg-zinc-200 cursor-pointer shrink-0"
            >
              <FileText className="w-4 h-4" />
              <span>Koppel .txt-bestand</span>
            </button>
          )}
        </section>
      )}

      {/* Offline / Pending Queue */}
      {queue.length > 0 && (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-3">
          <div className="flex items-center justify-between gap-3">
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                Wachtrij voor transcriptie ({queue.length})
              </h3>
              <p className="text-xs text-zinc-500 dark:text-zinc-400">
                {pendingErrors.length > 0
                  ? `${pendingErrors.length} blok(ken) mislukt — probeer opnieuw zodra je verbinding hebt.`
                  : 'Blokken worden automatisch op volgorde uitgeschreven.'}
              </p>
            </div>
            <button
              type="button"
              onClick={onRetryQueue}
              className={`min-h-[40px] inline-flex items-center gap-1.5 px-3 rounded-xl text-xs font-medium cursor-pointer shrink-0 ${
                pendingErrors.length > 0
                  ? 'bg-orange-600 hover:bg-orange-700 text-white'
                  : 'bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900'
              }`}
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>
                {pendingErrors.length > 0 ? 'Mislukte opnieuw proberen' : 'Verwerk nu'}
              </span>
            </button>
          </div>
          <div className="divide-y divide-zinc-100 dark:divide-zinc-800">
            {queue.map((item) => (
              <div key={item.id} className="py-2.5 flex items-center justify-between gap-3 text-xs">
                <div className="min-w-0">
                  <div className="text-zinc-800 dark:text-zinc-200 font-medium truncate">
                    {formatDuration(item.durationSec)} ·{' '}
                    {item.status === 'processing'
                      ? 'Bezig...'
                      : item.status === 'error'
                      ? 'Mislukt'
                      : 'In wachtrij'}
                  </div>
                  {item.errorMessage && (
                    <div className="text-red-600 dark:text-red-400 truncate mt-0.5">
                      {item.errorMessage}
                    </div>
                  )}
                </div>
                <button
                  type="button"
                  onClick={() => onRemoveQueueItem(item.id)}
                  className="min-w-[36px] min-h-[36px] flex items-center justify-center rounded-lg text-zinc-400 hover:text-red-600 cursor-pointer"
                  aria-label="Verwijder uit wachtrij"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                </button>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Daily & Hourly Export Rows */}
      <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 overflow-hidden">
        {dayRows.length === 0 ? (
          <div className="px-6 py-14 text-center">
            <p className="text-sm font-medium text-zinc-800 dark:text-zinc-200">
              Nog geen exportbestanden beschikbaar
            </p>
            <p className="mt-1.5 text-xs text-zinc-500 dark:text-zinc-400 max-w-xs mx-auto leading-relaxed">
              Zodra je gesprekken opneemt of audio uploadt, kun je hier elke dag en elk uurblok opslaan of delen.
            </p>
          </div>
        ) : (
          <div className="divide-y divide-zinc-100 dark:divide-zinc-800">
            {dayRows.map((row) => {
              const isOpen = expandedDays.has(row.dateKey);
              return (
                <div key={row.dateKey} className="p-5 space-y-4">
                  <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                    <button
                      type="button"
                      onClick={() => toggleDay(row.dateKey)}
                      className="flex items-center gap-2 text-left cursor-pointer"
                    >
                      <div>
                        <div className="text-sm font-semibold text-zinc-900 dark:text-zinc-100 flex items-center gap-1.5">
                          <span>{formatDutchDate(row.dateKey)}</span>
                          {row.hours.length > 0 &&
                            (isOpen ? (
                              <ChevronUp className="w-4 h-4 text-zinc-400" />
                            ) : (
                              <ChevronDown className="w-4 h-4 text-zinc-400" />
                            ))}
                        </div>
                        <div className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400 tabular-nums">
                          {row.dateKey} · {row.hours.length} {row.hours.length === 1 ? 'uurblok' : 'uurblokken'} · {formatDuration(row.totalSec)} · {row.speakerCount}{' '}
                          {row.speakerCount === 1 ? 'spreker' : 'sprekers'} · {row.wordCount} woorden
                        </div>
                      </div>
                    </button>

                    <div className="flex flex-wrap items-center gap-2">
                      {(['txt', 'md', 'srt', 'json'] as const).map((fmt) => (
                        <button
                          key={fmt}
                          type="button"
                          onClick={() => handleExport(row.dateKey, fmt, false)}
                          className="min-h-[38px] inline-flex items-center gap-1.5 px-3 rounded-xl border border-zinc-200 dark:border-zinc-800 bg-zinc-50 dark:bg-zinc-800/60 text-xs font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                        >
                          <Download className="w-3.5 h-3.5" />
                          <span>.{fmt}</span>
                        </button>
                      ))}
                      {canShare && (
                        <button
                          type="button"
                          onClick={() => handleExport(row.dateKey, 'txt', true)}
                          className="min-h-[38px] inline-flex items-center gap-1.5 px-3 rounded-xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium hover:bg-zinc-800 dark:hover:bg-zinc-200 cursor-pointer"
                        >
                          <Share2 className="w-3.5 h-3.5" />
                          <span>Deel</span>
                        </button>
                      )}
                    </div>
                  </div>

                  {/* Per-Hour Sub-Exports */}
                  {isOpen && row.hours.length > 0 && (
                    <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800/80 space-y-2">
                      <div className="text-xs font-medium text-zinc-500 dark:text-zinc-400">
                        Bestanden per uur
                      </div>
                      <div className="divide-y divide-zinc-100 dark:divide-zinc-800/70 rounded-2xl bg-[#F7F7F5] dark:bg-zinc-950/60 px-4">
                        {row.hours.map((hr) => (
                          <div
                            key={hr.hourKey}
                            className="py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-2.5"
                          >
                            <div className="text-xs">
                              <span className="font-mono tabular-nums font-semibold text-zinc-900 dark:text-zinc-100">
                                {formatHourRange(hr.hourKey)}
                              </span>
                              <span className="text-zinc-500 dark:text-zinc-400 tabular-nums ml-2">
                                {formatDuration(hr.totalSec)} · {hr.wordCount} woorden
                                {hr.audioBytes > 0 ? ` · ${formatBytes(hr.audioBytes)} audio` : ''}
                              </span>
                            </div>
                            <div className="flex flex-wrap items-center gap-1.5">
                              {hr.audioBytes > 0 && (
                                <button
                                  type="button"
                                  onClick={() => onDownloadHourAudio(hr.hourKey)}
                                  className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-orange-500/40 bg-orange-500/10 text-xs font-medium text-orange-700 dark:text-orange-400 hover:bg-orange-500/20 cursor-pointer"
                                >
                                  <Volume2 className="w-3 h-3" />
                                  <span>Audio</span>
                                </button>
                              )}
                              {(['txt', 'md', 'srt'] as const).map((fmt) => (
                                <button
                                  key={fmt}
                                  type="button"
                                  onClick={() => handleExport(row.dateKey, fmt, false, hr.hourKey)}
                                  className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-zinc-200 dark:border-zinc-800 bg-white dark:bg-zinc-900 text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                                >
                                  <Download className="w-3 h-3" />
                                  <span>.{fmt}</span>
                                </button>
                              ))}
                              {canShare && (
                                <button
                                  type="button"
                                  onClick={() => handleExport(row.dateKey, 'txt', true, hr.hourKey)}
                                  className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium cursor-pointer"
                                >
                                  <Share2 className="w-3 h-3" />
                                </button>
                              )}
                            </div>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </section>

      {/* PIN Lock Settings */}
      <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-start gap-3">
            <Lock className="w-5 h-5 text-orange-600 dark:text-orange-500 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                App vergrendelen met code
              </h3>
              <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                {pinEnabled
                  ? 'Beveiligd met 2 codes (6 en 8 cijfers). Opnames blijven gewoon doorlopen tijdens vergrendeling.'
                  : 'Stel 2 toegangscodes in (eerst 6, dan 8 cijfers) zodat niemand zomaar je gesprekken kan openen.'}
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            {pinEnabled ? (
              <>
                <button
                  type="button"
                  onClick={onLockNow}
                  className="min-h-[38px] px-3 rounded-xl bg-orange-600 text-white text-xs font-medium hover:bg-orange-700 cursor-pointer"
                >
                  Vergrendel nu
                </button>
                <button
                  type="button"
                  onClick={onChangePin}
                  className="min-h-[38px] px-3 rounded-xl border border-zinc-200 dark:border-zinc-700 text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                >
                  Wijzig code
                </button>
                <button
                  type="button"
                  onClick={onRemovePin}
                  className="min-h-[38px] px-3 rounded-xl text-xs font-medium text-zinc-500 hover:text-red-600 dark:hover:text-red-400 cursor-pointer"
                >
                  Verwijder
                </button>
              </>
            ) : (
              <button
                type="button"
                onClick={onSetupPin}
                className="min-h-[40px] px-4 rounded-xl bg-orange-600 text-white text-xs font-medium hover:bg-orange-700 cursor-pointer"
              >
                Stel 2 codes in (6 + 8)
              </button>
            )}
          </div>
        </div>

        {pinEnabled && biometricSupported && (
          <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800 flex items-center justify-between gap-4">
            <div className="flex items-start gap-2.5">
              <Fingerprint className="w-4 h-4 text-orange-600 dark:text-orange-500 shrink-0 mt-0.5" />
              <div>
                <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                  Vingerafdruk als alternatief
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Ontgrendel met je vingerafdruk of gezichtsherkenning in plaats van beide pincodes.
                </div>
              </div>
            </div>
            <button
              type="button"
              onClick={onToggleBiometric}
              className={`min-h-[36px] px-3 rounded-xl text-xs font-medium shrink-0 cursor-pointer transition-colors ${
                biometricEnabled
                  ? 'border border-zinc-200 dark:border-zinc-700 text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800'
                  : 'bg-orange-600 text-white hover:bg-orange-700'
              }`}
            >
              {biometricEnabled ? 'Schakel uit' : 'Activeer'}
            </button>
          </div>
        )}

        {pinEnabled && (
          <label className="pt-3 border-t border-zinc-100 dark:border-zinc-800 flex items-center justify-between gap-4 cursor-pointer">
            <div>
              <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                Automatisch vergrendelen bij wisselen van app
              </div>
              <div className="text-xs text-zinc-500 dark:text-zinc-400">
                Vraagt direct opnieuw om je code zodra je Daglog weer opent.
              </div>
            </div>
            <input
              type="checkbox"
              checked={autoLockEnabled}
              onChange={(e) => onToggleAutoLock(e.target.checked)}
              className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
            />
          </label>
        )}
      </section>

      {/* Android PWA Install & Background Guidance */}
      <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-3">
        <div className="flex items-start justify-between gap-4">
          <div className="flex items-start gap-3">
            <Smartphone className="w-5 h-5 text-zinc-700 dark:text-zinc-300 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                Gebruik op Android
              </h3>
              <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400 leading-relaxed">
                Installeer Daglog via Chrome op je startscherm. Transcripties en audiofragmenten worden lokaal op je telefoon opgeslagen zodat je elk gesprek later kunt terugzoeken en beluisteren.
              </p>
            </div>
          </div>
          <PWAInstallButton compact />
        </div>
        <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800 text-xs text-zinc-600 dark:text-zinc-400 leading-relaxed space-y-1.5">
          <p>
            • Zet <strong>Automatisch opsplitsen op het hele uur</strong> aan om elk uur netjes te scheiden.
          </p>
          <p>
            • Gebruik <strong>Ruim audio op</strong> om alleen de geluidsfragmenten te wissen terwijl alle tekst bewaard blijft.
          </p>
          <p>
            • <strong>Hele dag vergrendeld in broekzak?</strong> In de projectmap <code className="font-mono text-[11px] bg-zinc-100 dark:bg-zinc-800 px-1 py-0.5 rounded">/android/</code> staat nu een compleet native Kotlin-project met microfoon-Foreground Service en wake lock (inclusief <code className="font-mono text-[11px] bg-zinc-100 dark:bg-zinc-800 px-1 py-0.5 rounded">README.md</code> om de APK in Android Studio te bouwen).
          </p>
        </div>
      </section>

      {/* Clear All Data */}
      {segments.length > 0 && (
        <div className="flex items-center justify-end">
          {confirmClear ? (
            <div className="flex items-center gap-2 text-xs">
              <span className="text-zinc-600 dark:text-zinc-300">
                Alle lokale opnames en transcripties wissen?
              </span>
              <button
                type="button"
                onClick={() => {
                  onClearAll();
                  setConfirmClear(false);
                }}
                className="min-h-[38px] px-3 rounded-xl bg-red-600 text-white font-medium cursor-pointer"
              >
                Ja, wis alles
              </button>
              <button
                type="button"
                onClick={() => setConfirmClear(false)}
                className="min-h-[38px] px-3 rounded-xl bg-zinc-200 dark:bg-zinc-800 text-zinc-800 dark:text-zinc-200 font-medium cursor-pointer"
              >
                Annuleer
              </button>
            </div>
          ) : (
            <button
              type="button"
              onClick={() => setConfirmClear(true)}
              className="min-h-[40px] inline-flex items-center gap-1.5 px-3 text-xs font-medium text-zinc-500 hover:text-red-600 dark:hover:text-red-400 cursor-pointer"
            >
              <Trash2 className="w-3.5 h-3.5" />
              <span>Wis lokaal archief</span>
            </button>
          )}
        </div>
      )}
    </div>
  );
};
