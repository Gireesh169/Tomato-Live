import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import OrderTrackingPage from '../pages/customer/OrderTrackingPage';

vi.mock('../components/DeliveryTrackingMap', () => ({
  default: () => <div data-testid="tracking-map">Map Mock</div>,
}));

vi.mock('../services/trackingStream', () => ({
  subscribeOrderTracking: ({ onStateChange }) => {
    if (onStateChange) onStateChange('CONNECTED');
    return () => {};
  },
}));

function makeOrder(overrides = {}) {
  return {
    id: 'ord-1',
    orderNumber: 'TL-TEST-001',
    status: 'PLACED',
    internalStatus: 'PENDING_PAYMENT',
    paymentStatus: 'PENDING',
    currency: 'INR',
    total: 620.0,
    deliveryAddressLine: '12 MG Road',
    deliveryCity: 'Vijayawada',
    deliveryPostalCode: '520002',
    deliveryLatitude: 16.5062,
    deliveryLongitude: 80.648,
    items: [{ id: 'it-1', itemName: 'Masala Dosa', quantity: 2, lineTotal: 620.0 }],
    timeline: [{ id: 'ev-1', eventType: 'ORDER_PLACED', occurredAt: '2026-12-26T18:00:00Z' }],
    ...overrides,
  };
}

function renderOrderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/orders/ord-1']}>
        <Routes>
          <Route path="/orders/:id" element={<OrderTrackingPage />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
}

describe('OrderTrackingPage mock payment lifecycle', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('transitions NOT_INITIATED -> PENDING -> CAPTURED and keeps live tracking active', async () => {
    let currentOrder = makeOrder();
    let currentPayment = null;

    vi.spyOn(api, 'get').mockImplementation(async (url) => {
      if (url === '/api/orders/ord-1') return { data: currentOrder };
      if (url === '/api/orders/ord-1/payment') {
        if (!currentPayment) {
          const err = new Error('Not found');
          err.response = { status: 404 };
          throw err;
        }
        return { data: currentPayment };
      }
      if (url === '/api/orders/ord-1/payment/options') {
        return { data: { provider: 'mock', devSimulationEnabled: true } };
      }
      return { data: null };
    });

    vi.spyOn(api, 'post').mockImplementation(async (url, _body, config) => {
      if (url === '/api/orders/ord-1/payment/initiate') {
        currentPayment = {
          provider: 'mock',
          providerOrderId: 'mock_order_123',
          status: 'PENDING',
        };
        return { data: currentPayment };
      }
      if (url === '/api/dev/payments/ord-1/simulate' && config?.params?.outcome === 'succeeded') {
        currentPayment = {
          ...currentPayment,
          status: 'CAPTURED',
          capturedAt: '2026-12-26T18:01:00Z',
        };
        currentOrder = makeOrder({
          status: 'ACCEPTED',
          internalStatus: 'CONFIRMED',
          paymentStatus: 'CAPTURED',
        });
        return { data: { status: 'processed' } };
      }
      throw new Error(`Unexpected POST ${url}`);
    });

    renderOrderPage();

    const payCard = await screen.findByLabelText('Payment Status');
    expect(within(payCard).getByText('NOT_INITIATED')).toBeInTheDocument();
    expect(screen.getByText(/Live stream: CONNECTED/i)).toBeInTheDocument();
    expect(screen.getByTestId('tracking-map')).toBeInTheDocument();

    fireEvent.click(within(payCard).getByRole('button', { name: 'Initiate Payment' }));
    expect(await within(payCard).findByText('PENDING')).toBeInTheDocument();
    expect(within(payCard).getAllByText(/mock_order_123/).length).toBeGreaterThan(0);

    fireEvent.click(within(payCard).getByRole('button', { name: 'Simulate Success' }));
    await waitFor(() => expect(within(payCard).getByText('CAPTURED')).toBeInTheDocument());
    expect(screen.getByText(/CONFIRMED/)).toBeInTheDocument();
    expect(within(payCard).queryByRole('button', { name: 'Simulate Success' })).not.toBeInTheDocument();
  });

  it('keeps order unconfirmed on FAILED simulation and hides dev buttons when disabled', async () => {
    let currentOrder = makeOrder();
    let currentPayment = {
      provider: 'mock',
      providerOrderId: 'mock_order_fail',
      status: 'PENDING',
    };
    let simEnabled = false;

    vi.spyOn(api, 'get').mockImplementation(async (url) => {
      if (url === '/api/orders/ord-1') return { data: currentOrder };
      if (url === '/api/orders/ord-1/payment') return { data: currentPayment };
      if (url === '/api/orders/ord-1/payment/options') {
        return { data: { provider: 'mock', devSimulationEnabled: simEnabled } };
      }
      return { data: null };
    });

    const { unmount } = renderOrderPage();
    const disabledCard = await screen.findByLabelText('Payment Status');
    expect(await within(disabledCard).findByText('PENDING')).toBeInTheDocument();
    expect(within(disabledCard).queryByRole('button', { name: 'Simulate Success' })).not.toBeInTheDocument();
    expect(within(disabledCard).queryByRole('button', { name: 'Simulate Failure' })).not.toBeInTheDocument();
    unmount();

    simEnabled = true;
    vi.spyOn(api, 'post').mockImplementation(async (url, _body, config) => {
      if (url === '/api/dev/payments/ord-1/simulate' && config?.params?.outcome === 'failed') {
        currentPayment = { ...currentPayment, status: 'FAILED' };
        currentOrder = makeOrder({ status: 'FAILED', internalStatus: 'FAILED', paymentStatus: 'FAILED' });
        return { data: { status: 'processed' } };
      }
      throw new Error(`Unexpected POST ${url}`);
    });

    renderOrderPage();
    const enabledCard = await screen.findByLabelText('Payment Status');
    fireEvent.click(await within(enabledCard).findByRole('button', { name: 'Simulate Failure' }));
    await waitFor(() => expect(within(enabledCard).getByText('FAILED')).toBeInTheDocument());
    expect(within(enabledCard).getByText(/dispatch remain blocked/i)).toBeInTheDocument();
    expect(screen.queryByText(/CONFIRMED/)).not.toBeInTheDocument();
  });
});
