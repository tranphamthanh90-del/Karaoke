import { useEffect, useState } from 'react';
import QRCode from 'qrcode';
import {
  Check,
  Copy,
  ExternalLink,
  RefreshCw,
  Smartphone,
  Wifi,
  X,
} from 'lucide-react';

interface RemotePairingModalProps {
  isOpen: boolean;
  roomCode: string;
  connectedRemotes: number;
  connectionStatus: 'connecting' | 'connected' | 'reconnecting';
  onClose: () => void;
  onRegenerateRoom: () => void;
}

export function RemotePairingModal({
  isOpen,
  roomCode,
  connectedRemotes,
  connectionStatus,
  onClose,
  onRegenerateRoom,
}: RemotePairingModalProps) {
  const [qrDataUrl, setQrDataUrl] = useState<string>('');
  const [copied, setCopied] = useState(false);

  const remoteUrl =
    typeof window !== 'undefined'
      ? `${window.location.origin}/?remote=${encodeURIComponent(roomCode)}`
      : '';

  useEffect(() => {
    if (!isOpen || !remoteUrl) return;
    let active = true;
    QRCode.toDataURL(remoteUrl, {
      width: 240,
      margin: 2,
      color: {
        dark: '#0B0D12',
        light: '#FFFFFF',
      },
    })
      .then((url) => {
        if (active) setQrDataUrl(url);
      })
      .catch(() => {
        if (active) setQrDataUrl('');
      });

    return () => {
      active = false;
    };
  }, [isOpen, remoteUrl]);

  useEffect(() => {
    if (!isOpen) return;
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(remoteUrl);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2200);
    } catch {
      // Fallback copy via temporary input
      const el = document.createElement('input');
      el.value = remoteUrl;
      document.body.appendChild(el);
      el.select();
      document.execCommand('copy');
      document.body.removeChild(el);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2200);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="remote-modal-title"
      onClick={onClose}
    >
      <div
        className="w-full max-w-lg rounded-2xl bg-[#13161E] border border-white/[0.1] p-6 shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2
              id="remote-modal-title"
              className="font-display text-lg font-bold text-white"
            >
              Điều khiển Karaoke bằng điện thoại
            </h2>
            <p className="mt-1 text-sm text-zinc-400">
              Quét mã QR hoặc mở liên kết trên điện thoại để tìm bài, ưu tiên hàng chờ và điều khiển phát nhạc theo thời gian thực.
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

        <div className="mt-6 grid grid-cols-1 sm:grid-cols-[180px_1fr] gap-6 items-center">
          {/* QR Box */}
          <div className="flex flex-col items-center justify-center">
            <div className="w-[180px] h-[180px] rounded-2xl bg-white p-2.5 flex items-center justify-center">
              {qrDataUrl ? (
                <img
                  src={qrDataUrl}
                  alt={`Mã QR kết nối phòng ${roomCode}`}
                  className="w-full h-full object-contain"
                />
              ) : (
                <Smartphone className="w-10 h-10 text-zinc-400" />
              )}
            </div>
          </div>

          {/* Room Info & Live Presence */}
          <div className="space-y-4 min-w-0">
            <div>
              <p className="text-xs text-zinc-400">Mã phòng hát</p>
              <div className="mt-1 flex items-center gap-3">
                <span className="font-mono text-2xl font-bold tracking-widest text-amber-400 tabular-nums">
                  {roomCode}
                </span>
                <button
                  type="button"
                  onClick={onRegenerateRoom}
                  title="Tạo mã phòng mới"
                  className="min-h-[36px] px-2.5 rounded-lg text-xs font-medium text-zinc-300 hover:text-white bg-white/[0.06] hover:bg-white/[0.11] flex items-center gap-1.5 transition-colors whitespace-nowrap"
                >
                  <RefreshCw className="w-3.5 h-3.5" />
                  Đổi mã
                </button>
              </div>
            </div>

            <div className="flex items-center gap-2 text-xs text-zinc-300">
              <Wifi
                className={`w-4 h-4 shrink-0 ${
                  connectionStatus === 'connected' ? 'text-emerald-400' : 'text-amber-400'
                }`}
              />
              <span>
                {connectionStatus === 'connected'
                  ? 'Máy chủ Remote đang sẵn sàng'
                  : 'Đang kết nối lại máy chủ...'}
              </span>
              <span aria-hidden="true" className="text-zinc-600">
                ·
              </span>
              <span className="font-mono tabular-nums text-zinc-200">
                {connectedRemotes} điện thoại
              </span>
            </div>

            <div>
              <p className="text-xs text-zinc-400 mb-1.5">Đường dẫn Remote</p>
              <div className="flex items-center gap-2">
                <input
                  type="text"
                  readOnly
                  value={remoteUrl}
                  onFocus={(e) => e.currentTarget.select()}
                  aria-label="Đường dẫn điều khiển từ xa"
                  className="w-full min-w-0 h-10 px-3 rounded-xl bg-[#0B0D12] border border-white/[0.08] font-mono text-xs text-zinc-300 focus:outline-none focus:border-amber-500/50"
                />
                <button
                  type="button"
                  onClick={handleCopy}
                  className="min-h-[40px] px-3.5 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-xs flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
                >
                  {copied ? (
                    <>
                      <Check className="w-4 h-4" />
                      Đã chép
                    </>
                  ) : (
                    <>
                      <Copy className="w-4 h-4" />
                      Chép link
                    </>
                  )}
                </button>
              </div>
            </div>
          </div>
        </div>

        <div className="mt-6 pt-4 border-t border-white/[0.08] flex flex-wrap items-center justify-between gap-3">
          <span className="text-xs text-zinc-400">
            Nhiều điện thoại có thể cùng vào phòng để chọn bài song song.
          </span>
          <a
            href={remoteUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="min-h-[40px] px-4 rounded-xl bg-white/[0.07] hover:bg-white/[0.13] text-zinc-100 text-xs font-medium flex items-center gap-1.5 transition-colors whitespace-nowrap"
          >
            <ExternalLink className="w-3.5 h-3.5" />
            Mở thử Remote ở tab mới
          </a>
        </div>
      </div>
    </div>
  );
}
