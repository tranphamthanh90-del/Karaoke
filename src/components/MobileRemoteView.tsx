import { useEffect, useState } from 'react';
import {
  ArrowLeft,
  Heart,
  ListMusic,
  Loader2,
  Mic,
  MicOff,
  Pause,
  Play,
  RotateCcw,
  Search,
  SkipForward,
  Sliders,
  Trash2,
  Volume2,
  VolumeX,
  Wifi,
  X,
} from 'lucide-react';
import type { KaraokeSong } from '../types';
import { useKaraokeRoom } from '../hooks/useKaraokeRoom';
import { useLocalLibrary } from '../hooks/useLocalLibrary';
import { useVoiceSearch } from '../hooks/useVoiceSearch';
import {
  extractVideoId,
  fetchVideoByInput,
  formatTime,
  KARAOKE_CATEGORIES,
  searchKaraokeApi,
} from '../utils/karaoke';
import { SongRow } from './SongRow';
import { SongThumbnail } from './SongThumbnail';

interface MobileRemoteViewProps {
  roomCode: string;
  onExitRemote: () => void;
}

type RemoteTab = 'search' | 'queue' | 'controls' | 'favorites';

export function MobileRemoteView({ roomCode, onExitRemote }: MobileRemoteViewProps) {
  const [activeTab, setActiveTab] = useState<RemoteTab>('search');
  const [query, setQuery] = useState('');
  const [autoKaraoke, setAutoKaraoke] = useState(true);
  const [results, setResults] = useState<KaraokeSong[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [toast, setToast] = useState<string | null>(null);

  const showToast = (msg: string) => {
    setToast(msg);
  };

  useEffect(() => {
    if (!toast) return;
    const t = window.setTimeout(() => setToast(null), 2600);
    return () => window.clearTimeout(t);
  }, [toast]);

  const {
    roomState,
    connectionStatus,
    addToQueue,
    playNow,
    moveTop,
    removeFromQueue,
    clearQueue,
    nextSong,
    sendPlaybackCommand,
  } = useKaraokeRoom({
    roomCode,
    role: 'remote',
    onToast: (message) => showToast(message),
  });

  const { favorites, isFavorite, toggleFavorite } = useLocalLibrary();

  const runSearch = async (raw: string) => {
    const trimmed = raw.trim();
    if (!trimmed) return;
    setSearching(true);
    setSearchError(null);

    const directId = extractVideoId(trimmed);
    if (directId) {
      const { song, error } = await fetchVideoByInput(trimmed);
      setSearching(false);
      if (song) {
        setResults([song]);
      } else {
        setSearchError(error || 'Không tìm thấy video YouTube này.');
      }
      return;
    }

    const { results: found, error } = await searchKaraokeApi(trimmed, autoKaraoke);
    setSearching(false);
    if (error) {
      setSearchError(error);
    } else if (found.length === 0) {
      setSearchError('Không tìm thấy bài hát phù hợp. Hãy thử từ khóa khác.');
    }
    setResults(found);
  };

  const { isSupported: voiceSupported, isListening, voiceError, toggleListening } =
    useVoiceSearch((transcript) => {
      setQuery(transcript);
      void runSearch(transcript);
    });

  // Load initial Vietnamese karaoke picks on mount
  useEffect(() => {
    void runSearch(KARAOKE_CATEGORIES[0].query);
  }, []);

  const handleQueueSong = (song: KaraokeSong, priority = false) => {
    addToQueue(song, { priority, playIfIdle: true });
    showToast(priority ? `Đã ưu tiên: ${song.title}` : `Đã thêm: ${song.title}`);
  };

  const handlePlayNow = (song: KaraokeSong) => {
    playNow(song);
    showToast(`Đang phát trên TV: ${song.title}`);
  };

  const { currentSong, queue, playback, connectedPlayers } = roomState;

  return (
    <div className="min-h-screen bg-[#0B0D12] text-[#F4F5F7] flex flex-col">
      {/* Compact Sticky Top Bar (52px) */}
      <header className="sticky top-0 z-30 h-[52px] bg-[#10131B]/95 backdrop-blur-md border-b border-white/[0.08] px-4 flex items-center justify-between gap-3">
        <button
          type="button"
          onClick={onExitRemote}
          aria-label="Mở màn hình phát chính"
          className="min-h-[44px] min-w-[44px] -ml-2 flex items-center justify-center rounded-xl text-zinc-300 hover:text-white transition-colors"
        >
          <ArrowLeft className="w-5 h-5" />
        </button>

        <div className="min-w-0 flex-1 text-center">
          <div className="font-display text-sm font-bold text-white truncate">
            Remote Phòng <span className="font-mono text-amber-400">{roomCode}</span>
          </div>
        </div>

        <div className="flex items-center gap-1.5 text-xs text-zinc-400 shrink-0">
          <Wifi
            className={`w-4 h-4 ${
              connectionStatus === 'connected' ? 'text-emerald-400' : 'text-amber-400'
            }`}
          />
          <span className="hidden sm:inline">
            {connectedPlayers > 0 ? 'Đã nối TV' : 'Chờ TV'}
          </span>
        </div>
      </header>

      {/* Main Content Container (Expands cleanly on desktop/tablet too) */}
      <main className="flex-1 w-full max-w-4xl mx-auto px-4 pt-4 pb-24">
        {/* Compact Now-Playing Strip (when not on Controls tab) */}
        {activeTab !== 'controls' && currentSong && (
          <div className="mb-4 p-3 rounded-2xl bg-[#141822] border border-white/[0.08] flex items-center gap-3">
            <SongThumbnail
              src={currentSong.thumbnail}
              alt={currentSong.title}
              className="w-16 h-10"
            />
            <div className="min-w-0 flex-1">
              <p className="text-xs text-amber-400 font-medium">Đang phát trên TV</p>
              <p className="text-sm font-semibold text-white truncate">{currentSong.title}</p>
            </div>
            <div className="flex items-center gap-1 shrink-0">
              <button
                type="button"
                onClick={() => sendPlaybackCommand('togglePlay')}
                aria-label={playback.isPlaying ? 'Tạm dừng' : 'Phát'}
                className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl bg-amber-500 text-zinc-950"
              >
                {playback.isPlaying ? (
                  <Pause className="w-4 h-4 fill-zinc-950" />
                ) : (
                  <Play className="w-4 h-4 fill-zinc-950" />
                )}
              </button>
              <button
                type="button"
                onClick={nextSong}
                aria-label="Qua bài"
                className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl bg-white/[0.07] text-zinc-100"
              >
                <SkipForward className="w-4 h-4" />
              </button>
            </div>
          </div>
        )}

        {/* TAB 1: SEARCH */}
        {activeTab === 'search' && (
          <section className="space-y-4">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                void runSearch(query);
              }}
              className="flex items-center gap-2"
            >
              <div className="relative flex-1 min-w-0">
                <Search className="w-4 h-4 text-zinc-500 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                <input
                  type="text"
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  placeholder="Tìm tên bài hát hoặc dán link YouTube..."
                  className="w-full h-12 pl-10 pr-9 rounded-xl bg-[#141822] border border-white/[0.1] text-sm text-white placeholder:text-zinc-500 focus:outline-none focus:border-amber-500/60"
                />
                {query && (
                  <button
                    type="button"
                    onClick={() => setQuery('')}
                    aria-label="Xóa từ khóa"
                    className="absolute right-2 top-1/2 -translate-y-1/2 min-h-[36px] min-w-[36px] flex items-center justify-center text-zinc-400 hover:text-white"
                  >
                    <X className="w-4 h-4" />
                  </button>
                )}
              </div>

              {voiceSupported && (
                <button
                  type="button"
                  onClick={toggleListening}
                  aria-label="Tìm bằng giọng nói"
                  className={`min-h-[48px] min-w-[48px] flex items-center justify-center rounded-xl border transition-colors shrink-0 ${
                    isListening
                      ? 'bg-rose-500 text-white border-rose-400'
                      : 'bg-[#141822] text-zinc-200 border-white/[0.1] hover:bg-white/[0.08]'
                  }`}
                >
                  {isListening ? <MicOff className="w-5 h-5" /> : <Mic className="w-5 h-5" />}
                </button>
              )}

              <button
                type="submit"
                disabled={searching}
                className="min-h-[48px] px-4 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-sm transition-colors whitespace-nowrap shrink-0"
              >
                Tìm
              </button>
            </form>

            {/* Quick Category Buttons & Auto-Karaoke toggle */}
            <div className="flex items-center justify-between gap-3 flex-wrap">
              <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
                {KARAOKE_CATEGORIES.map((cat) => (
                  <button
                    key={cat.id}
                    type="button"
                    onClick={() => {
                      setQuery(cat.label);
                      void runSearch(cat.query);
                    }}
                    className="min-h-[38px] px-3 rounded-lg bg-[#141822] hover:bg-white/[0.1] border border-white/[0.07] text-xs font-medium text-zinc-200 transition-colors whitespace-nowrap shrink-0"
                  >
                    {cat.label}
                  </button>
                ))}
              </div>

              <label className="flex items-center gap-2 text-xs text-zinc-400 cursor-pointer select-none">
                <input
                  type="checkbox"
                  checked={autoKaraoke}
                  onChange={(e) => setAutoKaraoke(e.target.checked)}
                  className="accent-amber-500 w-4 h-4 rounded"
                />
                Tự thêm &quot;karaoke&quot;
              </label>
            </div>

            {voiceError && <p className="text-xs text-amber-400">{voiceError}</p>}

            {searching ? (
              <div className="py-12 flex flex-col items-center justify-center gap-2 text-zinc-400">
                <Loader2 className="w-6 h-6 animate-spin text-amber-400" />
                <span className="text-sm">Đang tìm bài hát trên YouTube...</span>
              </div>
            ) : searchError ? (
              <div className="p-5 rounded-2xl bg-[#141822] border border-white/[0.08] text-center">
                <p className="text-sm text-zinc-300">{searchError}</p>
              </div>
            ) : (
              <div className="divide-y divide-white/[0.05] rounded-2xl bg-[#12151E] border border-white/[0.07] p-1.5">
                {results.map((song) => (
                  <SongRow
                    key={song.videoId}
                    song={song}
                    mode="search"
                    isFavorite={isFavorite(song.videoId)}
                    onPlayNow={handlePlayNow}
                    onAddQueue={(s) => handleQueueSong(s, false)}
                    onAddPriority={(s) => handleQueueSong(s, true)}
                    onToggleFavorite={toggleFavorite}
                  />
                ))}
              </div>
            )}
          </section>
        )}

        {/* TAB 2: QUEUE */}
        {activeTab === 'queue' && (
          <section className="space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="font-display text-base font-bold text-white">
                Danh sách chờ ({queue.length})
              </h2>
              {queue.length > 0 && (
                <button
                  type="button"
                  onClick={clearQueue}
                  className="min-h-[38px] px-3 rounded-lg text-xs font-medium text-rose-300 hover:bg-rose-500/10 flex items-center gap-1.5"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  Xóa hết
                </button>
              )}
            </div>

            {queue.length === 0 ? (
              <div className="py-14 px-6 rounded-2xl bg-[#12151E] border border-white/[0.07] text-center">
                <p className="text-sm text-zinc-400">
                  Hàng chờ đang trống. Hãy sang mục Tìm bài để chọn bài hát tiếp theo.
                </p>
                <button
                  type="button"
                  onClick={() => setActiveTab('search')}
                  className="mt-4 min-h-[44px] px-5 rounded-xl bg-amber-500 text-zinc-950 font-semibold text-sm"
                >
                  Tìm bài hát
                </button>
              </div>
            ) : (
              <div className="divide-y divide-white/[0.05] rounded-2xl bg-[#12151E] border border-white/[0.07] p-1.5">
                {queue.map((song, idx) => (
                  <SongRow
                    key={song.queueId}
                    song={song}
                    mode="queue"
                    index={idx}
                    onPlayNow={handlePlayNow}
                    onMoveTop={moveTop}
                    onRemove={removeFromQueue}
                  />
                ))}
              </div>
            )}
          </section>
        )}

        {/* TAB 3: CONTROLS */}
        {activeTab === 'controls' && (
          <section className="max-w-lg mx-auto space-y-5">
            <div className="p-5 rounded-2xl bg-[#13161E] border border-white/[0.08]">
              {currentSong ? (
                <>
                  <div className="flex items-center gap-3.5">
                    <SongThumbnail
                      src={currentSong.thumbnail}
                      alt={currentSong.title}
                      className="w-24 h-14"
                    />
                    <div className="min-w-0 flex-1">
                      <p className="text-xs text-amber-400 font-medium">Đang phát trên TV</p>
                      <h2 className="mt-0.5 font-display text-base font-bold text-white line-clamp-2">
                        {currentSong.title}
                      </h2>
                      <p className="mt-0.5 text-xs text-zinc-400 truncate">
                        {currentSong.channel}
                      </p>
                    </div>
                  </div>

                  {/* Live Timeline */}
                  <div className="mt-5">
                    <div className="flex items-center justify-between font-mono text-xs tabular-nums text-zinc-400 mb-2">
                      <span>{formatTime(playback.currentTime)}</span>
                      <span>{formatTime(playback.duration)}</span>
                    </div>
                    <input
                      type="range"
                      min={0}
                      max={playback.duration || 100}
                      value={Math.min(playback.currentTime, playback.duration || 100)}
                      onChange={(e) =>
                        sendPlaybackCommand('seek', Number(e.target.value))
                      }
                      aria-label="Tua bài hát trên TV"
                      className="studio-slider w-full"
                    />
                  </div>
                </>
              ) : (
                <div className="py-6 text-center">
                  <p className="text-sm text-zinc-400">TV chưa phát bài hát nào.</p>
                </div>
              )}

              {/* Tactile KTV Transport Buttons */}
              <div className="mt-6 grid grid-cols-3 gap-3">
                <button
                  type="button"
                  onClick={() => sendPlaybackCommand('replay')}
                  disabled={!currentSong}
                  className="min-h-[60px] rounded-2xl bg-white/[0.06] hover:bg-white/[0.12] disabled:opacity-40 flex flex-col items-center justify-center gap-1 text-zinc-200 transition-colors"
                >
                  <RotateCcw className="w-5 h-5" />
                  <span className="text-xs font-medium">Hát lại</span>
                </button>

                <button
                  type="button"
                  onClick={() => sendPlaybackCommand('togglePlay')}
                  disabled={!currentSong}
                  className="min-h-[60px] rounded-2xl bg-amber-500 hover:bg-amber-400 disabled:bg-zinc-800 disabled:text-zinc-500 text-zinc-950 flex flex-col items-center justify-center gap-1 font-semibold transition-colors"
                >
                  {playback.isPlaying ? (
                    <>
                      <Pause className="w-5 h-5 fill-zinc-950" />
                      <span className="text-xs">Tạm dừng</span>
                    </>
                  ) : (
                    <>
                      <Play className="w-5 h-5 fill-zinc-950" />
                      <span className="text-xs">Phát nhạc</span>
                    </>
                  )}
                </button>

                <button
                  type="button"
                  onClick={nextSong}
                  disabled={!currentSong && queue.length === 0}
                  className="min-h-[60px] rounded-2xl bg-white/[0.06] hover:bg-white/[0.12] disabled:opacity-40 flex flex-col items-center justify-center gap-1 text-zinc-200 transition-colors"
                >
                  <SkipForward className="w-5 h-5" />
                  <span className="text-xs font-medium">Qua bài</span>
                </button>
              </div>

              {/* Volume Control */}
              <div className="mt-6 pt-5 border-t border-white/[0.08]">
                <div className="flex items-center justify-between text-xs text-zinc-400 mb-3">
                  <span>Âm lượng TV</span>
                  <span className="font-mono tabular-nums text-zinc-200">
                    {playback.isMuted ? 'Tắt tiếng' : `${Math.round(playback.volume)}%`}
                  </span>
                </div>
                <div className="flex items-center gap-3">
                  <button
                    type="button"
                    onClick={() => sendPlaybackCommand('toggleMute')}
                    aria-label={playback.isMuted ? 'Bật tiếng' : 'Tắt tiếng'}
                    className="min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl bg-white/[0.06] text-zinc-200"
                  >
                    {playback.isMuted ? (
                      <VolumeX className="w-5 h-5 text-rose-400" />
                    ) : (
                      <Volume2 className="w-5 h-5" />
                    )}
                  </button>
                  <input
                    type="range"
                    min={0}
                    max={100}
                    value={playback.isMuted ? 0 : playback.volume}
                    onChange={(e) =>
                      sendPlaybackCommand('volume', Number(e.target.value))
                    }
                    aria-label="Điều chỉnh âm lượng TV"
                    className="studio-slider flex-1"
                  />
                </div>
              </div>
            </div>
          </section>
        )}

        {/* TAB 4: FAVORITES */}
        {activeTab === 'favorites' && (
          <section className="space-y-4">
            <h2 className="font-display text-base font-bold text-white">
              Bài hát yêu thích ({favorites.length})
            </h2>
            {favorites.length === 0 ? (
              <div className="py-14 px-6 rounded-2xl bg-[#12151E] border border-white/[0.07] text-center">
                <p className="text-sm text-zinc-400">
                  Chưa có bài yêu thích nào. Nhấn biểu tượng trái tim để lưu bài tủ của bạn.
                </p>
              </div>
            ) : (
              <div className="divide-y divide-white/[0.05] rounded-2xl bg-[#12151E] border border-white/[0.07] p-1.5">
                {favorites.map((song) => (
                  <SongRow
                    key={song.videoId}
                    song={song}
                    mode="library"
                    isFavorite
                    onPlayNow={handlePlayNow}
                    onAddQueue={(s) => handleQueueSong(s, false)}
                    onAddPriority={(s) => handleQueueSong(s, true)}
                    onToggleFavorite={toggleFavorite}
                  />
                ))}
              </div>
            )}
          </section>
        )}
      </main>

      {/* Non-intrusive toast */}
      {toast && (
        <div className="fixed bottom-20 left-1/2 -translate-x-1/2 z-50 max-w-[90vw] px-4 py-2.5 rounded-xl bg-zinc-900/95 border border-white/15 text-xs font-medium text-white shadow-xl truncate">
          {toast}
        </div>
      )}

      {/* Ergonomic Thumb-Zone Bottom Tab Bar (64px) */}
      <nav
        aria-label="Điều hướng Remote"
        className="fixed bottom-0 left-0 right-0 z-40 h-16 bg-[#10131B]/95 backdrop-blur-md border-t border-white/[0.08]"
      >
        <div className="max-w-4xl mx-auto h-full grid grid-cols-4 items-center">
          <button
            type="button"
            onClick={() => setActiveTab('search')}
            className={`h-full flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'search' ? 'text-amber-400' : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <Search className="w-5 h-5" />
            <span className="text-[11px] font-medium">Tìm bài</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('queue')}
            className={`h-full flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'queue' ? 'text-amber-400' : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <ListMusic className="w-5 h-5" />
            <span className="text-[11px] font-medium tabular-nums">
              Hàng chờ{queue.length > 0 ? ` (${queue.length})` : ''}
            </span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('controls')}
            className={`h-full flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'controls' ? 'text-amber-400' : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <Sliders className="w-5 h-5" />
            <span className="text-[11px] font-medium">Điều khiển</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('favorites')}
            className={`h-full flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'favorites' ? 'text-amber-400' : 'text-zinc-400 hover:text-zinc-200'
            }`}
          >
            <Heart className="w-5 h-5" />
            <span className="text-[11px] font-medium">Yêu thích</span>
          </button>
        </div>
      </nav>
    </div>
  );
}
