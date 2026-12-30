import { useCallback, useEffect, useRef, useState } from 'react';
import type { RecorderSettings, SpeakerProfile } from '../types';
import { getLocalHourKey } from '../lib/storage';
import { identifyLiveSpeaker } from '../lib/api';
import { captureLocationInfo, type CapturedLocation } from '../lib/location';

export interface ReadyChunkPayload {
  blob: Blob;
  mimeType: string;
  startTimeIso: string;
  hourKey: string;
  durationSec: number;
  skippedAsSilence: boolean;
  endedByHourSplit: boolean;
  locationLabel?: string;
  latitude?: number;
  longitude?: number;
}

export interface LiveSpeakerState {
  speakerId: string;
  speakerLabel: string;
  confidence: 'hoog' | 'gemiddeld' | 'laag';
  detectedAt: number;
}

export interface AudioInputOption {
  deviceId: string;
  label: string;
  isHeadset: boolean;
  qualityRank: number;
}

const HEADSET_KEYWORDS =
  /airpods|buds|earbuds|oortjes|headset|headphone|bluetooth|wireless|hands[- ]?free|jabra|sony|bose|sennheiser|beats|usb|external|extern|lavalier|mic/i;
const BUILTIN_KEYWORDS = /built[- ]?in|internal|interne|telefoon|phone mic|speakerphone|default|standaard/i;

function rankAudioInput(label: string): { isHeadset: boolean; qualityRank: number } {
  const lower = label.toLowerCase();
  if (/usb|lavalier|rode|shure|blue yeti|condenser|studio/.test(lower)) {
    return { isHeadset: true, qualityRank: 100 };
  }
  if (/airpods|buds|earbuds|oortjes|headset|headphone|jabra|sony|bose|sennheiser|beats|bluetooth|wireless|hands[- ]?free/.test(lower)) {
    return { isHeadset: true, qualityRank: 85 };
  }
  if (/external|extern|wired|kabel/.test(lower)) {
    return { isHeadset: true, qualityRank: 75 };
  }
  if (BUILTIN_KEYWORDS.test(lower)) {
    return { isHeadset: false, qualityRank: 20 };
  }
  if (HEADSET_KEYWORDS.test(lower)) {
    return { isHeadset: true, qualityRank: 60 };
  }
  return { isHeadset: false, qualityRank: 40 };
}

function pickBestMic(
  mics: AudioInputOption[],
  mode: RecorderSettings['micMode'],
  preferredMicId: string
): AudioInputOption | undefined {
  if (mics.length === 0) return undefined;
  if (mode === 'device' && preferredMicId) {
    const exact = mics.find((m) => m.deviceId === preferredMicId);
    if (exact) return exact;
  }
  if (mode === 'headset') {
    const headset = [...mics]
      .filter((m) => m.isHeadset)
      .sort((a, b) => b.qualityRank - a.qualityRank)[0];
    if (headset) return headset;
  }
  return [...mics].sort((a, b) => b.qualityRank - a.qualityRank)[0];
}

interface UseContinuousRecorderOptions {
  settings: RecorderSettings;
  knownSpeakers?: SpeakerProfile[];
  isOnline?: boolean;
  onChunkReady: (payload: ReadyChunkPayload) => void;
  onHourBoundary?: (previousHourKey: string) => void;
  onSpeakerVoiceProfileDiscovered?: (speakerId: string, voiceProfile: string) => void;
  onError: (message: string) => void;
}

function chooseMimeType(): string {
  if (typeof MediaRecorder === 'undefined') return '';
  const candidates = [
    'audio/webm;codecs=opus',
    'audio/webm',
    'audio/mp4',
    'audio/ogg;codecs=opus',
    'audio/ogg',
  ];
  for (const type of candidates) {
    if (MediaRecorder.isTypeSupported(type)) return type;
  }
  return '';
}

interface WakeLockSentinelLike {
  release: () => Promise<void>;
}

const WAVE_BARS = 32;

export function useContinuousRecorder({
  settings,
  knownSpeakers = [],
  isOnline = true,
  onChunkReady,
  onHourBoundary,
  onSpeakerVoiceProfileDiscovered,
  onError,
}: UseContinuousRecorderOptions) {
  const [status, setStatus] = useState<'idle' | 'recording' | 'paused'>('idle');
  const [sessionSeconds, setSessionSeconds] = useState(0);
  const [chunkSeconds, setChunkSeconds] = useState(0);
  const [secondsToNextHour, setSecondsToNextHour] = useState(0);
  const [audioLevel, setAudioLevel] = useState(0); // 0..1
  const [estimatedDb, setEstimatedDb] = useState(0);
  const [peakDb, setPeakDb] = useState(0);
  const [liveSpeaker, setLiveSpeaker] = useState<LiveSpeakerState | null>(null);
  const [bars, setBars] = useState<number[]>(() => Array(WAVE_BARS).fill(0.08));
  const [wakeLockActive, setWakeLockActive] = useState(false);
  const [skippedSilentChunks, setSkippedSilentChunks] = useState(0);
  const [availableMics, setAvailableMics] = useState<AudioInputOption[]>([]);
  const [activeMicLabel, setActiveMicLabel] = useState<string>('Standaard microfoon');
  const [activeMicIsHeadset, setActiveMicIsHeadset] = useState(false);
  const [activeLocationLabel, setActiveLocationLabel] = useState<string>('');

  const streamRef = useRef<MediaStream | null>(null);
  const sourceStreamsRef = useRef<MediaStream[]>([]);
  const mixerCtxRef = useRef<AudioContext | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const probeRecorderRef = useRef<MediaRecorder | null>(null);
  const probeIntervalRef = useRef<number | null>(null);
  const probingRef = useRef(false);
  const recentSpeechAtRef = useRef(0);
  const lastSilenceAtRef = useRef(0);
  const lastProbeAtRef = useRef(0);
  const rateLimitedUntilRef = useRef(0);
  const pendingProbeReasonRef = useRef<'speech_start' | 'voice_shift' | null>(null);
  const smoothedCentroidRef = useRef(0);
  const voiceBaselineCentroidRef = useRef(0);
  const shiftAccumMsRef = useRef(0);
  const lastShiftCheckAtRef = useRef(0);
  const liveSpeakerRef = useRef<LiveSpeakerState | null>(null);
  const peakDbRef = useRef(0);
  const audioCtxRef = useRef<AudioContext | null>(null);
  const analyserRef = useRef<AnalyserNode | null>(null);
  const wakeLockRef = useRef<WakeLockSentinelLike | null>(null);
  const rafRef = useRef<number | null>(null);
  const timerRef = useRef<number | null>(null);
  const rotatingRef = useRef(false);
  const recoveringRef = useRef(false);
  const recoverStreamRef = useRef<() => void>(() => {});
  const hourSplitReasonRef = useRef(false);
  const stopRequestedRef = useRef(false);
  const statusRef = useRef<'idle' | 'recording' | 'paused'>('idle');
  const chunkStartMsRef = useRef(0);
  const chunkHourKeyRef = useRef(getLocalHourKey());
  const chunkPeakRmsRef = useRef(0);
  const chunkSpeechFramesRef = useRef(0);
  const chunkMimeRef = useRef('audio/webm');
  const locationInfoRef = useRef<CapturedLocation>({ label: '' });
  const chunkLocationInfoRef = useRef<CapturedLocation>({ label: '' });
  const settingsRef = useRef(settings);
  const knownSpeakersRef = useRef(knownSpeakers);
  const isOnlineRef = useRef(isOnline);
  const onChunkReadyRef = useRef(onChunkReady);
  const onHourBoundaryRef = useRef(onHourBoundary);
  const onVoiceProfileRef = useRef(onSpeakerVoiceProfileDiscovered);
  const onErrorRef = useRef(onError);

  useEffect(() => {
    settingsRef.current = settings;
  }, [settings]);

  useEffect(() => {
    knownSpeakersRef.current = knownSpeakers;
  }, [knownSpeakers]);

  useEffect(() => {
    isOnlineRef.current = isOnline;
  }, [isOnline]);

  useEffect(() => {
    onChunkReadyRef.current = onChunkReady;
  }, [onChunkReady]);

  useEffect(() => {
    onHourBoundaryRef.current = onHourBoundary;
  }, [onHourBoundary]);

  useEffect(() => {
    onVoiceProfileRef.current = onSpeakerVoiceProfileDiscovered;
  }, [onSpeakerVoiceProfileDiscovered]);

  useEffect(() => {
    onErrorRef.current = onError;
  }, [onError]);

  useEffect(() => {
    statusRef.current = status;
  }, [status]);

  useEffect(() => {
    liveSpeakerRef.current = liveSpeaker;
  }, [liveSpeaker]);

  const computeSecondsToNextHour = () => {
    const now = new Date();
    const nextHour = new Date(now);
    nextHour.setHours(now.getHours() + 1, 0, 0, 0);
    return Math.max(0, Math.round((nextHour.getTime() - now.getTime()) / 1000));
  };

  const refreshMics = useCallback(async (): Promise<AudioInputOption[]> => {
    if (!navigator.mediaDevices || !navigator.mediaDevices.enumerateDevices) {
      return [];
    }
    try {
      const devices = await navigator.mediaDevices.enumerateDevices();
      const inputs = devices
        .filter((d) => d.kind === 'audioinput')
        .map((d, idx) => {
          const label = d.label?.trim() || `Microfoon ${idx + 1}`;
          const { isHeadset, qualityRank } = rankAudioInput(label);
          return {
            deviceId: d.deviceId,
            label,
            isHeadset,
            qualityRank,
          };
        })
        .sort((a, b) => b.qualityRank - a.qualityRank);
      setAvailableMics(inputs);
      return inputs;
    } catch {
      return [];
    }
  }, []);

  useEffect(() => {
    void refreshMics();
    const md = navigator.mediaDevices;
    if (!md || !md.addEventListener) return;
    const onChange = () => {
      void refreshMics().then((list) => {
        if (statusRef.current === 'idle' && list.length > 0) {
          const best = pickBestMic(list, settingsRef.current.micMode, settingsRef.current.preferredMicId);
          if (best) {
            setActiveMicLabel(best.label);
            setActiveMicIsHeadset(best.isHeadset);
          }
        }
      });
    };
    md.addEventListener('devicechange', onChange);
    return () => md.removeEventListener('devicechange', onChange);
  }, [refreshMics]);

  const releaseWakeLock = useCallback(async () => {
    if (wakeLockRef.current) {
      try {
        await wakeLockRef.current.release();
      } catch {
        // ignore
      }
      wakeLockRef.current = null;
    }
    setWakeLockActive(false);
  }, []);

  const acquireWakeLock = useCallback(async () => {
    if (!settingsRef.current.keepScreenAwake) return;
    const nav = navigator as unknown as {
      wakeLock?: { request: (type: 'screen') => Promise<WakeLockSentinelLike> };
    };
    if (!nav.wakeLock) return;
    try {
      const sentinel = await nav.wakeLock.request('screen');
      wakeLockRef.current = sentinel;
      setWakeLockActive(true);
    } catch {
      setWakeLockActive(false);
    }
  }, []);

  const refreshLocationAsync = useCallback(() => {
    void captureLocationInfo().then((info) => {
      if (!info.label) return;
      locationInfoRef.current = info;
      if (!chunkLocationInfoRef.current.label) {
        chunkLocationInfoRef.current = info;
      }
      if (statusRef.current !== 'idle') {
        setActiveLocationLabel(info.label);
      }
    });
  }, []);

  const startChunkRecorder = useCallback(() => {
    const stream = streamRef.current;
    if (!stream || stopRequestedRef.current) return;

    const mimeType = chooseMimeType();
    chunkMimeRef.current = mimeType || 'audio/webm';

    let recorder: MediaRecorder;
    try {
      recorder = mimeType
        ? new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 64000 })
        : new MediaRecorder(stream);
    } catch {
      recorder = new MediaRecorder(stream);
    }

    const parts: BlobPart[] = [];
    const startedAtMs = Date.now();
    const startedHourKey = getLocalHourKey(new Date(startedAtMs));
    chunkStartMsRef.current = startedAtMs;
    chunkHourKeyRef.current = startedHourKey;
    chunkPeakRmsRef.current = 0;
    chunkSpeechFramesRef.current = 0;
    chunkLocationInfoRef.current = locationInfoRef.current;
    hourSplitReasonRef.current = false;
    setChunkSeconds(0);

    recorder.ondataavailable = (ev: BlobEvent) => {
      if (ev.data && ev.data.size > 0) {
        parts.push(ev.data);
      }
    };

    recorder.onstop = () => {
      const endedByHourSplit = hourSplitReasonRef.current;
      const durationSec = Math.max(0.5, (Date.now() - startedAtMs) / 1000);
      const blobType = recorder.mimeType || chunkMimeRef.current || 'audio/webm';
      const blob = new Blob(parts, { type: blobType });
      const hadEnoughEnergy =
        chunkPeakRmsRef.current >= settingsRef.current.silenceThreshold ||
        chunkSpeechFramesRef.current >= 4;
      const shouldSkip =
        settingsRef.current.skipSilence && !hadEnoughEnergy && durationSec >= 2;
      const resolvedLocation = chunkLocationInfoRef.current.label
        ? chunkLocationInfoRef.current
        : locationInfoRef.current;

      if (blob.size > 400 && durationSec >= 1.2) {
        if (shouldSkip) {
          setSkippedSilentChunks((prev) => prev + 1);
        }
        onChunkReadyRef.current({
          blob,
          mimeType: blobType,
          startTimeIso: new Date(startedAtMs).toISOString(),
          hourKey: startedHourKey,
          durationSec,
          skippedAsSilence: shouldSkip,
          endedByHourSplit,
          locationLabel: resolvedLocation.label || undefined,
          latitude: resolvedLocation.latitude,
          longitude: resolvedLocation.longitude,
        });
      }

      if (endedByHourSplit && onHourBoundaryRef.current) {
        onHourBoundaryRef.current(startedHourKey);
      }

      rotatingRef.current = false;
      hourSplitReasonRef.current = false;
      if (stopRequestedRef.current) {
        locationInfoRef.current = { label: '' };
        chunkLocationInfoRef.current = { label: '' };
      } else if (statusRef.current === 'recording' && !recoveringRef.current) {
        const liveTracks = streamRef.current?.getAudioTracks().filter((t) => t.readyState === 'live') ?? [];
        if (liveTracks.length > 0) {
          startChunkRecorder();
          refreshLocationAsync();
        } else {
          recoverStreamRef.current();
        }
      }
    };

    recorder.onerror = () => {
      if (!stopRequestedRef.current && statusRef.current === 'recording') {
        recoverStreamRef.current();
      }
    };

    recorderRef.current = recorder;
    try {
      recorder.start(1000);
    } catch {
      if (!stopRequestedRef.current && statusRef.current === 'recording') {
        recoverStreamRef.current();
      }
    }
  }, [refreshLocationAsync]);

  const rotateChunk = useCallback((isHourSplit = false) => {
    const recorder = recorderRef.current;
    if (!recorder || recorder.state !== 'recording' || rotatingRef.current) return;
    rotatingRef.current = true;
    hourSplitReasonRef.current = isHourSplit;
    recorder.stop();
  }, []);

  const startVisualizer = useCallback((stream: MediaStream) => {
    try {
      const AudioContextCtor =
        window.AudioContext ||
        (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      const ctx = new AudioContextCtor();
      const source = ctx.createMediaStreamSource(stream);
      const analyser = ctx.createAnalyser();
      analyser.fftSize = 256;
      analyser.smoothingTimeConstant = 0.72;
      source.connect(analyser);

      audioCtxRef.current = ctx;
      analyserRef.current = analyser;

      const timeData = new Uint8Array(analyser.fftSize);
      const freqData = new Uint8Array(analyser.frequencyBinCount);
      let lastUiUpdate = 0;

      const loop = (now: number) => {
        rafRef.current = requestAnimationFrame(loop);
        if (!analyserRef.current) return;

        analyserRef.current.getByteTimeDomainData(timeData);
        let sumSq = 0;
        for (let i = 0; i < timeData.length; i++) {
          const v = (timeData[i] - 128) / 128;
          sumSq += v * v;
        }
        const rms = Math.sqrt(sumSq / timeData.length);

        analyserRef.current.getByteFrequencyData(freqData);

        if (statusRef.current === 'recording') {
          const wallNow = Date.now();
          if (rms > chunkPeakRmsRef.current) chunkPeakRmsRef.current = rms;
          if (rms >= settingsRef.current.silenceThreshold) {
            chunkSpeechFramesRef.current += 1;
            const prevSpeechAt = recentSpeechAtRef.current;
            recentSpeechAtRef.current = wallNow;

            // Compute spectral centroid across vocal bins (~1..48) to spot timbre/pitch speaker switches locally
            let weightedSum = 0;
            let magSum = 0;
            const maxBin = Math.min(freqData.length - 1, 48);
            for (let b = 1; b <= maxBin; b++) {
              const mag = freqData[b];
              weightedSum += b * mag;
              magSum += mag;
            }
            const centroid = magSum > 25 ? weightedSum / magSum : 0;
            if (centroid > 0) {
              smoothedCentroidRef.current =
                smoothedCentroidRef.current > 0
                  ? smoothedCentroidRef.current * 0.8 + centroid * 0.2
                  : centroid;
            }

            if (prevSpeechAt === 0 || wallNow - prevSpeechAt >= 1_100 || !liveSpeakerRef.current) {
              pendingProbeReasonRef.current = 'speech_start';
              if (centroid > 0) {
                voiceBaselineCentroidRef.current = centroid;
              }
              shiftAccumMsRef.current = 0;
            } else if (
              voiceBaselineCentroidRef.current > 0 &&
              smoothedCentroidRef.current > 0
            ) {
              const relDiff =
                Math.abs(smoothedCentroidRef.current - voiceBaselineCentroidRef.current) /
                voiceBaselineCentroidRef.current;
              const dt = lastShiftCheckAtRef.current > 0 ? Math.min(120, wallNow - lastShiftCheckAtRef.current) : 16;
              if (relDiff > 0.22) {
                shiftAccumMsRef.current += dt;
                if (shiftAccumMsRef.current >= 420) {
                  pendingProbeReasonRef.current = 'voice_shift';
                  voiceBaselineCentroidRef.current = smoothedCentroidRef.current;
                  shiftAccumMsRef.current = 0;
                }
              } else {
                shiftAccumMsRef.current = Math.max(0, shiftAccumMsRef.current - dt);
              }
            }
            lastShiftCheckAtRef.current = wallNow;
          } else {
            lastSilenceAtRef.current = wallNow;
            if (
              liveSpeakerRef.current &&
              recentSpeechAtRef.current > 0 &&
              wallNow - recentSpeechAtRef.current > 10_000
            ) {
              liveSpeakerRef.current = null;
              voiceBaselineCentroidRef.current = 0;
              setLiveSpeaker(null);
            }
          }
        }

        if (now - lastUiUpdate > 65) {
          lastUiUpdate = now;
          setAudioLevel(Math.min(1, rms * 5.2));
          if (statusRef.current === 'recording') {
            const dbfs = 20 * Math.log10(Math.max(rms, 0.0001));
            const dbEstimate = Math.round(Math.max(25, Math.min(96, 92 + dbfs)));
            setEstimatedDb(dbEstimate);
            if (dbEstimate > peakDbRef.current) {
              peakDbRef.current = dbEstimate;
              setPeakDb(dbEstimate);
            }
            const nextBars: number[] = [];
            const step = Math.max(1, Math.floor((freqData.length * 0.65) / WAVE_BARS));
            for (let i = 0; i < WAVE_BARS; i++) {
              const idx = Math.min(freqData.length - 1, i * step);
              const val = freqData[idx] / 255;
              nextBars.push(Math.max(0.08, Math.min(1, val * 1.15)));
            }
            setBars(nextBars);
          } else {
            setEstimatedDb(0);
            setBars(Array(WAVE_BARS).fill(0.08));
          }
        }
      };

      rafRef.current = requestAnimationFrame(loop);
    } catch {
      // Visualizer optional
    }
  }, []);

  const stopLiveProbe = useCallback(() => {
    if (probeIntervalRef.current !== null) {
      window.clearInterval(probeIntervalRef.current);
      probeIntervalRef.current = null;
    }
    if (probeRecorderRef.current && probeRecorderRef.current.state !== 'inactive') {
      try {
        probeRecorderRef.current.stop();
      } catch {
        // ignore
      }
    }
    probeRecorderRef.current = null;
    probingRef.current = false;
  }, []);

  const runLiveSpeakerProbe = useCallback(() => {
    const stream = streamRef.current;
    const now = Date.now();
    if (
      !stream ||
      statusRef.current !== 'recording' ||
      !isOnlineRef.current ||
      !settingsRef.current.diarize ||
      knownSpeakersRef.current.length === 0 ||
      probingRef.current ||
      now < rateLimitedUntilRef.current
    ) {
      return;
    }
    // Only probe when someone spoke in the last 3.5 seconds
    if (recentSpeechAtRef.current === 0 || now - recentSpeechAtRef.current > 3_500) {
      return;
    }

    const reason = pendingProbeReasonRef.current;
    const elapsedSinceProbe = now - lastProbeAtRef.current;
    const shouldRun =
      reason !== null ? elapsedSinceProbe >= 5_500 : elapsedSinceProbe >= 14_000;
    if (!shouldRun) return;

    const mimeType = chooseMimeType();
    let probe: MediaRecorder;
    try {
      probe = mimeType
        ? new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 32000 })
        : new MediaRecorder(stream);
    } catch {
      return;
    }

    const probeParts: BlobPart[] = [];
    probingRef.current = true;
    lastProbeAtRef.current = now;
    pendingProbeReasonRef.current = null;
    probeRecorderRef.current = probe;

    probe.ondataavailable = (ev: BlobEvent) => {
      if (ev.data && ev.data.size > 0) probeParts.push(ev.data);
    };

    probe.onstop = () => {
      const blobType = probe.mimeType || mimeType || 'audio/webm';
      const blob = new Blob(probeParts, { type: blobType });
      probeRecorderRef.current = null;

      if (blob.size < 600 || statusRef.current !== 'recording') {
        probingRef.current = false;
        return;
      }

      const prev = liveSpeakerRef.current;
      identifyLiveSpeaker({
        blob,
        mimeType: blobType,
        knownSpeakers: knownSpeakersRef.current,
        previousSpeakerId: prev?.speakerId,
        previousSpeakerLabel: prev?.speakerLabel,
      })
        .then((res) => {
          if (statusRef.current !== 'recording') return;
          if (res.rateLimited) {
            rateLimitedUntilRef.current = Date.now() + (res.retryAfterSec || 35) * 1000;
            return;
          }
          if (res.skippedCooldown) {
            return;
          }
          if (res.isSpeechDetected && res.speakerLabel) {
            const nextState: LiveSpeakerState = {
              speakerId: res.speakerId,
              speakerLabel: res.speakerLabel,
              confidence: res.confidence,
              detectedAt: Date.now(),
            };
            liveSpeakerRef.current = nextState;
            setLiveSpeaker(nextState);
            if (smoothedCentroidRef.current > 0) {
              voiceBaselineCentroidRef.current = smoothedCentroidRef.current;
            }
            if (
              res.speakerId &&
              res.speakerId !== 'unknown' &&
              res.voiceProfile &&
              onVoiceProfileRef.current
            ) {
              onVoiceProfileRef.current(res.speakerId, res.voiceProfile);
            }
          }
        })
        .catch(() => {
          // Silent fallback — regular chunk transcription still runs
        })
        .finally(() => {
          probingRef.current = false;
        });
    };

    probe.start();
    window.setTimeout(() => {
      if (probe.state === 'recording') {
        try {
          probe.stop();
        } catch {
          probingRef.current = false;
        }
      }
    }, 2600);
  }, []);

  const cleanupHardware = useCallback(() => {
    stopLiveProbe();
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    if (timerRef.current !== null) {
      window.clearInterval(timerRef.current);
      timerRef.current = null;
    }
    if (audioCtxRef.current) {
      audioCtxRef.current.close().catch(() => {});
      audioCtxRef.current = null;
    }
    analyserRef.current = null;
    if (mixerCtxRef.current) {
      mixerCtxRef.current.close().catch(() => {});
      mixerCtxRef.current = null;
    }
    if (sourceStreamsRef.current.length > 0) {
      for (const s of sourceStreamsRef.current) {
        s.getTracks().forEach((track) => track.stop());
      }
      sourceStreamsRef.current = [];
    }
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((track) => track.stop());
      streamRef.current = null;
    }
    peakDbRef.current = 0;
    setEstimatedDb(0);
    setPeakDb(0);
    setLiveSpeaker(null);
    setAudioLevel(0);
    setBars(Array(WAVE_BARS).fill(0.08));
    releaseWakeLock();
  }, [releaseWakeLock, stopLiveProbe]);

  const stop = useCallback(() => {
    stopRequestedRef.current = true;
    const recorder = recorderRef.current;
    if (recorder && recorder.state !== 'inactive') {
      recorder.stop();
    }
    recorderRef.current = null;
    setActiveLocationLabel('');
    setStatus('idle');
    setSessionSeconds(0);
    setChunkSeconds(0);
    cleanupHardware();
  }, [cleanupHardware]);

  const pause = useCallback(() => {
    const recorder = recorderRef.current;
    if (recorder && recorder.state === 'recording') {
      recorder.pause();
    }
    setStatus('paused');
    setAudioLevel(0);
    setEstimatedDb(0);
    setBars(Array(WAVE_BARS).fill(0.08));
  }, []);

  const resume = useCallback(() => {
    const recorder = recorderRef.current;
    if (recorder && recorder.state === 'paused') {
      recorder.resume();
    }
    setStatus('recording');
    acquireWakeLock();
  }, [acquireWakeLock]);

  const start = useCallback(async () => {
    if (statusRef.current !== 'idle') return;
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      onErrorRef.current(
        'Je browser ondersteunt geen microfoon-opname. Gebruik Chrome op Android of upload een audiobestand.'
      );
      return;
    }

    try {
      stopRequestedRef.current = false;
      const existingMics = await refreshMics();
      const chosenMic = pickBestMic(
        existingMics,
        settingsRef.current.micMode,
        settingsRef.current.preferredMicId
      );

      let stream: MediaStream;
      let resolvedMicLabel = '';
      let resolvedIsHeadset = false;
      const baseAudioConstraints: MediaTrackConstraints = {
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      };

      if (settingsRef.current.micMode === 'dual') {
        const headsetMic = [...existingMics]
          .filter((m) => m.isHeadset && m.deviceId && m.deviceId !== 'default')
          .sort((a, b) => b.qualityRank - a.qualityRank)[0];
        const builtInMic = [...existingMics]
          .filter((m) => !m.isHeadset && m.deviceId && m.deviceId !== 'default')
          .sort((a, b) => a.qualityRank - b.qualityRank)[0];

        const distinctTargets = [builtInMic, headsetMic].filter(
          (m): m is AudioInputOption => Boolean(m)
        );
        // If labels/ids weren't exposed before first permission grant, start with default and re-enumerate
        const primaryStream = distinctTargets[0]
          ? await navigator.mediaDevices
              .getUserMedia({
                audio: { ...baseAudioConstraints, deviceId: { ideal: distinctTargets[0].deviceId } },
              })
              .catch(() => navigator.mediaDevices.getUserMedia({ audio: baseAudioConstraints }))
          : await navigator.mediaDevices.getUserMedia({ audio: baseAudioConstraints });

        const primaryTrack = primaryStream.getAudioTracks()[0];
        const primaryId = primaryTrack?.getSettings?.().deviceId || distinctTargets[0]?.deviceId || '';
        const primaryLabel = primaryTrack?.label?.trim() || distinctTargets[0]?.label || 'Microfoon 1';

        const refreshed = await refreshMics();
        const secondTarget =
          (headsetMic && headsetMic.deviceId !== primaryId ? headsetMic : undefined) ||
          refreshed.find(
            (m) =>
              m.deviceId &&
              m.deviceId !== 'default' &&
              m.deviceId !== 'communications' &&
              m.deviceId !== primaryId &&
              m.isHeadset !== rankAudioInput(primaryLabel).isHeadset
          ) ||
          refreshed.find(
            (m) =>
              m.deviceId &&
              m.deviceId !== 'default' &&
              m.deviceId !== 'communications' &&
              m.deviceId !== primaryId
          );

        let secondaryStream: MediaStream | null = null;
        if (secondTarget) {
          try {
            secondaryStream = await navigator.mediaDevices.getUserMedia({
              audio: { ...baseAudioConstraints, deviceId: { exact: secondTarget.deviceId } },
            });
          } catch {
            secondaryStream = null;
          }
        }

        if (secondaryStream && secondaryStream.getAudioTracks().length > 0) {
          try {
            const AudioContextCtor =
              window.AudioContext ||
              (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
            const mixCtx = new AudioContextCtor();
            const dst = mixCtx.createMediaStreamDestination();
            const compressor = mixCtx.createDynamicsCompressor();
            const gain1 = mixCtx.createGain();
            const gain2 = mixCtx.createGain();
            gain1.gain.value = 0.78;
            gain2.gain.value = 0.78;

            mixCtx.createMediaStreamSource(primaryStream).connect(gain1);
            mixCtx.createMediaStreamSource(secondaryStream).connect(gain2);
            gain1.connect(compressor);
            gain2.connect(compressor);
            compressor.connect(dst);

            mixerCtxRef.current = mixCtx;
            sourceStreamsRef.current = [primaryStream, secondaryStream];
            stream = dst.stream;
            const secLabel = secondaryStream.getAudioTracks()[0]?.label?.trim() || secondTarget?.label || 'Headset';
            resolvedMicLabel = `Combi: ${primaryLabel} + ${secLabel}`;
            resolvedIsHeadset = true;
          } catch {
            secondaryStream.getTracks().forEach((t) => t.stop());
            sourceStreamsRef.current = [primaryStream];
            stream = primaryStream;
            resolvedMicLabel = `${primaryLabel} (1 mic actief)`;
            resolvedIsHeadset = rankAudioInput(primaryLabel).isHeadset;
          }
        } else {
          sourceStreamsRef.current = [primaryStream];
          stream = primaryStream;
          resolvedMicLabel = `${primaryLabel} (1 mic actief)`;
          resolvedIsHeadset = rankAudioInput(primaryLabel).isHeadset;
        }
      } else if (chosenMic?.deviceId && chosenMic.deviceId !== 'default') {
        try {
          stream = await navigator.mediaDevices.getUserMedia({
            audio: {
              ...baseAudioConstraints,
              deviceId: { ideal: chosenMic.deviceId },
            },
          });
        } catch {
          stream = await navigator.mediaDevices.getUserMedia({ audio: baseAudioConstraints });
        }
        sourceStreamsRef.current = [stream];
      } else {
        stream = await navigator.mediaDevices.getUserMedia({ audio: baseAudioConstraints });
        sourceStreamsRef.current = [stream];
      }

      const attachTrackRecovery = (targetStream: MediaStream) => {
        targetStream.getAudioTracks().forEach((track) => {
          track.onended = () => {
            if (!stopRequestedRef.current && statusRef.current === 'recording') {
              recoverStreamRef.current();
            }
          };
        });
      };

      recoverStreamRef.current = () => {
        if (recoveringRef.current || stopRequestedRef.current || statusRef.current !== 'recording') return;
        recoveringRef.current = true;
        void (async () => {
          try {
            const oldRec = recorderRef.current;
            if (oldRec && oldRec.state !== 'inactive') {
              try {
                oldRec.stop();
              } catch {
                // ignore
              }
            }
            if (mixerCtxRef.current) {
              mixerCtxRef.current.close().catch(() => {});
              mixerCtxRef.current = null;
            }
            for (const s of sourceStreamsRef.current) {
              s.getTracks().forEach((t) => t.stop());
            }
            sourceStreamsRef.current = [];
            if (streamRef.current) {
              streamRef.current.getTracks().forEach((t) => t.stop());
              streamRef.current = null;
            }
            if (rafRef.current !== null) {
              cancelAnimationFrame(rafRef.current);
              rafRef.current = null;
            }
            if (audioCtxRef.current) {
              audioCtxRef.current.close().catch(() => {});
              audioCtxRef.current = null;
            }
            analyserRef.current = null;

            let nextStream: MediaStream | null = null;
            for (let attempt = 0; attempt < 4; attempt++) {
              if (stopRequestedRef.current || statusRef.current !== 'recording') return;
              if (attempt > 0) {
                await new Promise((r) => window.setTimeout(r, attempt * 800));
              }
              try {
                nextStream = await navigator.mediaDevices.getUserMedia({ audio: baseAudioConstraints });
                break;
              } catch {
                // retry acquiring mic
              }
            }

            if (!nextStream || stopRequestedRef.current || statusRef.current !== 'recording') {
              if (!stopRequestedRef.current) {
                onErrorRef.current('Microfoonverbinding viel weg en kon niet automatisch worden hersteld.');
              }
              return;
            }

            sourceStreamsRef.current = [nextStream];
            streamRef.current = nextStream;
            attachTrackRecovery(nextStream);
            const recTrack = nextStream.getAudioTracks()[0];
            const recLabel = recTrack?.label?.trim() || 'Standaard microfoon';
            setActiveMicLabel(recLabel);
            setActiveMicIsHeadset(rankAudioInput(recLabel).isHeadset);
            startVisualizer(nextStream);
            recoveringRef.current = false;
            startChunkRecorder();
            refreshLocationAsync();
          } finally {
            recoveringRef.current = false;
          }
        })();
      };

      for (const s of sourceStreamsRef.current) {
        attachTrackRecovery(s);
      }
      attachTrackRecovery(stream);

      const activeTrack = stream.getAudioTracks()[0];
      const trackLabel = resolvedMicLabel || activeTrack?.label?.trim() || chosenMic?.label || 'Standaard microfoon';
      const trackRank = rankAudioInput(trackLabel);
      setActiveMicLabel(trackLabel);
      setActiveMicIsHeadset(resolvedMicLabel ? resolvedIsHeadset : trackRank.isHeadset);
      void refreshMics();

      streamRef.current = stream;
      setSessionSeconds(0);
      setChunkSeconds(0);
      setSecondsToNextHour(computeSecondsToNextHour());
      setSkippedSilentChunks(0);
      peakDbRef.current = 0;
      setEstimatedDb(0);
      setPeakDb(0);
      setLiveSpeaker(null);
      locationInfoRef.current = { label: '' };
      chunkLocationInfoRef.current = { label: '' };
      setActiveLocationLabel('');
      setStatus('recording');
      statusRef.current = 'recording';

      startVisualizer(stream);
      startChunkRecorder();
      refreshLocationAsync();
      acquireWakeLock();

      // Start smart live speaker probe scheduler (only fires on speech-onset, timbre shifts, or every 14s while talking)
      if (probeIntervalRef.current !== null) {
        window.clearInterval(probeIntervalRef.current);
      }
      lastProbeAtRef.current = 0;
      pendingProbeReasonRef.current = null;
      voiceBaselineCentroidRef.current = 0;
      smoothedCentroidRef.current = 0;
      shiftAccumMsRef.current = 0;
      probeIntervalRef.current = window.setInterval(() => {
        runLiveSpeakerProbe();
      }, 1_500);

      if ('mediaSession' in navigator) {
        try {
          navigator.mediaSession.metadata = new MediaMetadata({
            title: 'Mike Drop opname actief',
            artist: 'Automatische uurindeling & sprekerherkenning',
            album: 'Mike Drop',
          });
          navigator.mediaSession.setActionHandler('pause', () => pause());
          navigator.mediaSession.setActionHandler('play', () => resume());
          navigator.mediaSession.setActionHandler('stop', () => stop());
        } catch {
          // ignore
        }
      }

      if (timerRef.current !== null) window.clearInterval(timerRef.current);
      let elapsedTicks = 0;
      timerRef.current = window.setInterval(() => {
        if (statusRef.current !== 'recording') return;

        // Houd AudioContext wakker en herstel automatisch als browser de opname-stream stilletjes stopte
        if (audioCtxRef.current?.state === 'suspended') {
          audioCtxRef.current.resume().catch(() => {});
        }
        if (mixerCtxRef.current?.state === 'suspended') {
          mixerCtxRef.current.resume().catch(() => {});
        }
        if (
          !rotatingRef.current &&
          !recoveringRef.current &&
          (!recorderRef.current || recorderRef.current.state === 'inactive')
        ) {
          recoverStreamRef.current();
          return;
        }

        elapsedTicks += 1;
        if (elapsedTicks % 60 === 0) {
          refreshLocationAsync();
        }
        setSessionSeconds((s) => s + 1);
        setSecondsToNextHour(computeSecondsToNextHour());

        // Check clock-hour rollover (e.g. 14:59:59 -> 15:00:00)
        const nowHourKey = getLocalHourKey(new Date());
        if (settingsRef.current.autoSplitOnHour && nowHourKey !== chunkHourKeyRef.current) {
          rotateChunk(true);
          setChunkSeconds(0);
          return;
        }

        setChunkSeconds((c) => {
          const next = c + 1;
          if (next >= settingsRef.current.chunkDurationSec) {
            rotateChunk(false);
            return 0;
          }
          return next;
        });
      }, 1000);
    } catch (err) {
      const msg = err instanceof Error ? err.message : '';
      if (msg.toLowerCase().includes('denied') || msg.toLowerCase().includes('permission')) {
        onErrorRef.current(
          'Microfoontoegang is geweigerd. Sta de microfoon toe in je browser- of Android-instellingen.'
        );
      } else {
        onErrorRef.current(
          'Kon de microfoon niet starten. Controleer of een andere app de microfoon gebruikt.'
        );
      }
      cleanupHardware();
    }
  }, [acquireWakeLock, cleanupHardware, pause, refreshLocationAsync, refreshMics, resume, rotateChunk, runLiveSpeakerProbe, startChunkRecorder, startVisualizer, stop]);

  const flushChunkNow = useCallback(() => {
    if (statusRef.current === 'recording') {
      rotateChunk(false);
      setChunkSeconds(0);
    }
  }, [rotateChunk]);

  const setExternalLiveSpeaker = useCallback(
    (hint: { speakerId: string; speakerLabel: string; confidence?: 'hoog' | 'gemiddeld' | 'laag' } | null) => {
      if (statusRef.current !== 'recording') return;
      if (!hint) {
        liveSpeakerRef.current = null;
        setLiveSpeaker(null);
        return;
      }
      const nextState: LiveSpeakerState = {
        speakerId: hint.speakerId,
        speakerLabel: hint.speakerLabel,
        confidence: hint.confidence || 'hoog',
        detectedAt: Date.now(),
      };
      liveSpeakerRef.current = nextState;
      setLiveSpeaker(nextState);
    },
    []
  );

  useEffect(() => {
    const onVisibilityChange = () => {
      if (document.visibilityState === 'visible' && statusRef.current === 'recording') {
        acquireWakeLock();
      }
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    return () => {
      document.removeEventListener('visibilitychange', onVisibilityChange);
    };
  }, [acquireWakeLock]);

  useEffect(() => {
    return () => {
      stopRequestedRef.current = true;
      const recorder = recorderRef.current;
      if (recorder && recorder.state !== 'inactive') {
        recorder.stop();
      }
      cleanupHardware();
    };
  }, [cleanupHardware]);

  return {
    status,
    sessionSeconds,
    chunkSeconds,
    secondsToNextHour,
    audioLevel,
    estimatedDb,
    peakDb,
    liveSpeaker,
    bars,
    wakeLockActive,
    skippedSilentChunks,
    availableMics,
    activeMicLabel,
    activeMicIsHeadset,
    activeLocationLabel,
    refreshMics,
    start,
    pause,
    resume,
    stop,
    flushChunkNow,
    setExternalLiveSpeaker,
  };
}
