export interface KaraokeSong {
  videoId: string;
  title: string;
  channel: string;
  thumbnail: string;
  duration?: string;
  viewCount?: string;
  isPriority?: boolean;
  queueId: string;
  addedBy?: 'tv' | 'remote';
  addedAt?: number;
}

export interface PlaybackState {
  isPlaying: boolean;
  currentTime: number;
  duration: number;
  volume: number;
  isMuted: boolean;
  updatedAt: number;
}

export interface RoomState {
  roomCode: string;
  currentSong: KaraokeSong | null;
  queue: KaraokeSong[];
  playback: PlaybackState;
  connectedRemotes: number;
  connectedPlayers: number;
}

export type RemotePlaybackAction =
  | 'togglePlay'
  | 'play'
  | 'pause'
  | 'replay'
  | 'volume'
  | 'toggleMute'
  | 'seek';

export type ClientRole = 'player' | 'remote';

export type ServerMessage =
  | { type: 'room:state'; state: RoomState }
  | { type: 'playback:updated'; playback: PlaybackState }
  | { type: 'presence:updated'; connectedRemotes: number; connectedPlayers: number }
  | { type: 'player:command'; action: RemotePlaybackAction; value?: number }
  | { type: 'toast'; message: string; variant?: 'info' | 'success' | 'warning' }
  | { type: 'error'; message: string };

export type ClientMessage =
  | { type: 'room:join'; roomCode: string; role: ClientRole }
  | { type: 'queue:add'; song: KaraokeSong; priority?: boolean; playIfIdle?: boolean }
  | { type: 'queue:playNow'; song: KaraokeSong }
  | { type: 'queue:moveTop'; queueId: string }
  | { type: 'queue:remove'; queueId: string }
  | { type: 'queue:clear' }
  | { type: 'queue:next' }
  | { type: 'command:playback'; action: RemotePlaybackAction; value?: number }
  | { type: 'player:sync'; playback: Omit<PlaybackState, 'updatedAt'> };
