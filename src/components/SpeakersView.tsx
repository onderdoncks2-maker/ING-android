import React, { useMemo, useState } from 'react';
import { Check, Merge, UserCheck } from 'lucide-react';
import { SPEAKER_PALETTE, type SpeakerProfile, type TranscriptSegment } from '../types';
import { formatDuration } from '../lib/storage';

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

  return (
    <div className="space-y-4">
      <div>
        <h2 className="text-xl font-semibold tracking-tight text-zinc-900 dark:text-zinc-50">
          Sprekers
        </h2>
        <p className="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
          Geef herkende stemmen een echte naam en stemprofiel. Zo blijven gesprekken de hele dag herkenbaar per persoon.
        </p>
      </div>

      {sortedSpeakers.length === 0 ? (
        <section className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 px-6 py-14 text-center">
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
                className="rounded-3xl bg-white dark:bg-zinc-900 border border-zinc-200/80 dark:border-zinc-800 p-5 space-y-4"
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-center gap-3 min-w-0 flex-1">
                    <div
                      className="w-9 h-9 rounded-full shrink-0 flex items-center justify-center text-white text-sm font-semibold"
                      style={{ backgroundColor: sp.color }}
                    >
                      {(sp.name.trim()[0] || '?').toUpperCase()}
                    </div>
                    <input
                      type="text"
                      value={sp.name}
                      onChange={(e) => handleSavePatch(sp, { name: e.target.value })}
                      aria-label="Naam van spreker"
                      className="w-full min-h-[40px] px-2.5 rounded-xl bg-zinc-50 dark:bg-zinc-800/70 border border-transparent focus:border-zinc-300 dark:focus:border-zinc-700 text-sm font-semibold text-zinc-900 dark:text-zinc-100 focus:outline-none"
                    />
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
                    className="w-full min-h-[40px] px-3 rounded-xl border border-zinc-200 dark:border-zinc-800 bg-white dark:bg-zinc-950 text-xs text-zinc-800 dark:text-zinc-200 placeholder:text-zinc-400 focus:outline-none focus:ring-2 focus:ring-orange-600/30"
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
                        ? 'bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-900'
                        : 'bg-zinc-100 dark:bg-zinc-800 text-zinc-600 dark:text-zinc-300'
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
