import { useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';

export default function NotificationsPage() {
  const [items, setItems] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    api
      .get('/api/notifications')
      .then(({ data }) => active && setItems(data))
      .catch((err) => active && setError(extractApiError(err)))
      .finally(() => active && setLoading(false));
    return () => {
      active = false;
    };
  }, []);

  const markRead = async (id) => {
    try {
      const { data } = await api.post(`/api/notifications/${id}/read`);
      setItems((prev) => prev.map((n) => (n.id === id ? data : n)));
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  return (
    <div className="container">
      <h1>In-App Notifications</h1>
      {loading && <div className="card">Loading notifications...</div>}
      {error && <div className="alert alert-err">{error}</div>}
      {!loading && items.length === 0 && <div className="card empty">No notifications yet.</div>}
      <div className="grid">
        {items.map((n) => (
          <article key={n.id} className="card">
            <div className="row">
              <strong>{n.title}</strong>
              <span className={`badge ${n.readAt ? '' : 'badge-brand'}`}>{n.readAt ? 'Read' : 'New'}</span>
            </div>
            <p className="muted mt-1">{n.message}</p>
            {!n.readAt && (
              <button type="button" className="btn btn-secondary btn-sm mt-1" onClick={() => markRead(n.id)}>
                Mark read
              </button>
            )}
          </article>
        ))}
      </div>
    </div>
  );
}
