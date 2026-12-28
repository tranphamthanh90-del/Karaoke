import {
  ArrowUpToLine,
  Heart,
  ListPlus,
  Play,
  Trash2,
  Zap,
} from 'lucide-react';
import type { KaraokeSong } from '../types';
import { SongThumbnail } from './SongThumbnail';

interface SongRowProps {
  song: KaraokeSong;
  mode: 'search' | 'queue' | 'library';
  index?: number;
  isFavorite?: boolean;
  isPlayingNow?: boolean;
  onPlayNow?: (song: KaraokeSong) => void;
  onAddQueue?: (song: KaraokeSong) => void;
  onAddPriority?: (song: KaraokeSong) => void;
  onMoveTop?: (queueId: string) => void;
  onRemove?: (queueId: string) => void;
  onToggleFavorite?: (song: KaraokeSong) => void;
}

export function SongRow({
  song,
  mode,
  index,
  isFavorite = false,
  isPlayingNow = false,
  onPlayNow,
  onAddQueue,
  onAddPriority,
  onMoveTop,
  onRemove,
  onToggleFavorite,
}: SongRowProps) {
  return (
    <div
      className={`group flex items-center gap-3 px-3 py-2.5 rounded-xl transition-colors duration-150 ${
        isPlayingNow
          ? 'bg-amber-500/[0.09] border border-amber-500/25'
          : 'hover:bg-white/[0.04] border border-transparent'
      }`}
    >
      {mode === 'queue' && typeof index === 'number' && (
        <span
          className={`w-6 text-center font-mono text-xs tabular-nums shrink-0 ${
            song.isPriority ? 'text-amber-400 font-semibold' : 'text-zinc-500'
          }`}
        >
          {String(index + 1).padStart(2, '0')}
        </span>
      )}

      <button
        type="button"
        onClick={() => onPlayNow?.(song)}
        className="relative shrink-0 rounded-lg overflow-hidden focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
        title="Hát ngay bài này"
      >
        <SongThumbnail src={song.thumbnail} alt={song.title} className="w-[84px] h-[48px]" />
        <span className="absolute inset-0 bg-black/50 opacity-0 group-hover:opacity-100 transition-opacity duration-150 flex items-center justify-center">
          <Play className="w-4 h-4 text-white fill-white" />
        </span>
      </button>

      <div className="min-w-0 flex-1">
        <button
          type="button"
          onClick={() => onPlayNow?.(song)}
          className="text-left w-full text-[13.5px] font-medium leading-snug text-zinc-100 hover:text-amber-300 transition-colors line-clamp-2 focus-visible:outline-none focus-visible:underline"
          title={song.title}
        >
          {song.title}
        </button>

        {/* Zero-pill unboxed metadata with typographic separators */}
        <div className="mt-1 flex items-center gap-1.5 text-xs text-zinc-400 truncate">
          <span className="truncate max-w-[140px]">{song.channel}</span>
          {song.duration && (
            <>
              <span aria-hidden="true" className="text-zinc-600">
                ·
              </span>
              <span className="font-mono tabular-nums text-zinc-400 shrink-0">
                {song.duration}
              </span>
            </>
          )}
          {mode === 'queue' && song.isPriority && (
            <>
              <span aria-hidden="true" className="text-zinc-600">
                ·
              </span>
              <span className="text-amber-400 font-medium shrink-0">Ưu tiên</span>
            </>
          )}
          {mode === 'queue' && song.addedBy === 'remote' && (
            <>
              <span aria-hidden="true" className="text-zinc-600">
                ·
              </span>
              <span className="text-zinc-300 shrink-0">Từ Remote</span>
            </>
          )}
        </div>
      </div>

      {/* Action buttons */}
      <div className="flex items-center gap-1 shrink-0">
        {mode === 'queue' ? (
          <>
            {index !== 0 && onMoveTop && (
              <button
                type="button"
                onClick={() => onMoveTop(song.queueId)}
                title="Đẩy lên hát kế tiếp (Ưu tiên)"
                aria-label="Đẩy lên hát kế tiếp"
                className="min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg text-zinc-400 hover:text-amber-400 hover:bg-amber-500/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
              >
                <ArrowUpToLine className="w-4 h-4" />
              </button>
            )}
            {onPlayNow && (
              <button
                type="button"
                onClick={() => onPlayNow(song)}
                title="Hát ngay"
                aria-label="Hát ngay"
                className="min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg text-zinc-400 hover:text-white hover:bg-white/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
              >
                <Play className="w-4 h-4" />
              </button>
            )}
            {onRemove && (
              <button
                type="button"
                onClick={() => onRemove(song.queueId)}
                title="Xóa khỏi hàng chờ"
                aria-label="Xóa khỏi hàng chờ"
                className="min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg text-zinc-500 hover:text-rose-400 hover:bg-rose-500/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-rose-400"
              >
                <Trash2 className="w-4 h-4" />
              </button>
            )}
          </>
        ) : (
          <>
            {onAddPriority && (
              <button
                type="button"
                onClick={() => onAddPriority(song)}
                title="Ưu tiên hát trước"
                aria-label="Ưu tiên hát trước"
                className="min-h-[36px] px-2.5 flex items-center gap-1 rounded-lg text-xs font-medium text-amber-300 bg-amber-500/10 hover:bg-amber-500/20 border border-amber-500/20 transition-colors whitespace-nowrap shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
              >
                <Zap className="w-3.5 h-3.5" />
                <span className="hidden sm:inline">Ưu tiên</span>
              </button>
            )}
            {onAddQueue && (
              <button
                type="button"
                onClick={() => onAddQueue(song)}
                title="Thêm vào hàng chờ"
                aria-label="Thêm vào hàng chờ"
                className="min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg text-zinc-300 hover:text-white bg-white/[0.05] hover:bg-white/[0.12] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
              >
                <ListPlus className="w-4 h-4" />
              </button>
            )}
            {onToggleFavorite && (
              <button
                type="button"
                onClick={() => onToggleFavorite(song)}
                title={isFavorite ? 'Bỏ yêu thích' : 'Lưu vào yêu thích'}
                aria-label={isFavorite ? 'Bỏ yêu thích' : 'Lưu vào yêu thích'}
                className={`min-h-[36px] min-w-[36px] flex items-center justify-center rounded-lg transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400 ${
                  isFavorite
                    ? 'text-rose-400 hover:bg-rose-500/10'
                    : 'text-zinc-500 hover:text-zinc-200 hover:bg-white/[0.06]'
                }`}
              >
                <Heart className={`w-4 h-4 ${isFavorite ? 'fill-rose-400' : ''}`} />
              </button>
            )}
          </>
        )}
      </div>
    </div>
  );
}
