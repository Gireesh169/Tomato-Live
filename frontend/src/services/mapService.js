import { api } from '../api/client';

/**
 * Vendor-agnostic map & geocoding configuration and backend proxy calls.
 * Keeps commercial geocoding API keys strictly on the Spring Boot server.
 */
export const MAP_CONFIG = {
  tileUrl: import.meta.env.VITE_MAP_TILE_URL || 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',
  tileAttribution:
    import.meta.env.VITE_MAP_TILE_ATTRIBUTION ||
    '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
};

export async function searchAddresses(query, country = 'in', limit = 5) {
  const trimmed = (query || '').trim();
  if (trimmed.length < 3) return [];
  const { data } = await api.get('/api/maps/geocode/search', {
    params: { q: trimmed, country, limit },
  });
  return Array.isArray(data) ? data : [];
}

export async function reverseGeocode(lat, lng) {
  const { data } = await api.get('/api/maps/geocode/reverse', {
    params: { lat: Number(lat.toFixed(6)), lng: Number(lng.toFixed(6)) },
  });
  return data;
}
