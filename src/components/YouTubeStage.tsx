import {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
} from 'react';
import {
  AlertTriangle,
  ExternalLink,
  Maximize2,
  Mic2,
  Minimize2,
  Pause,
  Play,
  RotateCcw,
  SkipForward,
  Smartphone,
  Volume2,
  VolumeX,
} from 'lucide-react';
import type { KaraokeSong, PlaybackState } from '../types';
import { formatTime } from '../utils/karaoke';

interface YTPlayerInstance {
  loadVideoById: (videoId: string) => void;
  playVideo: () => void;
  pauseVideo: () => void;
  stopVideo: () => void;
  seekTo: (seconds: number, allowSeekAhead?: boolean) => void;
  setVolume: (volume: number) => void;
  getVolume: () => number;
  mute: () => void;
  unMute: () => void;
  isMuted: () => boolean;
  getCurrentTime: () => number;
  getDuration: () => number;
  getPlayerState: () => number;
  destroy: () => void;
}

interface YTNamespace {
  Player: new (
    element: HTMLElement | string,
    options: {
      videoId?: string;
      width?: string | number;
      height?: string | number;
      playerVars?: Record<string, string | number>;
      events?: {
        onReady?: (event: { target: YTPlayerInstance }) => void;
        onStateChange?: (event: { data: number; target: YTPlayerInstance }) => void;
        onError?: (event: { data: number }) => void;
      };
    }
  ) => YTPlayerInstance;
  PlayerState: {
    UNSTARTED: number;
    ENDED: number;
    PLAYING: number;
    PAUSED: number;
    BUFFERING: number;
    CUED: number;
  };
}

declare global {
  interface Window {
    YT?: YTNamespace;
    onYouTubeIframeAPIReady?: () => void;
  }
}

let ytApiPromise: Promise<YTNamespace> | null = null;

function loadYouTubeApi(): Promise<YTNamespace> {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('No window'));
  }
  if (window.YT && window.YT.Player) {
    return Promise.resolve(window.YT);
  }
  if (ytApiPromise) return ytApiPromise;

  ytApiPromise = new Promise((resolve) => {
    const existingReady = window.onYouTubeIframeAPIReady;
    window.onYouTubeIframeAPIReady = () => {
      existingReady?.();
      if (window.YT) {
        resolve(window.YT);
      }
    };

    const existingScript = document.querySelector(
      'script[src="https://www.youtube.com/iframe_api"]'
    );
    if (!existingScript) {
      const tag = document.createElement('script');
      tag.src = 'https://www.youtube.com/iframe_api';
      tag.async = true;
      document.head.appendChild(tag);
    }
  });

  return ytApiPromise;
}

export interface YouTubeStageHandle {
  togglePlay: () => void;
  play: () => void;
  pause: () => void;
  replay: () => void;
  seekTo: (seconds: number) => void;
  setVolume: (volume: number) => void;
  toggleMute: () => void;
}

interface YouTubeStageProps {
  currentSong: KaraokeSong | null;
  nextSong: KaraokeSong | null;
  queueCount: number;
  onSongEnded: () => void;
  onNextSong: () => void;
  onPlaybackSync: (playback: Omit<PlaybackState, 'updatedAt'>) => void;
  onOpenRemote: () => void;
  onPickQuickSong: () => void;
}

export const YouTubeStage = forwardRef<YouTubeStageHandle, YouTubeStageProps>(
  function YouTubeStage(
    {
      currentSong,
      nextSong,
      queueCount,
      onSongEnded,
      onNextSong,
      onPlaybackSync,
      onOpenRemote,
      onPickQuickSong,
    },
    ref
  ) {
    const stageContainerRef = useRef<HTMLDivElement | null>(null);
    const playerHostRef = useRef<HTMLDivElement | null>(null);
    const playerRef = useRef<YTPlayerInstance | null>(null);
    const readyRef = useRef(false);
    const loadedVideoRef = useRef<string | null>(null);

    const [isPlaying, setIsPlaying] = useState(false);
    const [currentTime, setCurrentTime] = useState(0);
    const [duration, setDuration] = useState(0);
    const [volume, setVolumeState] = useState(100);
    const [isMuted, setIsMuted] = useState(false);
    const [isFullscreen, setIsFullscreen] = useState(false);
    const [playerError, setPlayerError] = useState<string | null>(null);
    const [seekingValue, setSeekingValue] = useState<number | null>(null);

    const onSongEndedRef = useRef(onSongEnded);
    const onPlaybackSyncRef = useRef(onPlaybackSync);
    onSongEndedRef.current = onSongEnded;
    onPlaybackSyncRef.current = onPlaybackSync;

    const emitSync = useCallback(
      (override?: Partial<Omit<PlaybackState, 'updatedAt'>>) => {
        const p = playerRef.current;
        const safeTime =
          override?.currentTime ??
          (p && readyRef.current ? Number(p.getCurrentTime() || 0) : 0);
        const safeDur =
          override?.duration ??
          (p && readyRef.current ? Number(p.getDuration() || 0) : 0);
        const safeVol =
          override?.volume ??
          (p && readyRef.current ? Number(p.getVolume() ?? 100) : volume);
        const safeMuted =
          override?.isMuted ??
          (p && readyRef.current ? Boolean(p.isMuted()) : isMuted);
        const safePlaying = override?.isPlaying ?? isPlaying;

        onPlaybackSyncRef.current({
          isPlaying: safePlaying,
          currentTime: safeTime,
          duration: safeDur,
          volume: safeVol,
          isMuted: safeMuted,
        });
      },
      [isMuted, isPlaying, volume]
    );

    // Initialize YouTube IFrame Player once when a song is first loaded
    useEffect(() => {
      if (!currentSong) {
        if (playerRef.current && readyRef.current) {
          try {
            playerRef.current.stopVideo();
          } catch {
            // Ignore
          }
        }
        loadedVideoRef.current = null;
        setIsPlaying(false);
        setCurrentTime(0);
        setDuration(0);
        setPlayerError(null);
        return;
      }

      setPlayerError(null);
      let cancelled = false;

      const initOrLoad = async () => {
        const YT = await loadYouTubeApi();
        if (cancelled || !playerHostRef.current) return;

        if (!playerRef.current) {
          playerHostRef.current.innerHTML = '';
          const mountNode = document.createElement('div');
          mountNode.className = 'w-full h-full';
          playerHostRef.current.appendChild(mountNode);

          loadedVideoRef.current = currentSong.videoId;
          playerRef.current = new YT.Player(mountNode, {
            videoId: currentSong.videoId,
            width: '100%',
            height: '100%',
            playerVars: {
              autoplay: 1,
              rel: 0,
              modestbranding: 1,
              playsinline: 1,
              iv_load_policy: 3,
              fs: 1,
            },
            events: {
              onReady: (event) => {
                readyRef.current = true;
                event.target.setVolume(volume);
                if (isMuted) event.target.mute();
                event.target.playVideo();
              },
              onStateChange: (event) => {
                const state = event.data;
                if (state === YT.PlayerState.PLAYING) {
                  setIsPlaying(true);
                  setPlayerError(null);
                  const d = Number(event.target.getDuration() || 0);
                  const t = Number(event.target.getCurrentTime() || 0);
                  setDuration(d);
                  setCurrentTime(t);
                  emitSync({ isPlaying: true, currentTime: t, duration: d });
                } else if (state === YT.PlayerState.PAUSED) {
                  setIsPlaying(false);
                  const d = Number(event.target.getDuration() || 0);
                  const t = Number(event.target.getCurrentTime() || 0);
                  emitSync({ isPlaying: false, currentTime: t, duration: d });
                } else if (state === YT.PlayerState.ENDED) {
                  setIsPlaying(false);
                  onSongEndedRef.current();
                }
              },
              onError: (event) => {
                setIsPlaying(false);
                if (event.data === 101 || event.data === 150) {
                  setPlayerError(
                    'Chủ kênh YouTube chặn phát nhúng video này. Hãy bấm "Qua bài" hoặc chọn bản beat khác.'
                  );
                } else {
                  setPlayerError(
                    'Không thể phát video này (mã lỗi ' +
                      event.data +
                      '). Vui lòng chọn bài khác.'
                  );
                }
              },
            },
          });
        } else if (readyRef.current) {
          loadedVideoRef.current = currentSong.videoId;
          setCurrentTime(0);
          setDuration(0);
          playerRef.current.loadVideoById(currentSong.videoId);
        }
      };

      initOrLoad();

      return () => {
        cancelled = true;
      };
    }, [currentSong?.queueId, currentSong?.videoId]);

    // Cleanup player on unmount
    useEffect(() => {
      return () => {
        if (playerRef.current) {
          try {
            playerRef.current.destroy();
          } catch {
            // Ignore
          }
          playerRef.current = null;
          readyRef.current = false;
        }
      };
    }, []);

    // Poll progress cleanly every 1s while playing
    useEffect(() => {
      if (!currentSong) return;
      const timer = window.setInterval(() => {
        const p = playerRef.current;
        if (!p || !readyRef.current) return;
        try {
          const t = Number(p.getCurrentTime() || 0);
          const d = Number(p.getDuration() || 0);
          const v = Number(p.getVolume() ?? 100);
          const m = Boolean(p.isMuted());
          setCurrentTime(t);
          if (d > 0) setDuration(d);
          setVolumeState(v);
          setIsMuted(m);
          onPlaybackSyncRef.current({
            isPlaying,
            currentTime: t,
            duration: d,
            volume: v,
            isMuted: m,
          });
        } catch {
          // Ignore transient player reads
        }
      }, 1000);

      return () => window.clearInterval(timer);
    }, [currentSong, isPlaying]);

    // Track fullscreen state
    useEffect(() => {
      const handleFsChange = () => {
        setIsFullscreen(Boolean(document.fullscreenElement));
      };
      document.addEventListener('fullscreenchange', handleFsChange);
      return () => document.removeEventListener('fullscreenchange', handleFsChange);
    }, []);

    const togglePlay = useCallback(() => {
      const p = playerRef.current;
      if (!p || !readyRef.current) return;
      if (isPlaying) {
        p.pauseVideo();
      } else {
        p.playVideo();
      }
    }, [isPlaying]);

    const play = useCallback(() => {
      const p = playerRef.current;
      if (p && readyRef.current) p.playVideo();
    }, []);

    const pause = useCallback(() => {
      const p = playerRef.current;
      if (p && readyRef.current) p.pauseVideo();
    }, []);

    const replay = useCallback(() => {
      const p = playerRef.current;
      if (p && readyRef.current) {
        p.seekTo(0, true);
        p.playVideo();
        setCurrentTime(0);
        emitSync({ isPlaying: true, currentTime: 0 });
      }
    }, [emitSync]);

    const seekTo = useCallback(
      (seconds: number) => {
        const p = playerRef.current;
        if (p && readyRef.current) {
          p.seekTo(seconds, true);
          setCurrentTime(seconds);
          emitSync({ currentTime: seconds });
        }
      },
      [emitSync]
    );

    const setVolume = useCallback(
      (nextVol: number) => {
        const clamped = Math.max(0, Math.min(100, Math.round(nextVol)));
        setVolumeState(clamped);
        const p = playerRef.current;
        if (p && readyRef.current) {
          p.setVolume(clamped);
          if (clamped > 0 && p.isMuted()) {
            p.unMute();
            setIsMuted(false);
          }
          emitSync({ volume: clamped, isMuted: clamped === 0 });
        }
      },
      [emitSync]
    );

    const toggleMute = useCallback(() => {
      const p = playerRef.current;
      if (!p || !readyRef.current) return;
      if (p.isMuted()) {
        p.unMute();
        setIsMuted(false);
        emitSync({ isMuted: false });
      } else {
        p.mute();
        setIsMuted(true);
        emitSync({ isMuted: true });
      }
    }, [emitSync]);

    const toggleFullscreen = useCallback(async () => {
      const el = stageContainerRef.current;
      if (!el) return;
      try {
        if (!document.fullscreenElement) {
          await el.requestFullscreen();
        } else {
          await document.exitFullscreen();
        }
      } catch {
        // Ignore if blocked by iframe policy
      }
    }, []);

    useImperativeHandle(
      ref,
      () => ({
        togglePlay,
        play,
        pause,
        replay,
        seekTo,
        setVolume,
        toggleMute,
      }),
      [togglePlay, play, pause, replay, seekTo, setVolume, toggleMute]
    );

    const remainingSeconds = duration > 0 ? duration - currentTime : Infinity;
    const showUpNextOverlay =
      Boolean(currentSong) &&
      Boolean(nextSong) &&
      duration > 30 &&
      remainingSeconds <= 22 &&
      remainingSeconds > 0;

    const displayedTime = seekingValue !== null ? seekingValue : currentTime;

    return (
      <div
        ref={stageContainerRef}
        className="flex flex-col bg-[#0F1219] border border-white/[0.08] rounded-2xl overflow-hidden"
      >
        {/* 16:9 Stage Viewport */}
        <div className="relative w-full aspect-video bg-[#07090D] overflow-hidden">
          {/* Persistent YouTube host container */}
          <div
            ref={playerHostRef}
            className={`w-full h-full ${currentSong ? 'block' : 'hidden'}`}
          />

          {/* Idle Acoustic Stage */}
          {!currentSong && (
            <div className="absolute inset-0 flex flex-col items-center justify-center p-6 sm:p-10 text-center bg-[radial-gradient(ellipse_at_top,rgba(245,158,11,0.11),transparent_58%)]">
              <div className="w-16 h-16 rounded-2xl bg-amber-500/12 border border-amber-500/25 flex items-center justify-center text-amber-400 mb-5">
                <Mic2 className="w-8 h-8" />
              </div>
              <h2 className="font-display text-xl sm:text-2xl font-bold text-white tracking-tight text-balance max-w-md">
                Sẵn sàng cho bài hát đầu tiên
              </h2>
              <p className="mt-2 text-sm text-zinc-400 max-w-md leading-relaxed">
                Tìm tên bài hát, nói vào micro tiếng Việt, dán trực tiếp link YouTube hoặc quét mã QR để chọn bài bằng điện thoại.
              </p>
              <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
                <button
                  type="button"
                  onClick={onPickQuickSong}
                  className="min-h-[44px] px-5 py-2.5 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-sm transition-colors whitespace-nowrap shrink-0 flex items-center gap-2 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-300"
                >
                  <Play className="w-4 h-4 fill-zinc-950" />
                  Chọn bài hát ngay
                </button>
                <button
                  type="button"
                  onClick={onOpenRemote}
                  className="min-h-[44px] px-5 py-2.5 rounded-xl bg-white/[0.06] hover:bg-white/[0.11] text-zinc-100 border border-white/[0.08] font-medium text-sm transition-colors whitespace-nowrap shrink-0 flex items-center gap-2 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
                >
                  <Smartphone className="w-4 h-4 text-amber-400" />
                  Kết nối Remote điện thoại
                </button>
              </div>
            </div>
          )}

          {/* Unembeddable / Playback Error Overlay */}
          {currentSong && playerError && (
            <div className="absolute inset-0 bg-[#0B0D12]/92 backdrop-blur-sm flex flex-col items-center justify-center p-6 text-center z-20">
              <AlertTriangle className="w-10 h-10 text-amber-400 mb-3" />
              <p className="text-sm sm:text-base font-medium text-zinc-100 max-w-md">
                {playerError}
              </p>
              <div className="mt-5 flex flex-wrap items-center justify-center gap-3">
                {queueCount > 0 && (
                  <button
                    type="button"
                    onClick={onNextSong}
                    className="min-h-[42px] px-4 py-2 rounded-xl bg-amber-500 hover:bg-amber-400 text-zinc-950 font-semibold text-sm transition-colors flex items-center gap-2"
                  >
                    <SkipForward className="w-4 h-4" />
                    Qua bài tiếp theo
                  </button>
                )}
                <a
                  href={`https://www.youtube.com/watch?v=${currentSong.videoId}`}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="min-h-[42px] px-4 py-2 rounded-xl bg-white/[0.08] hover:bg-white/[0.14] text-zinc-100 text-sm font-medium transition-colors flex items-center gap-2"
                >
                  <ExternalLink className="w-4 h-4" />
                  Mở trên YouTube
                </a>
              </div>
            </div>
          )}

          {/* KTV "Up Next" Overlay during last 22s */}
          {showUpNextOverlay && nextSong && (
            <div className="absolute bottom-4 right-4 max-w-sm bg-[#0B0D12]/90 backdrop-blur-md border border-white/15 rounded-xl px-4 py-3 z-10 pointer-events-none">
              <p className="text-xs text-amber-400 font-medium">
                Chuẩn bị kế tiếp · {Math.ceil(remainingSeconds)}s
              </p>
              <p className="mt-0.5 text-sm font-semibold text-white line-clamp-1">
                {nextSong.title}
              </p>
              <p className="text-xs text-zinc-400 truncate">{nextSong.channel}</p>
            </div>
          )}
        </div>

        {/* Integrated Transport Control Deck */}
        <div className="px-4 sm:px-5 py-4 bg-[#12151E] border-t border-white/[0.07]">
          {/* Now Playing Title & Progress Scrubber */}
          <div className="flex flex-col gap-3">
            <div className="flex items-start justify-between gap-4">
              <div className="min-w-0">
                <h1 className="font-display text-base sm:text-lg font-bold text-white truncate">
                  {currentSong ? currentSong.title : 'Chưa phát bài hát nào'}
                </h1>
                <div className="mt-0.5 flex items-center gap-2 text-xs text-zinc-400">
                  <span className="truncate">
                    {currentSong ? currentSong.channel : 'Karaoke YouTube Studio'}
                  </span>
                  {nextSong && (
                    <>
                      <span aria-hidden="true" className="text-zinc-600">
                        ·
                      </span>
                      <span className="truncate text-zinc-300">
                        Tiếp theo: {nextSong.title}
                      </span>
                    </>
                  )}
                </div>
              </div>

              {/* Tabular Timestamp */}
              <div className="font-mono text-xs tabular-nums text-zinc-400 shrink-0 pt-1">
                <span className="text-zinc-200">{formatTime(displayedTime)}</span>
                <span className="mx-1 text-zinc-600">/</span>
                <span>{formatTime(duration)}</span>
              </div>
            </div>

            {/* Scrubber */}
            <input
              type="range"
              min={0}
              max={duration || 100}
              step={1}
              value={Math.min(displayedTime, duration || 100)}
              disabled={!currentSong || duration === 0}
              onChange={(e) => setSeekingValue(Number(e.target.value))}
              onMouseUp={(e) => {
                const v = Number((e.target as HTMLInputElement).value);
                setSeekingValue(null);
                seekTo(v);
              }}
              onTouchEnd={(e) => {
                const v = Number((e.target as HTMLInputElement).value);
                setSeekingValue(null);
                seekTo(v);
              }}
              aria-label="Tua thời gian bài hát"
              className="studio-slider w-full disabled:opacity-40"
            />

            {/* Main Transport Buttons */}
            <div className="flex items-center justify-between gap-3 pt-1">
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={togglePlay}
                  disabled={!currentSong}
                  className="min-h-[42px] px-4 rounded-xl bg-amber-500 hover:bg-amber-400 disabled:bg-zinc-800 disabled:text-zinc-500 text-zinc-950 font-semibold text-sm flex items-center gap-2 transition-colors whitespace-nowrap shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-300"
                >
                  {isPlaying ? (
                    <>
                      <Pause className="w-4 h-4 fill-zinc-950" />
                      Tạm dừng
                    </>
                  ) : (
                    <>
                      <Play className="w-4 h-4 fill-zinc-950" />
                      Phát
                    </>
                  )}
                </button>

                <button
                  type="button"
                  onClick={replay}
                  disabled={!currentSong}
                  title="Hát lại từ đầu"
                  className="min-h-[42px] px-3.5 rounded-xl bg-white/[0.06] hover:bg-white/[0.11] disabled:opacity-40 text-zinc-200 text-sm font-medium flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
                >
                  <RotateCcw className="w-4 h-4" />
                  <span className="hidden sm:inline">Hát lại</span>
                </button>

                <button
                  type="button"
                  onClick={onNextSong}
                  disabled={!currentSong && queueCount === 0}
                  title="Chuyển sang bài tiếp theo"
                  className="min-h-[42px] px-3.5 rounded-xl bg-white/[0.06] hover:bg-white/[0.11] disabled:opacity-40 text-zinc-200 text-sm font-medium flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
                >
                  <SkipForward className="w-4 h-4" />
                  <span>Qua bài</span>
                  {queueCount > 0 && (
                    <span className="font-mono text-xs tabular-nums text-amber-400">
                      ({queueCount})
                    </span>
                  )}
                </button>
              </div>

              {/* Volume & Fullscreen */}
              <div className="flex items-center gap-2.5">
                <div className="hidden sm:flex items-center gap-2">
                  <button
                    type="button"
                    onClick={toggleMute}
                    aria-label={isMuted ? 'Bật âm thanh' : 'Tắt tiếng'}
                    className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-lg text-zinc-300 hover:text-white hover:bg-white/[0.07] transition-colors"
                  >
                    {isMuted || volume === 0 ? (
                      <VolumeX className="w-4 h-4 text-rose-400" />
                    ) : (
                      <Volume2 className="w-4 h-4" />
                    )}
                  </button>
                  <input
                    type="range"
                    min={0}
                    max={100}
                    value={isMuted ? 0 : volume}
                    onChange={(e) => setVolume(Number(e.target.value))}
                    aria-label="Âm lượng"
                    className="studio-slider w-24"
                  />
                </div>

                <button
                  type="button"
                  onClick={toggleFullscreen}
                  title={isFullscreen ? 'Thoát toàn màn hình' : 'Toàn màn hình'}
                  aria-label={isFullscreen ? 'Thoát toàn màn hình' : 'Toàn màn hình'}
                  className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-lg text-zinc-300 hover:text-white bg-white/[0.05] hover:bg-white/[0.11] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-amber-400"
                >
                  {isFullscreen ? (
                    <Minimize2 className="w-4 h-4" />
                  ) : (
                    <Maximize2 className="w-4 h-4" />
                  )}
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    );
  }
);
