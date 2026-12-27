import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';

const PAGE_SIZE = 20;
const REFRESH_INTERVAL_MS = 10000;

function formatMoney(amount, currency = 'INR') {
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency,
    maximumFractionDigits: 2,
  }).format(Number(amount || 0));
}

function formatDate(value) {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString();
}

function getInternalStatus(order) {
  return order.internalStatus || order.status || 'UNKNOWN';
}

function getNextStep(order) {
  const status = getInternalStatus(order);
  if (order.paymentStatus !== 'CAPTURED') return 'Waiting for verified payment';
  if (status === 'CONFIRMED') return 'Start preparing';
  if (status === 'PREPARING') return 'Mark ready to dispatch';
  if (status === 'READY_FOR_PICKUP') return 'Waiting for rider offer';
  if (status === 'OUT_FOR_DELIVERY') return 'Rider is delivering';
  if (status === 'DELIVERED') return 'Completed';
  if (status === 'REJECTED' || status === 'CANCELLED') return 'Closed';
  return 'No action available';
}

export default function AdminOrdersPanel() {
  const [page, setPage] = useState(0);
  const [ordersPage, setOrdersPage] = useState(null);
  const [loading, setLoading] = useState(true);
  const [updatingOrderId, setUpdatingOrderId] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const loadOrders = useCallback(async ({ quiet = false } = {}) => {
    if (!quiet) setLoading(true);
    setError('');
    try {
      const { data } = await api.get('/api/admin/orders', {
        params: { page, size: PAGE_SIZE, sort: 'createdAt,desc' },
      });
      setOrdersPage(data);
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      if (!quiet) setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    loadOrders();
    const refreshId = window.setInterval(() => loadOrders({ quiet: true }), REFRESH_INTERVAL_MS);
    return () => window.clearInterval(refreshId);
  }, [loadOrders]);

  const transitionOrder = async (order, nextStatus) => {
    if (updatingOrderId) return;
    setUpdatingOrderId(order.id);
    setError('');
    setNotice('');
    try {
      const { data } = await api.post(`/api/orders/${order.id}/status`, { status: nextStatus });
      setNotice(`${data.orderNumber || order.orderNumber}: ${nextStatus === 'PREPARING' ? 'preparation started' : 'marked ready; dispatch queued'}.`);
      await loadOrders({ quiet: true });
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setUpdatingOrderId(null);
    }
  };

  const orders = ordersPage?.content || [];

  return (
    <section aria-labelledby="admin-orders-heading">
      <div className="row mb-2">
        <div>
          <h2 id="admin-orders-heading" style={{ margin: 0 }}>Platform Orders</h2>
          <p className="muted" style={{ margin: '0.25rem 0 0' }}>
            Monitor the full order lifecycle. Admin controls are available for local testing and operational recovery.
          </p>
        </div>
        <button type="button" className="btn btn-secondary btn-sm" onClick={() => loadOrders()} disabled={loading}>
          {loading ? 'Refreshing…' : 'Refresh'}
        </button>
      </div>

      <div className="card mb-2">
        <strong>Dispatch workflow</strong>
        <p className="muted" style={{ margin: '0.35rem 0 0' }}>
          A captured payment does not create a rider offer by itself. The order must move through PREPARING and READY.
          Marking READY creates the order.ready outbox event; the worker then evaluates online riders and sends an offer.
          This panel refreshes automatically every 10 seconds.
        </p>
      </div>

      {error && <div className="alert alert-err" role="alert">{error}</div>}
      {notice && <div className="alert alert-ok" role="status">{notice}</div>}
      {loading && <div className="card" role="status">Loading platform orders…</div>}

      {!loading && !error && orders.length === 0 && (
        <div className="card empty">No orders have been placed yet.</div>
      )}

      {!loading && orders.length > 0 && (
        <>
          <div className="card" style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: '980px' }}>
              <thead>
                <tr>
                  {['Order', 'Restaurant ID', 'Customer ID', 'Order status', 'Payment', 'Total', 'Next step', 'Actions', 'Created'].map((heading) => (
                    <th key={heading} scope="col" style={{ textAlign: 'left', padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                      {heading}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {orders.map((order) => {
                  const status = getInternalStatus(order);
                  const paid = order.paymentStatus === 'CAPTURED';
                  const isUpdating = updatingOrderId === order.id;
                  const canStartPreparing = paid && status === 'CONFIRMED';
                  const canMarkReady = paid && status === 'PREPARING';

                  return (
                    <tr key={order.id}>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                        <strong>{order.orderNumber || order.id}</strong>
                        <div className="muted" style={{ fontSize: '0.75rem' }}>{order.id}</div>
                      </td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.restaurantId}</td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.customerId}</td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                        <span className="badge">{status}</span>
                      </td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.paymentStatus || '—'}</td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                        {formatMoney(order.total, order.currency || 'INR')}
                      </td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{getNextStep(order)}</td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                        {canStartPreparing && (
                          <button type="button" className="btn btn-sm" disabled={Boolean(updatingOrderId)}
                            onClick={() => transitionOrder(order, 'PREPARING')}>
                            {isUpdating ? 'Updating…' : 'Start preparing'}
                          </button>
                        )}
                        {canMarkReady && (
                          <button type="button" className="btn btn-sm" disabled={Boolean(updatingOrderId)}
                            onClick={() => transitionOrder(order, 'READY')}>
                            {isUpdating ? 'Updating…' : 'Mark READY'}
                          </button>
                        )}
                        {!canStartPreparing && !canMarkReady && <span className="muted">—</span>}
                      </td>
                      <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{formatDate(order.createdAt)}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          <div className="row mt-2" aria-label="Order pagination">
            <span className="muted">
              Page {(ordersPage.number || 0) + 1} of {Math.max(ordersPage.totalPages || 0, 1)}
              {' · '}{ordersPage.totalElements || 0} total orders
            </span>
            <div style={{ display: 'flex', gap: '0.5rem' }}>
              <button type="button" className="btn btn-secondary btn-sm"
                disabled={loading || page <= 0}
                onClick={() => setPage((current) => Math.max(0, current - 1))}>
                Previous
              </button>
              <button type="button" className="btn btn-secondary btn-sm"
                disabled={loading || !ordersPage || ordersPage.last}
                onClick={() => setPage((current) => current + 1)}>
                Next
              </button>
            </div>
          </div>
        </>
      )}
    </section>
  );
}
