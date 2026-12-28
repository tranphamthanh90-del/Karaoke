import 'dotenv/config';
import express from 'express';
import http from 'http';
import path from 'path';
import { fileURLToPath } from 'url';
import { WebSocketServer, WebSocket } from 'ws';
import type {
  ClientMessage,
  ClientRole,
  KaraokeSong,
  PlaybackState,
  RoomState,
  ServerMessage,
} from './src/types.ts';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PORT = Number(process.env.PORT || 3000);
const isProduction = process.env.NODE_ENV === 'production';

// --- YouTube Helpers ---

const YT_URL_PATTERN =
  /(?:youtu\.be\/|youtube\.com\/(?:watch\?.*v=|embed\/|shorts\/|live\/))([A-Za-z0-9_-]{11})/;
const YT_ID_PATTERN = /^[A-Za-z0-9_-]{11}$/;

function extractVideoId(input: string): string | null {
  const trimmed = input.trim();
  if (YT_ID_PATTERN.test(trimmed)) return trimmed;
  const match = trimmed.match(YT_URL_PATTERN);
  return match ? match[1] : null;
}

function getThumbnailUrl(videoId: string): string {
  return `https://i.ytimg.com/vi/${videoId}/mqdefault.jpg`;
}

function makeQueueId(): string {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

interface SearchCacheEntry {
  results: KaraokeSong[];
  expiresAt: number;
}

const searchCache = new Map<string, SearchCacheEntry>();
const SEARCH_CACHE_TTL_MS = 5 * 60 * 1000;

async function fetchVideoOEmbed(videoId: string): Promise<KaraokeSong> {
  const fallback: KaraokeSong = {
    videoId,
    title: `Video Karaoke YouTube (${videoId})`,
    channel: 'YouTube',
    thumbnail: getThumbnailUrl(videoId),
    queueId: makeQueueId(),
  };

  try {
    const oembedUrl = `https://www.youtube.com/oembed?url=${encodeURIComponent(
      `https://www.youtube.com/watch?v=${videoId}`
    )}&format=json`;
    const response = await fetch(oembedUrl, {
      headers: { 'User-Agent': 'Mozilla/5.0' },
      signal: AbortSignal.timeout(6000),
    });
    if (!response.ok) return fallback;
    const data = (await response.json()) as { title?: string; author_name?: string };
    return {
      videoId,
      title: data.title?.trim() || fallback.title,
      channel: data.author_name?.trim() || fallback.channel,
      thumbnail: getThumbnailUrl(videoId),
      queueId: makeQueueId(),
    };
  } catch {
    return fallback;
  }
}

async function searchWithYouTubeDataApi(query: string, apiKey: string): Promise<KaraokeSong[]> {
  const endpoint =
    `https://www.googleapis.com/youtube/v3/search` +
    `?part=snippet&type=video&videoEmbeddable=true&maxResults=18` +
    `&q=${encodeURIComponent(query)}&key=${encodeURIComponent(apiKey)}`;

  const res = await fetch(endpoint, { signal: AbortSignal.timeout(8000) });
  if (!res.ok) {
    throw new Error(`YouTube API HTTP ${res.status}`);
  }
  const data = (await res.json()) as {
    items?: Array<{
      id?: { videoId?: string };
      snippet?: {
        title?: string;
        channelTitle?: string;
        thumbnails?: { medium?: { url?: string }; high?: { url?: string } };
      };
    }>;
  };

  const results: KaraokeSong[] = [];
  for (const item of data.items || []) {
    const videoId = item.id?.videoId;
    if (!videoId) continue;
    results.push({
      videoId,
      title: decodeHtmlEntities(item.snippet?.title || 'Không rõ tiêu đề'),
      channel: decodeHtmlEntities(item.snippet?.channelTitle || 'YouTube'),
      thumbnail: item.snippet?.thumbnails?.medium?.url || getThumbnailUrl(videoId),
      queueId: makeQueueId(),
    });
  }
  return results;
}

function decodeHtmlEntities(str: string): string {
  return str
    .replace(/&amp;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>');
}

function extractYtInitialData(html: string): unknown | null {
  const markers = [
    'var ytInitialData = ',
    'window["ytInitialData"] = ',
    'ytInitialData = ',
  ];

  for (const marker of markers) {
    const startIdx = html.indexOf(marker);
    if (startIdx === -1) continue;
    const jsonStart = startIdx + marker.length;
    let depth = 0;
    let inString = false;
    let escaped = false;

    for (let i = jsonStart; i < html.length; i++) {
      const ch = html[i];
      if (inString) {
        if (escaped) {
          escaped = false;
        } else if (ch === '\\') {
          escaped = true;
        } else if (ch === '"') {
          inString = false;
        }
        continue;
      }

      if (ch === '"') {
        inString = true;
      } else if (ch === '{') {
        depth++;
      } else if (ch === '}') {
        depth--;
        if (depth === 0) {
          const rawJson = html.slice(jsonStart, i + 1);
          try {
            return JSON.parse(rawJson);
          } catch {
            return null;
          }
        }
      }
    }
  }

  return null;
}

function collectVideoRenderers(node: unknown, out: KaraokeSong[], seen: Set<string>): void {
  if (!node || typeof node !== 'object' || out.length >= 20) return;

  if (Array.isArray(node)) {
    for (const item of node) {
      collectVideoRenderers(item, out, seen);
      if (out.length >= 20) return;
    }
    return;
  }

  const record = node as Record<string, unknown>;
  if (record.videoRenderer && typeof record.videoRenderer === 'object') {
    const vr = record.videoRenderer as {
      videoId?: string;
      title?: { runs?: Array<{ text?: string }>; simpleText?: string };
      ownerText?: { runs?: Array<{ text?: string }> };
      longBylineText?: { runs?: Array<{ text?: string }> };
      lengthText?: { simpleText?: string };
      shortViewCountText?: { simpleText?: string };
    };

    const videoId = vr.videoId;
    if (videoId && YT_ID_PATTERN.test(videoId) && !seen.has(videoId)) {
      const title =
        vr.title?.runs?.map((r) => r.text || '').join('') ||
        vr.title?.simpleText ||
        '';
      const channel =
        vr.ownerText?.runs?.[0]?.text ||
        vr.longBylineText?.runs?.[0]?.text ||
        'YouTube';
      const duration = vr.lengthText?.simpleText;
      const viewCount = vr.shortViewCountText?.simpleText;

      // Skip live streams (no duration) to keep karaoke beats playable
      if (title && duration) {
        seen.add(videoId);
        out.push({
          videoId,
          title: title.trim(),
          channel: channel.trim(),
          thumbnail: getThumbnailUrl(videoId),
          duration,
          viewCount,
          queueId: makeQueueId(),
        });
      }
    }
    return;
  }

  for (const val of Object.values(record)) {
    if (val && typeof val === 'object') {
      collectVideoRenderers(val, out, seen);
      if (out.length >= 20) return;
    }
  }
}

async function searchYouTubeDirect(query: string): Promise<KaraokeSong[]> {
  const url = `https://www.youtube.com/results?search_query=${encodeURIComponent(
    query
  )}&hl=vi&gl=VN`;

  const response = await fetch(url, {
    headers: {
      'User-Agent':
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
      'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7',
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
    },
    signal: AbortSignal.timeout(9000),
  });

  if (!response.ok) {
    throw new Error(`YouTube Search HTTP ${response.status}`);
  }

  const html = await response.text();
  const initialData = extractYtInitialData(html);
  if (!initialData) {
    throw new Error('Không phân tích được kết quả tìm kiếm YouTube');
  }

  const results: KaraokeSong[] = [];
  const seen = new Set<string>();
  collectVideoRenderers(initialData, results, seen);
  return results;
}

async function searchKaraokeSongs(rawQuery: string, autoKaraoke: boolean): Promise<KaraokeSong[]> {
  const trimmed = rawQuery.trim();
  if (!trimmed) return [];

  // Direct YouTube link or 11-char Video ID
  const directId = extractVideoId(trimmed);
  if (directId) {
    const song = await fetchVideoOEmbed(directId);
    return [song];
  }

  const finalQuery =
    autoKaraoke && !trimmed.toLowerCase().includes('karaoke')
      ? `${trimmed} karaoke`
      : trimmed;

  const cacheKey = finalQuery.toLowerCase();
  const cached = searchCache.get(cacheKey);
  if (cached && cached.expiresAt > Date.now()) {
    return cached.results.map((song) => ({ ...song, queueId: makeQueueId() }));
  }

  const configuredKey = process.env.YOUTUBE_API_KEY?.trim();
  const hasRealKey =
    Boolean(configuredKey) &&
    configuredKey !== 'DAN_YOUTUBE_API_KEY_CUA_BAN_VAO_DAY';

  let results: KaraokeSong[] = [];
  if (hasRealKey && configuredKey) {
    try {
      results = await searchWithYouTubeDataApi(finalQuery, configuredKey);
    } catch {
      results = await searchYouTubeDirect(finalQuery);
    }
  } else {
    results = await searchYouTubeDirect(finalQuery);
  }

  if (results.length > 0) {
    searchCache.set(cacheKey, {
      results,
      expiresAt: Date.now() + SEARCH_CACHE_TTL_MS,
    });
  }

  return results;
}

// --- Real-Time Room Management ---

interface ClientConnection {
  ws: WebSocket;
  role: ClientRole;
}

interface InternalRoom {
  state: RoomState;
  clients: Set<ClientConnection>;
  lastActivity: number;
}

const rooms = new Map<string, InternalRoom>();

function normalizeRoomCode(code: string): string {
  return code
    .toUpperCase()
    .replace(/[^A-Z0-9]/g, '')
    .slice(0, 8);
}

function defaultPlayback(): PlaybackState {
  return {
    isPlaying: false,
    currentTime: 0,
    duration: 0,
    volume: 100,
    isMuted: false,
    updatedAt: Date.now(),
  };
}

function getOrCreateRoom(rawCode: string): InternalRoom {
  const roomCode = normalizeRoomCode(rawCode) || 'KTV1';
  let room = rooms.get(roomCode);
  if (!room) {
    room = {
      state: {
        roomCode,
        currentSong: null,
        queue: [],
        playback: defaultPlayback(),
        connectedRemotes: 0,
        connectedPlayers: 0,
      },
      clients: new Set(),
      lastActivity: Date.now(),
    };
    rooms.set(roomCode, room);
  }
  room.lastActivity = Date.now();
  return room;
}

function sendJson(ws: WebSocket, payload: ServerMessage): void {
  if (ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

function broadcastToRoom(
  room: InternalRoom,
  payload: ServerMessage,
  filterRole?: ClientRole,
  excludeWs?: WebSocket
): void {
  const serialized = JSON.stringify(payload);
  for (const client of room.clients) {
    if (filterRole && client.role !== filterRole) continue;
    if (excludeWs && client.ws === excludeWs) continue;
    if (client.ws.readyState === WebSocket.OPEN) {
      client.ws.send(serialized);
    }
  }
}

function updateRoomPresence(room: InternalRoom): void {
  let remotes = 0;
  let players = 0;
  for (const client of room.clients) {
    if (client.ws.readyState !== WebSocket.OPEN) continue;
    if (client.role === 'remote') remotes++;
    else players++;
  }
  room.state.connectedRemotes = remotes;
  room.state.connectedPlayers = players;
  broadcastToRoom(room, {
    type: 'presence:updated',
    connectedRemotes: remotes,
    connectedPlayers: players,
  });
}

// Clean up stale rooms periodically (12 hours idle)
setInterval(() => {
  const cutoff = Date.now() - 12 * 60 * 60 * 1000;
  for (const [code, room] of rooms.entries()) {
    if (room.clients.size === 0 && room.lastActivity < cutoff) {
      rooms.delete(code);
    }
  }
}, 30 * 60 * 1000);

// --- Server Setup ---

async function startServer() {
  const app = express();
  app.use(express.json());

  // API: Search Karaoke YouTube
  app.get('/api/search', async (req, res) => {
    const q = typeof req.query.q === 'string' ? req.query.q : '';
    const autoKaraoke = req.query.autoKaraoke !== '0';

    if (!q.trim()) {
      res.json({ results: [], query: '' });
      return;
    }

    try {
      const results = await searchKaraokeSongs(q, autoKaraoke);
      res.json({ results, query: q.trim() });
    } catch (error) {
      const message =
        error instanceof Error ? error.message : 'Lỗi kết nối tìm kiếm YouTube';
      res.status(502).json({
        results: [],
        error: message,
      });
    }
  });

  // API: Resolve direct YouTube link or video ID
  app.get('/api/video-info', async (req, res) => {
    const input = typeof req.query.id === 'string' ? req.query.id : '';
    const videoId = extractVideoId(input);
    if (!videoId) {
      res.status(400).json({ error: 'Liên kết hoặc Video ID YouTube không hợp lệ.' });
      return;
    }

    const song = await fetchVideoOEmbed(videoId);
    res.json({ song });
  });

  // API: Check room status
  app.get('/api/rooms/:code', (req, res) => {
    const code = normalizeRoomCode(req.params.code);
    const room = rooms.get(code);
    if (!room) {
      res.json({ exists: false, roomCode: code });
      return;
    }
    res.json({
      exists: true,
      roomCode: code,
      connectedPlayers: room.state.connectedPlayers,
      connectedRemotes: room.state.connectedRemotes,
      queueLength: room.state.queue.length,
    });
  });

  const server = http.createServer(app);

  // WebSocket Server mounted on /ws
  const wss = new WebSocketServer({ server, path: '/ws' });

  wss.on('connection', (ws) => {
    let activeRoom: InternalRoom | null = null;
    let activeConn: ClientConnection | null = null;

    ws.on('message', (raw) => {
      let msg: ClientMessage;
      try {
        msg = JSON.parse(raw.toString()) as ClientMessage;
      } catch {
        return;
      }

      if (msg.type === 'room:join') {
        // Leave previous room if any
        if (activeRoom && activeConn) {
          activeRoom.clients.delete(activeConn);
          updateRoomPresence(activeRoom);
        }

        const room = getOrCreateRoom(msg.roomCode);
        const conn: ClientConnection = { ws, role: msg.role };
        room.clients.add(conn);
        activeRoom = room;
        activeConn = conn;
        updateRoomPresence(room);
        sendJson(ws, { type: 'room:state', state: room.state });
        return;
      }

      if (!activeRoom || !activeConn) return;
      activeRoom.lastActivity = Date.now();
      const { state } = activeRoom;

      switch (msg.type) {
        case 'queue:add': {
          const song: KaraokeSong = {
            ...msg.song,
            queueId: msg.song.queueId || makeQueueId(),
            isPriority: Boolean(msg.priority),
            addedBy: activeConn.role === 'remote' ? 'remote' : 'tv',
            addedAt: Date.now(),
          };

          // Idempotency check
          const existsInQueue = state.queue.some((item) => item.queueId === song.queueId);
          if (existsInQueue || state.currentSong?.queueId === song.queueId) {
            return;
          }

          if (!state.currentSong && msg.playIfIdle !== false) {
            state.currentSong = song;
            state.playback = {
              ...state.playback,
              isPlaying: true,
              currentTime: 0,
              updatedAt: Date.now(),
            };
          } else if (msg.priority) {
            // Insert right after existing priority songs (KTV standard)
            let insertIdx = 0;
            while (insertIdx < state.queue.length && state.queue[insertIdx].isPriority) {
              insertIdx++;
            }
            state.queue.splice(insertIdx, 0, song);
          } else {
            state.queue.push(song);
          }

          broadcastToRoom(activeRoom, { type: 'room:state', state });

          if (activeConn.role === 'remote') {
            broadcastToRoom(
              activeRoom,
              {
                type: 'toast',
                message: msg.priority
                  ? `Remote ưu tiên: ${song.title}`
                  : `Remote đã thêm: ${song.title}`,
                variant: 'success',
              },
              'player'
            );
          }
          break;
        }

        case 'queue:playNow': {
          const song: KaraokeSong = {
            ...msg.song,
            queueId: msg.song.queueId || makeQueueId(),
            addedBy: activeConn.role === 'remote' ? 'remote' : 'tv',
            addedAt: Date.now(),
          };
          state.queue = state.queue.filter((item) => item.queueId !== song.queueId);
          state.currentSong = song;
          state.playback = {
            ...state.playback,
            isPlaying: true,
            currentTime: 0,
            updatedAt: Date.now(),
          };
          broadcastToRoom(activeRoom, { type: 'room:state', state });
          if (activeConn.role === 'remote') {
            broadcastToRoom(
              activeRoom,
              { type: 'toast', message: `Remote phát ngay: ${song.title}`, variant: 'info' },
              'player'
            );
          }
          break;
        }

        case 'queue:moveTop': {
          const idx = state.queue.findIndex((item) => item.queueId === msg.queueId);
          if (idx === -1) return;
          const [picked] = state.queue.splice(idx, 1);
          picked.isPriority = true;
          state.queue.unshift(picked);
          broadcastToRoom(activeRoom, { type: 'room:state', state });
          break;
        }

        case 'queue:remove': {
          const prevLen = state.queue.length;
          state.queue = state.queue.filter((item) => item.queueId !== msg.queueId);
          if (state.queue.length !== prevLen) {
            broadcastToRoom(activeRoom, { type: 'room:state', state });
          }
          break;
        }

        case 'queue:clear': {
          if (state.queue.length > 0) {
            state.queue = [];
            broadcastToRoom(activeRoom, { type: 'room:state', state });
          }
          break;
        }

        case 'queue:next': {
          if (state.queue.length > 0) {
            const nextSong = state.queue.shift() || null;
            state.currentSong = nextSong;
            state.playback = {
              ...state.playback,
              isPlaying: Boolean(nextSong),
              currentTime: 0,
              updatedAt: Date.now(),
            };
          } else {
            state.currentSong = null;
            state.playback = {
              ...state.playback,
              isPlaying: false,
              currentTime: 0,
              duration: 0,
              updatedAt: Date.now(),
            };
          }
          broadcastToRoom(activeRoom, { type: 'room:state', state });
          break;
        }

        case 'command:playback': {
          broadcastToRoom(
            activeRoom,
            { type: 'player:command', action: msg.action, value: msg.value },
            'player'
          );
          break;
        }

        case 'player:sync': {
          state.playback = {
            ...msg.playback,
            updatedAt: Date.now(),
          };
          broadcastToRoom(
            activeRoom,
            { type: 'playback:updated', playback: state.playback },
            'remote',
            ws
          );
          break;
        }
      }
    });

    ws.on('close', () => {
      if (activeRoom && activeConn) {
        activeRoom.clients.delete(activeConn);
        updateRoomPresence(activeRoom);
      }
    });
  });

  // Frontend serving: Vite middleware in dev, static dist in prod
  if (!isProduction) {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, 'dist');
    app.use(express.static(distPath));
    app.get('/{*path}', (_req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  server.listen(PORT, '0.0.0.0', () => {
    console.log(`Karaoke YouTube Studio server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
