import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import { subscribeOrderTracking } from '../../services/trackingStream';

export default function OrderTrackingPage() {
  const { id } = useParams();
  const [order, setOrder] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [sseState, setSseState] = useState('CONNECTING');
  const [riderLocation, setRiderLocation] = useState(null);
  const [eta, setEta] = useState(null);

  const [question, setQuestion] = useState('');
  const [chat, setChat] = useState([]);
  const [asking, setAsking] = useState(false);

  useEffect(() => {
    let active = true;
    api
      .get(`/api/orders/${id}`)
      .then(({ data }) => active && setOrder(data))
      .catch((err) => active && setError(extractApiError(err)))
      .finally(() => active && setLoading(false));

    const unsubscribe = subscribeOrderTracking({
      orderId: id,
      onStateChange: (state) => active && setSseState(state),
      onEvent: (frame) => {
        if (!active || !frame?.data) return;
        const payload = frame.data.data || frame.data;
        if (frame.event === 'RIDER_LOCATION_UPDATED') {
          setRiderLocation(payload);
        } else if (frame.event === 'ETA_UPDATED') {
          setEta(payload);
        } else if (frame.event === 'ORDER_STATUS_CHANGED' || frame.event === 'ORDER_DELIVERED' || frame.event === 'ORDER_CANCELLED') {
          setOrder((prev) => (prev ? { ...prev, status: payload.status || prev.status } : prev));
        }
      },
    });

    return () => {
      active = false;
      unsubscribe();
    };
  }, [id]);

  const askSupport = async (e) => {
    e.preventDefault();
    const trimmed = question.trim();
    if (!trimmed) return;
    setChat((prev) => [...prev, { role: 'user', text: trimmed }]);
    setQuestion('');
    setAsking(true);
    try {
      const { data } = await api.post('/api/support/ask', { orderId: id, question: trimmed });
      setChat((prev) => [
        ...prev,
        { role: 'ai', text: data.answer, meta: `${data.provider}${data.grounded ? ' · grounded' : ''}` },
      ]);
    } catch (err) {
      setChat((prev) => [...prev, { role: 'ai', text: `Error: ${extractApiError(err)}` }]);
    } finally {
      setAsking(false);
    }
  };

  if (loading) return <div className="container"><div className="card">Loading order...</div></div>;
  if (error) return <div className="container"><div className="alert alert-err">{error}</div></div>;
  if (!order) return null;

  return (
    <div className="container">
      <div className="row mb-2">
        <div>
          <h1 style={{ margin: 0 }}>Order {order.orderNumber}</h1>
          <span className="muted">
            Status: <strong>{order.status}</strong> · Payment: <strong>{order.paymentStatus}</strong> · Total:{' '}
            <strong>{order.currency} {Number(order.total).toFixed(2)}</strong>
          </span>
        </div>
        <span className={`badge ${sseState === 'CONNECTED' ? 'badge-ok' : 'badge-warn'}`}>
          Live stream: {sseState}
        </span>
      </div>

      <div className="grid-2">
        <div className="card">
          <h3>Live Delivery &amp; ETA</h3>
          <p>
            <strong>Rider location:</strong>{' '}
            {riderLocation
              ? `${riderLocation.latitude}, ${riderLocation.longitude} (${riderLocation.recordedAt || ''})`
              : 'Unavailable (waiting for assigned rider GPS ping)'}
          </p>
          <p>
            <strong>ETA:</strong>{' '}
            {eta?.status === 'AVAILABLE'
              ? `${eta.estimatedArrivalAt} (window ${eta.earliestArrivalAt} – ${eta.latestArrivalAt})`
              : `Unavailable${eta?.reason ? ` (${eta.reason})` : ''}`}
          </p>

          <h4 className="mt-2">Order Timeline</h4>
          {order.timeline?.length ? (
            <ul className="timeline">
              {order.timeline.map((ev) => (
                <li key={ev.id}>
                  <strong>{ev.eventType}</strong>{' '}
                  <span className="muted">({ev.occurredAt})</span>
                  {ev.reason && <div className="muted">{ev.reason}</div>}
                </li>
              ))}
            </ul>
          ) : (
            <p className="muted">No timeline events yet.</p>
          )}
        </div>

        <div className="card">
          <h3>AI Order Support</h3>
          <p className="muted">Ask &ldquo;Where is my order?&rdquo; or &ldquo;Why is my order late?&rdquo;</p>
          <div className="chat-log" aria-live="polite">
            {chat.length === 0 && <p className="muted">Responses are grounded strictly in verified backend order data.</p>}
            {chat.map((msg, idx) => (
              <div key={idx} className={`chat-msg ${msg.role === 'user' ? 'chat-user' : 'chat-ai'}`}>
                <div>{msg.text}</div>
                {msg.meta && <div style={{ fontSize: '0.72rem', opacity: 0.75, marginTop: '0.2rem' }}>{msg.meta}</div>}
              </div>
            ))}
          </div>
          <form onSubmit={askSupport} className="row mt-1">
            <input
              style={{ flex: 1, padding: '0.55rem 0.75rem', borderRadius: 8, border: '1px solid var(--border)' }}
              placeholder="Ask about your order..."
              value={question}
              onChange={(e) => setQuestion(e.target.value)}
            />
            <button type="submit" className="btn btn-sm" disabled={asking}>
              {asking ? 'Asking...' : 'Send'}
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
