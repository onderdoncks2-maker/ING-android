import React, { useMemo, useRef, useState } from 'react';
import { Camera, Check, Merge, Trash2, UserCheck } from 'lucide-react';
import { SPEAKER_PALETTE, type SpeakerProfile, type TranscriptSegment } from '../types';
import { formatDuration } from '../lib/storage';
import { resizeImageToAvatarDataUrl } from '../lib/avatar';
import { SpeakerAvatar } from './SpeakerAvatar';

interface SpeakersViewProps {
  speakers: SpeakerProfile[];
  segments: TranscriptSegment[];
  onUpdateSpeaker: (speaker: SpeakerProfile) => void;
  onMergeSpeakers: (sourceId: string, targetId: string) => void;
}

export const SpeakersView: React.FC<SpeakersViewProps> = ({
  speakers,
  segments,
  onUpdateSpeaker,
  onMergeSpeakers,
}) => {
  const [mergeSource, setMergeSource] = useState<string | null>(null);
  const [mergeTarget, setMergeTarget] = useState<string>('');
  const [savedNoticeId, setSavedNoticeId] = useState<string | null>(null);
  const [avatarError, setAvatarError] = useState<string | null>(null);
  const [pickingForId, setPickingForId] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const stats = useMemo(() => {
    const map = new Map<string, { seconds: number; lines: number; words: number }>();
    let totalSeconds = 0;
    for (const seg of segments) {
      const prev = map.get(seg.speakerId) || { seconds: 0, lines: 0, words: 0 };
      const wordCount = seg.text.trim().split(/\s+/).filter(Boolean).length;
      map.set(seg.speakerId, {
        seconds: prev.seconds + seg.durationSec,
        lines: prev.lines + 1,
        words: prev.words + wordCount,
      });
      totalSeconds += seg.durationSec;
    }
    return { map, totalSeconds: Math.max(1, totalSeconds) };
  }, [segments]);

  const sortedSpeakers = useMemo(() => {
    return [...speakers].sort(
      (a, b) => (stats.map.get(b.id)?.seconds || 0) - (stats.map.get(a.id)?.seconds || 0)
    );
  }, [speakers, stats]);

  const handleSavePatch = (speaker: SpeakerProfile, patch: Partial<SpeakerProfile>) => {
    onUpdateSpeaker({ ...speaker, ...patch });
    setSavedNoticeId(speaker.id);
    window.setTimeout(() => {
      setSavedNoticeId((curr) => (curr === speaker.id ? null : curr));
    }, 1200);
  };

  const triggerAvatarPicker = (speakerId: string) => {
    setAvatarError(null);
    setPickingForId(speakerId);
    fileInputRef.current?.click();
  };

  const handleAvatarFileSelected = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    const targetId = pickingForId;
    e.target.value = '';
    setPickingForId(null);
    if (!file || !targetId) return;

    const targetSpeaker = speakers.find((s) => s.id === targetId);
    if (!targetSpeaker) return;

    try {
      const dataUrl = await resizeImageToAvatarDataUrl(file, 256);
      handleSavePatch(targetSpeaker, { avatarDataUrl: dataUrl });
    } catch (err) {
      setAvatarError(
        err instanceof Error ? err.message : 'Kon de profielfoto niet verwerken.'
      );
    }
  };

  return (
    <div className="space-y-4">
      <input
        ref={fileInputRef}
        type="file"
        accept="image/*"
        onChange={(e) => void handleAvatarFileSelected(e)}
        className="hidden"
      />
      <div>
        <h2 className="text-xl font-semibold tracking-tight text-zinc-900 dark:text-zinc-50">
          Sprekers
        </h2>
        <p className="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
          Geef herkende stemmen een echte naam, profielfoto en stemprofiel. Zo blijven gesprekken de hele dag herkenbaar per persoon.
        </p>
      </div>
      {avatarError && (
        <div
          role="alert"
          className="rounded-2xl bg-red-500/10 border border-red-500/25 px-4 py-2.5 text-xs text-red-700 dark:text-red-300"
        >
          {avatarError}
        </div>
      )}

      {sortedSpeakers.length === 0 ? (
        <section className="liquid-glass rounded-[28px] px-6 py-14 text-center">
          <p className="text-sm font-medium text-zinc-800 dark:text-zinc-200">
            Nog geen sprekers herkend
          </p>
          <p className="mt-1.5 text-xs text-zinc-500 dark:text-zinc-400 max-w-xs mx-auto leading-relaxed">
            Zodra een gesprek is uitgeschreven met sprekerherkenning, verschijnt elke persoon hier automatisch.
          </p>
        </section>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {sortedSpeakers.map((sp) => {
            const st = stats.map.get(sp.id) || { seconds: 0, lines: 0, words: 0 };
            const sharePct = Math.round((st.seconds / stats.totalSeconds) * 100);
            const otherSpeakers = sortedSpeakers.filter((o) => o.id !== sp.id);

            return (
              <section
                key={sp.id}
                className="liquid-glass rounded-[28px] p-5 space-y-4"
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-center gap-3 min-w-0 flex-1">
                    <button
                      type="button"
                      onClick={() => triggerAvatarPicker(sp.id)}
                      title="Profielfoto kiezen"
                      aria-label={`Profielfoto kiezen voor ${sp.name}`}
                      className="relative group shrink-0 rounded-full cursor-pointer focus:outline-none focus:ring-2 focus:ring-[#007AFF]/50"
                    >
                      <SpeakerAvatar speaker={sp} size="lg" />
                      <span className="absolute -bottom-0.5 -right-0.5 w-6 h-6 rounded-full bg-zinc-900/90 dark:bg-zinc-100 text-white dark:text-zinc-900 flex items-center justify-center shadow-sm border border-white/40 dark:border-zinc-900 group-hover:scale-105 transition-transform">
                        <Camera className="w-3 h-3" />
                      </span>
                    </button>
                    <div className="min-w-0 flex-1 space-y-1.5">
                      <input
                        type="text"
                        value={sp.name}
                        onChange={(e) => handleSavePatch(sp, { name: e.target.value })}
                        aria-label="Naam van spreker"
                        className="w-full min-h-[40px] px-2.5 rounded-xl bg-zinc-50 dark:bg-zinc-800/70 border border-transparent focus:border-zinc-300 dark:focus:border-zinc-700 text-sm font-semibold text-zinc-900 dark:text-zinc-100 focus:outline-none"
                      />
                      <div className="flex items-center gap-3 px-0.5">
                        <button
                          type="button"
                          onClick={() => triggerAvatarPicker(sp.id)}
                          className="inline-flex items-center gap-1 text-xs font-medium text-[#007AFF] dark:text-[#0A84FF] hover:underline cursor-pointer"
                        >
                          <Camera className="w-3 h-3" />
                          <span>{sp.avatarDataUrl ? 'Andere foto' : 'Profielfoto toevoegen'}</span>
                        </button>
                        {sp.avatarDataUrl && (
                          <button
                            type="button"
                            onClick={() => handleSavePatch(sp, { avatarDataUrl: undefined })}
                            className="inline-flex items-center gap-1 text-xs font-medium text-zinc-500 dark:text-zinc-400 hover:text-red-600 dark:hover:text-red-400 cursor-pointer"
                          >
                            <Trash2 className="w-3 h-3" />
                            <span>Verwijder</span>
                          </button>
                        )}
                      </div>
                    </div>
                  </div>
                  {savedNoticeId === sp.id && (
                    <span className="inline-flex items-center gap-1 text-xs text-teal-700 dark:text-teal-400 shrink-0 mt-2">
                      <Check className="w-3.5 h-3.5" />
                      Opgeslagen
                    </span>
                  )}
                </div>

                {/* Speaking Share Bar */}
                <div>
                  <div className="flex items-center justify-between text-xs text-zinc-500 dark:text-zinc-400 tabular-nums mb-1.5">
                    <span>
                      {formatDuration(st.seconds)} · {st.lines} {st.lines === 1 ? 'regel' : 'regels'} · {st.words} woorden
                    </span>
                    <span>{sharePct}%</span>
                  </div>
                  <div className="h-1.5 w-full rounded-full bg-zinc-100 dark:bg-zinc-800 overflow-hidden">
                    <div
                      className="h-full rounded-full transition-all"
                      style={{ width: `${Math.max(st.seconds > 0 ? 3 : 0, sharePct)}%`, backgroundColor: sp.color }}
                    />
                  </div>
                </div>

                {/* Voice Profile Hint */}
                <div>
                  <label className="block text-xs font-medium text-zinc-500 dark:text-zinc-400 mb-1">
                    Stemprofiel (helpt bij herkenning in volgende blokken)
                  </label>
                  <input
                    type="text"
                    value={sp.voiceProfile}
                    onChange={(e) => handleSavePatch(sp, { voiceProfile: e.target.value })}
                    placeholder="Bijv. rustige lage mannenstem, spreekt duidelijk"
                    className="w-full min-h-[40px] px-3 rounded-xl border border-black/[0.08] dark:border-white/[0.12] bg-black/[0.03] dark:bg-white/[0.05] text-xs text-[#1D1D1F] dark:text-[#F5F5F7] placeholder:text-black/40 dark:placeholder:text-white/40 focus:outline-none focus:ring-2 focus:ring-[#007AFF]/40 dark:focus:ring-[#0A84FF]/50"
                  />
                </div>

                {/* Color Palette */}
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-1.5">
                    {SPEAKER_PALETTE.map((hex) => (
                      <button
                        key={hex}
                        type="button"
                        onClick={() => handleSavePatch(sp, { color: hex })}
                        aria-label={`Kleur ${hex}`}
                        className={`w-6 h-6 rounded-full cursor-pointer transition-transform ${
                          sp.color === hex ? 'scale-110 ring-2 ring-offset-2 ring-zinc-900 dark:ring-zinc-100 dark:ring-offset-zinc-900' : 'opacity-70 hover:opacity-100'
                        }`}
                        style={{ backgroundColor: hex }}
                      />
                    ))}
                  </div>

                  <button
                    type="button"
                    onClick={() => handleSavePatch(sp, { isSelf: !sp.isSelf })}
                    className={`min-h-[34px] inline-flex items-center gap-1.5 px-2.5 rounded-lg text-xs font-medium transition-colors cursor-pointer whitespace-nowrap ${
                      sp.isSelf
                        ? 'bg-[#007AFF] dark:bg-[#0A84FF] text-white'
                        : 'bg-black/[0.06] dark:bg-white/[0.1] text-black/70 dark:text-white/75'
                    }`}
                  >
                    <UserCheck className="w-3.5 h-3.5" />
                    <span>{sp.isSelf ? 'Ik' : 'Dit ben ik'}</span>
                  </button>
                </div>

                {/* Merge Controls */}
                {otherSpeakers.length > 0 && (
                  <div className="pt-3 border-t border-zinc-100 dark:border-zinc-800">
                    {mergeSource === sp.id ? (
                      <div className="flex items-center gap-2">
                        <select
                          value={mergeTarget}
                          onChange={(e) => setMergeTarget(e.target.value)}
                          className="flex-1 min-h-[38px] rounded-xl border border-zinc-200 dark:border-zinc-700 bg-white dark:bg-zinc-950 px-2.5 text-xs text-zinc-800 dark:text-zinc-200"
                        >
                          <option value="">Kies doelspeker...</option>
                          {otherSpeakers.map((o) => (
                            <option key={o.id} value={o.id}>
                              {o.name}
                            </option>
                          ))}
                        </select>
                        <button
                          type="button"
                          disabled={!mergeTarget}
                          onClick={() => {
                            if (mergeTarget) {
                              onMergeSpeakers(sp.id, mergeTarget);
                              setMergeSource(null);
                              setMergeTarget('');
                            }
                          }}
                          className="min-h-[38px] px-3 rounded-xl bg-zinc-900 dark:bg-zinc-100 text-white dark:text-zinc-900 text-xs font-medium disabled:opacity-40 cursor-pointer"
                        >
                          Voeg samen
                        </button>
                        <button
                          type="button"
                          onClick={() => setMergeSource(null)}
                          className="min-h-[38px] px-2 text-xs text-zinc-500 cursor-pointer"
                        >
                          Annuleer
                        </button>
                      </div>
                    ) : (
                      <button
                        type="button"
                        onClick={() => {
                          setMergeSource(sp.id);
                          setMergeTarget(otherSpeakers[0]?.id || '');
                        }}
                        className="inline-flex items-center gap-1.5 text-xs font-medium text-zinc-600 dark:text-zinc-400 hover:text-zinc-900 dark:hover:text-zinc-100 cursor-pointer"
                      >
                        <Merge className="w-3.5 h-3.5" />
                        <span>Samenvoegen met andere spreker</span>
                      </button>
                    )}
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
