import React, { useRef, useState } from 'react';
import {
  Mic,
  Square,
  Pause,
  Play,
  Upload,
  FastForward,
  SlidersHorizontal,
  FileText,
  ChevronDown,
  ChevronUp,
  SunMedium,
  AlertCircle,
  Clock,
  Headphones,
  RefreshCw,
  FolderDown,
  Smartphone,
} from 'lucide-react';
import type { RecorderSettings, SpeakerProfile } from '../types';
import type { AudioInputOption, LiveSpeakerState } from '../hooks/useContinuousRecorder';
import { formatDuration, formatTimer } from '../lib/storage';
import { supportsFileSystemAccess } from '../lib/export';

interface RecordViewProps {
  status: 'idle' | 'recording' | 'paused';
  sessionSeconds: number;
  chunkSeconds: number;
  secondsToNextHour: number;
  bars: number[];
  estimatedDb: number;
  peakDb: number;
  liveSpeaker: LiveSpeakerState | null;
  knownSpeakers: SpeakerProfile[];
  wakeLockActive: boolean;
  skippedSilentChunks: number;
  todaySeconds: number;
  todayLineCount: number;
  todaySpeakerCount: number;
  queueCount: number;
  processingCount: number;
  errorCount: number;
  isOnline: boolean;
  settings: RecorderSettings;
  autoSaveFileName: string | null;
  availableMics: AudioInputOption[];
  activeMicLabel: string;
  activeMicIsHeadset: boolean;
  activeLocationLabel?: string;
  onRefreshMics: () => void;
  lastNotice: string | null;
  errorMessage: string | null;
  onStart: () => void;
  onPause: () => void;
  onResume: () => void;
  onStop: () => void;
  onFlushNow: () => void;
  onUploadFile: (file: File) => void;
  onUploadFiles?: (files: File[]) => void;
  onUpdateSettings: (patch: Partial<RecorderSettings>) => void;
  onPickAutoSaveFile: () => void;
  onClearAutoSaveFile: () => void;
  onRetryQueue: () => void;
  onDismissError: () => void;
  onOpenFiles: () => void;
}

export const RecordView: React.FC<RecordViewProps> = ({
  status,
  sessionSeconds,
  chunkSeconds,
  secondsToNextHour,
  bars,
  estimatedDb,
  peakDb,
  liveSpeaker,
  knownSpeakers,
  wakeLockActive,
  skippedSilentChunks,
  todaySeconds,
  todayLineCount,
  todaySpeakerCount,
  queueCount,
  processingCount,
  errorCount,
  isOnline,
  settings,
  autoSaveFileName,
  availableMics,
  activeMicLabel,
  activeMicIsHeadset,
  activeLocationLabel,
  onRefreshMics,
  lastNotice,
  errorMessage,
  onStart,
  onPause,
  onResume,
  onStop,
  onFlushNow,
  onUploadFile,
  onUploadFiles,
  onUpdateSettings,
  onPickAutoSaveFile,
  onClearAutoSaveFile,
  onRetryQueue,
  onDismissError,
  onOpenFiles,
}) => {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [showSettings, setShowSettings] = useState(false);

  const isActive = status === 'recording';
  const isPaused = status === 'paused';
  const chunkPct = Math.min(100, (chunkSeconds / settings.chunkDurationSec) * 100);
  const canAutoSave = supportsFileSystemAccess();

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const selected = e.target.files ? Array.from(e.target.files) : [];
    if (selected.length > 0) {
      if (onUploadFiles) {
        onUploadFiles(selected);
      } else {
        onUploadFile(selected[0]);
      }
    }
    e.target.value = '';
  };

  return (
    <div className="space-y-5">
      {errorMessage && (
        <div
          role="alert"
          className="flex items-start justify-between gap-3 rounded-2xl bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-900/60 p-4 text-sm text-red-800 dark:text-red-200"
        >
          <div className="flex items-start gap-2.5">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{errorMessage}</span>
          </div>
          <button
            type="button"
            onClick={onDismissError}
            className="text-xs font-medium underline shrink-0 cursor-pointer"
          >
            Sluit
          </button>
        </div>
      )}

      {/* Primary Recorder Deck */}
      <section className="liquid-glass rounded-[28px] p-6 sm:p-7">
        <div className="flex items-center justify-between gap-3">
          <div className="text-xs font-medium text-zinc-500 dark:text-zinc-400">
            {isActive
              ? 'Opname actief'
              : isPaused
              ? 'Opname gepauzeerd'
              : 'Klaar om op te nemen'}
            {!isOnline && (
              <>
                <span aria-hidden="true"> · </span>
                <span className="text-amber-700 dark:text-amber-400">Offline (opslaan in wachtrij)</span>
              </>
            )}
          </div>
          {wakeLockActive && isActive && (
            <span className="inline-flex items-center gap-1.5 text-xs text-zinc-500 dark:text-zinc-400">
              <SunMedium className="w-3.5 h-3.5" />
              Scherm wakker
            </span>
          )}
        </div>

        {/* Big Timer */}
        <div className="mt-5 text-center">
          <div className="font-mono tabular-nums text-5xl sm:text-6xl font-medium tracking-tight text-zinc-900 dark:text-zinc-50">
            {formatTimer(sessionSeconds)}
          </div>
          <p className="mt-2 text-xs text-zinc-500 dark:text-zinc-400">
            {status === 'idle'
              ? `${settings.autoSplitOnHour ? 'Automatische uurindeling · ' : ''}Blokken van ${settings.chunkDurationSec >= 60 ? `${settings.chunkDurationSec / 60} min` : `${settings.chunkDurationSec}s`} · ${settings.diarize ? 'Sprekerherkenning aan' : 'Snelle transcriptie'}`
              : `Volgend blok over ${formatDuration(Math.max(0, settings.chunkDurationSec - chunkSeconds))}${settings.autoSplitOnHour ? ` · Uurwissel over ${formatDuration(secondsToNextHour)}` : ''}${skippedSilentChunks > 0 ? ` · ${skippedSilentChunks} stille ${skippedSilentChunks === 1 ? 'pauze' : 'pauzes'} overgeslagen` : ''}`}
          </p>
          <div className="mt-2.5 flex items-center justify-center gap-1.5 text-[11px] font-medium text-zinc-600 dark:text-zinc-300">
            {activeMicIsHeadset ? (
              <Headphones className="w-3.5 h-3.5 text-emerald-500 shrink-0" />
            ) : (
              <Mic className="w-3.5 h-3.5 text-zinc-400 shrink-0" />
            )}
            <span className="truncate max-w-[260px]">
              {activeMicIsHeadset ? 'Oortjes / headset: ' : 'Microfoon: '}
              {activeMicLabel}
            </span>
          </div>
        </div>

        {/* Live Waveform + Geluidsniveau */}
        {(() => {
          const avgLevel =
            isActive && bars.length > 0
              ? bars.reduce((sum, v) => sum + v, 0) / bars.length
              : 0;
          const peakLevel = isActive && bars.length > 0 ? Math.max(...bars) : 0;
          const displayLevel = Math.min(1, peakLevel * 0.65 + avgLevel * 0.35);
          const loudness = !isActive
            ? { label: isPaused ? 'Gepauzeerd' : 'Geen microfoon actief', color: 'text-zinc-500 dark:text-zinc-400', dot: 'bg-zinc-400 dark:bg-zinc-600' }
            : displayLevel < 0.14
            ? { label: 'Stil', color: 'text-zinc-500 dark:text-zinc-400', dot: 'bg-zinc-500' }
            : displayLevel < 0.38
            ? { label: 'Zacht geluid', color: 'text-[#007AFF] dark:text-[#0A84FF]', dot: 'bg-[#007AFF]/70 dark:bg-[#0A84FF]/70' }
            : displayLevel < 0.72
            ? { label: 'Normaal geluid', color: 'text-[#007AFF] dark:text-[#0A84FF]', dot: 'bg-[#007AFF] dark:bg-[#0A84FF]' }
            : { label: 'Hard geluid', color: 'text-[#FF3B30]', dot: 'bg-[#FF3B30]' };

          return (
            <div className="mt-6">
              <div
                className="h-16 flex items-center justify-center gap-[3px] px-2"
                aria-hidden="true"
              >
                {bars.map((value, idx) => {
                  const barColor = !isActive
                    ? 'bg-black/[0.12] dark:bg-white/[0.16]'
                    : value < 0.16
                    ? 'bg-black/[0.22] dark:bg-white/[0.26]'
                    : value < 0.4
                    ? 'bg-[#007AFF]/65 dark:bg-[#0A84FF]/65'
                    : value < 0.72
                    ? 'bg-[#007AFF] dark:bg-[#0A84FF]'
                    : 'bg-[#FF3B30]';
                  return (
                    <div
                      key={idx}
                      className={`w-1.5 rounded-full transition-transform duration-75 ${barColor}`}
                      style={{
                        height: '100%',
                        transform: `scaleY(${isActive ? Math.max(0.1, value) : 0.1})`,
                      }}
                    />
                  );
                })}
              </div>

              <div className="mt-2.5 flex items-center justify-between gap-3 px-1">
                <span className={`inline-flex items-center gap-1.5 text-xs font-medium ${loudness.color}`}>
                  <span className={`w-2 h-2 rounded-full ${loudness.dot}`} />
                  {loudness.label}
                </span>
                <div className="flex items-center gap-2 text-[11px] text-zinc-500 dark:text-zinc-400 tabular-nums">
                  <span className="font-mono font-medium text-zinc-900 dark:text-zinc-100">
                    {isActive ? `~${estimatedDb} dB` : '-- dB'}
                  </span>
                  {peakDb > 0 && (
                    <span className="font-mono text-zinc-500 dark:text-zinc-400">
                      (piek ~{peakDb})
                    </span>
                  )}
                  <div className="w-20 h-1.5 rounded-full bg-black/[0.1] dark:bg-white/[0.14] overflow-hidden">
                    <div
                      className={`h-full transition-all duration-100 ${
                        displayLevel < 0.38
                          ? 'bg-[#007AFF]/70 dark:bg-[#0A84FF]/70'
                          : displayLevel < 0.72
                          ? 'bg-[#007AFF] dark:bg-[#0A84FF]'
                          : 'bg-[#FF3B30]'
                      }`}
                      style={{ width: `${Math.round(displayLevel * 100)}%` }}
                    />
                  </div>
                </div>
              </div>

              {isActive && (
                <div className="mt-3 rounded-2xl liquid-glass-inset px-3.5 py-2.5 flex items-center justify-between gap-2 text-xs">
                  {knownSpeakers.length === 0 ? (
                    <span className="text-zinc-500 dark:text-zinc-400">
                      Live sprekerherkenning start zodra er sprekers in je lijst staan.
                    </span>
                  ) : liveSpeaker ? (
                    (() => {
                      const normLabel = liveSpeaker.speakerLabel.trim().toLowerCase();
                      const matched = knownSpeakers.find(
                        (s) =>
                          s.id === liveSpeaker.speakerId ||
                          (normLabel && s.name.trim().toLowerCase() === normLabel)
                      );
                      const isUnknown = liveSpeaker.speakerId === 'unknown' && !matched;
                      const dotColor = matched?.color || (isUnknown ? '#FF9F0A' : '#007AFF');
                      return (
                        <>
                          <span className="inline-flex items-center gap-2 text-zinc-700 dark:text-zinc-200 min-w-0">
                            {matched?.avatarDataUrl ? (
                              <img
                                src={matched.avatarDataUrl}
                                alt={liveSpeaker.speakerLabel}
                                className="w-5 h-5 rounded-full object-cover shrink-0 border"
                                style={{ borderColor: matched.color }}
                              />
                            ) : (
                              <span
                                className="w-2.5 h-2.5 rounded-full shrink-0 animate-pulse"
                                style={{ backgroundColor: dotColor }}
                              />
                            )}
                            <span className="truncate">
                              Aan het woord:{' '}
                              <strong className="font-semibold text-zinc-900 dark:text-zinc-50">
                                {matched?.name || liveSpeaker.speakerLabel}
                              </strong>
                            </span>
                          </span>
                          <span className="text-[11px] text-zinc-500 dark:text-zinc-400 shrink-0 tabular-nums">
                            {isUnknown ? 'Andere stem' : `Live · ${liveSpeaker.confidence}`}
                          </span>
                        </>
                      );
                    })()
                  ) : (
                    <span className="inline-flex items-center gap-2 text-zinc-500 dark:text-zinc-400">
                      <span className="w-2 h-2 rounded-full bg-zinc-400/70 dark:bg-zinc-500 animate-pulse shrink-0" />
                      <span>Luisteren naar bekende sprekers (wisselt live)…</span>
                    </span>
                  )}
                </div>
              )}
            </div>
          );
        })()}

        {/* Chunk Progress Hairline */}
        <div className="mt-3 h-1 w-full rounded-full bg-black/[0.08] dark:bg-white/[0.12] overflow-hidden">
          <div
            className="h-full bg-[#007AFF] dark:bg-[#0A84FF] transition-all duration-300"
            style={{ width: `${status === 'idle' ? 0 : chunkPct}%` }}
          />
        </div>

        {/* Tactile Primary Controls */}
        <div className="mt-7 flex items-center justify-center gap-4">
          {status === 'idle' ? (
            <button
              type="button"
              onClick={onStart}
              className="group relative flex items-center justify-center w-20 h-20 rounded-full bg-[#FF3B30] hover:brightness-105 active:scale-95 text-white shadow-[0_12px_30px_-6px_rgba(255,59,48,0.55)] transition-all cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-[#FF3B30]"
              aria-label="Start opname"
            >
              <Mic className="w-8 h-8" />
            </button>
          ) : (
            <>
              <button
                type="button"
                onClick={isActive ? onPause : onResume}
                className="flex items-center justify-center w-14 h-14 rounded-full bg-black/[0.06] hover:bg-black/[0.1] dark:bg-white/[0.1] dark:hover:bg-white/[0.16] text-[#1D1D1F] dark:text-white active:scale-95 transition-all cursor-pointer"
                aria-label={isActive ? 'Pauzeer opname' : 'Hervat opname'}
              >
                {isActive ? <Pause className="w-6 h-6" /> : <Play className="w-6 h-6 ml-0.5" />}
              </button>

              <button
                type="button"
                onClick={onStop}
                className="flex items-center justify-center w-20 h-20 rounded-full bg-[#FF3B30] hover:brightness-105 text-white shadow-[0_12px_30px_-6px_rgba(255,59,48,0.55)] active:scale-95 transition-all cursor-pointer"
                aria-label="Stop opname"
              >
                <Square className="w-7 h-7 fill-current" />
              </button>

              <button
                type="button"
                onClick={onFlushNow}
                disabled={!isActive}
                title="Schrijf huidig blok direct uit"
                className="flex items-center justify-center w-14 h-14 rounded-full bg-black/[0.06] hover:bg-black/[0.1] dark:bg-white/[0.1] dark:hover:bg-white/[0.16] text-[#1D1D1F] dark:text-white disabled:opacity-40 active:scale-95 transition-all cursor-pointer"
                aria-label="Schrijf blok nu uit"
              >
                <FastForward className="w-5 h-5" />
              </button>
            </>
          )}
        </div>

        <p className="mt-4 text-center text-xs font-medium text-zinc-500 dark:text-zinc-400">
          {status === 'idle'
            ? 'Tik om de hele dag op te nemen en per uur te groeperen'
            : isActive
            ? 'Tik op stop om op te slaan · Tik rechts om direct uit te schrijven'
            : 'Gepauzeerd — tik op afspelen om verder te gaan'}
        </p>

        {/* Quiet Inline Summary Metrics */}
        <div className="mt-6 pt-5 border-t border-zinc-100 dark:border-zinc-800 grid grid-cols-3 gap-3 text-center">
          <div>
            <div className="font-mono tabular-nums text-lg font-medium text-zinc-900 dark:text-zinc-100">
              {formatDuration(todaySeconds)}
            </div>
            <div className="text-[12px] text-zinc-500 dark:text-zinc-400">Vandaag</div>
          </div>
          <div>
            <div className="font-mono tabular-nums text-lg font-medium text-zinc-900 dark:text-zinc-100">
              {todayLineCount}
            </div>
            <div className="text-[12px] text-zinc-500 dark:text-zinc-400">Regels</div>
          </div>
          <div>
            <div className="font-mono tabular-nums text-lg font-medium text-zinc-900 dark:text-zinc-100">
              {todaySpeakerCount}
            </div>
            <div className="text-[12px] text-zinc-500 dark:text-zinc-400">Sprekers</div>
          </div>
        </div>

        {(processingCount > 0 || queueCount > 0 || errorCount > 0 || lastNotice) && (
          <div className="mt-4 pt-3 border-t border-zinc-100 dark:border-zinc-800 text-xs text-zinc-600 dark:text-zinc-300 flex flex-wrap items-center justify-center gap-x-2.5 gap-y-2">
            {processingCount > 0 && <span>Bezig met uitschrijven ({processingCount})</span>}
            {queueCount > processingCount && <span>Wachtrij: {queueCount - processingCount}</span>}
            {errorCount > 0 && (
              <>
                <span className="text-red-700 dark:text-red-400">Mislukt: {errorCount}</span>
                <button
                  type="button"
                  onClick={onRetryQueue}
                  className="px-2.5 py-1 rounded-xl bg-[#007AFF] dark:bg-[#0A84FF] hover:brightness-105 text-white text-[11px] font-medium cursor-pointer transition"
                >
                  Mislukte opnieuw proberen
                </button>
              </>
            )}
            {processingCount === 0 && lastNotice && <span>{lastNotice}</span>}
          </div>
        )}
      </section>

      {/* Upload Audio + Settings Trigger Row */}
      <div className="grid grid-cols-2 gap-3">
        <button
          type="button"
          onClick={() => fileInputRef.current?.click()}
          className="liquid-glass min-h-[48px] flex items-center justify-center gap-2 rounded-2xl px-4 py-3 text-sm font-medium text-[#1D1D1F] dark:text-[#F5F5F7] hover:brightness-95 dark:hover:brightness-110 transition cursor-pointer whitespace-nowrap"
        >
          <Upload className="w-4 h-4 shrink-0" />
          <span className="truncate">Upload audio</span>
        </button>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          accept="audio/*,.m4a,.mp3,.wav,.ogg,.webm,.aac,.flac,.mp4"
          className="hidden"
          onChange={handleFileChange}
        />

        <button
          type="button"
          onClick={() => setShowSettings((prev) => !prev)}
          className="liquid-glass min-h-[48px] flex items-center justify-center gap-2 rounded-2xl px-4 py-3 text-sm font-medium text-[#1D1D1F] dark:text-[#F5F5F7] hover:brightness-95 dark:hover:brightness-110 transition cursor-pointer whitespace-nowrap"
        >
          <SlidersHorizontal className="w-4 h-4 shrink-0" />
          <span>Instellingen</span>
          {showSettings ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
        </button>
      </div>

      {/* Collapsible Recording Settings */}
      {showSettings && (
        <section className="liquid-glass rounded-[28px] p-5 sm:p-6 space-y-5">
          <button
            type="button"
            onClick={() => {
              setShowSettings(false);
              onOpenFiles();
            }}
            className="w-full min-h-[44px] flex items-center justify-center gap-2 rounded-2xl bg-[#007AFF] dark:bg-[#0A84FF] px-4 py-2.5 text-sm font-semibold text-white hover:brightness-110 transition cursor-pointer"
          >
            <FolderDown className="w-4 h-4 shrink-0" />
            <span>Bestanden, back-up &amp; instellingen</span>
          </button>

          <div>
            <div className="flex items-center gap-1.5 text-sm font-medium text-zinc-900 dark:text-zinc-100">
              <Clock className="w-4 h-4 text-zinc-500" />
              <span>Bloklengte per transcriptie</span>
            </div>
            <p className="text-xs text-zinc-500 dark:text-zinc-400 mt-0.5">
              Vast ingesteld op 15 minuten om je API-limiet te sparen. Bij automatische uurindeling worden alle blokken van hetzelfde uur samengevoegd tot één uurbestand.
            </p>
            <div className="mt-3 flex items-center gap-2 px-3 py-2.5 rounded-xl bg-zinc-100 dark:bg-zinc-800 text-xs font-medium text-zinc-700 dark:text-zinc-200">
              <span className="font-mono text-[#007AFF] dark:text-[#0A84FF]">15 min</span>
              <span className="text-zinc-500 dark:text-zinc-400">· vast vergrendeld</span>
            </div>
          </div>

          <div>
            <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">Taal</div>
            <div className="mt-2.5 grid grid-cols-3 gap-1 p-1 bg-zinc-100 dark:bg-zinc-800 rounded-xl">
              {(
                [
                  { id: 'nl', label: 'Nederlands' },
                  { id: 'en', label: 'Engels' },
                  { id: 'auto', label: 'Automatisch' },
                ] as const
              ).map((lang) => (
                <button
                  key={lang.id}
                  type="button"
                  onClick={() => onUpdateSettings({ languageHint: lang.id })}
                  className={`min-h-[40px] rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                    settings.languageHint === lang.id
                      ? 'bg-white dark:bg-zinc-950 text-zinc-900 dark:text-zinc-100 shadow-xs'
                      : 'text-zinc-600 dark:text-zinc-400 hover:text-zinc-900 dark:hover:text-zinc-200'
                  }`}
                >
                  {lang.label}
                </button>
              ))}
            </div>
          </div>

          <div className="space-y-2.5 pt-2 border-t border-zinc-100 dark:border-zinc-800">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 text-sm font-medium text-zinc-900 dark:text-zinc-100">
                <Headphones className="w-4 h-4 text-emerald-500" />
                <span>Microfoon &amp; oortjes</span>
              </div>
              <button
                type="button"
                onClick={onRefreshMics}
                className="inline-flex items-center gap-1 text-[11px] font-medium text-zinc-500 hover:text-zinc-900 dark:hover:text-zinc-100 cursor-pointer"
              >
                <RefreshCw className="w-3 h-3" />
                Ververs
              </button>
            </div>
            <p className="text-xs text-zinc-500 dark:text-zinc-400">
              Auto kiest de beste mic. Combi (experimenteel) probeert telefoon + headset tegelijk te mixen en valt automatisch terug op 1 mic als het toestel dit blokkeert.
            </p>
            <div className="grid grid-cols-4 gap-1.5 p-1 bg-zinc-100 dark:bg-zinc-800 rounded-xl">
              {(
                [
                  { id: 'auto', title: 'Auto' },
                  { id: 'headset', title: 'Oortjes' },
                  { id: 'device', title: 'Telefoon' },
                  { id: 'dual', title: 'Combi (telefoon + headset)' },
                ] as const
              ).map((opt) => (
                <button
                  key={opt.id}
                  type="button"
                  aria-label={opt.title}
                  title={opt.title}
                  onClick={() => onUpdateSettings({ micMode: opt.id })}
                  className={`h-10 w-full flex items-center justify-center rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                    settings.micMode === opt.id
                      ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white shadow-xs'
                      : 'text-zinc-600 dark:text-zinc-400 hover:text-zinc-900 dark:hover:text-zinc-200'
                  }`}
                >
                  {opt.id === 'auto' && <span>Auto</span>}
                  {opt.id === 'headset' && <Headphones className="w-4 h-4" />}
                  {opt.id === 'device' && <Smartphone className="w-4 h-4" />}
                  {opt.id === 'dual' && <span>Combi</span>}
                </button>
              ))}
            </div>
            {settings.micMode === 'device' && availableMics.length > 0 && (
              <select
                value={settings.preferredMicId}
                onChange={(e) => onUpdateSettings({ preferredMicId: e.target.value })}
                className="w-full min-h-[42px] rounded-xl border border-zinc-200 dark:border-zinc-700 bg-zinc-50 dark:bg-zinc-950 px-3 text-xs text-zinc-900 dark:text-zinc-100"
              >
                <option value="">Standaard (beste kwaliteit)</option>
                {availableMics.map((mic) => (
                  <option key={mic.deviceId} value={mic.deviceId}>
                    {mic.isHeadset ? '🎧 ' : '🎤 '}
                    {mic.label}
                  </option>
                ))}
              </select>
            )}
          </div>

          <div className="space-y-3 pt-2 border-t border-zinc-100 dark:border-zinc-800">
            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Automatisch opsplitsen op het hele uur
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Sluit elk uur (bv. 14:00 – 15:00) exact af en start een nieuw blok.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.autoSplitOnHour}
                onChange={(e) => onUpdateSettings({ autoSplitOnHour: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Auto-export bestand per uur (.txt)
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Downloadt automatisch het transcriptbestand zodra een uur is afgerond.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.autoExportPerHour}
                onChange={(e) => onUpdateSettings({ autoExportPerHour: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Audiofragmenten bewaren
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Slaat audio lokaal op zodat je elk zoekresultaat kunt terugluisteren.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.keepAudioClips}
                onChange={(e) => onUpdateSettings({ keepAudioClips: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Sprekerherkenning
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Onderscheidt automatisch verschillende personen op stem.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.diarize}
                onChange={(e) => onUpdateSettings({ diarize: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Stilte overslaan
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Slaat lege periodes over zonder audio op te sturen.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.skipSilence}
                onChange={(e) => onUpdateSettings({ skipSilence: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-4 min-h-[44px] cursor-pointer">
              <div>
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Scherm wakker houden
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400">
                  Voorkomt dat Android de browser pauzeert tijdens opname.
                </div>
              </div>
              <input
                type="checkbox"
                checked={settings.keepScreenAwake}
                onChange={(e) => onUpdateSettings({ keepScreenAwake: e.target.checked })}
                className="w-5 h-5 accent-[#007AFF] dark:accent-[#0A84FF] cursor-pointer shrink-0"
              />
            </label>
          </div>

          {canAutoSave && (
            <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <div className="text-sm font-medium text-zinc-900 dark:text-zinc-100">
                  Live wegschrijven naar bestand
                </div>
                <div className="text-xs text-zinc-500 dark:text-zinc-400 truncate">
                  {autoSaveFileName
                    ? `Gekoppeld aan ${autoSaveFileName}`
                    : 'Koppel een .txt-bestand om elke zin direct aan te vullen.'}
                </div>
              </div>
              {autoSaveFileName ? (
                <button
                  type="button"
                  onClick={onClearAutoSaveFile}
                  className="min-h-[40px] px-3 text-xs font-medium rounded-xl bg-zinc-100 dark:bg-zinc-800 text-zinc-700 dark:text-zinc-200 hover:bg-zinc-200 dark:hover:bg-zinc-700 cursor-pointer shrink-0"
                >
                  Ontkoppel
                </button>
              ) : (
                <button
                  type="button"
                  onClick={onPickAutoSaveFile}
                  className="min-h-[40px] inline-flex items-center gap-1.5 px-3 text-xs font-medium rounded-xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 hover:bg-zinc-800 dark:hover:bg-zinc-200 cursor-pointer shrink-0"
                >
                  <FileText className="w-3.5 h-3.5" />
                  Kies bestand
                </button>
              )}
            </div>
          )}
        </section>
      )}
    </div>
  );
};
