import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  ClientMessage,
  ClientRole,
  KaraokeSong,
  PlaybackState,
  RemotePlaybackAction,
  RoomState,
  ServerMessage,
} from '../types';
import { createQueueId } from '../utils/karaoke';

interface UseKaraokeRoomOptions {
  roomCode: string;
  role: ClientRole;
  onPlayerCommand?: (action: RemotePlaybackAction, value?: number) => void;
  onToast?: (message: string, variant?: 'info' | 'success' | 'warning') => void;
}

function createInitialRoom(roomCode: string): RoomState {
  return {
    roomCode,
    currentSong: null,
    queue: [],
    playback: {
      isPlaying: false,
      currentTime: 0,
      duration: 0,
      volume: 100,
      isMuted: false,
      updatedAt: Date.now(),
    },
    connectedRemotes: 0,
    connectedPlayers: 0,
  };
}

export function useKaraokeRoom({
  roomCode,
  role,
  onPlayerCommand,
  onToast,
}: UseKaraokeRoomOptions) {
  const [roomState, setRoomState] = useState<RoomState>(() => createInitialRoom(roomCode));
  const [connectionStatus, setConnectionStatus] = useState<
    'connecting' | 'connected' | 'reconnecting'
  >('connecting');

  const wsRef = useRef<WebSocket | null>(null);
  const pendingMessagesRef = useRef<ClientMessage[]>([]);
  const onCommandRef = useRef(onPlayerCommand);
  const onToastRef = useRef(onToast);
  onCommandRef.current = onPlayerCommand;
  onToastRef.current = onToast;

  const sendMessage = useCallback((msg: ClientMessage) => {
    const ws = wsRef.current;
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(msg));
    } else if (msg.type !== 'player:sync') {
      pendingMessagesRef.current.push(msg);
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    let reconnectTimer: number | null = null;
    let retryAttempt = 0;

    setRoomState((prev) =>
      prev.roomCode === roomCode ? prev : createInitialRoom(roomCode)
    );

    const connect = () => {
      if (cancelled) return;
      setConnectionStatus(retryAttempt === 0 ? 'connecting' : 'reconnecting');

      const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      const wsUrl = `${protocol}//${window.location.host}/ws`;
      const ws = new WebSocket(wsUrl);
      wsRef.current = ws;

      ws.onopen = () => {
        if (cancelled) {
          ws.close();
          return;
        }
        retryAttempt = 0;
        setConnectionStatus('connected');
        ws.send(JSON.stringify({ type: 'room:join', roomCode, role } satisfies ClientMessage));

        // Flush queued mutations buffered during brief disconnect
        if (pendingMessagesRef.current.length > 0) {
          const queued = [...pendingMessagesRef.current];
          pendingMessagesRef.current = [];
          for (const msg of queued) {
            ws.send(JSON.stringify(msg));
          }
        }
      };

      ws.onmessage = (event) => {
        let data: ServerMessage;
        try {
          data = JSON.parse(String(event.data)) as ServerMessage;
        } catch {
          return;
        }

        switch (data.type) {
          case 'room:state':
            setRoomState(data.state);
            break;
          case 'playback:updated':
            setRoomState((prev) => ({
              ...prev,
              playback: data.playback,
            }));
            break;
          case 'presence:updated':
            setRoomState((prev) => ({
              ...prev,
              connectedRemotes: data.connectedRemotes,
              connectedPlayers: data.connectedPlayers,
            }));
            break;
          case 'player:command':
            onCommandRef.current?.(data.action, data.value);
            break;
          case 'toast':
            onToastRef.current?.(data.message, data.variant);
            break;
          case 'error':
            onToastRef.current?.(data.message, 'warning');
            break;
        }
      };

      ws.onclose = () => {
        if (cancelled) return;
        wsRef.current = null;
        setConnectionStatus('reconnecting');
        const delay = Math.min(1000 * Math.pow(1.6, retryAttempt), 8000);
        retryAttempt++;
        reconnectTimer = window.setTimeout(connect, delay);
      };

      ws.onerror = () => {
        ws.close();
      };
    };

    connect();

    return () => {
      cancelled = true;
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer);
      }
      if (wsRef.current) {
        wsRef.current.close();
        wsRef.current = null;
      }
    };
  }, [roomCode, role]);

  const addToQueue = useCallback(
    (song: KaraokeSong, options?: { priority?: boolean; playIfIdle?: boolean }) => {
      const prepared: KaraokeSong = {
        ...song,
        queueId: createQueueId(),
        isPriority: Boolean(options?.priority),
      };
      sendMessage({
        type: 'queue:add',
        song: prepared,
        priority: options?.priority,
        playIfIdle: options?.playIfIdle ?? true,
      });
    },
    [sendMessage]
  );

  const playNow = useCallback(
    (song: KaraokeSong) => {
      const prepared: KaraokeSong = {
        ...song,
        queueId: song.queueId || createQueueId(),
      };
      sendMessage({ type: 'queue:playNow', song: prepared });
    },
    [sendMessage]
  );

  const moveTop = useCallback(
    (queueId: string) => {
      sendMessage({ type: 'queue:moveTop', queueId });
    },
    [sendMessage]
  );

  const removeFromQueue = useCallback(
    (queueId: string) => {
      sendMessage({ type: 'queue:remove', queueId });
    },
    [sendMessage]
  );

  const clearQueue = useCallback(() => {
    sendMessage({ type: 'queue:clear' });
  }, [sendMessage]);

  const nextSong = useCallback(() => {
    sendMessage({ type: 'queue:next' });
  }, [sendMessage]);

  const sendPlaybackCommand = useCallback(
    (action: RemotePlaybackAction, value?: number) => {
      sendMessage({ type: 'command:playback', action, value });
    },
    [sendMessage]
  );

  const syncPlayback = useCallback(
    (playback: Omit<PlaybackState, 'updatedAt'>) => {
      sendMessage({ type: 'player:sync', playback });
    },
    [sendMessage]
  );

  return {
    roomState,
    connectionStatus,
    addToQueue,
    playNow,
    moveTop,
    removeFromQueue,
    clearQueue,
    nextSong,
    sendPlaybackCommand,
    syncPlayback,
  };
}
