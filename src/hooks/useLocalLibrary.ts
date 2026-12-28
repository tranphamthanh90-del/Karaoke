import { useCallback, useEffect, useState } from 'react';
import type { KaraokeSong } from '../types';

const FAV_STORAGE_KEY = 'karaoke_youtube_favorites_v1';
const HISTORY_STORAGE_KEY = 'karaoke_youtube_history_v1';
const MAX_HISTORY = 40;

function readStorage<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

export function useLocalLibrary() {
  const [favorites, setFavorites] = useState<KaraokeSong[]>(() =>
    readStorage<KaraokeSong[]>(FAV_STORAGE_KEY, [])
  );
  const [history, setHistory] = useState<KaraokeSong[]>(() =>
    readStorage<KaraokeSong[]>(HISTORY_STORAGE_KEY, [])
  );

  useEffect(() => {
    try {
      localStorage.setItem(FAV_STORAGE_KEY, JSON.stringify(favorites));
    } catch {
      // Ignore quota errors
    }
  }, [favorites]);

  useEffect(() => {
    try {
      localStorage.setItem(HISTORY_STORAGE_KEY, JSON.stringify(history));
    } catch {
      // Ignore quota errors
    }
  }, [history]);

  const isFavorite = useCallback(
    (videoId: string) => favorites.some((song) => song.videoId === videoId),
    [favorites]
  );

  const toggleFavorite = useCallback((song: KaraokeSong) => {
    setFavorites((prev) => {
      const exists = prev.some((item) => item.videoId === song.videoId);
      if (exists) {
        return prev.filter((item) => item.videoId !== song.videoId);
      }
      return [{ ...song, isPriority: false }, ...prev];
    });
  }, []);

  const recordHistory = useCallback((song: KaraokeSong) => {
    setHistory((prev) => {
      const filtered = prev.filter((item) => item.videoId !== song.videoId);
      return [{ ...song, isPriority: false, addedAt: Date.now() }, ...filtered].slice(
        0,
        MAX_HISTORY
      );
    });
  }, []);

  const clearFavorites = useCallback(() => {
    setFavorites([]);
  }, []);

  const clearHistory = useCallback(() => {
    setHistory([]);
  }, []);

  return {
    favorites,
    history,
    isFavorite,
    toggleFavorite,
    recordHistory,
    clearFavorites,
    clearHistory,
  };
}
