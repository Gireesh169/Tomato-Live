import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import MenuManager from '../../components/MenuManager';
import { useAuth } from '../../context/AuthContext';

const ACTIVE_STATUSES = new Set(['PENDING_PAYMENT', 'CONFIRMED', 'ACCEPTED', 'PREPARING', 'READY', 'READY_FOR_PICKUP', 'PICKED_UP', 'OUT_FOR_DELIVERY']);

export default function RestaurantDashboardPage() {
  const { profile } = useAuth();
  const [tab, setTab] = useState('orders');
  const [orderFilter, setOrderFilter] = useState('paid');
  const [orders, setOrders] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const loadOrders = useCallback(async () => {
    if (!profile?.restaurantId) {
      setLoading(false);
      return;
    }
    try {
      const { data } = await api.get(`/api/restaurants/${profile.restaurantId}/orders`);
      setOrders(data);
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setLoading(false);
    }
  }, [profile]);

  useEffect(() => {
    loadOrders();
  }, [loadOrders]);

  const transitionOrder = async (orderId, status) => {
    setError('');
    try {
      await api.post(`/api/orders/${orderId}/status`, { status });
      await loadOrders();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  const filteredOrders = orders.filter((order) => {
    const isPaid = order.paymentStatus === 'CAPTURED';
    const isActive = ACTIVE_STATUSES.has(order.internalStatus) || ACTIVE_STATUSES.has(order.status);
    if (orderFilter === 'paid') return isPaid && isActive;
    if (orderFilter === 'active') return isActive;
    return !isActive;
  });

  return (
    <div className="container">
      <div className="row mb-2">
        <h1>Restaurant Dashboard</h1>
        <div style={{ display: 'flex', gap: '0.5rem' }}>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'orders' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('orders')}
          >
            Orders
          </button>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'menu' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('menu')}
          >
            Menu
          </button>
          {tab === 'orders' && (
            <button type="button" className="btn btn-secondary btn-sm" onClick={loadOrders}>
              Refresh
            </button>
          )}
        </div>
      </div>

      {tab === 'menu' && profile?.restaurantId && (
        <MenuManager restaurantId={profile.restaurantId} restaurantName="Your Restaurant" />
      )}
      {tab === 'menu' && !profile?.restaurantId && (
        <div className="card empty">No restaurant profile is linked to this account.</div>
      )}

      {tab === 'orders' && (
        <>
          <div style={{ display: 'flex', gap: '0.5rem', marginBottom: '1rem', flexWrap: 'wrap' }}>
            <button type="button" className={`btn btn-sm ${orderFilter === 'paid' ? '' : 'btn-secondary'}`} onClick={() => setOrderFilter('paid')}>
              Incoming Paid
            </button>
            <button type="button" className={`btn btn-sm ${orderFilter === 'active' ? '' : 'btn-secondary'}`} onClick={() => setOrderFilter('active')}>
              All Active
            </button>
            <button type="button" className={`btn btn-sm ${orderFilter === 'history' ? '' : 'btn-secondary'}`} onClick={() => setOrderFilter('history')}>
              History
            </button>
          </div>

          {loading && <div className="card">Loading restaurant orders...</div>}
          {error && <div className="alert alert-err" role="alert">{error}</div>}
          {!loading && !profile?.restaurantId && (
            <div className="card empty">No restaurant profile is linked to this account.</div>
          )}
          {!loading && profile?.restaurantId && filteredOrders.length === 0 && (
            <div className="card empty">No orders match this view.</div>
          )}

          <div className="grid">
            {filteredOrders.map((order) => (
              <article key={order.id} className="card">
                <div className="row">
                  <strong>{order.orderNumber}</strong>
                  <span className="badge badge-brand">{order.internalStatus || order.status}</span>
                </div>
                <p className="muted mt-1" style={{ margin: '0.35rem 0' }}>
                  Payment: <strong>{order.paymentStatus}</strong> · {order.currency} {Number(order.total).toFixed(2)}
                </p>
                <p className="muted" style={{ fontSize: '0.85rem', margin: '0.2rem 0' }}>
                  Deliver to: {order.deliveryAddressLine}, {order.deliveryCity} {order.deliveryPostalCode}
                </p>
                {order.items?.length > 0 && (
                  <ul className="muted" style={{ fontSize: '0.85rem', paddingLeft: '1.1rem', margin: '0.4rem 0' }}>
                    {order.items.map((item) => (
                      <li key={item.id}>{item.quantity} × {item.itemName}</li>
                    ))}
                  </ul>
                )}
                <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap', marginTop: '0.75rem' }}>
                  {(order.internalStatus === 'CONFIRMED' || order.status === 'ACCEPTED') &&
                    order.internalStatus !== 'PREPARING' && (
                      <>
                        <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'PREPARING')}>
                          Start Preparing
                        </button>
                        <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'READY')}>
                          Mark READY
                        </button>
                        <button type="button" className="btn btn-secondary btn-sm" onClick={() => transitionOrder(order.id, 'REJECTED')}>
                          Reject
                        </button>
                      </>
                    )}
                  {order.internalStatus === 'PREPARING' && (
                    <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'READY')}>
                      Mark READY
                    </button>
                  )}
                  {order.internalStatus === 'PENDING_PAYMENT' && (
                    <span className="muted" style={{ fontSize: '0.82rem' }}>Awaiting verified payment before preparation.</span>
                  )}
                </div>
              </article>
            ))}
          </div>
        </>
      )}
    </div>
  );
}
