import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';

const PAGE_SIZE = 20;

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

export default function AdminOrdersPanel() {
  const [page, setPage] = useState(0);
  const [ordersPage, setOrdersPage] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const loadOrders = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const { data } = await api.get('/api/admin/orders', {
        params: { page, size: PAGE_SIZE, sort: 'createdAt,desc' },
      });
      setOrdersPage(data);
    } catch (err) {
      setError(extractApiError(err));
      setOrdersPage(null);
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    loadOrders();
  }, [loadOrders]);

  const orders = ordersPage?.content || [];

  return (
    <section aria-labelledby="admin-orders-heading">
      <div className="row mb-2">
        <div>
          <h2 id="admin-orders-heading" style={{ margin: 0 }}>Platform Orders</h2>
          <p className="muted" style={{ margin: '0.25rem 0 0' }}>
            Review orders across all customers and restaurants.
          </p>
        </div>
        <button type="button" className="btn btn-secondary btn-sm" onClick={loadOrders} disabled={loading}>
          {loading ? 'Refreshing…' : 'Refresh'}
        </button>
      </div>

      {error && <div className="alert alert-err" role="alert">{error}</div>}
      {loading && <div className="card" role="status">Loading platform orders…</div>}

      {!loading && !error && orders.length === 0 && (
        <div className="card empty">No orders have been placed yet.</div>
      )}

      {!loading && orders.length > 0 && (
        <>
          <div className="card" style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: '760px' }}>
              <thead>
                <tr>
                  {['Order', 'Restaurant ID', 'Customer ID', 'Status', 'Payment', 'Total', 'Created'].map((heading) => (
                    <th key={heading} scope="col" style={{ textAlign: 'left', padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                      {heading}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {orders.map((order) => (
                  <tr key={order.id}>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                      <strong>{order.orderNumber || order.id}</strong>
                      <div className="muted" style={{ fontSize: '0.75rem' }}>{order.id}</div>
                    </td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.restaurantId}</td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.customerId}</td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                      <span className="badge">{order.status || order.internalStatus}</span>
                    </td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{order.paymentStatus || '—'}</td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>
                      {formatMoney(order.total, order.currency || 'INR')}
                    </td>
                    <td style={{ padding: '0.75rem', borderBottom: '1px solid var(--border, #e5e7eb)' }}>{formatDate(order.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="row mt-2" aria-label="Order pagination">
            <span className="muted">
              Page {(ordersPage.number || 0) + 1} of {Math.max(ordersPage.totalPages || 0, 1)}
              {' · '}{ordersPage.totalElements || 0} total orders
            </span>
            <div style={{ display: 'flex', gap: '0.5rem' }}>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={loading || page <= 0}
                onClick={() => setPage((current) => Math.max(0, current - 1))}
              >
                Previous
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={loading || !ordersPage || ordersPage.last}
                onClick={() => setPage((current) => current + 1)}
              >
                Next
              </button>
            </div>
          </div>
        </>
      )}
    </section>
  );
}
