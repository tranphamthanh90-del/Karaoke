import type { KaraokeSong } from '../types';

const YT_URL_PATTERN =
  /(?:youtu\.be\/|youtube\.com\/(?:watch\?.*v=|embed\/|shorts\/|live\/))([A-Za-z0-9_-]{11})/;
const YT_ID_PATTERN = /^[A-Za-z0-9_-]{11}$/;

export function extractVideoId(input: string): string | null {
  const trimmed = input.trim();
  if (YT_ID_PATTERN.test(trimmed)) return trimmed;
  const match = trimmed.match(YT_URL_PATTERN);
  return match ? match[1] : null;
}

export function createQueueId(): string {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

export function formatTime(totalSeconds: number): string {
  if (!Number.isFinite(totalSeconds) || totalSeconds < 0) return '00:00';
  const sec = Math.floor(totalSeconds);
  const hours = Math.floor(sec / 3600);
  const mins = Math.floor((sec % 3600) / 60);
  const secs = sec % 60;
  const mm = String(mins).padStart(2, '0');
  const ss = String(secs).padStart(2, '0');
  return hours > 0 ? `${hours}:${mm}:${ss}` : `${mm}:${ss}`;
}

const ROOM_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

export function generateRoomCode(): string {
  let code = '';
  for (let i = 0; i < 4; i++) {
    code += ROOM_ALPHABET[Math.floor(Math.random() * ROOM_ALPHABET.length)];
  }
  return code;
}

const ROOM_STORAGE_KEY = 'karaoke_youtube_room_code';

export function getOrCreatePlayerRoomCode(): string {
  try {
    const existing = sessionStorage.getItem(ROOM_STORAGE_KEY);
    if (existing && /^[A-Z0-9]{4,8}$/.test(existing)) {
      return existing;
    }
    const created = generateRoomCode();
    sessionStorage.setItem(ROOM_STORAGE_KEY, created);
    return created;
  } catch {
    return generateRoomCode();
  }
}

export function setPlayerRoomCode(code: string): void {
  try {
    sessionStorage.setItem(ROOM_STORAGE_KEY, code);
  } catch {
    // Ignore storage failures
  }
}

export interface KaraokeCategory {
  id: string;
  label: string;
  query: string;
}

export const KARAOKE_CATEGORIES: KaraokeCategory[] = [
  { id: 'nhac-tre', label: 'Nhạc trẻ', query: 'nhạc trẻ karaoke beat chuẩn tone nam nữ' },
  { id: 'bolero', label: 'Bolero', query: 'karaoke bolero trữ tình beat gốc' },
  { id: 'song-ca', label: 'Song ca', query: 'karaoke song ca nam nữ dễ hát' },
  { id: 'nhac-song', label: 'Nhạc sống', query: 'karaoke nhạc sống organ liên khúc' },
  { id: 'remix', label: 'Remix', query: 'karaoke nhạc trẻ remix sôi động' },
];

export async function searchKaraokeApi(
  query: string,
  autoKaraoke = true
): Promise<{ results: KaraokeSong[]; error?: string }> {
  const params = new URLSearchParams({
    q: query.trim(),
    autoKaraoke: autoKaraoke ? '1' : '0',
  });
  const res = await fetch(`/api/search?${params.toString()}`);
  const data = (await res.json()) as { results?: KaraokeSong[]; error?: string };
  if (!res.ok) {
    return {
      results: [],
      error: data.error || 'Không thể tìm kiếm lúc này. Bạn có thể dán trực tiếp link YouTube.',
    };
  }
  return { results: data.results || [] };
}

export async function fetchVideoByInput(
  input: string
): Promise<{ song?: KaraokeSong; error?: string }> {
  const params = new URLSearchParams({ id: input.trim() });
  const res = await fetch(`/api/video-info?${params.toString()}`);
  const data = (await res.json()) as { song?: KaraokeSong; error?: string };
  if (!res.ok || !data.song) {
    return { error: data.error || 'Liên kết YouTube không hợp lệ.' };
  }
  return { song: data.song };
}
