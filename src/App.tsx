import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Mic, AlignLeft, Users, ArrowLeft, Moon, Sun, WifiOff, Lock, MapPin } from 'lucide-react';
import {
  SPEAKER_PALETTE,
  type AppTab,
  type AudioClipMeta,
  type DaySummary,
  type PendingChunk,
  type RecorderSettings,
  type SpeakerInfoCard,
  type SpeakerProfile,
  type TranscriptSegment,
} from './types';
import {
  clearAllData,
  clearAudioClips,
  compareSegmentsChronologically,
  formatDutchDate,
  formatHourRange,
  formatShortTime,
  getAudioClip,
  getLocalDateKey,
  getLocalHourKey,
  getSegmentHourKey,
  loadAllData,
  loadSettings,
  removePendingChunk,
  removeSegment,
  removeSpeaker,
  saveAudioClip,
  savePendingChunk,
  saveSegment,
  saveSegments,
  saveSettings,
  saveSpeaker,
  saveSpeakers,
  saveSummary,
} from './lib/storage';
import {
  appendToLocalFile,
  buildExportContent,
  downloadExportFile,
  formatSingleLineForAutoSave,
  pickAutoSaveFile,
  type FileHandleLike,
} from './lib/export';
import {
  requestDaySummary,
  TranscribeApiError,
  transcribeAudioChunk,
  type SpeakerAuditSuggestionDTO,
} from './lib/api';
import { useContinuousRecorder, type ReadyChunkPayload } from './hooks/useContinuousRecorder';
import { useOnlineStatus } from './hooks/useOnlineStatus';
import { RecordView } from './components/RecordView';
import { TimelineView } from './components/TimelineView';
import { SpeakersView } from './components/SpeakersView';
import { FilesView } from './components/FilesView';
import { PWAInstallButton } from './components/PWAInstallButton';
import { AudioPlayerBar, type ActivePlaybackTarget } from './components/AudioFragmentPlayer';
import { PinLockScreen } from './components/PinLockScreen';
import { DecoyRecordView } from './components/DecoyRecordView';
import {
  authenticateBiometricUnlock,
  clearBiometricUnlock,
  clearPin,
  getAutoLockOnHide,
  hasPinConfigured,
  isBiometricEnabled,
  isBiometricSupported,
  registerBiometricUnlock,
  setAutoLockOnHide,
} from './lib/pinLock';
import {
  downloadAudioClipBlob,
  pickAudioArchiveDirectory,
  saveClipToDirectory,
  type DirectoryHandleLike,
} from './lib/audioArchive';
import { mergeAudioBlobsToWav, prepareImportedAudioFile } from './lib/audioSplit';
import { captureLocationInfo } from './lib/location';

function makeId(prefix: string): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

export default function App() {
  const [activeTab, setActiveTab] = useState<AppTab>('record');
  const [settings, setSettings] = useState<RecorderSettings>(() => loadSettings());
  const [segments, setSegments] = useState<TranscriptSegment[]>([]);
  const [speakers, setSpeakers] = useState<SpeakerProfile[]>([]);
  const [summaries, setSummaries] = useState<DaySummary[]>([]);
  const [audioClipMeta, setAudioClipMeta] = useState<AudioClipMeta[]>([]);
  const [queue, setQueue] = useState<PendingChunk[]>([]);
  const [selectedDate, setSelectedDate] = useState<string>(() => getLocalDateKey());
  const [hydrated, setHydrated] = useState(false);

  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [importProgress, setImportProgress] = useState<{
    fileName: string;
    stepText: string;
    percent: number;
  } | null>(null);
  const [lastNotice, setLastNotice] = useState<string | null>(null);
  const [isSummarizing, setIsSummarizing] = useState(false);
  const [autoSaveHandle, setAutoSaveHandle] = useState<FileHandleLike | null>(null);
  const [audioArchiveDir, setAudioArchiveDir] = useState<DirectoryHandleLike | null>(null);
  const [queueTrigger, setQueueTrigger] = useState(0);
  const [activePlayback, setActivePlayback] = useState<ActivePlaybackTarget | null>(null);
  const [loadingHourAudioKey, setLoadingHourAudioKey] = useState<string | null>(null);
  const [pendingHourExports, setPendingHourExports] = useState<string[]>([]);
  const [queueWaitNotice, setQueueWaitNotice] = useState<string | null>(null);
  const [pinEnabled, setPinEnabled] = useState<boolean>(() => hasPinConfigured());
  const [autoLockEnabled, setAutoLockEnabled] = useState<boolean>(() => getAutoLockOnHide());
  const [isLocked, setIsLocked] = useState<boolean>(() => hasPinConfigured());
  const [isDecoyMode, setIsDecoyMode] = useState<boolean>(false);
  const [pinModalMode, setPinModalMode] = useState<'setup' | 'change' | null>(null);
  const [biometricSupported, setBiometricSupported] = useState(false);
  const [biometricEnabled, setBiometricEnabled] = useState<boolean>(() => isBiometricEnabled());
  const [currentLocationLabel, setCurrentLocationLabel] = useState<string>('');
  const [locationLoading, setLocationLoading] = useState<boolean>(false);

  const isOnline = useOnlineStatus();

  const speakersRef = useRef<SpeakerProfile[]>([]);
  const segmentsRef = useRef<TranscriptSegment[]>([]);
  const processingRef = useRef(false);
  const lastTranscribeFinishedAtRef = useRef(0);
  const retryTimerRef = useRef<number | null>(null);
  const settingsRef = useRef(settings);
  const autoSaveHandleRef = useRef<FileHandleLike | null>(null);
  const audioArchiveDirRef = useRef<DirectoryHandleLike | null>(null);

  useEffect(() => {
    speakersRef.current = speakers;
  }, [speakers]);

  useEffect(() => {
    segmentsRef.current = segments;
  }, [segments]);

  useEffect(() => {
    settingsRef.current = settings;
    saveSettings(settings);
    if (settings.darkMode) {
      document.documentElement.classList.add('dark');
    } else {
      document.documentElement.classList.remove('dark');
    }
    const metaTheme = document.querySelector('meta[name="theme-color"]');
    if (metaTheme) {
      metaTheme.setAttribute('content', settings.darkMode ? '#000000' : '#F5F5F7');
    }
  }, [settings]);

  useEffect(() => {
    autoSaveHandleRef.current = autoSaveHandle;
  }, [autoSaveHandle]);

  useEffect(() => {
    audioArchiveDirRef.current = audioArchiveDir;
  }, [audioArchiveDir]);

  useEffect(() => {
    let active = true;
    void isBiometricSupported().then((supported) => {
      if (active) setBiometricSupported(supported);
    });
    return () => {
      active = false;
    };
  }, []);

  const refreshCurrentLocation = useCallback(() => {
    setLocationLoading(true);
    void captureLocationInfo()
      .then((info) => {
        if (info.label) setCurrentLocationLabel(info.label);
      })
      .finally(() => {
        setLocationLoading(false);
      });
  }, []);

  useEffect(() => {
    refreshCurrentLocation();
    if (activeTab !== 'record') return;
    const id = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        refreshCurrentLocation();
      }
    }, 60_000);
    return () => window.clearInterval(id);
  }, [activeTab, refreshCurrentLocation]);

  useEffect(() => {
    return () => {
      if (retryTimerRef.current !== null) {
        window.clearTimeout(retryTimerRef.current);
        retryTimerRef.current = null;
      }
    };
  }, []);

  // Auto-lock when app goes to background and user returns
  useEffect(() => {
    const onVisibility = () => {
      if (document.visibilityState === 'hidden' && pinEnabled && autoLockEnabled) {
        setIsLocked(true);
        setIsDecoyMode(false);
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => document.removeEventListener('visibilitychange', onVisibility);
  }, [pinEnabled, autoLockEnabled]);

  // Initial load from IndexedDB
  useEffect(() => {
    let cancelled = false;
    loadAllData()
      .then((data) => {
        if (cancelled) return;
        setSegments(data.segments);
        setSpeakers(data.speakers);
        setSummaries(data.summaries);
        setAudioClipMeta(data.audioClipMeta);
        const restoredQueue = data.queue.map((item) =>
          item.status === 'processing' ? { ...item, status: 'queued' as const } : item
        );
        setQueue(restoredQueue);
        setHydrated(true);
      })
      .catch(() => {
        setHydrated(true);
        setErrorMessage('Kon lokaal opgeslagen gesprekken niet openen.');
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const showNotice = useCallback((text: string) => {
    setLastNotice(text);
    window.setTimeout(() => {
      setLastNotice((curr) => (curr === text ? null : curr));
    }, 3800);
  }, []);

  const persistAudioClipIfEnabled = useCallback(async (chunk: PendingChunk) => {
    if (!settingsRef.current.keepAudioClips) return;
    const hourKey = chunk.hourKey || getLocalHourKey(chunk.startTimeIso);
    const clip = {
      id: chunk.id,
      dateKey: chunk.dateKey,
      hourKey,
      startTimeIso: chunk.startTimeIso,
      durationSec: chunk.durationSec,
      mimeType: chunk.mimeType,
      sizeBytes: chunk.blob.size,
      blob: chunk.blob,
      source: chunk.source,
    };
    try {
      await saveAudioClip(clip);
      setAudioClipMeta((prev) => [
        ...prev.filter((c) => c.id !== clip.id),
        {
          id: clip.id,
          dateKey: clip.dateKey,
          hourKey: clip.hourKey,
          startTimeIso: clip.startTimeIso,
          durationSec: clip.durationSec,
          mimeType: clip.mimeType,
          sizeBytes: clip.sizeBytes,
          source: clip.source,
        },
      ]);
    } catch {
      // Ignore IndexedDB quota errors without interrupting transcription
    }

    const dirHandle = audioArchiveDirRef.current;
    if (dirHandle) {
      try {
        const savedPath = await saveClipToDirectory(dirHandle, clip);
        showNotice(`Audio bewaard: ${savedPath}`);
      } catch {
        setErrorMessage('Kon audiobestand niet automatisch opslaan in de gekozen map.');
      }
    }
  }, [showNotice]);

  const enqueueChunk = useCallback(
    async (chunk: PendingChunk) => {
      await savePendingChunk(chunk);
      await persistAudioClipIfEnabled(chunk);
      setQueue((prev) => [...prev, chunk]);
      setQueueTrigger((n) => n + 1);
    },
    [persistAudioClipIfEnabled]
  );

  const handleChunkReady = useCallback(
    (payload: ReadyChunkPayload) => {
      if (payload.skippedAsSilence) {
        showNotice('Stil blok overgeslagen');
        return;
      }
      const chunk: PendingChunk = {
        id: makeId('chunk'),
        dateKey: getLocalDateKey(payload.startTimeIso),
        hourKey: payload.hourKey,
        startTimeIso: payload.startTimeIso,
        durationSec: payload.durationSec,
        mimeType: payload.mimeType,
        blob: payload.blob,
        status: 'queued',
        attempts: 0,
        source: 'live',
        locationLabel: payload.locationLabel,
        latitude: payload.latitude,
        longitude: payload.longitude,
      };
      void enqueueChunk(chunk);
    },
    [enqueueChunk, showNotice]
  );

  const handleHourBoundary = useCallback(
    (previousHourKey: string) => {
      showNotice(`Uurblok ${formatHourRange(previousHourKey)} afgerond`);
      if (settingsRef.current.autoExportPerHour) {
        setPendingHourExports((prev) =>
          prev.includes(previousHourKey) ? prev : [...prev, previousHourKey]
        );
      }
    },
    [showNotice]
  );

  const handleDiscoveredVoiceProfile = useCallback((speakerId: string, voiceProfile: string) => {
    const cleanVoice = voiceProfile.trim();
    if (!speakerId || !cleanVoice) return;
    const existing = speakersRef.current.find((s) => s.id === speakerId);
    if (!existing || existing.voiceProfile.trim()) return;
    const updated: SpeakerProfile = { ...existing, voiceProfile: cleanVoice };
    const nextList = speakersRef.current.map((s) => (s.id === speakerId ? updated : s));
    speakersRef.current = nextList;
    setSpeakers(nextList);
    void saveSpeakers([updated]);
  }, []);

  const recorder = useContinuousRecorder({
    settings,
    knownSpeakers: speakers,
    isOnline,
    onChunkReady: handleChunkReady,
    onHourBoundary: handleHourBoundary,
    onSpeakerVoiceProfileDiscovered: handleDiscoveredVoiceProfile,
    onError: (msg) => setErrorMessage(msg),
  });

  // Trigger automatic hourly .txt export once all chunks of that completed hour are transcribed
  useEffect(() => {
    if (pendingHourExports.length === 0) return;
    const readyHours = pendingHourExports.filter(
      (hk) => !queue.some((item) => (item.hourKey || getLocalHourKey(item.startTimeIso)) === hk && item.status !== 'error')
    );
    if (readyHours.length === 0) return;

    for (const hk of readyHours) {
      const hourSegs = segmentsRef.current.filter((s) => getSegmentHourKey(s) === hk);
      if (hourSegs.length > 0) {
        const dateKey = hk.split('T')[0];
        const { content, mimeType, filename } = buildExportContent(
          'txt',
          dateKey,
          hourSegs,
          speakersRef.current,
          undefined,
          hk
        );
        downloadExportFile(content, mimeType, filename);
        showNotice(`Auto-export: ${filename}`);
      }
    }
    setPendingHourExports((prev) => prev.filter((hk) => !readyHours.includes(hk)));
  }, [pendingHourExports, queue, showNotice]);

  // Sequential queue processor: automatically bundles small queued clips before transcribing
  useEffect(() => {
    if (!hydrated || !isOnline || processingRef.current || retryTimerRef.current !== null) return;

    const queuedItems = queue.filter((item) => item.status === 'queued');
    const nextChunk = queuedItems[0];
    if (!nextChunk) return;

    const minGapMs = 25_000;
    const elapsedSinceLast = Date.now() - lastTranscribeFinishedAtRef.current;
    const waitMs = lastTranscribeFinishedAtRef.current > 0 ? minGapMs - elapsedSinceLast : 0;
    if (waitMs > 0) {
      const waitSec = Math.ceil(waitMs / 1000);
      setQueueWaitNotice(`Wachtrij-pauze: ${waitSec}s voor volgend blok`);
      retryTimerRef.current = window.setTimeout(() => {
        retryTimerRef.current = null;
        setQueueWaitNotice(null);
        setQueueTrigger((n) => n + 1);
      }, waitMs);
      return;
    }

    setQueueWaitNotice(null);
    processingRef.current = true;

    (async () => {
      let processingItem: PendingChunk = {
        ...nextChunk,
        status: 'processing',
        attempts: nextChunk.attempts + 1,
      };

      try {
        if (queuedItems.length >= 2 && nextChunk.durationSec < 600) {
          const batch: PendingChunk[] = [nextChunk];
          let batchDur = nextChunk.durationSec;

          for (let i = 1; i < queuedItems.length; i++) {
            const cand = queuedItems[i];
            if (cand.durationSec >= 600) break;
            const prev = batch[batch.length - 1];
            const prevEndMs = new Date(prev.startTimeIso).getTime() + prev.durationSec * 1000;
            const candStartMs = new Date(cand.startTimeIso).getTime();
            const gapMs = candStartMs - prevEndMs;
            const isContiguous =
              cand.dateKey === prev.dateKey && gapMs >= -15_000 && gapMs <= 90_000;
            if (!isContiguous) break;
            if (batchDur + cand.durationSec > 660) break;
            batch.push(cand);
            batchDur += cand.durationSec;
          }

          if (batch.length >= 2) {
            try {
              const merged = await mergeAudioBlobsToWav(batch.map((b) => b.blob));
              if (merged) {
                const bundledItem: PendingChunk = {
                  id: makeId('bundle'),
                  dateKey: batch[0].dateKey,
                  hourKey: batch[0].hourKey,
                  startTimeIso: batch[0].startTimeIso,
                  durationSec: merged.durationSec,
                  mimeType: merged.mimeType,
                  blob: merged.blob,
                  status: 'processing',
                  attempts: 1,
                  source: batch[0].source,
                  locationLabel: batch[0].locationLabel,
                  latitude: batch[0].latitude,
                  longitude: batch[0].longitude,
                };
                const batchIds = new Set(batch.map((b) => b.id));
                await savePendingChunk(bundledItem);
                await persistAudioClipIfEnabled(bundledItem);
                await Promise.all(batch.map((b) => removePendingChunk(b.id)));
                processingItem = bundledItem;
                setQueue((prev) =>
                  [bundledItem, ...prev.filter((item) => !batchIds.has(item.id))].sort((a, b) =>
                    a.startTimeIso.localeCompare(b.startTimeIso)
                  )
                );
                showNotice(`Wachtrij automatisch samengevoegd (${batch.length} → 1 blok)`);
              }
            } catch {
              // Fall back to single-chunk processing if browser fails to decode/merge
            }
          }
        }

        if (processingItem.id === nextChunk.id) {
          setQueue((prev) => prev.map((item) => (item.id === nextChunk.id ? processingItem : item)));
          await savePendingChunk(processingItem);
        }

        const result = await transcribeAudioChunk({
          blob: processingItem.blob,
          mimeType: processingItem.mimeType,
          durationSec: processingItem.durationSec,
          knownSpeakers: speakersRef.current,
          languageHint: settingsRef.current.languageHint,
          diarize: settingsRef.current.diarize,
        });

        await removePendingChunk(processingItem.id);
        setQueue((prev) => prev.filter((item) => item.id !== processingItem.id));

        if (!result.isSpeechDetected || result.segments.length === 0) {
          showNotice('Geen spraak gehoord in laatste blok');
          return;
        }

        const currentSpeakers = [...speakersRef.current];
        const newSpeakersToSave: SpeakerProfile[] = [];
        const baseStartMs = new Date(processingItem.startTimeIso).getTime();

        const isGenericSpeakerName = (label: string, id: string) => {
          const clean = label.trim();
          if (!clean) return true;
          if (/^(?:spreker|speaker|onbekende spreker)\s*\d*$/i.test(clean)) return true;
          return clean.toLowerCase() === id.trim().toLowerCase();
        };

        let prevOffsetStartSec = 0;
        const resolvedSegments: TranscriptSegment[] = result.segments.map((seg, idx) => {
          const rawId = seg.speakerId.trim() || 'speaker-1';
          const rawLabel = seg.speakerLabel.trim() || rawId;

          let speaker =
            currentSpeakers.find((s) => s.id === rawId) ||
            currentSpeakers.find((s) => s.name.toLowerCase() === rawLabel.toLowerCase());

          if (!speaker) {
            const color = SPEAKER_PALETTE[currentSpeakers.length % SPEAKER_PALETTE.length];
            speaker = {
              id: rawId,
              name: rawLabel,
              color,
              voiceProfile: seg.voiceProfile || '',
              createdAt: processingItem.startTimeIso,
            };
            currentSpeakers.push(speaker);
            newSpeakersToSave.push(speaker);
          } else {
            const shouldUpgradeName =
              isGenericSpeakerName(speaker.name, speaker.id) &&
              !isGenericSpeakerName(rawLabel, rawId);
            const shouldAddVoice = !speaker.voiceProfile && Boolean(seg.voiceProfile);
            if (shouldUpgradeName || shouldAddVoice) {
              speaker = {
                ...speaker,
                name: shouldUpgradeName ? rawLabel : speaker.name,
                voiceProfile: shouldAddVoice ? seg.voiceProfile : speaker.voiceProfile,
              };
              const sIdx = currentSpeakers.findIndex((s) => s.id === speaker!.id);
              if (sIdx >= 0) currentSpeakers[sIdx] = speaker;
              if (!newSpeakersToSave.some((s) => s.id === speaker!.id)) {
                newSpeakersToSave.push(speaker);
              }
            }
          }

          const rawOffsetStart = Math.max(0, Number(seg.startOffsetSec) || 0);
          const offsetStartSec = idx === 0 ? rawOffsetStart : Math.max(prevOffsetStartSec, rawOffsetStart);
          prevOffsetStartSec = offsetStartSec;
          const offsetEndSec = Math.max(offsetStartSec + 1, Number(seg.endOffsetSec) || offsetStartSec + 2);
          const startIso = new Date(baseStartMs + offsetStartSec * 1000).toISOString();
          const endIso = new Date(baseStartMs + offsetEndSec * 1000).toISOString();
          const segHourKey = getLocalHourKey(startIso) || processingItem.hourKey;

          return {
            id: makeId(`seg-${String(idx).padStart(4, '0')}`),
            dateKey: getLocalDateKey(startIso),
            hourKey: segHourKey,
            chunkId: processingItem.id,
            speakerId: speaker.id,
            startTimeIso: startIso,
            endTimeIso: endIso,
            offsetStartSec,
            offsetEndSec,
            durationSec: Math.max(1, offsetEndSec - offsetStartSec),
            text: seg.text,
            topic: idx === 0 && result.topic ? result.topic : undefined,
            source: processingItem.source,
            language: result.language,
            locationLabel: processingItem.locationLabel,
            latitude: processingItem.latitude,
            longitude: processingItem.longitude,
          };
        });

        if (Array.isArray(result.speakerUpdates) && result.speakerUpdates.length > 0) {
          const mergeStringList = (existing: string[] = [], incoming: string[] = []) => {
            const seen = new Set(existing.map((x) => x.trim().toLowerCase()).filter(Boolean));
            const next = [...existing];
            for (const raw of incoming) {
              const item = raw.trim();
              if (!item) continue;
              const key = item.toLowerCase();
              if (seen.has(key)) continue;
              seen.add(key);
              next.push(item);
            }
            return next;
          };

          for (const upd of result.speakerUpdates) {
            const idx = currentSpeakers.findIndex(
              (s) =>
                s.id === upd.speakerId ||
                (upd.speakerLabel && s.name.toLowerCase() === upd.speakerLabel.trim().toLowerCase())
            );
            if (idx < 0) continue;
            const prevSp = currentSpeakers[idx];
            const prevCard: SpeakerInfoCard = prevSp.infoCard || {};
            const nextCard: SpeakerInfoCard = { ...prevCard };
            let cardChanged = false;

            if (upd.partnerName?.trim() && !prevCard.partnerName?.trim()) {
              nextCard.partnerName = upd.partnerName.trim();
              cardChanged = true;
            }
            if (upd.address?.trim() && !prevCard.address?.trim()) {
              nextCard.address = upd.address.trim();
              cardChanged = true;
            }
            if (Array.isArray(upd.children) && upd.children.length > 0) {
              const mergedChildren = mergeStringList(prevCard.children, upd.children);
              if (mergedChildren.length > (prevCard.children?.length || 0)) {
                nextCard.children = mergedChildren;
                cardChanged = true;
              }
            }
            if (Array.isArray(upd.hobbies) && upd.hobbies.length > 0) {
              const mergedHobbies = mergeStringList(prevCard.hobbies, upd.hobbies);
              if (mergedHobbies.length > (prevCard.hobbies?.length || 0)) {
                nextCard.hobbies = mergedHobbies;
                cardChanged = true;
              }
            }
            if (upd.notes?.trim()) {
              const incNote = upd.notes.trim();
              const prevNotes = (prevCard.notes || '').trim();
              if (!prevNotes) {
                nextCard.notes = incNote;
                cardChanged = true;
              } else if (!prevNotes.toLowerCase().includes(incNote.toLowerCase())) {
                nextCard.notes = `${prevNotes}\n${incNote}`.slice(0, 600);
                cardChanged = true;
              }
            }

            if (cardChanged) {
              const updatedSpeaker: SpeakerProfile = { ...prevSp, infoCard: nextCard };
              currentSpeakers[idx] = updatedSpeaker;
              const saveIdx = newSpeakersToSave.findIndex((s) => s.id === updatedSpeaker.id);
              if (saveIdx >= 0) newSpeakersToSave[saveIdx] = updatedSpeaker;
              else newSpeakersToSave.push(updatedSpeaker);
            }
          }
        }

        if (newSpeakersToSave.length > 0) {
          speakersRef.current = currentSpeakers;
          setSpeakers(currentSpeakers);
          await saveSpeakers(newSpeakersToSave);
        }

        const cleanPrev = segmentsRef.current.filter((s) => s.chunkId !== processingItem.id);
        const combined = [...cleanPrev, ...resolvedSegments].sort(compareSegmentsChronologically);
        await saveSegments(combined);
        setSegments(combined);
        setSelectedDate(resolvedSegments[0]?.dateKey || processingItem.dateKey);

        const lastResolved = resolvedSegments[resolvedSegments.length - 1];
        if (lastResolved && processingItem.source === 'live') {
          const sp = currentSpeakers.find((s) => s.id === lastResolved.speakerId);
          if (sp) {
            recorder.setExternalLiveSpeaker({
              speakerId: sp.id,
              speakerLabel: sp.name,
              confidence: 'hoog',
            });
          }
        }

        const handle = autoSaveHandleRef.current;
        if (handle) {
          try {
            const textBlock = resolvedSegments
              .map((s) => formatSingleLineForAutoSave(s, currentSpeakers))
              .join('');
            await appendToLocalFile(handle, textBlock);
          } catch {
            setErrorMessage('Kon niet automatisch bijschrijven naar het gekoppelde bestand.');
          }
        }

        showNotice(`${resolvedSegments.length} ${resolvedSegments.length === 1 ? 'regel' : 'regels'} toegevoegd`);
      } catch (err) {
        lastTranscribeFinishedAtRef.current = Date.now();
        if (err instanceof TranscribeApiError && err.status === 429) {
          if (err.quotaType === 'daily') {
            const dailyMsg =
              err.message ||
              'Daglimiet (429) van alle gratis Gemini-modellen bereikt. Wacht tot morgen of gebruik een betaalde API-sleutel.';
            const errored: PendingChunk = {
              ...processingItem,
              status: 'error',
              errorMessage: dailyMsg,
            };
            await savePendingChunk(errored);
            setQueue((prev) => prev.map((item) => (item.id === processingItem.id ? errored : item)));
            setQueueWaitNotice('Daglimiet bereikt — wachtrij gepauzeerd');
            setErrorMessage(dailyMsg);
            return;
          }
          const baseSec = Math.max(60, err.retryAfterSec ?? 60);
          const backoffSec = Math.min(300, Math.round(baseSec * Math.pow(1.35, Math.min(4, Math.max(0, processingItem.attempts - 1)))));
          const retryDelayMs = backoffSec * 1000;
          const retryItem: PendingChunk = {
            ...processingItem,
            status: 'queued',
            errorMessage: `Limiet bereikt (429) — herprobeert automatisch over ${backoffSec}s`,
          };
          await savePendingChunk(retryItem);
          setQueue((prev) => prev.map((item) => (item.id === processingItem.id ? retryItem : item)));
          setQueueWaitNotice(
            `Limiet bereikt (429) — herprobeert automatisch over ${backoffSec}s (poging ${processingItem.attempts})`
          );
          if (retryTimerRef.current !== null) {
            window.clearTimeout(retryTimerRef.current);
          }
          retryTimerRef.current = window.setTimeout(() => {
            retryTimerRef.current = null;
            setQueueWaitNotice(null);
            setQueueTrigger((n) => n + 1);
          }, retryDelayMs);
          return;
        }
        const msg = err instanceof Error ? err.message : 'Onbekende fout bij transcriberen.';
        const errored: PendingChunk = {
          ...processingItem,
          status: 'error',
          errorMessage: msg,
        };
        await savePendingChunk(errored);
        setQueue((prev) => prev.map((item) => (item.id === processingItem.id ? errored : item)));
        setErrorMessage(msg);
      } finally {
        lastTranscribeFinishedAtRef.current = Date.now();
        processingRef.current = false;
        if (retryTimerRef.current === null) {
          setQueueTrigger((n) => n + 1);
        }
      }
    })();
  }, [hydrated, isOnline, queue, queueTrigger, showNotice]);

  const handleUploadFiles = useCallback(
    async (files: File[]) => {
      if (files.length === 0) return;
      setErrorMessage(null);
      let addedParts = 0;
      const totalFiles = files.length;

      for (let fIdx = 0; fIdx < totalFiles; fIdx++) {
        const file = files[fIdx];
        const filePctBase = Math.round((fIdx / totalFiles) * 100);
        const filePctStep = Math.round(100 / totalFiles);

        try {
          setImportProgress({
            fileName: file.name,
            stepText: 'Bestand inlezen (0% - 30%) - Origineel blijft ongewijzigd',
            percent: filePctBase + Math.round(filePctStep * 0.2),
          });

          const parts = await prepareImportedAudioFile(file);

          setImportProgress({
            fileName: file.name,
            stepText: `Opdelen in ${parts.length} blokken (30% - 70%)`,
            percent: filePctBase + Math.round(filePctStep * 0.6),
          });

          const baseMs = file.lastModified > 0 ? file.lastModified : Date.now();
          const totalP = parts.length;
          for (let pIdx = 0; pIdx < totalP; pIdx++) {
            const part = parts[pIdx];
            const startIso = new Date(baseMs + part.offsetFromStartSec * 1000).toISOString();
            const chunk: PendingChunk = {
              id: makeId('upload'),
              dateKey: getLocalDateKey(startIso),
              hourKey: getLocalHourKey(startIso),
              startTimeIso: startIso,
              durationSec: part.durationSec,
              mimeType: part.mimeType,
              blob: part.blob,
              status: 'queued',
              attempts: 0,
              source: 'upload',
            };
            await enqueueChunk(chunk);
            addedParts += 1;
            const chunkPct = Math.round(
              filePctBase +
                filePctStep * 0.7 +
                ((pIdx + 1) / totalP) * (filePctStep * 0.3)
            );
            setImportProgress({
              fileName: file.name,
              stepText: `Wachtrij & Uitschrijven (${pIdx + 1}/${totalP} blokken)`,
              percent: Math.min(99, chunkPct),
            });
          }
        } catch (err) {
          const msg = err instanceof Error ? err.message : 'Kon audiobestand niet inlezen.';
          setErrorMessage(`"${file.name}": ${msg}`);
        }
      }

      setImportProgress(null);
      if (addedParts > 0) {
        showNotice(
          addedParts === 1
            ? '1 audioblok toegevoegd aan wachtrij (origineel ongewijzigd)'
            : `${addedParts} audioblokken toegevoegd aan wachtrij (origineel ongewijzigd)`
        );
      }
    },
    [enqueueChunk, showNotice]
  );

  const handleUploadFile = useCallback(
    async (file: File) => {
      await handleUploadFiles([file]);
    },
    [handleUploadFiles]
  );

  const handleUpdateSettings = useCallback((patch: Partial<RecorderSettings>) => {
    setSettings((prev) => ({ ...prev, ...patch }));
  }, []);

  const handlePickAutoSaveFile = useCallback(async () => {
    const todayKey = getLocalDateKey();
    const handle = await pickAutoSaveFile(`daglog-${todayKey}.txt`);
    if (handle) {
      setAutoSaveHandle(handle);
      showNotice(`Gekoppeld aan ${handle.name}`);
    }
  }, [showNotice]);

  const handleUpdateSegmentText = useCallback(async (id: string, text: string) => {
    let updated: TranscriptSegment | undefined;
    setSegments((prev) =>
      prev.map((seg) => {
        if (seg.id !== id) return seg;
        updated = { ...seg, text };
        return updated;
      })
    );
    if (updated) await saveSegment(updated);
  }, []);

  const handleChangeSegmentSpeaker = useCallback(async (segmentId: string, speakerId: string) => {
    let updated: TranscriptSegment | undefined;
    setSegments((prev) =>
      prev.map((seg) => {
        if (seg.id !== segmentId) return seg;
        updated = { ...seg, speakerId };
        return updated;
      })
    );
    if (updated) await saveSegment(updated);
  }, []);

  const handleReassignSegmentSpeaker = useCallback(
    async (segmentId: string, targetName: string, explicitTargetId?: string) => {
      const cleanName = targetName.trim();
      const currentSpeakers = speakersRef.current;
      let target =
        (explicitTargetId ? currentSpeakers.find((s) => s.id === explicitTargetId) : undefined) ||
        currentSpeakers.find((s) => s.name.trim().toLowerCase() === cleanName.toLowerCase());

      if (!target) {
        if (!cleanName) return;
        target = {
          id: makeId('speaker'),
          name: cleanName,
          color: SPEAKER_PALETTE[currentSpeakers.length % SPEAKER_PALETTE.length],
          voiceProfile: '',
          createdAt: new Date().toISOString(),
        };
        setSpeakers((prev) => [...prev, target!]);
        await saveSpeaker(target);
      }

      const targetId = target.id;
      let updated: TranscriptSegment | undefined;
      setSegments((prev) =>
        prev.map((seg) => {
          if (seg.id !== segmentId) return seg;
          updated = { ...seg, speakerId: targetId };
          return updated;
        })
      );
      if (updated) {
        await saveSegment(updated);
        showNotice(`Fragment aangepast naar ${target.name}`);
      }
    },
    [showNotice]
  );

  const handleApplyAuditSuggestions = useCallback(
    async (suggestions: SpeakerAuditSuggestionDTO[]): Promise<number> => {
      if (suggestions.length === 0) return 0;

      const currentSpeakers = [...speakersRef.current];
      const newSpeakersToSave: SpeakerProfile[] = [];
      const targetBySegId = new Map<string, string>();

      for (const s of suggestions) {
        const cleanName = s.suggestedSpeakerName.trim();
        const rawId = s.suggestedSpeakerId.trim();
        let target =
          (rawId ? currentSpeakers.find((sp) => sp.id === rawId) : undefined) ||
          (cleanName
            ? currentSpeakers.find((sp) => sp.name.trim().toLowerCase() === cleanName.toLowerCase())
            : undefined);

        if (!target) {
          if (!cleanName) continue;
          const newId =
            rawId && !currentSpeakers.some((sp) => sp.id === rawId) ? rawId : makeId('speaker');
          target = {
            id: newId,
            name: cleanName,
            color: SPEAKER_PALETTE[currentSpeakers.length % SPEAKER_PALETTE.length],
            voiceProfile: '',
            createdAt: new Date().toISOString(),
          };
          currentSpeakers.push(target);
          newSpeakersToSave.push(target);
        }

        targetBySegId.set(s.segmentId, target.id);
      }

      if (targetBySegId.size === 0) return 0;

      const updatedSegments: TranscriptSegment[] = [];
      setSegments((prev) =>
        prev
          .map((seg) => {
            const nextSpeakerId = targetBySegId.get(seg.id);
            if (!nextSpeakerId || nextSpeakerId === seg.speakerId) return seg;
            const next = { ...seg, speakerId: nextSpeakerId };
            updatedSegments.push(next);
            return next;
          })
          .sort(compareSegmentsChronologically)
      );

      if (newSpeakersToSave.length > 0) {
        setSpeakers(currentSpeakers);
        speakersRef.current = currentSpeakers;
        await saveSpeakers(newSpeakersToSave);
      }
      if (updatedSegments.length > 0) {
        await saveSegments(updatedSegments);
        showNotice(
          updatedSegments.length === 1
            ? '1 spreker in tijdlijn aangepast'
            : `${updatedSegments.length} sprekers in tijdlijn aangepast`
        );
      }
      return updatedSegments.length;
    },
    [showNotice]
  );

  const handleRediarizeClip = useCallback(
    async (chunkId: string): Promise<number> => {
      const clip = await getAudioClip(chunkId);
      if (!clip) {
        throw new Error('Opgeslagen audiofragment niet gevonden.');
      }

      const existingForClip = segmentsRef.current
        .filter((s) => s.chunkId === chunkId)
        .sort(compareSegmentsChronologically);

      const firstSeg = existingForClip[0];
      const baseStartIso = clip.startTimeIso || firstSeg?.startTimeIso || new Date().toISOString();
      const baseStartMs = new Date(baseStartIso).getTime();

      const result = await transcribeAudioChunk({
        blob: clip.blob,
        mimeType: clip.mimeType || 'audio/webm',
        durationSec: clip.durationSec || 60,
        knownSpeakers: speakersRef.current,
        languageHint: settingsRef.current.languageHint,
        diarize: true,
      });

      if (!result.isSpeechDetected || result.segments.length === 0) {
        return 0;
      }

      const currentSpeakers = [...speakersRef.current];
      const changedSpeakers: SpeakerProfile[] = [];
      const isGenericSpeakerName = (label: string, id: string) => {
        const clean = label.trim();
        if (!clean) return true;
        if (/^(?:spreker|speaker|onbekende spreker)\s*\d*$/i.test(clean)) return true;
        return clean.toLowerCase() === id.trim().toLowerCase();
      };

      let prevOffsetStartSec = 0;
      const newSegments: TranscriptSegment[] = result.segments.map((seg, idx) => {
        const rawId = seg.speakerId.trim() || 'speaker-1';
        const rawLabel = seg.speakerLabel.trim() || rawId;

        let speaker =
          currentSpeakers.find((s) => s.id === rawId) ||
          currentSpeakers.find((s) => s.name.toLowerCase() === rawLabel.toLowerCase());

        if (!speaker) {
          speaker = {
            id: rawId,
            name: rawLabel,
            color: SPEAKER_PALETTE[currentSpeakers.length % SPEAKER_PALETTE.length],
            voiceProfile: seg.voiceProfile || '',
            createdAt: baseStartIso,
          };
          currentSpeakers.push(speaker);
          changedSpeakers.push(speaker);
        } else {
          const shouldUpgradeName =
            isGenericSpeakerName(speaker.name, speaker.id) &&
            !isGenericSpeakerName(rawLabel, rawId);
          const shouldAddVoice = !speaker.voiceProfile && Boolean(seg.voiceProfile);
          if (shouldUpgradeName || shouldAddVoice) {
            speaker = {
              ...speaker,
              name: shouldUpgradeName ? rawLabel : speaker.name,
              voiceProfile: shouldAddVoice ? seg.voiceProfile : speaker.voiceProfile,
            };
            const sIdx = currentSpeakers.findIndex((s) => s.id === speaker!.id);
            if (sIdx >= 0) currentSpeakers[sIdx] = speaker;
            if (!changedSpeakers.some((s) => s.id === speaker!.id)) {
              changedSpeakers.push(speaker);
            }
          }
        }

        const rawOffsetStart = Math.max(0, Number(seg.startOffsetSec) || 0);
        const offsetStartSec = idx === 0 ? rawOffsetStart : Math.max(prevOffsetStartSec, rawOffsetStart);
        prevOffsetStartSec = offsetStartSec;
        const offsetEndSec = Math.max(offsetStartSec + 1, Number(seg.endOffsetSec) || offsetStartSec + 2);
        const startIso = new Date(baseStartMs + offsetStartSec * 1000).toISOString();
        const endIso = new Date(baseStartMs + offsetEndSec * 1000).toISOString();
        const segHourKey = getLocalHourKey(startIso) || clip.hourKey;

        return {
          id: makeId(`seg-${String(idx).padStart(4, '0')}`),
          dateKey: getLocalDateKey(startIso),
          hourKey: segHourKey,
          chunkId,
          speakerId: speaker.id,
          startTimeIso: startIso,
          endTimeIso: endIso,
          offsetStartSec,
          offsetEndSec,
          durationSec: Math.max(1, offsetEndSec - offsetStartSec),
          text: seg.text,
          topic: idx === 0 && result.topic ? result.topic : firstSeg?.topic,
          source: firstSeg?.source || 'live',
          language: result.language || firstSeg?.language || 'nl',
          locationLabel: firstSeg?.locationLabel,
          latitude: firstSeg?.latitude,
          longitude: firstSeg?.longitude,
        };
      });

      if (Array.isArray(result.speakerUpdates) && result.speakerUpdates.length > 0) {
        const mergeStringList = (existing: string[] = [], incoming: string[] = []) => {
          const seen = new Set(existing.map((x) => x.trim().toLowerCase()).filter(Boolean));
          const next = [...existing];
          for (const raw of incoming) {
            const clean = raw.trim();
            if (clean && !seen.has(clean.toLowerCase())) {
              seen.add(clean.toLowerCase());
              next.push(clean);
            }
          }
          return next;
        };

        for (const upd of result.speakerUpdates) {
          const idx = currentSpeakers.findIndex(
            (s) =>
              s.id === upd.speakerId ||
              (upd.speakerLabel && s.name.toLowerCase() === upd.speakerLabel.trim().toLowerCase())
          );
          if (idx < 0) continue;
          const prevSp = currentSpeakers[idx];
          const prevCard = prevSp.infoCard || {};
          const nextChildren = mergeStringList(prevCard.children, upd.children);
          const nextHobbies = mergeStringList(prevCard.hobbies, upd.hobbies);
          const incomingNotes = upd.notes?.trim();
          const prevNotes = prevCard.notes?.trim();
          let nextNotes = prevNotes;
          if (incomingNotes) {
            if (!prevNotes) nextNotes = incomingNotes;
            else if (!prevNotes.toLowerCase().includes(incomingNotes.toLowerCase())) {
              nextNotes = `${prevNotes}\n${incomingNotes}`;
            }
          }
          const nextCard: SpeakerInfoCard = {
            ...prevCard,
            ...(upd.partnerName?.trim() ? { partnerName: upd.partnerName.trim() } : {}),
            ...(upd.address?.trim() ? { address: upd.address.trim() } : {}),
            ...(nextChildren.length > 0 ? { children: nextChildren } : {}),
            ...(nextHobbies.length > 0 ? { hobbies: nextHobbies } : {}),
            ...(nextNotes ? { notes: nextNotes } : {}),
          };
          const upgradedName =
            upd.speakerLabel?.trim() &&
            isGenericSpeakerName(prevSp.name, prevSp.id) &&
            !isGenericSpeakerName(upd.speakerLabel, prevSp.id)
              ? upd.speakerLabel.trim()
              : prevSp.name;
          const updatedSpeaker: SpeakerProfile = {
            ...prevSp,
            name: upgradedName,
            infoCard: Object.keys(nextCard).length > 0 ? nextCard : prevSp.infoCard,
          };
          currentSpeakers[idx] = updatedSpeaker;
          const existingChangeIdx = changedSpeakers.findIndex((s) => s.id === updatedSpeaker.id);
          if (existingChangeIdx >= 0) changedSpeakers[existingChangeIdx] = updatedSpeaker;
          else changedSpeakers.push(updatedSpeaker);
        }
      }

      const oldIds = existingForClip.map((s) => s.id);
      const oldIdSet = new Set(oldIds);

      if (changedSpeakers.length > 0) {
        setSpeakers(currentSpeakers);
        speakersRef.current = currentSpeakers;
        await saveSpeakers(changedSpeakers);
      }

      setSegments((prev) =>
        [...prev.filter((s) => !oldIdSet.has(s.id)), ...newSegments].sort(compareSegmentsChronologically)
      );
      await Promise.all(oldIds.map((id) => removeSegment(id)));
      await saveSegments(newSegments);
      return newSegments.length;
    },
    []
  );

  const handleDeleteSegment = useCallback(async (id: string) => {
    setSegments((prev) => prev.filter((seg) => seg.id !== id));
    setActivePlayback((curr) => (curr?.segmentId === id ? null : curr));
    await removeSegment(id);
  }, []);

  const handleUpdateSpeaker = useCallback(async (speaker: SpeakerProfile) => {
    setSpeakers((prev) => prev.map((s) => (s.id === speaker.id ? speaker : s)));
    await saveSpeaker(speaker);
  }, []);

  const handleRenameSpeaker = useCallback(
    async (speakerId: string, newName: string) => {
      const clean = newName.trim();
      if (!clean) return;
      const currentSpeakers = speakersRef.current;
      const duplicate = currentSpeakers.find(
        (s) => s.id !== speakerId && s.name.trim().toLowerCase() === clean.toLowerCase()
      );
      if (duplicate) {
        const sourceSpeaker = currentSpeakers.find((s) => s.id === speakerId);
        let mergedTarget: SpeakerProfile = duplicate;
        if (sourceSpeaker) {
          const sCard = sourceSpeaker.infoCard || {};
          const tCard = duplicate.infoCard || {};
          const mergeList = (a: string[] = [], b: string[] = []) => {
            const seen = new Set(a.map((x) => x.trim().toLowerCase()).filter(Boolean));
            const out = [...a];
            for (const item of b) {
              const itemClean = item.trim();
              if (itemClean && !seen.has(itemClean.toLowerCase())) {
                seen.add(itemClean.toLowerCase());
                out.push(itemClean);
              }
            }
            return out;
          };
          const mergedChildren = mergeList(tCard.children, sCard.children);
          const mergedHobbies = mergeList(tCard.hobbies, sCard.hobbies);
          const mergedNotes = [tCard.notes?.trim(), sCard.notes?.trim()]
            .filter((n): n is string => Boolean(n))
            .filter((n, i, arr) => arr.findIndex((x) => x.toLowerCase() === n.toLowerCase()) === i)
            .join('\n');
          const combinedCard: SpeakerInfoCard = {
            ...(tCard.partnerName || sCard.partnerName ? { partnerName: tCard.partnerName || sCard.partnerName } : {}),
            ...(tCard.address || sCard.address ? { address: tCard.address || sCard.address } : {}),
            ...(mergedChildren.length > 0 ? { children: mergedChildren } : {}),
            ...(mergedHobbies.length > 0 ? { hobbies: mergedHobbies } : {}),
            ...(mergedNotes ? { notes: mergedNotes } : {}),
          };
          mergedTarget = {
            ...duplicate,
            avatarDataUrl: duplicate.avatarDataUrl || sourceSpeaker.avatarDataUrl,
            voiceProfile: duplicate.voiceProfile || sourceSpeaker.voiceProfile,
            infoCard: Object.keys(combinedCard).length > 0 ? combinedCard : duplicate.infoCard,
          };
        }
        const affected: TranscriptSegment[] = [];
        setSegments((prev) =>
          prev.map((seg) => {
            if (seg.speakerId !== speakerId) return seg;
            const next = { ...seg, speakerId: duplicate.id };
            affected.push(next);
            return next;
          })
        );
        setSpeakers((prev) =>
          prev
            .filter((s) => s.id !== speakerId)
            .map((s) => (s.id === duplicate.id ? mergedTarget : s))
        );
        if (affected.length > 0) await saveSegments(affected);
        await saveSpeaker(mergedTarget);
        await removeSpeaker(speakerId);
        showNotice(`Alle fragmenten samengevoegd onder ${duplicate.name}`);
        return;
      }

      let updated: SpeakerProfile | undefined;
      setSpeakers((prev) =>
        prev.map((s) => {
          if (s.id !== speakerId) return s;
          updated = { ...s, name: clean };
          return updated;
        })
      );
      if (updated) {
        await saveSpeaker(updated);
        showNotice(`Spreker overal aangepast naar ${clean}`);
      }
    },
    [showNotice]
  );

  const handleMergeSpeakers = useCallback(
    async (sourceId: string, targetId: string) => {
      if (sourceId === targetId) return;
      const sourceSpeaker = speakersRef.current.find((s) => s.id === sourceId);
      const targetSpeaker = speakersRef.current.find((s) => s.id === targetId);
      let mergedTarget: SpeakerProfile | undefined;

      if (sourceSpeaker && targetSpeaker) {
        const sCard = sourceSpeaker.infoCard || {};
        const tCard = targetSpeaker.infoCard || {};
        const mergeList = (a: string[] = [], b: string[] = []) => {
          const seen = new Set(a.map((x) => x.trim().toLowerCase()).filter(Boolean));
          const out = [...a];
          for (const item of b) {
            const clean = item.trim();
            if (clean && !seen.has(clean.toLowerCase())) {
              seen.add(clean.toLowerCase());
              out.push(clean);
            }
          }
          return out;
        };
        const mergedChildren = mergeList(tCard.children, sCard.children);
        const mergedHobbies = mergeList(tCard.hobbies, sCard.hobbies);
        const mergedNotes = [tCard.notes?.trim(), sCard.notes?.trim()]
          .filter((n): n is string => Boolean(n))
          .filter((n, i, arr) => arr.findIndex((x) => x.toLowerCase() === n.toLowerCase()) === i)
          .join('\n');
        const combinedCard: SpeakerInfoCard = {
          ...(tCard.partnerName || sCard.partnerName
            ? { partnerName: tCard.partnerName || sCard.partnerName }
            : {}),
          ...(tCard.address || sCard.address
            ? { address: tCard.address || sCard.address }
            : {}),
          ...(mergedChildren.length > 0 ? { children: mergedChildren } : {}),
          ...(mergedHobbies.length > 0 ? { hobbies: mergedHobbies } : {}),
          ...(mergedNotes ? { notes: mergedNotes } : {}),
        };
        const hasCard = Object.keys(combinedCard).length > 0;
        mergedTarget = {
          ...targetSpeaker,
          avatarDataUrl: targetSpeaker.avatarDataUrl || sourceSpeaker.avatarDataUrl,
          voiceProfile: targetSpeaker.voiceProfile || sourceSpeaker.voiceProfile,
          infoCard: hasCard ? combinedCard : targetSpeaker.infoCard,
        };
      }

      const affected: TranscriptSegment[] = [];
      setSegments((prev) =>
        prev.map((seg) => {
          if (seg.speakerId !== sourceId) return seg;
          const next = { ...seg, speakerId: targetId };
          affected.push(next);
          return next;
        })
      );
      setSpeakers((prev) =>
        prev
          .filter((s) => s.id !== sourceId)
          .map((s) => (mergedTarget && s.id === targetId ? mergedTarget : s))
      );
      await saveSegments(affected);
      if (mergedTarget) await saveSpeaker(mergedTarget);
      await removeSpeaker(sourceId);
      showNotice('Sprekers samengevoegd');
    },
    [showNotice]
  );

  const handleGenerateSummary = useCallback(async () => {
    const daySegs = segments
      .filter((s) => s.dateKey === selectedDate)
      .sort((a, b) => a.startTimeIso.localeCompare(b.startTimeIso));
    if (daySegs.length === 0) return;

    setIsSummarizing(true);
    setErrorMessage(null);
    try {
      const spMap = new Map(speakers.map((s) => [s.id, s.name]));
      const res = await requestDaySummary({
        dateLabel: formatDutchDate(selectedDate),
        transcriptLines: daySegs.map((s) => ({
          time: formatShortTime(s.startTimeIso),
          speaker: spMap.get(s.speakerId) || s.speakerId,
          text: s.text,
        })),
      });
      const summaryObj: DaySummary = {
        dateKey: selectedDate,
        ...res,
        generatedAt: new Date().toISOString(),
      };
      await saveSummary(summaryObj);
      setSummaries((prev) => [...prev.filter((s) => s.dateKey !== selectedDate), summaryObj]);
    } catch (err) {
      setErrorMessage(err instanceof Error ? err.message : 'Kon dagoverzicht niet maken.');
    } finally {
      setIsSummarizing(false);
    }
  }, [segments, selectedDate, speakers]);

  const handleRetryQueue = useCallback(async () => {
    if (retryTimerRef.current !== null) {
      window.clearTimeout(retryTimerRef.current);
      retryTimerRef.current = null;
    }
    setQueueWaitNotice(null);
    const resetItems = queue.map((item) =>
      item.status === 'error'
        ? { ...item, status: 'queued' as const, attempts: 0, errorMessage: undefined }
        : item
    );
    setQueue(resetItems);
    for (const item of resetItems) {
      await savePendingChunk(item);
    }
    setErrorMessage(null);
    setQueueTrigger((n) => n + 1);
  }, [queue]);

  const handleRemoveQueueItem = useCallback(async (id: string) => {
    setQueue((prev) => prev.filter((item) => item.id !== id));
    await removePendingChunk(id);
  }, []);

  const handleClearQueue = useCallback(async () => {
    if (retryTimerRef.current !== null) {
      window.clearTimeout(retryTimerRef.current);
      retryTimerRef.current = null;
    }
    setQueueWaitNotice(null);
    const items = [...queue];
    setQueue([]);
    for (const item of items) {
      await removePendingChunk(item.id);
    }
    showNotice('Wachtrij geleegd');
  }, [queue, showNotice]);

  const handleClearAudioOnly = useCallback(async () => {
    setActivePlayback(null);
    await clearAudioClips();
    setAudioClipMeta([]);
    showNotice('Audiofragmenten gewist, tekst behouden');
  }, [showNotice]);

  const handleClearAll = useCallback(async () => {
    setActivePlayback(null);
    await clearAllData();
    setSegments([]);
    setSpeakers([]);
    setSummaries([]);
    setAudioClipMeta([]);
    setQueue([]);
    setSelectedDate(getLocalDateKey());
    showNotice('Lokaal archief gewist');
  }, [showNotice]);

  const handleQuickExportTxt = useCallback(() => {
    const daySegs = segments.filter((s) => s.dateKey === selectedDate);
    if (daySegs.length === 0) return;
    const summary = summaries.find((s) => s.dateKey === selectedDate);
    const { content, mimeType, filename } = buildExportContent(
      'txt',
      selectedDate,
      daySegs,
      speakers,
      summary
    );
    downloadExportFile(content, mimeType, filename);
  }, [segments, selectedDate, speakers, summaries]);

  const handleExportHourTxt = useCallback(
    (dateKey: string, hourKey: string) => {
      const hourSegs = segments.filter(
        (s) => s.dateKey === dateKey && getSegmentHourKey(s) === hourKey
      );
      if (hourSegs.length === 0) return;
      const { content, mimeType, filename } = buildExportContent(
        'txt',
        dateKey,
        hourSegs,
        speakers,
        undefined,
        hourKey
      );
      downloadExportFile(content, mimeType, filename);
    },
    [segments, speakers]
  );

  const todayKey = getLocalDateKey();
  const dateKeys = useMemo(() => {
    const set = new Set<string>([todayKey]);
    for (const seg of segments) set.add(seg.dateKey);
    return Array.from(set).sort((a, b) => b.localeCompare(a));
  }, [segments, todayKey]);

  const todaySegments = useMemo(
    () => segments.filter((s) => s.dateKey === todayKey),
    [segments, todayKey]
  );

  const todaySeconds = useMemo(
    () => todaySegments.reduce((acc, s) => acc + s.durationSec, 0),
    [todaySegments]
  );

  const todaySpeakerCount = useMemo(
    () => new Set(todaySegments.map((s) => s.speakerId)).size,
    [todaySegments]
  );

  const availableClipIds = useMemo(
    () => new Set(audioClipMeta.map((c) => c.id)),
    [audioClipMeta]
  );

  const audioClipsByHour = useMemo(() => {
    const grouped = new Map<string, AudioClipMeta[]>();
    for (const c of audioClipMeta) {
      const list = grouped.get(c.hourKey) || [];
      list.push(c);
      grouped.set(c.hourKey, list);
    }
    const deduped = new Map<string, AudioClipMeta[]>();
    for (const [hk, list] of grouped.entries()) {
      const nonBundled = list.filter((c) => !c.id.startsWith('bundle-'));
      const chosen = (nonBundled.length > 0 ? nonBundled : list).sort((a, b) =>
        a.startTimeIso.localeCompare(b.startTimeIso)
      );
      deduped.set(hk, chosen);
    }
    return deduped;
  }, [audioClipMeta]);

  const audioHourKeys = useMemo(
    () => new Set(audioClipsByHour.keys()),
    [audioClipsByHour]
  );

  const handlePlayHourAudio = useCallback(
    async (hourKey: string) => {
      const metas = audioClipsByHour.get(hourKey);
      if (!metas || metas.length === 0) {
        setErrorMessage('Geen ongeknipte audio beschikbaar voor dit uur.');
        return;
      }

      setLoadingHourAudioKey(hourKey);
      try {
        const clips = (await Promise.all(metas.map((m) => getAudioClip(m.id)))).filter(
          (c): c is NonNullable<typeof c> => Boolean(c && c.blob.size > 0)
        );
        if (clips.length === 0) {
          setErrorMessage('Opgeslagen audioblokken konden niet worden geladen.');
          return;
        }

        const dateKey = hourKey.split('T')[0] || '';
        const title = `Volledig uur · ${formatDutchDate(dateKey)} (${formatHourRange(hourKey)})`;

        if (clips.length === 1) {
          const only = clips[0];
          setActivePlayback({
            segmentId: `hour-${hourKey}`,
            chunkId: only.id,
            offsetStartSec: 0,
            offsetEndSec: only.durationSec,
            playFullClip: true,
            customBlob: only.blob,
            customTitle: title,
          });
          return;
        }

        const merged = await mergeAudioBlobsToWav(clips.map((c) => c.blob));
        if (merged) {
          setActivePlayback({
            segmentId: `hour-${hourKey}`,
            chunkId: clips[0].id,
            offsetStartSec: 0,
            offsetEndSec: merged.durationSec,
            playFullClip: true,
            customBlob: merged.blob,
            customTitle: title,
          });
        } else {
          const first = clips[0];
          setActivePlayback({
            segmentId: `hour-${hourKey}`,
            chunkId: first.id,
            offsetStartSec: 0,
            offsetEndSec: first.durationSec,
            playFullClip: true,
            customBlob: first.blob,
            customTitle: `${title} (deel 1/${clips.length})`,
          });
        }
      } catch {
        setErrorMessage('Kon 1-uur audioblok niet samenvoegen om af te spelen.');
      } finally {
        setLoadingHourAudioKey(null);
      }
    },
    [audioClipsByHour]
  );

  const activePlaybackSegment = useMemo(
    () => (activePlayback ? segments.find((s) => s.id === activePlayback.segmentId) : undefined),
    [activePlayback, segments]
  );

  const activePlaybackSpeaker = useMemo(
    () =>
      activePlayback?.customTitle ||
      (activePlaybackSegment
        ? speakers.find((sp) => sp.id === activePlaybackSegment.speakerId)?.name ||
          activePlaybackSegment.speakerId
        : undefined),
    [activePlayback?.customTitle, activePlaybackSegment, speakers]
  );

  const processingCount = queue.filter((q) => q.status === 'processing').length;
  const errorCount = queue.filter((q) => q.status === 'error').length;
  const selectedSummary = summaries.find((s) => s.dateKey === selectedDate);

  const navItems: Array<{ id: AppTab; label: string; icon: typeof Mic }> = [
    { id: 'record', label: 'Opnemen', icon: Mic },
    { id: 'timeline', label: 'Tijdlijn', icon: AlignLeft },
    { id: 'speakers', label: 'Sprekers', icon: Users },
  ];

  return (
    <div className="relative min-h-screen bg-[#F5F5F7] dark:bg-[#000000] text-[#1D1D1F] dark:text-[#F5F5F7] flex flex-col transition-colors duration-300">
      {/* Subtle Ambient Backdrop for Liquid Glass Refraction */}
      <div aria-hidden="true" className="pointer-events-none fixed inset-0 overflow-hidden">
        <div className="absolute -top-32 -left-24 h-[420px] w-[420px] rounded-full bg-[#007AFF]/[0.09] dark:bg-[#0A84FF]/[0.14] blur-[95px]" />
        <div className="absolute top-[38%] -right-32 h-[380px] w-[380px] rounded-full bg-[#5AC8FA]/[0.08] dark:bg-[#0A84FF]/[0.09] blur-[110px]" />
        <div className="absolute -bottom-32 left-[22%] h-[340px] w-[340px] rounded-full bg-[#007AFF]/[0.06] dark:bg-[#5E5CE6]/[0.08] blur-[100px]" />
      </div>

      {/* Top Bar — 3-Zone Contract */}
      <header className="sticky top-0 z-30 h-[52px] lg:h-[64px] liquid-glass-strong border-x-0 border-t-0 pt-safe">
        <div className="max-w-7xl mx-auto h-full px-4 sm:px-6 flex items-center justify-between gap-6 lg:gap-8">
          {activeTab === 'record' ? (
            <button
              type="button"
              onClick={refreshCurrentLocation}
              title="Tik om huidige locatie te vernieuwen"
              className="flex items-center gap-1.5 min-w-0 max-w-[65vw] sm:max-w-xs text-sm font-medium text-[#1D1D1F] dark:text-[#F5F5F7] hover:text-[#007AFF] dark:hover:text-[#0A84FF] transition-colors cursor-pointer"
            >
              <MapPin className="w-4 h-4 text-[#007AFF] dark:text-[#0A84FF] shrink-0" />
              <span className="truncate">
                {recorder.activeLocationLabel ||
                  currentLocationLabel ||
                  (locationLoading ? 'Locatie ophalen...' : 'Locatie onbekend')}
              </span>
            </button>
          ) : (
            <button
              type="button"
              onClick={() => setActiveTab('record')}
              className="flex items-center gap-2.5 text-lg font-bold tracking-tight text-[#1D1D1F] dark:text-white whitespace-nowrap shrink-0 cursor-pointer"
            >
              <img
                src="/mike-drop-logo.png"
                alt="Mike Drop logo"
                className="w-8 h-8 object-contain shrink-0"
              />
              <span>Mike Drop</span>
            </button>
          )}

          <nav className="hidden lg:flex items-center gap-7 text-sm font-medium">
            {navItems.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveTab(item.id)}
                className={`whitespace-nowrap shrink-0 py-1 transition-colors cursor-pointer ${
                  activeTab === item.id
                    ? 'text-[#007AFF] dark:text-[#0A84FF] border-b-2 border-[#007AFF] dark:border-[#0A84FF]'
                    : 'text-black/55 dark:text-white/60 hover:text-[#1D1D1F] dark:hover:text-white border-b-2 border-transparent'
                }`}
              >
                {item.label}
              </button>
            ))}
          </nav>

          <div className="flex items-center gap-1.5 shrink-0">
            <PWAInstallButton compact />
            <button
              type="button"
              onClick={() => {
                if (pinEnabled) {
                  setIsLocked(true);
                  setIsDecoyMode(false);
                } else {
                  setPinModalMode('setup');
                }
              }}
              className="min-w-[40px] min-h-[40px] flex items-center justify-center rounded-2xl text-black/65 dark:text-white/75 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] transition-colors cursor-pointer"
              aria-label={pinEnabled ? 'Vergrendel app' : 'Stel toegangscode in'}
              title={pinEnabled ? 'Vergrendel app' : 'Stel pincode in (6 cijfers)'}
            >
              <Lock className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => handleUpdateSettings({ darkMode: !settings.darkMode })}
              className="min-w-[40px] min-h-[40px] flex items-center justify-center rounded-2xl text-black/65 dark:text-white/75 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] transition-colors cursor-pointer"
              aria-label={settings.darkMode ? 'Schakel naar licht thema' : 'Schakel naar donker thema'}
            >
              {settings.darkMode ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
            </button>
          </div>
        </div>
      </header>

      {/* Non-intrusive Offline Banner */}
      {!isOnline && (
        <div className="bg-amber-50 dark:bg-amber-950/50 border-b border-amber-200 dark:border-amber-900/60 px-4 py-2 text-center text-xs font-medium text-amber-900 dark:text-amber-200 flex items-center justify-center gap-2">
          <WifiOff className="w-3.5 h-3.5 shrink-0" />
          <span>Offline — opnames worden veilig lokaal bewaard en later uitgeschreven.</span>
        </div>
      )}

      {/* Main Content */}
      <main
        className={`relative z-10 flex-1 w-full max-w-7xl mx-auto px-4 sm:px-6 pt-5 lg:pt-8 ${
          activePlayback ? 'pb-44 lg:pb-28' : 'pb-24 lg:pb-12'
        }`}
      >
        {activeTab === 'record' && (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 lg:gap-8 items-start">
            <div className="lg:col-span-5 lg:sticky lg:top-24">
              <RecordView
                status={recorder.status}
                sessionSeconds={recorder.sessionSeconds}
                chunkSeconds={recorder.chunkSeconds}
                secondsToNextHour={recorder.secondsToNextHour}
                bars={recorder.bars}
                estimatedDb={recorder.estimatedDb}
                peakDb={recorder.peakDb}
                liveSpeaker={recorder.liveSpeaker}
                knownSpeakers={speakers}
                wakeLockActive={recorder.wakeLockActive}
                skippedSilentChunks={recorder.skippedSilentChunks}
                todaySeconds={todaySeconds}
                todayLineCount={todaySegments.length}
                todaySpeakerCount={todaySpeakerCount}
                queueCount={queue.length}
                processingCount={processingCount}
                errorCount={errorCount}
                isOnline={isOnline}
                settings={settings}
                autoSaveFileName={autoSaveHandle?.name || null}
                availableMics={recorder.availableMics}
                activeMicLabel={recorder.activeMicLabel}
                activeMicIsHeadset={recorder.activeMicIsHeadset}
                activeLocationLabel={recorder.activeLocationLabel}
                onRefreshMics={() => void recorder.refreshMics()}
                lastNotice={queueWaitNotice || lastNotice}
                errorMessage={errorMessage}
                onStart={recorder.start}
                onPause={recorder.pause}
                onResume={recorder.resume}
                onStop={recorder.stop}
                onFlushNow={recorder.flushChunkNow}
                onUploadFile={handleUploadFile}
                onUploadFiles={handleUploadFiles}
                onUpdateSettings={handleUpdateSettings}
                onPickAutoSaveFile={handlePickAutoSaveFile}
                onClearAutoSaveFile={() => setAutoSaveHandle(null)}
                onRetryQueue={handleRetryQueue}
                onDismissError={() => setErrorMessage(null)}
                onOpenFiles={() => setActiveTab('files')}
              />
            </div>

            <div className="hidden lg:block lg:col-span-7">
              <TimelineView
                dateKeys={dateKeys}
                selectedDate={selectedDate}
                onSelectDate={setSelectedDate}
                segments={segments}
                speakers={speakers}
                availableClipIds={availableClipIds}
                activePlayback={activePlayback}
                onPlayFragment={setActivePlayback}
                onStopFragment={() => setActivePlayback(null)}
                summary={selectedSummary}
                isSummarizing={isSummarizing}
                onGenerateSummary={handleGenerateSummary}
                onUpdateSegmentText={handleUpdateSegmentText}
                onDeleteSegment={handleDeleteSegment}
                onRenameSpeaker={handleRenameSpeaker}
                onChangeSegmentSpeaker={handleChangeSegmentSpeaker}
                onReassignSegmentSpeaker={handleReassignSegmentSpeaker}
                onApplyAuditSuggestions={handleApplyAuditSuggestions}
                onRediarizeClip={handleRediarizeClip}
                onQuickExportTxt={handleQuickExportTxt}
                onExportHourTxt={handleExportHourTxt}
                audioHourKeys={audioHourKeys}
                loadingHourAudioKey={loadingHourAudioKey}
                onPlayHourAudio={(hk) => void handlePlayHourAudio(hk)}
                compactTitle
              />
            </div>
          </div>
        )}

        {activeTab === 'timeline' && (
          <div className="max-w-4xl mx-auto">
            <TimelineView
              dateKeys={dateKeys}
              selectedDate={selectedDate}
              onSelectDate={setSelectedDate}
              segments={segments}
              speakers={speakers}
              availableClipIds={availableClipIds}
              activePlayback={activePlayback}
              onPlayFragment={setActivePlayback}
              onStopFragment={() => setActivePlayback(null)}
              summary={selectedSummary}
              isSummarizing={isSummarizing}
              onGenerateSummary={handleGenerateSummary}
              onUpdateSegmentText={handleUpdateSegmentText}
              onDeleteSegment={handleDeleteSegment}
              onRenameSpeaker={handleRenameSpeaker}
              onChangeSegmentSpeaker={handleChangeSegmentSpeaker}
              onReassignSegmentSpeaker={handleReassignSegmentSpeaker}
              onApplyAuditSuggestions={handleApplyAuditSuggestions}
              onRediarizeClip={handleRediarizeClip}
              onQuickExportTxt={handleQuickExportTxt}
              onExportHourTxt={handleExportHourTxt}
              audioHourKeys={audioHourKeys}
              loadingHourAudioKey={loadingHourAudioKey}
              onPlayHourAudio={(hk) => void handlePlayHourAudio(hk)}
            />
          </div>
        )}

        {activeTab === 'speakers' && (
          <div className="max-w-5xl mx-auto">
            <SpeakersView
              speakers={speakers}
              segments={segments}
              onUpdateSpeaker={handleUpdateSpeaker}
              onMergeSpeakers={handleMergeSpeakers}
            />
          </div>
        )}

        {activeTab === 'files' && (
          <div className="max-w-4xl mx-auto space-y-4">
            <div className="flex items-center justify-between gap-3">
              <button
                type="button"
                onClick={() => setActiveTab('record')}
                className="inline-flex items-center gap-1.5 text-sm font-medium text-[#007AFF] dark:text-[#0A84FF] hover:opacity-80 transition cursor-pointer"
              >
                <ArrowLeft className="w-4 h-4" />
                <span>Terug naar opnemen</span>
              </button>
              <span className="text-xs font-medium text-black/50 dark:text-white/55">
                Bestanden &amp; instellingen
              </span>
            </div>
            <FilesView
              dateKeys={dateKeys}
              segments={segments}
              speakers={speakers}
              summaries={summaries}
              audioClipMeta={audioClipMeta}
              queue={queue}
              autoSaveFileName={autoSaveHandle?.name || null}
              audioArchiveDirName={audioArchiveDir?.name || null}
              pinEnabled={pinEnabled}
              autoLockEnabled={autoLockEnabled}
              biometricSupported={biometricSupported}
              biometricEnabled={biometricEnabled}
              onSetupPin={() => setPinModalMode('setup')}
              onChangePin={() => setPinModalMode('change')}
              onRemovePin={() => {
                clearPin();
                setPinEnabled(false);
                setBiometricEnabled(false);
                setIsLocked(false);
                showNotice('Toegangscode verwijderd');
              }}
              onToggleAutoLock={(enabled) => {
                setAutoLockEnabled(enabled);
                setAutoLockOnHide(enabled);
              }}
              onToggleBiometric={() => {
                if (biometricEnabled) {
                  clearBiometricUnlock();
                  setBiometricEnabled(false);
                  showNotice('Vingerafdruk uitgeschakeld');
                } else {
                  void registerBiometricUnlock().then((res) => {
                    if (res.ok) {
                      setBiometricEnabled(true);
                      showNotice('Vingerafdruk geactiveerd');
                    } else if (res.error) {
                      setErrorMessage(res.error);
                    }
                  });
                }
              }}
              onLockNow={() => {
                setIsLocked(true);
                setIsDecoyMode(false);
              }}
              onPickAutoSaveFile={handlePickAutoSaveFile}
              onClearAutoSaveFile={() => setAutoSaveHandle(null)}
              onPickAudioArchiveDir={() => {
                void pickAudioArchiveDirectory().then((handle) => {
                  if (handle) {
                    audioArchiveDirRef.current = handle;
                    setAudioArchiveDir(handle);
                    showNotice(`Audiomap gekoppeld: ${handle.name}/Daglog`);
                  }
                });
              }}
              onClearAudioArchiveDir={() => {
                audioArchiveDirRef.current = null;
                setAudioArchiveDir(null);
              }}
              onDownloadHourAudio={(hourKey) => {
                const matching = audioClipsByHour.get(hourKey) || [];
                if (matching.length === 0) return;
                void (async () => {
                  for (const meta of matching) {
                    const clip = await getAudioClip(meta.id);
                    if (clip) {
                      downloadAudioClipBlob(clip);
                    }
                  }
                  showNotice(
                    `${matching.length} ${matching.length === 1 ? 'audiobestand' : 'audiobestanden'} gedownload`
                  );
                })();
              }}
              onPlayHourAudio={(hk) => void handlePlayHourAudio(hk)}
              loadingHourAudioKey={loadingHourAudioKey}
              onRetryQueue={handleRetryQueue}
              onRemoveQueueItem={handleRemoveQueueItem}
              onClearQueue={handleClearQueue}
              onImportAudioFiles={(files) => void handleUploadFiles(files)}
              onClearAudioOnly={handleClearAudioOnly}
              onClearAll={handleClearAll}
            />
          </div>
        )}
      </main>

      {/* Active Audio Fragment Playback Bar */}
      {activePlayback && (
        <div className="fixed bottom-[76px] lg:bottom-6 left-4 right-4 z-40 max-w-2xl mx-auto">
          <AudioPlayerBar
            target={activePlayback}
            speakerLabel={activePlaybackSpeaker}
            excerpt={activePlaybackSegment?.text}
            onClose={() => setActivePlayback(null)}
          />
        </div>
      )}

      {/* Decoy Mode (opened via 123456 PIN; real recording continues silently in background) */}
      {isDecoyMode && !isLocked && (
        <div className="fixed inset-0 z-40 overflow-y-auto">
          <DecoyRecordView
            darkMode={settings.darkMode}
            onToggleDarkMode={() => handleUpdateSettings({ darkMode: !settings.darkMode })}
            onLock={() => {
              setIsLocked(true);
              setIsDecoyMode(false);
            }}
          />
        </div>
      )}

      {/* PIN / Fingerprint Lock Overlay (never interrupts ongoing recording) */}
      {isLocked && pinEnabled && (
        <PinLockScreen
          mode="unlock"
          isRecordingActive={recorder.status === 'recording'}
          biometricAvailable={biometricSupported && biometricEnabled}
          onBiometricUnlock={authenticateBiometricUnlock}
          onSuccess={() => {
            setIsLocked(false);
            setIsDecoyMode(false);
          }}
          onDecoyUnlock={() => {
            setIsLocked(false);
            setIsDecoyMode(true);
          }}
        />
      )}

      {pinModalMode && (
        <PinLockScreen
          mode={pinModalMode}
          onSuccess={() => {
            setPinEnabled(true);
            setAutoLockEnabled(getAutoLockOnHide());
            setPinModalMode(null);
            showNotice(
              pinModalMode === 'change' ? 'Toegangscode bijgewerkt' : 'Toegangscode ingesteld'
            );
          }}
          onCancel={() => setPinModalMode(null)}
        />
      )}

      {importProgress && (
        <div className="fixed inset-0 z-50 bg-black/60 backdrop-blur-sm flex items-center justify-center p-4">
          <div className="liquid-glass w-full max-w-md p-6 rounded-3xl space-y-4 shadow-2xl bg-white/90 dark:bg-zinc-900/90 border border-white/20">
            <div className="flex items-center justify-between">
              <h3 className="text-base font-semibold text-zinc-900 dark:text-zinc-100">
                Audio importeren & uitschrijven
              </h3>
              <span className="text-xs font-bold text-[#007AFF] dark:text-[#0A84FF]">
                {importProgress.percent}%
              </span>
            </div>
            <p className="text-xs text-zinc-600 dark:text-zinc-300 truncate">
              {importProgress.fileName}
            </p>
            <div className="w-full bg-zinc-200 dark:bg-zinc-800 rounded-full h-2.5 overflow-hidden">
              <div
                className="bg-[#007AFF] dark:bg-[#0A84FF] h-2.5 rounded-full transition-all duration-300"
                style={{ width: `${importProgress.percent}%` }}
              />
            </div>
            <p className="text-xs text-zinc-500 dark:text-zinc-400 font-medium">
              {importProgress.stepText}
            </p>
            <p className="text-[11px] text-zinc-400 dark:text-zinc-500 italic">
              Het originele bestand op je apparaat blijft volledig ongewijzigd (alleen-lezen).
            </p>
          </div>
        </div>
      )}

      {/* Mobile Fixed Bottom Tab Bar */}
      <nav
        aria-label="Hoofdnavigatie"
        className="lg:hidden fixed bottom-0 left-0 right-0 z-40 liquid-glass-strong border-x-0 border-b-0 pb-safe"
      >
        <div className="grid grid-cols-3 items-center h-16">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveTab(item.id)}
                className={`min-h-[48px] flex flex-col items-center justify-center gap-1 transition-colors cursor-pointer ${
                  active
                    ? 'text-[#007AFF] dark:text-[#0A84FF]'
                    : 'text-black/50 dark:text-white/55'
                }`}
              >
                <Icon className="w-5 h-5" strokeWidth={active ? 2.25 : 1.75} />
                <span className="text-[11px] font-medium tracking-tight">{item.label}</span>
              </button>
            );
          })}
        </div>
      </nav>
    </div>
  );
}
