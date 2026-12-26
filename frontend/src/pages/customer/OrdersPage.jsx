import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import { useAuth } from '../../context/AuthContext';

export default function OrdersPage() {
  const { profile } = useAuth();
  const [orders, setOrders] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!profile?.customerId) {
      setLoading(false);
      return;
    }
    let active = true;
    api
      .get(`/api/customers/${profile.customerId}/orders`)
      .then(({ data }) => active && setOrders(data))
      .catch((err) => active && setError(extractApiError(err)))
      .finally(() => active && setLoading(false));
    return () => {
      active = false;
    };
  }, [profile]);

  return (
    <div className="container">
      <h1>My Orders</h1>
      {loading && <div className="card">Loading orders...</div>}
      {error && <div className="alert alert-err">{error}</div>}
      {!loading && !profile?.customerId && (
        <div className="card empty">No customer profile is linked to this account yet.</div>
      )}
      {!loading && profile?.customerId && orders.length === 0 && (
        <div className="card empty">
          No orders yet. <Link to="/restaurants">Explore restaurants</Link>
        </div>
      )}
      <div className="grid">
        {orders.map((order) => (
          <article key={order.id} className="card">
            <div className="row">
              <strong>{order.orderNumber}</strong>
              <span className="badge badge-brand">{order.status}</span>
            </div>
            <p className="muted mt-1">
              Payment: {order.paymentStatus} · Total: {order.currency} {Number(order.total).toFixed(2)}
            </p>
            <div className="mt-2">
              <Link className="btn btn-sm" to={`/orders/${order.id}`}>
                Track &amp; Support
              </Link>
            </div>
          </article>
        ))}
      </div>
    </div>
  );
}
