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
  ShieldCheck,
  Upload,
  Play,
  Loader2,
  Gauge,
} from 'lucide-react';
import type { AudioClipMeta, DaySummary, PendingChunk, SpeakerProfile, TranscriptSegment } from '../types';
import {
  formatBytes,
  formatDuration,
  formatDutchDate,
  formatHourRange,
  getSegmentHourKey,
} from '../lib/storage';
import { fetchApiHealth, type ApiHealthResponseDTO, type ApiProviderQuotaDTO } from '../lib/api';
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
  onPlayHourAudio?: (hourKey: string) => void;
  loadingHourAudioKey?: string | null;
  onRetryQueue: () => void;
  onRemoveQueueItem: (id: string) => void;
  onClearQueue: () => void;
  onImportAudioFiles: (files: File[]) => void;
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
  onPlayHourAudio,
  loadingHourAudioKey,
  onRetryQueue,
  onRemoveQueueItem,
  onClearQueue,
  onImportAudioFiles,
  onClearAudioOnly,
  onClearAll,
}) => {
  const [confirmClear, setConfirmClear] = useState(false);
  const [confirmAudioClear, setConfirmAudioClear] = useState(false);
  const [confirmQueueClear, setConfirmQueueClear] = useState(false);
  const [expandedDays, setExpandedDays] = useState<Set<string>>(() => new Set(dateKeys.slice(0, 1)));
  const [shareFeedback, setShareFeedback] = useState<string | null>(null);
  const importInputRef = React.useRef<HTMLInputElement>(null);
  const [updateCheckStatus, setUpdateCheckStatus] = useState<string | null>(null);
  const [checkingUpdate, setCheckingUpdate] = useState(false);
  const [webUpdateAvailable, setWebUpdateAvailable] = useState(false);
  const [apiHealth, setApiHealth] = useState<ApiHealthResponseDTO | null>(null);
  const [loadingHealth, setLoadingHealth] = useState(false);
  const canAutoSave = supportsFileSystemAccess();
  const canPickAudioDir = supportsDirectoryArchive();
  const canShare = typeof navigator !== 'undefined' && typeof navigator.share === 'function';
  const todayArchiveInfo = useMemo(() => getDutchArchivePathInfo(new Date(), 'audio/webm'), []);

  const checkForWebUpdateSilently = React.useCallback(async () => {
    try {
      if ('serviceWorker' in navigator) {
        const reg = await navigator.serviceWorker.getRegistration();
        if (reg) {
          await reg.update();
          if (reg.waiting) {
            setWebUpdateAvailable(true);
            return true;
          }
        }
      }
      const res = await fetch('/api/app-version', { cache: 'no-store' });
      if (res.ok) {
        const data = (await res.json()) as { webVersion?: string };
        if (data.webVersion && data.webVersion !== __APP_VERSION__) {
          setWebUpdateAvailable(true);
          return true;
        }
      }
      setWebUpdateAvailable(false);
      return false;
    } catch {
      return false;
    }
  }, []);

  React.useEffect(() => {
    void checkForWebUpdateSilently();
    const timer = window.setInterval(() => {
      void checkForWebUpdateSilently();
    }, 60_000);
    return () => window.clearInterval(timer);
  }, [checkForWebUpdateSilently]);

  const handleCheckWebUpdate = async () => {
    if (webUpdateAvailable) {
      setUpdateCheckStatus('App wordt bijgewerkt...');
      try {
        if ('serviceWorker' in navigator) {
          const reg = await navigator.serviceWorker.getRegistration();
          if (reg?.waiting) {
            reg.waiting.postMessage({ type: 'SKIP_WAITING' });
          }
        }
      } catch {
        // Reload fallback below
      }
      window.setTimeout(() => window.location.reload(), 400);
      return;
    }

    setCheckingUpdate(true);
    setUpdateCheckStatus(null);
    try {
      const hasNew = await checkForWebUpdateSilently();
      if (hasNew) {
        setUpdateCheckStatus('Nieuwe versie beschikbaar.');
      }
    } finally {
      setCheckingUpdate(false);
    }
  };

  const refreshApiHealth = React.useCallback(async (forceRefresh = false) => {
    setLoadingHealth(true);
    try {
      const data = await fetchApiHealth(forceRefresh);
      if (data) setApiHealth(data);
    } finally {
      setLoadingHealth(false);
    }
  }, []);

  React.useEffect(() => {
    void refreshApiHealth(false);
    const timer = window.setInterval(() => {
      void refreshApiHealth(false);
    }, 20_000);
    return () => window.clearInterval(timer);
  }, [refreshApiHealth]);

  const summaryMap = useMemo(
    () => new Map(summaries.map((s) => [s.dateKey, s])),
    [summaries]
  );

  // Dedupe bundled clips when original raw clips exist in the same hour
  const rawAudioByHour = useMemo(() => {
    const byHour = new Map<string, AudioClipMeta[]>();
    for (const c of audioClipMeta) {
      const list = byHour.get(c.hourKey) || [];
      list.push(c);
      byHour.set(c.hourKey, list);
    }
    const result = new Map<string, AudioClipMeta[]>();
    for (const [hk, list] of byHour.entries()) {
      const nonBundled = list.filter((c) => !c.id.startsWith('bundle-'));
      const chosen = (nonBundled.length > 0 ? nonBundled : list).sort((a, b) =>
        a.startTimeIso.localeCompare(b.startTimeIso)
      );
      result.set(hk, chosen);
    }
    return result;
  }, [audioClipMeta]);

  const audioHours = useMemo(() => {
    return Array.from(rawAudioByHour.entries())
      .sort(([a], [b]) => b.localeCompare(a))
      .map(([hourKey, clips]) => ({
        hourKey,
        dateKey: hourKey.split('T')[0] || '',
        clipCount: clips.length,
        totalDurationSec: clips.reduce((acc, c) => acc + c.durationSec, 0),
        totalBytes: clips.reduce((acc, c) => acc + c.sizeBytes, 0),
      }));
  }, [rawAudioByHour]);

  const totalAudioBytes = useMemo(
    () => audioHours.reduce((acc, h) => acc + h.totalBytes, 0),
    [audioHours]
  );

  const audioBytesByHour = useMemo(() => {
    const map = new Map<string, number>();
    for (const h of audioHours) {
      map.set(h.hourKey, h.totalBytes);
    }
    return map;
  }, [audioHours]);

  const dayRows = useMemo(() => {
    return dateKeys.map((dk) => {
      const segs = segments.filter((s) => s.dateKey === dk);
      const spIds = new Set(segs.map((s) => s.speakerId));
      const totalSec = segs.reduce((acc, s) => acc + s.durationSec, 0);
      const wordCount = segs.reduce(
        (acc, s) => acc + s.text.trim().split(/\s+/).filter(Boolean).length,
        0
      );

      // Build hourly sub-rows in strictly chronological ascending order per day
      const hourMap = new Map<string, TranscriptSegment[]>();
      for (const s of segs) {
        const hk = getSegmentHourKey(s);
        const list = hourMap.get(hk) || [];
        list.push(s);
        hourMap.set(hk, list);
      }
      const hours = Array.from(hourMap.entries())
        .sort(([a], [b]) => a.localeCompare(b))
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

      {/* Import External Recordings (iPhone Dictafoon, Samsung Recorder, etc.) */}
      <section className="liquid-glass rounded-[28px] p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="flex items-start gap-3">
          <Upload className="w-5 h-5 text-[#007AFF] dark:text-[#0A84FF] shrink-0 mt-0.5" />
          <div>
            <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
              Importeer audio van andere recorders
            </h3>
            <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400 leading-relaxed">
              Voeg één of meerdere opnames toe (.m4a, .mp3, .wav, .ogg, .aac, .flac) zonder limiet op bestandsgrootte. Grote of lange audiobestanden worden automatisch opgedeeld in blokken van 4 minuten zodat sprekers scherp gescheiden blijven.
            </p>
          </div>
        </div>
        <div className="shrink-0">
          <input
            ref={importInputRef}
            type="file"
            multiple
            accept="audio/*,.m4a,.mp3,.wav,.ogg,.webm,.aac,.flac,.mp4"
            className="hidden"
            onChange={(e) => {
              const list = e.target.files ? Array.from(e.target.files) : [];
              if (list.length > 0) onImportAudioFiles(list);
              e.target.value = '';
            }}
          />
          <button
            type="button"
            onClick={() => importInputRef.current?.click()}
            className="min-h-[42px] inline-flex items-center gap-2 px-4 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] hover:brightness-105 text-white text-xs font-medium cursor-pointer whitespace-nowrap"
          >
            <Upload className="w-4 h-4" />
            <span>Kies audiobestand(en)</span>
          </button>
        </div>
      </section>

      {/* Free API Quotas & Remaining Requests */}
      <section className="liquid-glass rounded-[28px] p-5 space-y-3.5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-start gap-3">
            <Gauge className="w-5 h-5 text-[#007AFF] dark:text-[#0A84FF] shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                API-tegoed &amp; gratis limieten
              </h3>
              <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                Live opgehaald bij elke API (saldo, headers of huidig dagverbruik).
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={() => void refreshApiHealth(true)}
            disabled={loadingHealth}
            className="min-h-[34px] inline-flex items-center gap-1.5 px-3 rounded-xl border border-zinc-200 dark:border-zinc-700 text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer shrink-0 disabled:opacity-50"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loadingHealth ? 'animate-spin' : ''}`} />
            <span>Vernieuw</span>
          </button>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          {([
            { key: 'gemini', label: 'Gemini', quota: apiHealth?.quotas?.gemini },
            { key: 'deepgram', label: 'Deepgram', quota: apiHealth?.quotas?.deepgram },
            { key: 'groq', label: 'Groq', quota: apiHealth?.quotas?.groq },
          ] as Array<{
            key: string;
            label: string;
            quota?: ApiProviderQuotaDTO;
          }>).map(({ key, label, quota }) => {
            const limit = quota?.limit ?? null;
            const remaining = quota?.remaining ?? null;
            const configured = quota?.configured ?? false;
            const hasExactFraction = limit !== null && limit > 0 && remaining !== null;
            const pct = !configured
              ? 0
              : hasExactFraction
              ? Math.max(0, Math.min(100, Math.round((remaining / limit) * 100)))
              : quota?.exhausted
              ? 0
              : 100;
            const barColor = !configured
              ? 'bg-zinc-400/50'
              : quota?.exhausted || (remaining !== null && remaining <= 0)
              ? 'bg-red-500'
              : hasExactFraction && remaining < limit * 0.2
              ? 'bg-amber-500'
              : 'bg-emerald-500';
            const valueText = !apiHealth?.quotas
              ? '—'
              : quota?.displayValue || (!configured ? 'Niet ingesteld' : `${quota?.used ?? 0} gebruikt`);
            const noteText = !apiHealth?.quotas
              ? 'Live gegevens ophalen...'
              : quota?.statusNote || (!configured ? 'Sleutel niet ingesteld' : 'Actief');
            return (
              <div key={key} className="rounded-2xl liquid-glass-inset p-3.5 space-y-2">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs font-semibold text-zinc-900 dark:text-zinc-100">{label}</span>
                  <span className="font-mono text-xs font-semibold tabular-nums text-zinc-900 dark:text-zinc-100">
                    {valueText}
                  </span>
                </div>
                <div className="h-1.5 w-full rounded-full bg-zinc-200 dark:bg-zinc-800 overflow-hidden">
                  <div className={`h-full rounded-full transition-all ${barColor}`} style={{ width: `${pct}%` }} />
                </div>
                <div className="text-[11px] text-zinc-500 dark:text-zinc-400 leading-snug">
                  {noteText}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Stored Audio Summary & 1-Hour Raw Playback */}
      <section className="liquid-glass rounded-[28px] p-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-start gap-3">
            <Volume2 className="w-5 h-5 text-[#007AFF] dark:text-[#0A84FF] shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                Volledige onbewerkte opnames (audio-archief)
              </h3>
              <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400 tabular-nums">
                {audioHours.length > 0
                  ? `${audioHours.length} ${audioHours.length === 1 ? 'uurblok' : 'uurblokken'} · ${formatBytes(totalAudioBytes)} ongeknipte audio lokaal bewaard`
                  : 'Alle ongeknipte opnames worden hier in blokken van 1 uur verzameld en in je gekozen opslagmap (of op Android in Muziek/Daglog) bewaard.'}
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
                  className="min-h-[38px] inline-flex items-center gap-1.5 px-3 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 cursor-pointer"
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

        <div className="rounded-2xl liquid-glass-inset px-4 py-3 text-xs space-y-1">
          <div className="font-mono font-medium text-[#007AFF] dark:text-[#0A84FF] break-all">
            {audioArchiveDirName ? `${audioArchiveDirName}/${todayArchiveInfo.relativeDir}` : todayArchiveInfo.relativeDir}
          </div>
          <div className="font-mono text-[11px] text-zinc-500 dark:text-zinc-400">
            Bestandsnaam bv. {todayArchiveInfo.fileName} (Android-telefoon: Muziek/{todayArchiveInfo.relativeDir})
          </div>
        </div>

        {audioHours.length > 0 && (
          <div className="space-y-2">
            <div className="text-xs font-medium text-zinc-500 dark:text-zinc-400">
              Onbewerkte opnames per blok van 1 uur
            </div>
            <div className="divide-y divide-black/[0.06] dark:divide-white/[0.08] rounded-2xl liquid-glass-inset px-4 max-h-72 overflow-y-auto">
              {audioHours.map((hr) => {
                const isBusy = loadingHourAudioKey === hr.hourKey;
                return (
                  <div
                    key={hr.hourKey}
                    className="py-2.5 flex flex-col sm:flex-row sm:items-center justify-between gap-2"
                  >
                    <div className="text-xs">
                      <span className="font-medium text-zinc-800 dark:text-zinc-200 mr-2">
                        {formatDutchDate(hr.dateKey)}
                      </span>
                      <span className="font-mono tabular-nums font-semibold text-zinc-900 dark:text-zinc-100">
                        {formatHourRange(hr.hourKey)}
                      </span>
                      <span className="text-zinc-500 dark:text-zinc-400 tabular-nums ml-2">
                        {formatDuration(hr.totalDurationSec)} · {formatBytes(hr.totalBytes)}
                      </span>
                    </div>
                    <div className="flex items-center gap-1.5">
                      {onPlayHourAudio && (
                        <button
                          type="button"
                          onClick={() => onPlayHourAudio(hr.hourKey)}
                          disabled={isBusy}
                          className="min-h-[34px] inline-flex items-center gap-1.5 px-3 rounded-lg bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 cursor-pointer disabled:opacity-60"
                        >
                          {isBusy ? (
                            <Loader2 className="w-3.5 h-3.5 animate-spin" />
                          ) : (
                            <Play className="w-3.5 h-3.5 fill-current" />
                          )}
                          <span>{isBusy ? 'Samenvoegen...' : 'Beluister 1u-blok'}</span>
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => onDownloadHourAudio(hr.hourKey)}
                        className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-zinc-200 dark:border-zinc-700 bg-white dark:bg-zinc-900 text-xs font-medium text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                      >
                        <Download className="w-3 h-3" />
                        <span>Download</span>
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </section>

      {/* Live auto-append file option */}
      {canAutoSave && (
        <section className="liquid-glass rounded-[28px] p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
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
        <section className="liquid-glass rounded-[28px] p-5 space-y-3">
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
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              {confirmQueueClear ? (
                <>
                  <button
                    type="button"
                    onClick={() => {
                      onClearQueue();
                      setConfirmQueueClear(false);
                    }}
                    className="min-h-[40px] px-3 rounded-xl bg-red-600 text-white text-xs font-medium cursor-pointer"
                  >
                    Ja, wis wachtrij
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmQueueClear(false)}
                    className="min-h-[40px] px-3 rounded-xl bg-zinc-200 dark:bg-zinc-800 text-zinc-800 dark:text-zinc-200 text-xs font-medium cursor-pointer"
                  >
                    Annuleer
                  </button>
                </>
              ) : (
                <>
                  <button
                    type="button"
                    onClick={onRetryQueue}
                    className={`min-h-[40px] inline-flex items-center gap-1.5 px-3 rounded-xl text-xs font-medium cursor-pointer shrink-0 ${
                      pendingErrors.length > 0
                        ? 'bg-[#007AFF] dark:bg-[#0A84FF] hover:brightness-105 text-white'
                        : 'bg-[#1D1D1F] dark:bg-[#F5F5F7] text-white dark:text-[#1D1D1F]'
                    }`}
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                    <span>
                      {pendingErrors.length > 0 ? 'Mislukte opnieuw proberen' : 'Verwerk nu'}
                    </span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmQueueClear(true)}
                    className="min-h-[40px] px-3 rounded-xl border border-zinc-200 dark:border-zinc-700 text-xs font-medium text-zinc-600 dark:text-zinc-300 hover:text-red-600 cursor-pointer"
                  >
                    Wis wachtrij
                  </button>
                </>
              )}
            </div>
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
      <section className="liquid-glass rounded-[28px] overflow-hidden">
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
                      <div className="divide-y divide-black/[0.06] dark:divide-white/[0.08] rounded-2xl liquid-glass-inset px-4">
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
                              {hr.audioBytes > 0 && onPlayHourAudio && (
                                <button
                                  type="button"
                                  onClick={() => onPlayHourAudio(hr.hourKey)}
                                  disabled={loadingHourAudioKey === hr.hourKey}
                                  className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 cursor-pointer disabled:opacity-60"
                                >
                                  {loadingHourAudioKey === hr.hourKey ? (
                                    <Loader2 className="w-3 h-3 animate-spin" />
                                  ) : (
                                    <Play className="w-3 h-3 fill-current" />
                                  )}
                                  <span>{loadingHourAudioKey === hr.hourKey ? 'Laden...' : 'Heel uur'}</span>
                                </button>
                              )}
                              {hr.audioBytes > 0 && (
                                <button
                                  type="button"
                                  onClick={() => onDownloadHourAudio(hr.hourKey)}
                                  className="min-h-[34px] inline-flex items-center gap-1 px-2.5 rounded-lg border border-[#007AFF]/35 dark:border-[#0A84FF]/40 bg-[#007AFF]/10 dark:bg-[#0A84FF]/15 text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:bg-[#007AFF]/20 dark:hover:bg-[#0A84FF]/25 cursor-pointer"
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
      <section className="liquid-glass rounded-[28px] p-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-start gap-3">
            <Lock className="w-5 h-5 text-[#007AFF] dark:text-[#0A84FF] shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                App vergrendelen met code
              </h3>
              <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                {pinEnabled
                  ? 'Beveiligd met pincode (6 cijfers). Dwangcode 123456 opent een niet-opnemende pagina terwijl een lopende opname stiekem doorgaat.'
                  : 'Stel een toegangscode van 6 cijfers in. Dwangcode 123456 opent een onschuldige stand-by pagina.'}
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            {pinEnabled ? (
              <>
                <button
                  type="button"
                  onClick={onLockNow}
                  className="min-h-[38px] px-3 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 cursor-pointer"
                >
                  Vergrendel nu
                </button>
                <button
                  type="button"
                  onClick={onChangePin}
                  className="min-h-[38px] px-3 rounded-xl border border-black/[0.08] dark:border-white/[0.12] text-xs font-medium text-[#1D1D1F] dark:text-white hover:bg-black/[0.05] dark:hover:bg-white/[0.1] cursor-pointer"
                >
                  Wijzig code
                </button>
                <button
                  type="button"
                  onClick={onRemovePin}
                  className="min-h-[38px] px-3 rounded-xl text-xs font-medium text-black/55 dark:text-white/55 hover:text-[#FF3B30] cursor-pointer"
                >
                  Verwijder
                </button>
              </>
            ) : (
              <button
                type="button"
                onClick={onSetupPin}
                className="min-h-[40px] px-4 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] text-white text-xs font-medium hover:brightness-105 cursor-pointer"
              >
                Stel pincode in (6 cijfers)
              </button>
            )}
          </div>
        </div>

        {pinEnabled && biometricSupported && (
          <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800 flex items-center justify-between gap-4">
            <div className="flex items-start gap-2.5">
              <Fingerprint className="w-4 h-4 text-[#007AFF] dark:text-[#0A84FF] shrink-0 mt-0.5" />
              <div>
                <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                  Vingerafdruk als alternatief
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Ontgrendel met je vingerafdruk of gezichtsherkenning in plaats van je pincode.
                </div>
              </div>
            </div>
            <button
              type="button"
              onClick={onToggleBiometric}
              className={`min-h-[36px] px-3 rounded-2xl text-xs font-medium shrink-0 cursor-pointer transition-colors ${
                biometricEnabled
                  ? 'border border-black/[0.08] dark:border-white/[0.12] text-[#1D1D1F] dark:text-white hover:bg-black/[0.05] dark:hover:bg-white/[0.1]'
                  : 'bg-[#007AFF] dark:bg-[#0A84FF] text-white hover:brightness-105'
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
                Vraagt direct opnieuw om je code zodra je Mike Drop weer opent.
              </div>
            </div>
            <input
              type="checkbox"
              checked={autoLockEnabled}
              onChange={(e) => onToggleAutoLock(e.target.checked)}
              className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
            />
          </label>
        )}
      </section>

      {/* Android PWA Install & Background Guidance */}
      <section className="liquid-glass rounded-[28px] p-5 space-y-3">
        <div className="flex items-start justify-between gap-4">
          <div className="flex items-start gap-3">
            <Smartphone className="w-5 h-5 text-zinc-700 dark:text-zinc-300 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                Gebruik op Android
              </h3>
              <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400 leading-relaxed">
                Installeer Mike Drop via Chrome op je startscherm. Transcripties en audiofragmenten worden lokaal op je telefoon opgeslagen zodat je elk gesprek later kunt terugzoeken en beluisteren.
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

      {/* Privacy & Data Protection Card */}
      <section className="liquid-glass rounded-[28px] p-5 space-y-2.5">
        <div className="flex items-start gap-3">
          <ShieldCheck className="w-5 h-5 text-emerald-500 shrink-0 mt-0.5" />
          <div>
            <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
              Privacy &amp; bescherming van opnames
            </h3>
            <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400 leading-relaxed">
              Je audio en transcripties blijven lokaal op je apparaat en worden niet op onze server bewaard of gecachet.
            </p>
          </div>
        </div>
        <div className="pt-2 border-t border-zinc-100 dark:border-zinc-800 text-xs text-zinc-600 dark:text-zinc-400 leading-relaxed space-y-1">
          <p>• Serververzoeken sturen <code className="font-mono text-[11px] bg-zinc-100 dark:bg-zinc-800 px-1 py-0.5 rounded">store: false</code> en <code className="font-mono text-[11px] bg-zinc-100 dark:bg-zinc-800 px-1 py-0.5 rounded">no-store</code> headers mee en loggen geen audio of tekst.</p>
          <p>• Automatische cloud-back-up staat op Android uit (<code className="font-mono text-[11px] bg-zinc-100 dark:bg-zinc-800 px-1 py-0.5 rounded">allowBackup=&quot;false&quot;</code>).</p>
          <p>• Gebruik bij voorkeur een betaalde Gemini API-sleutel: daarbij worden API-gegevens volgens de Google-voorwaarden niet gebruikt voor AI-training.</p>
        </div>
      </section>

      {/* App Version & Automatic Updates */}
      <section className="liquid-glass rounded-[28px] p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h3 className="text-sm font-semibold text-zinc-900 dark:text-zinc-100">
            Mike Drop versie {__APP_VERSION__}
          </h3>
          {updateCheckStatus && (
            <p className="mt-1.5 text-xs text-emerald-600 dark:text-emerald-400">
              {updateCheckStatus}
            </p>
          )}
        </div>
        <button
          type="button"
          onClick={() => void handleCheckWebUpdate()}
          disabled={checkingUpdate}
          className={`min-h-[38px] inline-flex items-center gap-1.5 px-3.5 rounded-xl text-xs font-semibold cursor-pointer shrink-0 disabled:opacity-50 transition ${
            webUpdateAvailable
              ? 'bg-[#30D158] text-white hover:brightness-110'
              : 'border border-zinc-200 dark:border-zinc-700 text-zinc-700 dark:text-zinc-200 hover:bg-zinc-100 dark:hover:bg-zinc-800'
          }`}
        >
          <RefreshCw className={`w-3.5 h-3.5 ${checkingUpdate ? 'animate-spin' : ''}`} />
          <span>
            {checkingUpdate ? 'Controleren...' : webUpdateAvailable ? 'Updaten' : 'Up to date'}
          </span>
        </button>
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
