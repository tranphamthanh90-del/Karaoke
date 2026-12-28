import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Clock,
  Heart,
  Link2,
  ListMusic,
  Loader2,
  Mic,
  MicOff,
  Search,
  Settings,
  Smartphone,
  Trash2,
  X,
} from 'lucide-react';
import type { KaraokeSong, RemotePlaybackAction } from './types';
import { useKaraokeRoom } from './hooks/useKaraokeRoom';
import { useLocalLibrary } from './hooks/useLocalLibrary';
import { useVoiceSearch } from './hooks/useVoiceSearch';
import {
  extractVideoId,
  fetchVideoByInput,
  generateRoomCode,
  getOrCreatePlayerRoomCode,
  KARAOKE_CATEGORIES,
  searchKaraokeApi,
  setPlayerRoomCode,
} from './utils/karaoke';
import { YouTubeStage, type YouTubeStageHandle } from './components/YouTubeStage';
import { SongRow } from './components/SongRow';
import { RemotePairingModal } from './components/RemotePairingModal';
import { MobileRemoteView } from './components/MobileRemoteView';
import {
  APP_VERSION,
  DEFAULT_APP_SETTINGS,
  SettingsModal,
  type AppSettings,
} from './components/SettingsModal';

const SETTINGS_STORAGE_KEY = 'karaoke_youtube_settings_v1';

function loadSavedSettings(): AppSettings {
  try {
    const raw = localStorage.getItem(SETTINGS_STORAGE_KEY);
    if (!raw) return DEFAULT_APP_SETTINGS;
    const parsed = JSON.parse(raw) as Partial<AppSettings>;
    return {
      authorName: parsed.authorName?.trim() || DEFAULT_APP_SETTINGS.authorName,
      autoKaraoke: parsed.autoKaraoke ?? DEFAULT_APP_SETTINGS.autoKaraoke,
      autoNext: parsed.autoNext ?? DEFAULT_APP_SETTINGS.autoNext,
    };
  } catch {
    return DEFAULT_APP_SETTINGS;
  }
}

type ConsoleTab = 'search' | 'queue' | 'favorites' | 'history';

function getRemoteCodeFromUrl(): string | null {
  if (typeof window === 'undefined') return null;
  const params = new URLSearchParams(window.location.search);
  const code = params.get('remote')?.trim().toUpperCase();
  return code && /^[A-Z0-9]{2,8}$/.test(code) ? code : null;
}

export default function App() {
  const [remoteModeCode, setRemoteModeCode] = useState<string | null>(() =>
    getRemoteCodeFromUrl()
  );

  // Listen for browser back/forward navigation
  useEffect(() => {
    const onPopState = () => {
      setRemoteModeCode(getRemoteCodeFromUrl());
    };
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, []);

  const exitRemoteMode = () => {
    const url = new URL(window.location.href);
    url.searchParams.delete('remote');
    window.history.pushState({}, '', url.toString());
    setRemoteModeCode(null);
  };

  if (remoteModeCode) {
    return <MobileRemoteView roomCode={remoteModeCode} onExitRemote={exitRemoteMode} />;
  }

  return <KaraokeStudioPlayer />;
}

function KaraokeStudioPlayer() {
  const [roomCode, setRoomCode] = useState<string>(() => getOrCreatePlayerRoomCode());
  const [activeTab, setActiveTab] = useState<ConsoleTab>('search');
  const [activeCategoryId, setActiveCategoryId] = useState<string>(KARAOKE_CATEGORIES[0].id);
  const [settings, setSettings] = useState<AppSettings>(() => loadSavedSettings());
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<KaraokeSong[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [remoteModalOpen, setRemoteModalOpen] = useState(false);
  const [settingsModalOpen, setSettingsModalOpen] = useState(false);
  const [toast, setToast] = useState<{ message: string; id: number } | null>(null);

  const autoKaraoke = settings.autoKaraoke;

  const updateSettings = useCallback((next: AppSettings) => {
    setSettings(next);
    try {
      localStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(next));
    } catch {
      // Ignore storage errors
    }
  }, []);

  const stageRef = useRef<YouTubeStageHandle | null>(null);
  const searchInputRef = useRef<HTMLInputElement | null>(null);

  const pushToast = useCallback((message: string) => {
    setToast({ message, id: Date.now() });
  }, []);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(null), 2800);
    return () => window.clearTimeout(timer);
  }, [toast]);

  const handlePlayerCommand = useCallback(
    (action: RemotePlaybackAction, value?: number) => {
      const stage = stageRef.current;
      if (!stage) return;
      switch (action) {
        case 'togglePlay':
          stage.togglePlay();
          break;
        case 'play':
          stage.play();
          break;
        case 'pause':
          stage.pause();
          break;
        case 'replay':
          stage.replay();
          break;
        case 'toggleMute':
          stage.toggleMute();
          break;
        case 'volume':
          if (typeof value === 'number') stage.setVolume(value);
          break;
        case 'seek':
          if (typeof value === 'number') stage.seekTo(value);
          break;
      }
    },
    []
  );

  const {
    roomState,
    connectionStatus,
    addToQueue,
    playNow,
    moveTop,
    removeFromQueue,
    clearQueue,
    nextSong,
    syncPlayback,
  } = useKaraokeRoom({
    roomCode,
    role: 'player',
    onPlayerCommand: handlePlayerCommand,
    onToast: (msg) => pushToast(msg),
  });

  const {
    favorites,
    history,
    isFavorite,
    toggleFavorite,
    recordHistory,
    clearFavorites,
    clearHistory,
  } = useLocalLibrary();

  // Record every played song into local history
  useEffect(() => {
    if (roomState.currentSong) {
      recordHistory(roomState.currentSong);
    }
  }, [roomState.currentSong?.queueId, roomState.currentSong?.videoId, recordHistory]);

  const runSearch = useCallback(
    async (rawQuery: string, forceAutoKaraoke?: boolean) => {
      const trimmed = rawQuery.trim();
      if (!trimmed) return;

      setActiveTab('search');
      setSearching(true);
      setSearchError(null);

      // Direct YouTube URL / Video ID detection
      const directId = extractVideoId(trimmed);
      if (directId) {
        const { song, error } = await fetchVideoByInput(trimmed);
        setSearching(false);
        if (song) {
          setResults([song]);
        } else {
          setSearchError(error || 'Liên kết YouTube không hợp lệ.');
          setResults([]);
        }
        return;
      }

      const { results: found, error } = await searchKaraokeApi(
        trimmed,
        forceAutoKaraoke ?? autoKaraoke
      );
      setSearching(false);
      if (error) {
        setSearchError(error);
        setResults([]);
        return;
      }
      if (found.length === 0) {
        setSearchError('Không tìm thấy bài hát phù hợp. Thử từ khóa khác hoặc dán link YouTube.');
      }
      setResults(found);
    },
    [autoKaraoke]
  );

  // Initial curated Vietnamese karaoke load
  useEffect(() => {
    void runSearch(KARAOKE_CATEGORIES[0].query, false);
  }, []);

  const {
    isSupported: voiceSupported,
    isListening,
    voiceError,
    toggleListening,
  } = useVoiceSearch((transcript) => {
    setQuery(transcript);
    setActiveCategoryId('');
    void runSearch(transcript, autoKaraoke);
  });

  const handleSelectCategory = (catId: string, catQuery: string) => {
    setActiveCategoryId(catId);
    setQuery('');
    void runSearch(catQuery, false);
  };

  const handleAddQueue = (song: KaraokeSong, priority = false) => {
    const willAutoPlay = !roomState.currentSong;
    addToQueue(song, { priority, playIfIdle: true });
    if (willAutoPlay) {
      pushToast(`Đang phát: ${song.title}`);
    } else {
      pushToast(
        priority ? `Đã ưu tiên hát trước: ${song.title}` : `Đã thêm vào hàng chờ: ${song.title}`
      );
    }
  };

  const handlePlayNow = (song: KaraokeSong) => {
    playNow(song);
    pushToast(`Đang phát: ${song.title}`);
  };

  const handleRegenerateRoom = () => {
    const nextCode = generateRoomCode();
    setPlayerRoomCode(nextCode);
    setRoomCode(nextCode);
    pushToast(`Đã tạo mã phòng mới: ${nextCode}`);
  };

  const handlePickQuickSong = () => {
    if (results.length > 0) {
      handlePlayNow(results[0]);
    } else {
      setActiveTab('search');
      searchInputRef.current?.focus();
    }
  };

  const isDirectYouTubeInput = Boolean(extractVideoId(query));
  const { currentSong, queue, connectedRemotes } = roomState;
  const upcomingSong = queue.length > 0 ? queue[0] : null;

  return (
    <div className="min-h-screen bg-[#0B0D12] text-[#F4F5F7] flex flex-col">
      {/* 3-Zone Top Bar Contract */}
      <header className="sticky top-0 z-30 h-16 bg-[#0B0D12]/95 backdrop-blur-md border-b border-white/[0.07]">
        <div className="max-w-[1440px] mx-auto h-full px-4 sm:px-6 flex items-center justify-between gap-8">
          {/* Zone 1: Single-line Brand Wordmark */}
          <a
            href="/"
            onClick={(e) => {
              e.preventDefault();
              handleSelectCategory(KARAOKE_CATEGORIES[0].id, KARAOKE_CATEGORIES[0].query);
            }}
            className="font-display text-lg font-extrabold tracking-tight text-white whitespace-nowrap shrink-0 flex items-center gap-2.5"
          >
            <span className="w-7 h-7 rounded-lg bg-amber-500 text-zinc-950 flex items-center justify-center">
              <Mic className="w-4 h-4 stroke-[2.4]" />
            </span>
            Karaoke YouTube
          </a>

          {/* Zone 2: 4–5 Clean Single-Line Navigation Links (Karaoke Genres) */}
          <nav
            aria-label="Thể loại Karaoke"
            className="hidden md:flex items-center gap-6 text-sm font-medium"
          >
            {KARAOKE_CATEGORIES.map((cat) => {
              const isActive = activeCategoryId === cat.id && activeTab === 'search';
              return (
                <button
                  key={cat.id}
                  type="button"
                  onClick={() => handleSelectCategory(cat.id, cat.query)}
                  className={`py-1 transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                    isActive
                      ? 'text-amber-400 border-amber-400'
                      : 'text-zinc-400 border-transparent hover:text-zinc-100'
                  }`}
                >
                  {cat.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: Single Primary Action */}
          <div className="flex items-center shrink-0">
            <button
              type="button"
              onClick={() => setRemoteModalOpen(true)}
              className="min-h-[40px] px-4 py-2 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-xs sm:text-sm flex items-center gap-2 transition-colors whitespace-nowrap shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-300"
            >
              <Smartphone className="w-4 h-4" />
              <span>Remote điện thoại</span>
              {connectedRemotes > 0 && (
                <span className="font-mono text-xs tabular-nums bg-zinc-950/15 px-1.5 py-0.5 rounded">
                  {connectedRemotes}
                </span>
              )}
            </button>
          </div>
        </div>
      </header>

      {/* Main Desktop Split Studio Canvas */}
      <main className="flex-1 w-full max-w-[1440px] mx-auto px-4 sm:px-6 py-5">
        <div className="grid grid-cols-1 lg:grid-cols-[minmax(0,1.42fr)_minmax(390px,1fr)] gap-5 items-start">
          {/* Left Column: Video Stage + Transport Deck + Quick Queue Peek */}
          <div className="space-y-4 min-w-0">
            <YouTubeStage
              ref={stageRef}
              currentSong={currentSong}
              nextSong={upcomingSong}
              queueCount={queue.length}
              onSongEnded={() => {
                if (settings.autoNext) nextSong();
              }}
              onNextSong={nextSong}
              onPlaybackSync={syncPlayback}
              onOpenRemote={() => setRemoteModalOpen(true)}
              onPickQuickSong={handlePickQuickSong}
            />

            {/* Compact Up-Next Summary & Settings Strip below Stage */}
            <div className="px-4 py-3.5 rounded-2xl bg-[#11141C] border border-white/[0.07] flex flex-wrap items-center justify-between gap-3">
              <div className="min-w-0 flex items-center gap-3 text-sm">
                <span className="text-zinc-400 shrink-0">Kế tiếp:</span>
                {upcomingSong ? (
                  <span className="font-medium text-zinc-100 truncate">
                    {upcomingSong.title}
                    {upcomingSong.isPriority ? ' · Ưu tiên' : ''}
                  </span>
                ) : (
                  <span className="text-zinc-500">
                    Chưa có bài trong hàng chờ
                  </span>
                )}
              </div>

              <div className="flex items-center gap-3 text-xs text-zinc-400 shrink-0">
                <span className="font-mono tabular-nums">
                  Phòng <strong className="text-amber-400">{roomCode}</strong>
                </span>
                <span aria-hidden="true" className="text-zinc-700">
                  ·
                </span>
                <span className="tabular-nums">
                  {queue.length} bài chờ
                </span>
                <span aria-hidden="true" className="text-zinc-700">
                  ·
                </span>
                <button
                  type="button"
                  onClick={() => setSettingsModalOpen(true)}
                  className="min-h-[34px] px-2.5 rounded-lg bg-white/[0.05] hover:bg-white/[0.11] text-zinc-200 font-medium flex items-center gap-1.5 transition-colors whitespace-nowrap"
                >
                  <Settings className="w-3.5 h-3.5 text-amber-400" />
                  <span>Cài đặt</span>
                </button>
              </div>
            </div>
          </div>

          {/* Right Column: Search + Queue + Favorites + History Console */}
          <aside className="flex flex-col bg-[#11141C] border border-white/[0.08] rounded-2xl overflow-hidden lg:h-[calc(100vh-108px)] lg:min-h-[580px]">
            {/* Search Input Header */}
            <div className="p-4 border-b border-white/[0.07] space-y-3">
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  setActiveCategoryId('');
                  void runSearch(query, autoKaraoke);
                }}
                className="flex items-center gap-2"
              >
                <div className="relative flex-1 min-w-0">
                  {isDirectYouTubeInput ? (
                    <Link2 className="w-4 h-4 text-amber-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                  ) : (
                    <Search className="w-4 h-4 text-zinc-500 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                  )}
                  <input
                    ref={searchInputRef}
                    type="text"
                    value={query}
                    onChange={(e) => setQuery(e.target.value)}
                    placeholder="Tên bài hát, ca sĩ hoặc dán link YouTube..."
                    className="w-full h-11 pl-10 pr-8 rounded-xl bg-[#0B0D12] border border-white/[0.09] text-sm text-white placeholder:text-zinc-500 focus:outline-none focus:border-amber-500/60"
                  />
                  {query && (
                    <button
                      type="button"
                      onClick={() => setQuery('')}
                      aria-label="Xóa ô tìm kiếm"
                      className="absolute right-2 top-1/2 -translate-y-1/2 min-h-[32px] min-w-[32px] flex items-center justify-center text-zinc-400 hover:text-white"
                    >
                      <X className="w-4 h-4" />
                    </button>
                  )}
                </div>

                {voiceSupported && (
                  <button
                    type="button"
                    onClick={toggleListening}
                    title={isListening ? 'Dừng nghe giọng nói' : 'Tìm bằng giọng nói tiếng Việt'}
                    aria-label="Tìm bằng giọng nói"
                    className={`min-h-[44px] min-w-[44px] flex items-center justify-center rounded-xl border transition-colors shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400 ${
                      isListening
                        ? 'bg-rose-500 text-white border-rose-400'
                        : 'bg-[#0B0D12] text-zinc-300 border-white/[0.09] hover:text-white hover:bg-white/[0.07]'
                    }`}
                  >
                    {isListening ? <MicOff className="w-4 h-4" /> : <Mic className="w-4 h-4" />}
                  </button>
                )}

                <button
                  type="submit"
                  disabled={searching}
                  className="min-h-[44px] px-4 rounded-xl bg-amber-500 hover:bg-amber-400 disabled:opacity-60 text-zinc-950 font-semibold text-sm transition-colors whitespace-nowrap shrink-0"
                >
                  {isDirectYouTubeInput ? 'Mở link' : 'Tìm'}
                </button>
              </form>

              {/* Helper Row: Auto-Karaoke toggle + Mobile genre shortcuts */}
              <div className="flex items-center justify-between gap-2 text-xs">
                <label className="flex items-center gap-2 text-zinc-400 cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={autoKaraoke}
                    onChange={(e) =>
                      updateSettings({ ...settings, autoKaraoke: e.target.checked })
                    }
                    className="accent-amber-500 w-3.5 h-3.5 rounded"
                  />
                  <span>Tự thêm chữ &quot;karaoke&quot;</span>
                </label>

                {isListening && (
                  <span className="text-rose-400 font-medium">Đang nghe giọng nói...</span>
                )}
                {!isListening && voiceError && (
                  <span className="text-amber-400 truncate max-w-[220px]">{voiceError}</span>
                )}
              </div>

              {/* Segmented Functional Tabs */}
              <div className="grid grid-cols-4 gap-1 p-1 rounded-xl bg-[#0B0D12] border border-white/[0.06]">
                <button
                  type="button"
                  onClick={() => setActiveTab('search')}
                  className={`min-h-[36px] px-2 rounded-lg text-xs font-medium flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                    activeTab === 'search'
                      ? 'bg-[#1B202D] text-white'
                      : 'text-zinc-400 hover:text-zinc-200'
                  }`}
                >
                  <Search className="w-3.5 h-3.5 shrink-0" />
                  <span>Tìm bài</span>
                </button>

                <button
                  type="button"
                  onClick={() => setActiveTab('queue')}
                  className={`min-h-[36px] px-2 rounded-lg text-xs font-medium flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                    activeTab === 'queue'
                      ? 'bg-[#1B202D] text-white'
                      : 'text-zinc-400 hover:text-zinc-200'
                  }`}
                >
                  <ListMusic className="w-3.5 h-3.5 shrink-0" />
                  <span className="tabular-nums">Chờ ({queue.length})</span>
                </button>

                <button
                  type="button"
                  onClick={() => setActiveTab('favorites')}
                  className={`min-h-[36px] px-2 rounded-lg text-xs font-medium flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                    activeTab === 'favorites'
                      ? 'bg-[#1B202D] text-white'
                      : 'text-zinc-400 hover:text-zinc-200'
                  }`}
                >
                  <Heart className="w-3.5 h-3.5 shrink-0" />
                  <span className="tabular-nums">Thích ({favorites.length})</span>
                </button>

                <button
                  type="button"
                  onClick={() => setActiveTab('history')}
                  className={`min-h-[36px] px-2 rounded-lg text-xs font-medium flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                    activeTab === 'history'
                      ? 'bg-[#1B202D] text-white'
                      : 'text-zinc-400 hover:text-zinc-200'
                  }`}
                >
                  <Clock className="w-3.5 h-3.5 shrink-0" />
                  <span>Gần đây</span>
                </button>
              </div>
            </div>

            {/* Scrollable List Viewport */}
            <div className="flex-1 overflow-y-auto karaoke-scroll p-2.5">
              {/* TAB: SEARCH RESULTS */}
              {activeTab === 'search' && (
                <>
                  {/* Mobile-only genre filter bar */}
                  <div className="flex md:hidden items-center gap-1.5 overflow-x-auto pb-2.5 mb-2 border-b border-white/[0.06]">
                    {KARAOKE_CATEGORIES.map((cat) => (
                      <button
                        key={cat.id}
                        type="button"
                        onClick={() => handleSelectCategory(cat.id, cat.query)}
                        className={`min-h-[34px] px-3 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 transition-colors ${
                          activeCategoryId === cat.id
                            ? 'bg-amber-500 text-zinc-950 font-semibold'
                            : 'bg-white/[0.05] text-zinc-300'
                        }`}
                      >
                        {cat.label}
                      </button>
                    ))}
                  </div>

                  {searching ? (
                    <div className="space-y-2 p-2">
                      {Array.from({ length: 6 }).map((_, i) => (
                        <div
                          key={i}
                          className="flex items-center gap-3 p-2 rounded-xl animate-pulse"
                        >
                          <div className="w-[84px] h-[48px] rounded-lg bg-white/[0.06] shrink-0" />
                          <div className="flex-1 space-y-2">
                            <div className="h-3.5 w-4/5 rounded bg-white/[0.07]" />
                            <div className="h-3 w-1/2 rounded bg-white/[0.05]" />
                          </div>
                        </div>
                      ))}
                      <div className="pt-2 flex items-center justify-center gap-2 text-xs text-zinc-400">
                        <Loader2 className="w-3.5 h-3.5 animate-spin text-amber-400" />
                        <span>Đang tìm bài Karaoke trên YouTube...</span>
                      </div>
                    </div>
                  ) : searchError ? (
                    <div className="py-12 px-4 text-center space-y-3">
                      <p className="text-sm text-zinc-300">{searchError}</p>
                      <button
                        type="button"
                        onClick={() =>
                          handleSelectCategory(
                            KARAOKE_CATEGORIES[0].id,
                            KARAOKE_CATEGORIES[0].query
                          )
                        }
                        className="min-h-[40px] px-4 rounded-xl bg-white/[0.07] hover:bg-white/[0.12] text-xs font-medium text-zinc-100"
                      >
                        Tải lại gợi ý Nhạc trẻ
                      </button>
                    </div>
                  ) : (
                    <div className="space-y-0.5">
                      {results.map((song) => (
                        <SongRow
                          key={song.videoId}
                          song={song}
                          mode="search"
                          isFavorite={isFavorite(song.videoId)}
                          isPlayingNow={currentSong?.videoId === song.videoId}
                          onPlayNow={handlePlayNow}
                          onAddQueue={(s) => handleAddQueue(s, false)}
                          onAddPriority={(s) => handleAddQueue(s, true)}
                          onToggleFavorite={toggleFavorite}
                        />
                      ))}
                    </div>
                  )}
                </>
              )}

              {/* TAB: QUEUE */}
              {activeTab === 'queue' && (
                <div>
                  {queue.length > 0 && (
                    <div className="px-2 pb-2 mb-1 flex items-center justify-between border-b border-white/[0.06]">
                      <span className="text-xs text-zinc-400 tabular-nums">
                        {queue.length} bài trong danh sách chờ
                      </span>
                      <button
                        type="button"
                        onClick={clearQueue}
                        className="min-h-[32px] px-2.5 rounded-lg text-xs text-rose-300 hover:bg-rose-500/10 flex items-center gap-1.5 transition-colors"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                        Xóa danh sách
                      </button>
                    </div>
                  )}

                  {queue.length === 0 ? (
                    <div className="py-14 px-5 text-center space-y-3">
                      <p className="text-sm font-medium text-zinc-200">
                        Hàng chờ đang trống
                      </p>
                      <p className="text-xs text-zinc-400 leading-relaxed">
                        Chọn nút &quot;Ưu tiên&quot; hoặc &quot;+&quot; trên kết quả tìm kiếm để xếp lịch hát tự động chuyển bài.
                      </p>
                      <button
                        type="button"
                        onClick={() => setActiveTab('search')}
                        className="min-h-[40px] px-4 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-xs transition-colors"
                      >
                        Tìm bài hát ngay
                      </button>
                    </div>
                  ) : (
                    <div className="space-y-0.5">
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
                </div>
              )}

              {/* TAB: FAVORITES */}
              {activeTab === 'favorites' && (
                <div>
                  {favorites.length === 0 ? (
                    <div className="py-14 px-5 text-center space-y-2">
                      <p className="text-sm font-medium text-zinc-200">
                        Chưa có bài hát yêu thích
                      </p>
                      <p className="text-xs text-zinc-400 leading-relaxed">
                        Nhấn biểu tượng trái tim ở bất kỳ bài nào để lưu danh sách bài tủ trên thiết bị này.
                      </p>
                    </div>
                  ) : (
                    <div className="space-y-0.5">
                      {favorites.map((song) => (
                        <SongRow
                          key={song.videoId}
                          song={song}
                          mode="library"
                          isFavorite
                          isPlayingNow={currentSong?.videoId === song.videoId}
                          onPlayNow={handlePlayNow}
                          onAddQueue={(s) => handleAddQueue(s, false)}
                          onAddPriority={(s) => handleAddQueue(s, true)}
                          onToggleFavorite={toggleFavorite}
                        />
                      ))}
                    </div>
                  )}
                </div>
              )}

              {/* TAB: HISTORY */}
              {activeTab === 'history' && (
                <div>
                  {history.length > 0 && (
                    <div className="px-2 pb-2 mb-1 flex items-center justify-between border-b border-white/[0.06]">
                      <span className="text-xs text-zinc-400 tabular-nums">
                        {history.length} bài đã hát gần đây
                      </span>
                      <button
                        type="button"
                        onClick={clearHistory}
                        className="min-h-[32px] px-2.5 rounded-lg text-xs text-zinc-400 hover:text-rose-300 hover:bg-rose-500/10 flex items-center gap-1.5 transition-colors"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                        Xóa lịch sử
                      </button>
                    </div>
                  )}

                  {history.length === 0 ? (
                    <div className="py-14 px-5 text-center space-y-2">
                      <p className="text-sm font-medium text-zinc-200">
                        Chưa có lịch sử hát
                      </p>
                      <p className="text-xs text-zinc-400">
                        Các bài hát bạn đã mở sẽ tự động lưu tại đây để hát lại nhanh.
                      </p>
                    </div>
                  ) : (
                    <div className="space-y-0.5">
                      {history.map((song) => (
                        <SongRow
                          key={song.videoId}
                          song={song}
                          mode="library"
                          isFavorite={isFavorite(song.videoId)}
                          isPlayingNow={currentSong?.videoId === song.videoId}
                          onPlayNow={handlePlayNow}
                          onAddQueue={(s) => handleAddQueue(s, false)}
                          onAddPriority={(s) => handleAddQueue(s, true)}
                          onToggleFavorite={toggleFavorite}
                        />
                      ))}
                    </div>
                  )}
                </div>
              )}
            </div>
          </aside>
        </div>
      </main>

      {/* Quiet Author & Version Footer */}
      <footer className="border-t border-white/[0.06] py-3 px-4 sm:px-6">
        <div className="max-w-[1440px] mx-auto flex flex-wrap items-center justify-between gap-2 text-xs text-zinc-500">
          <span>
            Karaoke YouTube Studio · Phiên bản {APP_VERSION} · Tác giả:{' '}
            <span className="text-zinc-300 font-medium">{settings.authorName}</span>
          </span>
          <button
            type="button"
            onClick={() => setSettingsModalOpen(true)}
            className="text-zinc-400 hover:text-amber-400 transition-colors"
          >
            Cài đặt ứng dụng
          </button>
        </div>
      </footer>

      {/* Remote Pairing Modal */}
      <RemotePairingModal
        isOpen={remoteModalOpen}
        roomCode={roomCode}
        connectedRemotes={connectedRemotes}
        connectionStatus={connectionStatus}
        onClose={() => setRemoteModalOpen(false)}
        onRegenerateRoom={handleRegenerateRoom}
      />

      {/* App Settings Modal */}
      <SettingsModal
        isOpen={settingsModalOpen}
        settings={settings}
        favoritesCount={favorites.length}
        historyCount={history.length}
        onSave={(next) => {
          updateSettings(next);
          pushToast(`Đã lưu cài đặt (v${APP_VERSION})`);
        }}
        onClearFavorites={() => {
          clearFavorites();
          pushToast('Đã xóa toàn bộ bài yêu thích');
        }}
        onClearHistory={() => {
          clearHistory();
          pushToast('Đã xóa lịch sử hát');
        }}
        onClose={() => setSettingsModalOpen(false)}
      />

      {/* Quiet Toast Feedback */}
      {toast && (
        <div
          key={toast.id}
          role="status"
          className="fixed bottom-5 left-1/2 -translate-x-1/2 z-50 max-w-[92vw] px-4 py-2.5 rounded-xl bg-[#181C27] border border-white/15 text-xs sm:text-sm font-medium text-zinc-100 shadow-2xl truncate"
        >
          {toast.message}
        </div>
      )}
    </div>
  );
}
