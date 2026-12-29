import { useEffect, useState } from 'react';
import { RotateCcw, Save, Trash2, X } from 'lucide-react';

export interface AppSettings {
  authorName: string;
  autoKaraoke: boolean;
  autoNext: boolean;
}

export const APP_VERSION = '2.0';
export const DEFAULT_APP_SETTINGS: AppSettings = {
  authorName: 'Trần Phạm Thành',
  autoKaraoke: true,
  autoNext: true,
};

interface SettingsModalProps {
  isOpen: boolean;
  settings: AppSettings;
  favoritesCount: number;
  historyCount: number;
  onSave: (next: AppSettings) => void;
  onClearFavorites: () => void;
  onClearHistory: () => void;
  onClose: () => void;
}

export function SettingsModal({
  isOpen,
  settings,
  favoritesCount,
  historyCount,
  onSave,
  onClearFavorites,
  onClearHistory,
  onClose,
}: SettingsModalProps) {
  const [authorName, setAuthorName] = useState(settings.authorName);
  const [autoKaraoke, setAutoKaraoke] = useState(settings.autoKaraoke);
  const [autoNext, setAutoNext] = useState(settings.autoNext);

  useEffect(() => {
    if (isOpen) {
      setAuthorName(settings.authorName);
      setAutoKaraoke(settings.autoKaraoke);
      setAutoNext(settings.autoNext);
    }
  }, [isOpen, settings]);

  useEffect(() => {
    if (!isOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    onSave({
      authorName: authorName.trim() || DEFAULT_APP_SETTINGS.authorName,
      autoKaraoke,
      autoNext,
    });
    onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="settings-modal-title"
      onClick={onClose}
    >
      <div
        className="w-full max-w-md rounded-2xl bg-[#13161E] border border-white/[0.1] p-6 shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2
              id="settings-modal-title"
              className="font-display text-lg font-bold text-white"
            >
              Cài đặt ứng dụng
            </h2>
            <p className="mt-0.5 text-xs text-zinc-400">
              Karaoke YouTube Studio · Phiên bản {APP_VERSION}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng"
            className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-xl text-zinc-400 hover:text-white hover:bg-white/[0.08] transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-5 space-y-5">
          <div>
            <label
              htmlFor="author-name-input"
              className="block text-xs font-medium text-zinc-300 mb-1.5"
            >
              Tên tác giả / Chủ phòng hát
            </label>
            <input
              id="author-name-input"
              type="text"
              value={authorName}
              onChange={(e) => setAuthorName(e.target.value)}
              placeholder="Trần Phạm Thành"
              className="w-full h-11 px-3.5 rounded-xl bg-[#0B0D12] border border-white/[0.1] text-sm text-white placeholder:text-zinc-500 focus:outline-none focus:border-amber-500/60"
            />
          </div>

          <div className="space-y-3 pt-1">
            <label className="flex items-center justify-between gap-3 cursor-pointer">
              <div>
                <p className="text-sm font-medium text-zinc-100">
                  Tự thêm chữ &quot;karaoke&quot;
                </p>
                <p className="text-xs text-zinc-400">
                  Tự động gắn từ khóa karaoke khi tìm theo tên bài hát
                </p>
              </div>
              <input
                type="checkbox"
                checked={autoKaraoke}
                onChange={(e) => setAutoKaraoke(e.target.checked)}
                className="accent-amber-500 w-4 h-4 rounded shrink-0"
              />
            </label>

            <label className="flex items-center justify-between gap-3 cursor-pointer">
              <div>
                <p className="text-sm font-medium text-zinc-100">
                  Tự động chuyển bài tiếp theo
                </p>
                <p className="text-xs text-zinc-400">
                  Phát bài kế tiếp trong hàng chờ ngay khi hết bài hiện tại
                </p>
              </div>
              <input
                type="checkbox"
                checked={autoNext}
                onChange={(e) => setAutoNext(e.target.checked)}
                className="accent-amber-500 w-4 h-4 rounded shrink-0"
              />
            </label>
          </div>

          <div className="pt-4 border-t border-white/[0.08] space-y-2">
            <p className="text-xs font-medium text-zinc-400">Quản lý dữ liệu trên máy</p>
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={favoritesCount === 0}
                onClick={onClearFavorites}
                className="min-h-[38px] px-3 rounded-xl bg-rose-500/10 hover:bg-rose-500/20 disabled:opacity-40 text-rose-300 text-xs font-medium flex items-center gap-1.5 transition-colors"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Xóa yêu thích ({favoritesCount})
              </button>
              <button
                type="button"
                disabled={historyCount === 0}
                onClick={onClearHistory}
                className="min-h-[38px] px-3 rounded-xl bg-white/[0.06] hover:bg-white/[0.11] disabled:opacity-40 text-zinc-300 text-xs font-medium flex items-center gap-1.5 transition-colors"
              >
                <RotateCcw className="w-3.5 h-3.5" />
                Xóa lịch sử ({historyCount})
              </button>
            </div>
          </div>

          <div className="pt-4 border-t border-white/[0.08] flex items-center justify-end gap-2.5">
            <button
              type="button"
              onClick={onClose}
              className="min-h-[42px] px-4 rounded-xl bg-white/[0.06] hover:bg-white/[0.11] text-zinc-200 text-sm font-medium transition-colors"
            >
              Đóng
            </button>
            <button
              type="submit"
              className="min-h-[42px] px-4 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-sm flex items-center gap-1.5 transition-colors"
            >
              <Save className="w-4 h-4" />
              Lưu cài đặt
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
