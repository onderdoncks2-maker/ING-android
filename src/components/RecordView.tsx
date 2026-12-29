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
} from 'lucide-react';
import type { RecorderSettings, SpeakerProfile } from '../types';
import type { LiveSpeakerState } from '../hooks/useContinuousRecorder';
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
  lastNotice: string | null;
  errorMessage: string | null;
  onStart: () => void;
  onPause: () => void;
  onResume: () => void;
  onStop: () => void;
  onFlushNow: () => void;
  onUploadFile: (file: File) => void;
  onUpdateSettings: (patch: Partial<RecorderSettings>) => void;
  onPickAutoSaveFile: () => void;
  onClearAutoSaveFile: () => void;
  onRetryQueue: () => void;
  onDismissError: () => void;
}

const CHUNK_OPTIONS: Array<RecorderSettings['chunkDurationSec']> = [30, 60, 120, 300, 600, 900];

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
  lastNotice,
  errorMessage,
  onStart,
  onPause,
  onResume,
  onStop,
  onFlushNow,
  onUploadFile,
  onUpdateSettings,
  onPickAutoSaveFile,
  onClearAutoSaveFile,
  onRetryQueue,
  onDismissError,
}) => {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [showSettings, setShowSettings] = useState(false);

  const isActive = status === 'recording';
  const isPaused = status === 'paused';
  const chunkPct = Math.min(100, (chunkSeconds / settings.chunkDurationSec) * 100);
  const canAutoSave = supportsFileSystemAccess();

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) {
      onUploadFile(file);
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
      <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-6 sm:p-7">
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
            ? { label: 'Zacht geluid', color: 'text-amber-600 dark:text-amber-400', dot: 'bg-amber-400' }
            : displayLevel < 0.72
            ? { label: 'Normaal geluid', color: 'text-orange-600 dark:text-orange-400', dot: 'bg-orange-500' }
            : { label: 'Hard geluid', color: 'text-red-600 dark:text-red-400', dot: 'bg-red-500' };

          return (
            <div className="mt-6">
              <div
                className="h-16 flex items-center justify-center gap-[3px] px-2"
                aria-hidden="true"
              >
                {bars.map((value, idx) => {
                  const barColor = !isActive
                    ? 'bg-zinc-200 dark:bg-zinc-800'
                    : value < 0.16
                    ? 'bg-zinc-400 dark:bg-zinc-700'
                    : value < 0.4
                    ? 'bg-amber-400 dark:bg-amber-400'
                    : value < 0.72
                    ? 'bg-orange-600 dark:bg-orange-500'
                    : 'bg-red-500 dark:bg-red-500';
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
                  <div className="w-20 h-1.5 rounded-full bg-zinc-200 dark:bg-zinc-800 overflow-hidden">
                    <div
                      className={`h-full transition-all duration-100 ${
                        displayLevel < 0.38
                          ? 'bg-amber-400'
                          : displayLevel < 0.72
                          ? 'bg-orange-500'
                          : 'bg-red-500'
                      }`}
                      style={{ width: `${Math.round(displayLevel * 100)}%` }}
                    />
                  </div>
                </div>
              </div>

              {isActive && (
                <div className="mt-3 rounded-xl bg-zinc-100 dark:bg-zinc-950/70 border border-zinc-200/70 dark:border-zinc-800 px-3.5 py-2.5 flex items-center justify-between gap-2 text-xs">
                  {knownSpeakers.length === 0 ? (
                    <span className="text-zinc-500 dark:text-zinc-400">
                      Live sprekerherkenning start zodra er sprekers in je lijst staan.
                    </span>
                  ) : liveSpeaker ? (
                    <>
                      <span className="inline-flex items-center gap-2 text-zinc-700 dark:text-zinc-200 min-w-0">
                        <span
                          className="w-2.5 h-2.5 rounded-full shrink-0"
                          style={{
                            backgroundColor:
                              knownSpeakers.find((s) => s.id === liveSpeaker.speakerId)?.color ||
                              '#f97316',
                          }}
                        />
                        <span className="truncate">
                          Aan het woord:{' '}
                          <strong className="font-semibold text-zinc-900 dark:text-zinc-50">
                            {liveSpeaker.speakerLabel}
                          </strong>
                        </span>
                      </span>
                      <span className="text-[11px] text-zinc-500 dark:text-zinc-400 shrink-0">
                        {liveSpeaker.confidence}
                      </span>
                    </>
                  ) : (
                    <span className="text-zinc-500 dark:text-zinc-400">
                      Luisteren naar bekende sprekers…
                    </span>
                  )}
                </div>
              )}
            </div>
          );
        })()}

        {/* Chunk Progress Hairline */}
        <div className="mt-3 h-1 w-full rounded-full bg-zinc-100 dark:bg-zinc-800 overflow-hidden">
          <div
            className="h-full bg-orange-600 dark:bg-orange-500 transition-all duration-300"
            style={{ width: `${status === 'idle' ? 0 : chunkPct}%` }}
          />
        </div>

        {/* Tactile Primary Controls */}
        <div className="mt-7 flex items-center justify-center gap-4">
          {status === 'idle' ? (
            <button
              type="button"
              onClick={onStart}
              className="group relative flex items-center justify-center w-20 h-20 rounded-full bg-orange-600 hover:bg-orange-700 active:scale-95 text-white shadow-sm transition-all cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-orange-600"
              aria-label="Start opname"
            >
              <Mic className="w-8 h-8" />
            </button>
          ) : (
            <>
              <button
                type="button"
                onClick={isActive ? onPause : onResume}
                className="flex items-center justify-center w-14 h-14 rounded-full bg-zinc-100 hover:bg-zinc-200 dark:bg-zinc-800 dark:hover:bg-zinc-700 text-zinc-900 dark:text-zinc-100 active:scale-95 transition-all cursor-pointer"
                aria-label={isActive ? 'Pauzeer opname' : 'Hervat opname'}
              >
                {isActive ? <Pause className="w-6 h-6" /> : <Play className="w-6 h-6 ml-0.5" />}
              </button>

              <button
                type="button"
                onClick={onStop}
                className="flex items-center justify-center w-20 h-20 rounded-full bg-zinc-900 hover:bg-zinc-800 dark:bg-zinc-100 dark:hover:bg-zinc-200 text-white dark:text-zinc-900 active:scale-95 transition-all cursor-pointer"
                aria-label="Stop opname"
              >
                <Square className="w-7 h-7 fill-current" />
              </button>

              <button
                type="button"
                onClick={onFlushNow}
                disabled={!isActive}
                title="Schrijf huidig blok direct uit"
                className="flex items-center justify-center w-14 h-14 rounded-full bg-zinc-100 hover:bg-zinc-200 dark:bg-zinc-800 dark:hover:bg-zinc-700 text-zinc-900 dark:text-zinc-100 disabled:opacity-40 active:scale-95 transition-all cursor-pointer"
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
                  className="px-2.5 py-1 rounded-lg bg-orange-600 hover:bg-orange-700 text-white text-[11px] font-medium cursor-pointer transition-colors"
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
          className="min-h-[48px] flex items-center justify-center gap-2 rounded-2xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 px-4 py-3 text-sm font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-50 dark:hover:bg-zinc-800/70 transition-colors cursor-pointer whitespace-nowrap"
        >
          <Upload className="w-4 h-4 shrink-0" />
          <span className="truncate">Upload audio</span>
        </button>
        <input
          ref={fileInputRef}
          type="file"
          accept="audio/*,.m4a,.mp3,.wav,.ogg,.webm"
          className="hidden"
          onChange={handleFileChange}
        />

        <button
          type="button"
          onClick={() => setShowSettings((prev) => !prev)}
          className="min-h-[48px] flex items-center justify-center gap-2 rounded-2xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 px-4 py-3 text-sm font-medium text-zinc-800 dark:text-zinc-200 hover:bg-zinc-50 dark:hover:bg-zinc-800/70 transition-colors cursor-pointer whitespace-nowrap"
        >
          <SlidersHorizontal className="w-4 h-4 shrink-0" />
          <span>Instellingen</span>
          {showSettings ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
        </button>
      </div>

      {/* Collapsible Recording Settings */}
      {showSettings && (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 sm:p-6 space-y-5">
          <div>
            <div className="flex items-center gap-1.5 text-sm font-medium text-zinc-900 dark:text-zinc-100">
              <Clock className="w-4 h-4 text-zinc-500" />
              <span>Bloklengte per transcriptie</span>
            </div>
            <p className="text-xs text-zinc-500 dark:text-zinc-400 mt-0.5">
              Bij automatische uurindeling worden alle blokken van hetzelfde uur samengevoegd tot één uurbestand.
            </p>
            <div className="mt-3 grid grid-cols-3 sm:grid-cols-6 gap-1 p-1 bg-zinc-100 dark:bg-zinc-800 rounded-xl">
              {CHUNK_OPTIONS.map((sec) => (
                <button
                  key={sec}
                  type="button"
                  onClick={() => onUpdateSettings({ chunkDurationSec: sec })}
                  className={`min-h-[38px] rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                    settings.chunkDurationSec === sec
                      ? 'bg-white dark:bg-zinc-950 text-zinc-900 dark:text-zinc-100 shadow-xs'
                      : 'text-zinc-600 dark:text-zinc-400 hover:text-zinc-900 dark:hover:text-zinc-200'
                  }`}
                >
                  {sec >= 60 ? `${sec / 60}m` : `${sec}s`}
                </button>
              ))}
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
                className="w-5 h-5 accent-orange-600 cursor-pointer shrink-0"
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
