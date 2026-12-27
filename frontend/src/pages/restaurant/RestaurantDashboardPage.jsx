import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import MenuManager from '../../components/MenuManager';
import { useAuth } from '../../context/AuthContext';

const ACTIVE_STATUSES = new Set([
  'PENDING_PAYMENT',
  'CONFIRMED',
  'ACCEPTED',
  'PREPARING',
  'READY',
  'READY_FOR_PICKUP',
  'PICKED_UP',
  'OUT_FOR_DELIVERY',
]);

function getOrderStatus(order) {
  return order.internalStatus || order.status || 'UNKNOWN';
}

export default function RestaurantDashboardPage() {
  const { profile } = useAuth();
  const [tab, setTab] = useState('orders');
  const [orderFilter, setOrderFilter] = useState('paid');
  const [orders, setOrders] = useState([]);
  const [loading, setLoading] = useState(true);
  const [updatingOrderId, setUpdatingOrderId] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const loadOrders = useCallback(async () => {
    if (!profile?.restaurantId) {
      setLoading(false);
      return;
    }
    try {
      const { data } = await api.get(`/api/restaurants/${profile.restaurantId}/orders`);
      setOrders(data);
      setError('');
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setLoading(false);
    }
  }, [profile?.restaurantId]);

  useEffect(() => {
    loadOrders();
    const refreshId = window.setInterval(loadOrders, 10000);
    return () => window.clearInterval(refreshId);
  }, [loadOrders]);

  const transitionOrder = async (orderId, status) => {
    if (updatingOrderId) return;
    setError('');
    setNotice('');
    setUpdatingOrderId(orderId);
    try {
      await api.post(`/api/orders/${orderId}/status`, { status });
      setNotice(status === 'PREPARING'
        ? 'Order accepted for preparation.'
        : status === 'READY'
          ? 'Order marked ready. Rider dispatch has been queued.'
          : 'Order updated.');
      await loadOrders();
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setUpdatingOrderId(null);
    }
  };

  const filteredOrders = orders.filter((order) => {
    const isPaid = order.paymentStatus === 'CAPTURED';
    const isActive = ACTIVE_STATUSES.has(getOrderStatus(order));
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
          <div className="card mb-2">
            <strong>Order-to-rider workflow</strong>
            <p className="muted" style={{ margin: '0.35rem 0 0' }}>
              Accept a paid order, select Start Preparing, then select Mark READY when packing is complete.
              Marking an order READY queues rider dispatch automatically.
            </p>
          </div>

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
          {notice && <div className="alert alert-ok" role="status">{notice}</div>}
          {!loading && !profile?.restaurantId && (
            <div className="card empty">No restaurant profile is linked to this account.</div>
          )}
          {!loading && profile?.restaurantId && filteredOrders.length === 0 && (
            <div className="card empty">No orders match this view.</div>
          )}

          <div className="grid">
            {filteredOrders.map((order) => {
              const status = getOrderStatus(order);
              const isPaid = order.paymentStatus === 'CAPTURED';
              const isUpdating = updatingOrderId === order.id;
              const canStartPreparing = isPaid && ['CONFIRMED', 'ACCEPTED'].includes(status);
              const canMarkReady = isPaid && status === 'PREPARING';

              return (
                <article key={order.id} className="card">
                  <div className="row">
                    <strong>{order.orderNumber}</strong>
                    <span className="badge badge-brand">{status}</span>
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
                    {canStartPreparing && (
                      <>
                        <button
                          type="button"
                          className="btn btn-sm"
                          disabled={Boolean(updatingOrderId)}
                          onClick={() => transitionOrder(order.id, 'PREPARING')}
                        >
                          {isUpdating ? 'Updating...' : 'Start Preparing'}
                        </button>
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          disabled={Boolean(updatingOrderId)}
                          onClick={() => transitionOrder(order.id, 'REJECTED')}
                        >
                          Reject
                        </button>
                      </>
                    )}
                    {canMarkReady && (
                      <button
                        type="button"
                        className="btn btn-sm"
                        disabled={Boolean(updatingOrderId)}
                        onClick={() => transitionOrder(order.id, 'READY')}
                      >
                        {isUpdating ? 'Updating...' : 'Mark READY'}
                      </button>
                    )}
                    {status === 'PENDING_PAYMENT' && (
                      <span className="muted" style={{ fontSize: '0.82rem' }}>
                        Awaiting verified payment before preparation.
                      </span>
                    )}
                    {status === 'READY_FOR_PICKUP' || status === 'READY' ? (
                      <span className="muted" style={{ fontSize: '0.82rem' }}>
                        Ready for pickup. Rider dispatch has been queued.
                      </span>
                    ) : null}
                  </div>
                </article>
              );
            })}
          </div>
        </>
      )}
    </div>
  );
}
