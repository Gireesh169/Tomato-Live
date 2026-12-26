import axios from 'axios';
import { clearSession, getAccessToken, getRefreshToken, saveSession } from '../services/authStorage';

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');

export const api = axios.create({
  baseURL: API_BASE_URL,
  timeout: 15000,
  headers: { 'Content-Type': 'application/json' },
});

let refreshPromise = null;
let onSessionExpired = null;

export function registerSessionExpiredHandler(fn) {
  onSessionExpired = fn;
}

export function extractApiError(error) {
  const data = error?.response?.data;
  if (data?.message) return data.message;
  if (error?.message) return error.message;
  return 'Request failed. Please try again.';
}

api.interceptors.request.use((config) => {
  const token = getAccessToken();
  if (token) {
    config.headers = config.headers || {};
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

api.interceptors.response.use(
  (response) => response,
  async (error) => {
    const original = error.config;
    const status = error.response?.status;
    const isAuthPath = original?.url?.startsWith('/api/auth/');

    if (status === 401 && !original?._retry && !isAuthPath) {
      const refreshToken = getRefreshToken();
      if (!refreshToken) {
        clearSession();
        if (onSessionExpired) onSessionExpired();
        return Promise.reject(error);
      }

      original._retry = true;
      try {
        if (!refreshPromise) {
          refreshPromise = axios
            .post(`${API_BASE_URL}/api/auth/refresh`, { refreshToken }, { timeout: 10000 })
            .finally(() => {
              refreshPromise = null;
            });
        }
        const { data } = await refreshPromise;
        saveSession({
          accessToken: data.accessToken,
          refreshToken: data.refreshToken,
          user: data.user,
        });
        original.headers = original.headers || {};
        original.headers.Authorization = `Bearer ${data.accessToken}`;
        return api(original);
      } catch (refreshError) {
        clearSession();
        if (onSessionExpired) onSessionExpired();
        return Promise.reject(refreshError);
      }
    }

    return Promise.reject(error);
  }
);
