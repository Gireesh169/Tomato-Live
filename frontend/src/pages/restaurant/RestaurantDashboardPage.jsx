import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import MenuManager from '../../components/MenuManager';
import { useAuth } from '../../context/AuthContext';

export default function RestaurantDashboardPage() {
  const { profile } = useAuth();
  const [tab, setTab] = useState('orders');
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
          {loading && <div className="card">Loading restaurant orders...</div>}
          {error && <div className="alert alert-err" role="alert">{error}</div>}
          {!loading && !profile?.restaurantId && (
            <div className="card empty">No restaurant profile is linked to this account.</div>
          )}
          {!loading && profile?.restaurantId && orders.length === 0 && (
            <div className="card empty">No orders received yet.</div>
          )}

          <div className="grid">
            {orders.map((order) => (
              <article key={order.id} className="card">
                <div className="row">
                  <strong>{order.orderNumber}</strong>
                  <span className="badge badge-brand">{order.status}</span>
                </div>
                <p className="muted mt-1">
                  Payment: <strong>{order.paymentStatus}</strong> · {order.currency} {Number(order.total).toFixed(2)}
                </p>
                <div className="row mt-2">
                  {order.status === 'PLACED' && (
                    <>
                      <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'ACCEPTED')}>
                        Accept
                      </button>
                      <button type="button" className="btn btn-secondary btn-sm" onClick={() => transitionOrder(order.id, 'REJECTED')}>
                        Reject
                      </button>
                    </>
                  )}
                  {order.status === 'ACCEPTED' && (
                    <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'PREPARING')}>
                      Start Preparing
                    </button>
                  )}
                  {(order.status === 'ACCEPTED' || order.status === 'PREPARING') && (
                    <button type="button" className="btn btn-sm" onClick={() => transitionOrder(order.id, 'READY')}>
                      Mark READY
                    </button>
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
