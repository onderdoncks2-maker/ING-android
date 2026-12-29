import { useCallback, useEffect, useRef, useState } from 'react';
import type { RecorderSettings, SpeakerProfile } from '../types';
import { getLocalHourKey } from '../lib/storage';
import { identifyLiveSpeaker } from '../lib/api';

export interface ReadyChunkPayload {
  blob: Blob;
  mimeType: string;
  startTimeIso: string;
  hourKey: string;
  durationSec: number;
  skippedAsSilence: boolean;
  endedByHourSplit: boolean;
}

export interface LiveSpeakerState {
  speakerId: string;
  speakerLabel: string;
  confidence: 'hoog' | 'gemiddeld' | 'laag';
  detectedAt: number;
}

interface UseContinuousRecorderOptions {
  settings: RecorderSettings;
  knownSpeakers?: SpeakerProfile[];
  isOnline?: boolean;
  onChunkReady: (payload: ReadyChunkPayload) => void;
  onHourBoundary?: (previousHourKey: string) => void;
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

  const streamRef = useRef<MediaStream | null>(null);
  const recorderRef = useRef<MediaRecorder | null>(null);
  const probeRecorderRef = useRef<MediaRecorder | null>(null);
  const probeIntervalRef = useRef<number | null>(null);
  const probingRef = useRef(false);
  const recentSpeechAtRef = useRef(0);
  const peakDbRef = useRef(0);
  const audioCtxRef = useRef<AudioContext | null>(null);
  const analyserRef = useRef<AnalyserNode | null>(null);
  const wakeLockRef = useRef<WakeLockSentinelLike | null>(null);
  const rafRef = useRef<number | null>(null);
  const timerRef = useRef<number | null>(null);
  const rotatingRef = useRef(false);
  const hourSplitReasonRef = useRef(false);
  const stopRequestedRef = useRef(false);
  const statusRef = useRef<'idle' | 'recording' | 'paused'>('idle');
  const chunkStartMsRef = useRef(0);
  const chunkHourKeyRef = useRef(getLocalHourKey());
  const chunkPeakRmsRef = useRef(0);
  const chunkSpeechFramesRef = useRef(0);
  const chunkMimeRef = useRef('audio/webm');
  const settingsRef = useRef(settings);
  const knownSpeakersRef = useRef(knownSpeakers);
  const isOnlineRef = useRef(isOnline);
  const onChunkReadyRef = useRef(onChunkReady);
  const onHourBoundaryRef = useRef(onHourBoundary);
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
    onErrorRef.current = onError;
  }, [onError]);

  useEffect(() => {
    statusRef.current = status;
  }, [status]);

  const computeSecondsToNextHour = () => {
    const now = new Date();
    const nextHour = new Date(now);
    nextHour.setHours(now.getHours() + 1, 0, 0, 0);
    return Math.max(0, Math.round((nextHour.getTime() - now.getTime()) / 1000));
  };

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

  const startChunkRecorder = useCallback(() => {
    const stream = streamRef.current;
    if (!stream || stopRequestedRef.current) return;

    const mimeType = chooseMimeType();
    chunkMimeRef.current = mimeType || 'audio/webm';

    let recorder: MediaRecorder;
    try {
      recorder = mimeType
        ? new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 32000 })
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
        });
      }

      if (endedByHourSplit && onHourBoundaryRef.current) {
        onHourBoundaryRef.current(startedHourKey);
      }

      rotatingRef.current = false;
      hourSplitReasonRef.current = false;
      if (!stopRequestedRef.current && statusRef.current === 'recording') {
        startChunkRecorder();
      }
    };

    recorder.onerror = () => {
      onErrorRef.current('Er trad een microfoonfout op tijdens het opnemen.');
    };

    recorderRef.current = recorder;
    recorder.start(1000);
  }, []);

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

        if (statusRef.current === 'recording') {
          if (rms > chunkPeakRmsRef.current) chunkPeakRmsRef.current = rms;
          if (rms >= settingsRef.current.silenceThreshold) {
            chunkSpeechFramesRef.current += 1;
            recentSpeechAtRef.current = Date.now();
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
            analyserRef.current.getByteFrequencyData(freqData);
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
    if (
      !stream ||
      statusRef.current !== 'recording' ||
      !isOnlineRef.current ||
      !settingsRef.current.diarize ||
      knownSpeakersRef.current.length === 0 ||
      probingRef.current
    ) {
      return;
    }
    // Only probe if speech was actually detected in the last 6 seconds
    if (Date.now() - recentSpeechAtRef.current > 6000) {
      return;
    }

    const mimeType = chooseMimeType();
    let probe: MediaRecorder;
    try {
      probe = mimeType
        ? new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 24000 })
        : new MediaRecorder(stream);
    } catch {
      return;
    }

    const probeParts: BlobPart[] = [];
    probingRef.current = true;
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

      identifyLiveSpeaker({
        blob,
        mimeType: blobType,
        knownSpeakers: knownSpeakersRef.current,
      })
        .then((res) => {
          if (statusRef.current !== 'recording') return;
          if (res.isSpeechDetected && res.speakerLabel) {
            setLiveSpeaker({
              speakerId: res.speakerId,
              speakerLabel: res.speakerLabel,
              confidence: res.confidence,
              detectedAt: Date.now(),
            });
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
    }, 3500);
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
      const stream = await navigator.mediaDevices.getUserMedia({
        audio: {
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true,
        },
      });
      streamRef.current = stream;
      setSessionSeconds(0);
      setChunkSeconds(0);
      setSecondsToNextHour(computeSecondsToNextHour());
      setSkippedSilentChunks(0);
      peakDbRef.current = 0;
      setEstimatedDb(0);
      setPeakDb(0);
      setLiveSpeaker(null);
      setStatus('recording');
      statusRef.current = 'recording';

      startVisualizer(stream);
      startChunkRecorder();
      acquireWakeLock();

      if (probeIntervalRef.current !== null) window.clearInterval(probeIntervalRef.current);
      probeIntervalRef.current = window.setInterval(() => {
        runLiveSpeakerProbe();
      }, 7000);

      if ('mediaSession' in navigator) {
        try {
          navigator.mediaSession.metadata = new MediaMetadata({
            title: 'Daglog opname actief',
            artist: 'Automatische uurindeling & sprekerherkenning',
            album: 'Daglog',
          });
          navigator.mediaSession.setActionHandler('pause', () => pause());
          navigator.mediaSession.setActionHandler('play', () => resume());
          navigator.mediaSession.setActionHandler('stop', () => stop());
        } catch {
          // ignore
        }
      }

      if (timerRef.current !== null) window.clearInterval(timerRef.current);
      timerRef.current = window.setInterval(() => {
        if (statusRef.current !== 'recording') return;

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
  }, [acquireWakeLock, cleanupHardware, pause, resume, rotateChunk, runLiveSpeakerProbe, startChunkRecorder, startVisualizer, stop]);

  const flushChunkNow = useCallback(() => {
    if (statusRef.current === 'recording') {
      rotateChunk(false);
      setChunkSeconds(0);
    }
  }, [rotateChunk]);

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
    start,
    pause,
    resume,
    stop,
    flushChunkNow,
  };
}
