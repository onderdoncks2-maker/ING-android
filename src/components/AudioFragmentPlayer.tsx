import React, { useEffect, useRef, useState } from 'react';
import { Play, Pause, Square, Volume2 } from 'lucide-react';
import { getAudioClip } from '../lib/storage';
import { formatDuration } from '../lib/storage';

export interface ActivePlaybackTarget {
  segmentId: string;
  chunkId: string;
  offsetStartSec: number;
  offsetEndSec: number;
  playFullClip?: boolean;
}

interface InlineAudioButtonProps {
  segmentId: string;
  chunkId: string;
  offsetStartSec: number;
  offsetEndSec: number;
  hasAudio: boolean;
  activeTarget: ActivePlaybackTarget | null;
  onPlay: (target: ActivePlaybackTarget) => void;
  onStop: () => void;
}

export const InlineAudioButton: React.FC<InlineAudioButtonProps> = ({
  segmentId,
  chunkId,
  offsetStartSec,
  offsetEndSec,
  hasAudio,
  activeTarget,
  onPlay,
  onStop,
}) => {
  if (!hasAudio) return null;

  const isCurrent = activeTarget?.segmentId === segmentId;

  return (
    <button
      type="button"
      onClick={() => {
        if (isCurrent) {
          onStop();
        } else {
          onPlay({
            segmentId,
            chunkId,
            offsetStartSec,
            offsetEndSec,
            playFullClip: false,
          });
        }
      }}
      title={isCurrent ? 'Stop audiofragment' : 'Speel dit audiofragment af'}
      className={`min-h-[32px] inline-flex items-center gap-1.5 px-2.5 rounded-lg text-xs font-medium transition-colors cursor-pointer shrink-0 ${
        isCurrent
          ? 'bg-orange-600 text-white hover:bg-orange-700'
          : 'bg-zinc-100 dark:bg-zinc-800 text-zinc-700 dark:text-zinc-200 hover:bg-zinc-200 dark:hover:bg-zinc-700'
      }`}
    >
      {isCurrent ? <Square className="w-3 h-3 fill-current" /> : <Play className="w-3 h-3 fill-current" />}
      <span>{isCurrent ? 'Stop' : 'Luister'}</span>
    </button>
  );
};

interface AudioPlayerBarProps {
  target: ActivePlaybackTarget | null;
  speakerLabel?: string;
  excerpt?: string;
  onClose: () => void;
}

export const AudioPlayerBar: React.FC<AudioPlayerBarProps> = ({
  target,
  speakerLabel,
  excerpt,
  onClose,
}) => {
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const urlRef = useRef<string | null>(null);
  const loadedChunkIdRef = useRef<string | null>(null);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const audio = audioRef.current;
    if (!target) {
      if (audio) {
        audio.pause();
      }
      loadedChunkIdRef.current = null;
      if (urlRef.current) {
        URL.revokeObjectURL(urlRef.current);
        urlRef.current = null;
      }
      setIsPlaying(false);
      return;
    }

    let cancelled = false;
    setError(null);

    const startPlayback = async () => {
      try {
        let srcUrl = urlRef.current;
        if (loadedChunkIdRef.current !== target.chunkId || !srcUrl) {
          if (urlRef.current) {
            URL.revokeObjectURL(urlRef.current);
            urlRef.current = null;
          }
          const clip = await getAudioClip(target.chunkId);
          if (cancelled) return;
          if (!clip) {
            setError('Audiofragment niet gevonden op dit apparaat.');
            return;
          }
          srcUrl = URL.createObjectURL(clip.blob);
          urlRef.current = srcUrl;
          loadedChunkIdRef.current = target.chunkId;
          if (audio) {
            audio.src = srcUrl;
            await new Promise<void>((resolve) => {
              const onReady = () => {
                audio.removeEventListener('loadedmetadata', onReady);
                audio.removeEventListener('error', onReady);
                resolve();
              };
              audio.addEventListener('loadedmetadata', onReady);
              audio.addEventListener('error', onReady);
              audio.load();
            });
          }
        }

        if (cancelled || !audio) return;
        const maxDur = Number.isFinite(audio.duration) ? audio.duration : target.offsetEndSec;
        setDuration(maxDur);

        const seekTo = target.playFullClip
          ? 0
          : Math.max(0, Math.min(target.offsetStartSec, Math.max(0, maxDur - 0.3)));
        audio.currentTime = seekTo;
        setCurrentTime(seekTo);
        await audio.play();
        setIsPlaying(true);
      } catch {
        if (!cancelled) {
          setError('Kon audiofragment niet afspelen.');
          setIsPlaying(false);
        }
      }
    };

    void startPlayback();

    return () => {
      cancelled = true;
    };
  }, [target]);

  useEffect(() => {
    return () => {
      if (urlRef.current) {
        URL.revokeObjectURL(urlRef.current);
        urlRef.current = null;
      }
    };
  }, []);

  if (!target) {
    return <audio ref={audioRef} className="hidden" preload="auto" />;
  }

  const rangeStart = target.playFullClip ? 0 : Math.max(0, target.offsetStartSec);
  const rangeEnd = target.playFullClip
    ? Math.max(rangeStart + 1, duration)
    : Math.max(rangeStart + 1, Math.min(target.offsetEndSec, duration || target.offsetEndSec));
  const span = Math.max(0.5, rangeEnd - rangeStart);
  const progressPct = Math.max(0, Math.min(100, ((currentTime - rangeStart) / span) * 100));

  const togglePlay = async () => {
    const audio = audioRef.current;
    if (!audio) return;
    if (isPlaying) {
      audio.pause();
      setIsPlaying(false);
    } else {
      if (audio.currentTime >= rangeEnd - 0.1 || audio.currentTime < rangeStart) {
        audio.currentTime = rangeStart;
      }
      await audio.play();
      setIsPlaying(true);
    }
  };

  return (
    <div className="rounded-2xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 px-4 py-3 shadow-lg flex items-center gap-3">
      <audio
        ref={audioRef}
        className="hidden"
        preload="auto"
        onTimeUpdate={(e) => {
          const el = e.currentTarget;
          setCurrentTime(el.currentTime);
          if (!target.playFullClip && target.offsetEndSec > target.offsetStartSec && el.currentTime >= target.offsetEndSec + 0.35) {
            el.pause();
            setIsPlaying(false);
            onClose();
          }
        }}
        onEnded={() => {
          setIsPlaying(false);
          onClose();
        }}
        onPause={() => setIsPlaying(false)}
        onPlay={() => setIsPlaying(true)}
      />

      <button
        type="button"
        onClick={togglePlay}
        className="w-10 h-10 rounded-full bg-orange-600 text-white flex items-center justify-center shrink-0 cursor-pointer"
        aria-label={isPlaying ? 'Pauzeer audio' : 'Speel audio af'}
      >
        {isPlaying ? <Pause className="w-4 h-4 fill-current" /> : <Play className="w-4 h-4 fill-current ml-0.5" />}
      </button>

      <div className="min-w-0 flex-1">
        <div className="flex items-center justify-between gap-2 text-xs">
          <div className="flex items-center gap-1.5 min-w-0">
            <Volume2 className="w-3.5 h-3.5 shrink-0 opacity-75" />
            <span className="font-semibold truncate">{speakerLabel || 'Audiofragment'}</span>
            {excerpt && (
              <span className="hidden sm:inline opacity-70 truncate">— {excerpt}</span>
            )}
          </div>
          <span className="font-mono tabular-nums opacity-75 shrink-0">
            {formatDuration(Math.max(0, currentTime - rangeStart))} / {formatDuration(span)}
          </span>
        </div>

        {error ? (
          <div className="text-xs text-red-300 dark:text-red-700 mt-1">{error}</div>
        ) : (
          <div
            className="mt-2 h-1.5 w-full rounded-full bg-white/20 dark:bg-zinc-900/15 overflow-hidden cursor-pointer"
            onClick={(e) => {
              const audio = audioRef.current;
              if (!audio) return;
              const rect = e.currentTarget.getBoundingClientRect();
              const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
              const nextTime = rangeStart + ratio * span;
              audio.currentTime = nextTime;
              setCurrentTime(nextTime);
            }}
          >
            <div
              className="h-full bg-orange-500 transition-all duration-100"
              style={{ width: `${progressPct}%` }}
            />
          </div>
        )}
      </div>

      <button
        type="button"
        onClick={() => {
          audioRef.current?.pause();
          onClose();
        }}
        className="min-h-[36px] px-2.5 rounded-lg text-xs font-medium opacity-80 hover:opacity-100 cursor-pointer shrink-0"
      >
        Sluit
      </button>
    </div>
  );
};
