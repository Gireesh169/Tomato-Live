import { api } from '../api/client';

/**
 * Payment API service reusing the existing authenticated Axios client.
 * Never holds webhook secrets and never trusts frontend payment-success claims.
 */
export async function getOrderPayment(orderId) {
  try {
    const { data } = await api.get(`/api/orders/${orderId}/payment`);
    return data;
  } catch (err) {
    if (err?.response?.status === 404) {
      return null;
    }
    throw err;
  }
}

export async function getPaymentOptions(orderId) {
  const { data } = await api.get(`/api/orders/${orderId}/payment/options`);
  return {
    provider: data?.provider || 'unknown',
    devSimulationEnabled: Boolean(data?.devSimulationEnabled),
  };
}

export async function initiatePayment(orderId, idempotencyKey) {
  const key = idempotencyKey || `pay-${orderId}`;
  const { data } = await api.post(
    `/api/orders/${orderId}/payment/initiate`,
    {},
    { headers: { 'Idempotency-Key': key } }
  );
  return data;
}

export async function simulatePaymentWebhook(orderId, outcome) {
  const safeOutcome = outcome === 'failed' ? 'failed' : 'succeeded';
  const { data } = await api.post(`/api/dev/payments/${orderId}/simulate`, null, {
    params: { outcome: safeOutcome },
  });
  return data;
}
