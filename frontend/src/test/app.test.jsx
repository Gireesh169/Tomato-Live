import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import ProtectedRoute from '../components/ProtectedRoute';
import { AuthProvider } from '../context/AuthContext';
import { computeCartTotals } from '../context/CartContext';
import { clearSession, saveSession } from '../services/authStorage';
import { parseSseFrames } from '../services/trackingStream';

describe('Tomato Live frontend core', () => {
  it('computes cart totals accurately', () => {
    const totals = computeCartTotals([
      { id: '1', price: 150.5, quantity: 2 },
      { id: '2', price: 99, quantity: 1 },
    ]);
    expect(totals.count).toBe(3);
    expect(totals.subtotal).toBe(400);
  });

  it('parses SSE event frames including partial remainders', () => {
    const chunk =
      'id: evt-1\nevent: RIDER_LOCATION_UPDATED\ndata: {"latitude":16.5,"longitude":80.6}\n\n' +
      'id: evt-2\nevent: ETA_UPDATED\ndata: {"status":"UNAVAILABLE"';
    const { frames, remainder } = parseSseFrames(chunk);
    expect(frames).toHaveLength(1);
    expect(frames[0].id).toBe('evt-1');
    expect(frames[0].event).toBe('RIDER_LOCATION_UPDATED');
    expect(frames[0].data).toEqual({ latitude: 16.5, longitude: 80.6 });
    expect(remainder).toContain('evt-2');
  });

  it('redirects unauthenticated users and blocks unauthorized roles', async () => {
    vi.spyOn(api, 'get').mockResolvedValue({ data: { userId: 'u1', role: 'CUSTOMER' } });
    clearSession();
    const first = render(
      <AuthProvider>
        <MemoryRouter initialEntries={['/admin']}>
          <Routes>
            <Route path="/login" element={<div>Login Screen</div>} />
            <Route
              path="/admin"
              element={
                <ProtectedRoute roles={['ADMIN']}>
                  <div>Admin Secret</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    );
    expect(await screen.findByText('Login Screen')).toBeInTheDocument();
    first.unmount();

    saveSession({
      accessToken: 'test-token',
      refreshToken: 'test-refresh',
      user: { id: 'u1', email: 'c@test.local', role: 'CUSTOMER' },
    });
    render(
      <AuthProvider>
        <MemoryRouter initialEntries={['/admin']}>
          <Routes>
            <Route
              path="/admin"
              element={
                <ProtectedRoute roles={['ADMIN']}>
                  <div>Admin Secret</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    );
    expect(await screen.findByText(/Access denied/i)).toBeInTheDocument();
    clearSession();
  });
});
