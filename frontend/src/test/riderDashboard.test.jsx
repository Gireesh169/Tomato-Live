import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import RiderDashboardPage from '../pages/rider/RiderDashboardPage';

vi.mock('../components/RiderRouteMap', () => ({
  default: () => <div data-testid="rider-route-map">Route Map Mock</div>,
}));

describe('RiderDashboardPage pending offers', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.sessionStorage.setItem('tl_access_token', 'fake-token');
    window.sessionStorage.setItem('tl_user', JSON.stringify({ id: 'u-r1', role: 'RIDER' }));
  });

  it('fetches pending offers from exact backend contract and accepts an offer', async () => {
    const offersResponse = {
      offers: [
        {
          offer_id: 'off-12345678-aaaa-bbbb-cccc-000000000001',
          order_id: 'ord-12345678-aaaa-bbbb-cccc-000000000002',
        },
      ],
    };

    const getSpy = vi.spyOn(api, 'get').mockImplementation(async (url) => {
      if (url === '/api/me/profile') {
        return { data: { userId: 'u-r1', role: 'RIDER', riderId: 'rid-1' } };
      }
      if (url === '/api/riders/rid-1/offers') {
        return { data: offersResponse };
      }
      if (url === '/api/riders/rid-1/assignments') {
        return { data: [] };
      }
      if (url === '/api/riders/rid-1/availability') {
        return { data: { status: 'OFFLINE' } };
      }
      throw new Error(`Unexpected GET ${url}`);
    });

    const postSpy = vi.spyOn(api, 'post').mockResolvedValue({ data: { offerStatus: 'ACCEPTED' } });

    render(
      <AuthProvider>
        <MemoryRouter>
          <RiderDashboardPage />
        </MemoryRouter>
      </AuthProvider>
    );

    expect(await screen.findByText('Offer off-1234')).toBeInTheDocument();
    expect(screen.getByText('Order: ord-12345678-aaaa-bbbb-cccc-000000000002')).toBeInTheDocument();
    expect(getSpy).toHaveBeenCalledWith('/api/riders/rid-1/offers');

    fireEvent.click(screen.getByRole('button', { name: 'Accept' }));
    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith(
        '/api/riders/rid-1/offers/off-12345678-aaaa-bbbb-cccc-000000000001/accept'
      );
    });
    expect(await screen.findByText('Offer accepted successfully.')).toBeInTheDocument();
  });
});
