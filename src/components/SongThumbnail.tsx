import { useState } from 'react';
import { Music2 } from 'lucide-react';

interface SongThumbnailProps {
  src: string;
  alt: string;
  className?: string;
}

export function SongThumbnail({ src, alt, className = 'w-24 h-14' }: SongThumbnailProps) {
  const [failed, setFailed] = useState(false);

  if (failed || !src) {
    return (
      <div
        className={`${className} shrink-0 rounded-lg bg-gradient-to-br from-[#1C2130] to-[#12151F] border border-white/[0.08] flex items-center justify-center text-amber-400/70`}
        aria-label={alt}
      >
        <Music2 className="w-5 h-5" />
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt}
      referrerPolicy="no-referrer"
      loading="lazy"
      onError={() => setFailed(true)}
      className={`${className} shrink-0 rounded-lg object-cover bg-[#13161E] border border-white/[0.06]`}
    />
  );
}
