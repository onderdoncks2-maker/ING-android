import React from 'react';
import type { SpeakerProfile } from '../types';

interface SpeakerAvatarProps {
  speaker: Pick<SpeakerProfile, 'name' | 'color' | 'avatarDataUrl'>;
  size?: 'dot-or-sm' | 'sm' | 'md' | 'lg';
  className?: string;
}

export const SpeakerAvatar: React.FC<SpeakerAvatarProps> = ({
  speaker,
  size = 'md',
  className = '',
}) => {
  const initial = (speaker.name.trim()[0] || '?').toUpperCase();

  if (size === 'dot-or-sm') {
    if (speaker.avatarDataUrl) {
      return (
        <img
          src={speaker.avatarDataUrl}
          alt={speaker.name}
          className={`w-6 h-6 rounded-full object-cover shrink-0 border-[1.5px] ${className}`}
          style={{ borderColor: speaker.color }}
        />
      );
    }
    return (
      <span
        className={`w-2.5 h-2.5 rounded-full shrink-0 ${className}`}
        style={{ backgroundColor: speaker.color }}
      />
    );
  }

  const sizeClass =
    size === 'sm'
      ? 'w-7 h-7 text-xs'
      : size === 'lg'
      ? 'w-14 h-14 text-lg'
      : 'w-9 h-9 text-sm';

  if (speaker.avatarDataUrl) {
    return (
      <img
        src={speaker.avatarDataUrl}
        alt={speaker.name}
        className={`${sizeClass} rounded-full object-cover shrink-0 border-2 ${className}`}
        style={{ borderColor: speaker.color }}
      />
    );
  }

  return (
    <div
      className={`${sizeClass} rounded-full shrink-0 flex items-center justify-center text-white font-semibold select-none ${className}`}
      style={{ backgroundColor: speaker.color }}
    >
      {initial}
    </div>
  );
};
