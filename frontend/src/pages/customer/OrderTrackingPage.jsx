import { useCallback, useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import DeliveryTrackingMap from '../../components/DeliveryTrackingMap';
import { useAuth } from '../../context/AuthContext';
import { openRazorpayCheckout } from '../../services/razorpayCheckout';
import { subscribeOrderTracking } from '../../services/trackingStream';

const PROGRESS_STEPS = [
  { key: 'PLACED', label: 'Placed' },
  { key: 'ACCEPTED', label: 'Accepted' },
  { key: 'PREPARING', label: 'Preparing' },
  { key: 'READY', label: 'Ready' },
  { key: 'PICKED_UP', label: 'Picked Up' },
  { key: 'DELIVERED', label: 'Delivered' },
];

const TERMINAL_NEGATIVE = new Set(['CANCELLED', 'REJECTED', 'FAILED']);

function resolveStepIndex(order) {
  if (!order) return 0;
  const status = order.status;
  const internal = order.internalStatus;
  if (status === 'DELIVERED') return 5;
  if (status === 'PICKED_UP' || internal === 'OUT_FOR_DELIVERY') return 4;
  if (status === 'READY' || internal === 'READY_FOR_PICKUP') return 3;
  if (internal === 'PREPARING') return 2;
  if (status === 'ACCEPTED' || internal === 'CONFIRMED') return 1;
  return 0;
}

export default function OrderTrackingPage() {
  const { id } = useParams();
  const { user } = useAuth();
  const [order, setOrder] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [sseState, setSseState] = useState('CONNECTING');
  const [riderLocation, setRiderLocation] = useState(null);
  const [eta, setEta] = useState(null);
  const [payMessage, setPayMessage] = useState('');
  const [payError, setPayError] = useState('');
  const [paying, setPaying] = useState(false);

  const [question, setQuestion] = useState('');
  const [chat, setChat] = useState([]);
  const [asking, setAsking] = useState(false);

  const fetchOrder = useCallback(async () => {
    try {
      const { data } = await api.get(`/api/orders/${id}`);
      setOrder(data);
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    let active = true;
    fetchOrder();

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
        } else if (
          frame.event === 'ORDER_STATUS_CHANGED' ||
          frame.event === 'RIDER_ASSIGNED' ||
          frame.event === 'ORDER_DELIVERED' ||
          frame.event === 'ORDER_CANCELLED'
        ) {
          fetchOrder();
        }
      },
    });

    return () => {
      active = false;
      unsubscribe();
    };
  }, [id, fetchOrder]);

  const handlePayInitiate = async () => {
    setPaying(true);
    setPayError('');
    setPayMessage('');
    try {
      const { data } = await api.post(
        `/api/orders/${id}/payment/initiate`,
        {},
        { headers: { 'Idempotency-Key': `pay-${id}` } }
      );
      if (data?.provider === 'razorpay' && data?.providerOrderId && data?.publicKeyId) {
        setPaying(false);
        await openRazorpayCheckout({
          keyId: data.publicKeyId,
          orderId: data.providerOrderId,
          amountSubunits: data.amountSubunits,
          currency: data.currency,
          orderNumber: order?.orderNumber || id,
          prefill: { name: user?.fullName || '', email: user?.email || '' },
          onSuccess: async (rzpResponse) => {
            setPaying(true);
            setPayError('');
            try {
              await api.post(`/api/orders/${id}/payment/razorpay/verify`, {
                razorpay_order_id: rzpResponse.razorpay_order_id,
                razorpay_payment_id: rzpResponse.razorpay_payment_id,
                razorpay_signature: rzpResponse.razorpay_signature,
              });
              setPayMessage('Payment verified securely by the backend.');
              await fetchOrder();
            } catch (verifyErr) {
              setPayError(extractApiError(verifyErr));
            } finally {
              setPaying(false);
            }
          },
          onDismiss: () => setPayMessage('Checkout closed before payment completed. Order remains PENDING_PAYMENT.'),
          onFailure: (reason) => setPayError(reason),
        });
        return;
      }
      setPayMessage('Payment initiated. Waiting for verified provider webhook.');
      await fetchOrder();
    } catch (err) {
      setPayError(extractApiError(err));
    } finally {
      setPaying(false);
    }
  };

  const handleDevWebhook = async (outcome) => {
    setPaying(true);
    setPayError('');
    setPayMessage('');
    try {
      await api.post(`/api/dev/payments/${id}/simulate`, null, { params: { outcome } });
      setPayMessage(`Signed dev webhook (${outcome}) processed through PaymentWebhookService.`);
      await fetchOrder();
    } catch (err) {
      setPayError(extractApiError(err));
    } finally {
      setPaying(false);
    }
  };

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

  const stepIndex = resolveStepIndex(order);
  const isNegativeTerminal = TERMINAL_NEGATIVE.has(order.internalStatus) || TERMINAL_NEGATIVE.has(order.status);

  return (
    <div className="container">
      <div className="row mb-2">
        <div>
          <h1 style={{ margin: 0 }}>Order {order.orderNumber}</h1>
          <span className="muted">
            Status: <strong>{order.status}</strong> ({order.internalStatus}) · Payment:{' '}
            <strong>{order.paymentStatus}</strong> · Total:{' '}
            <strong>{order.currency} {Number(order.total).toFixed(2)}</strong>
          </span>
        </div>
        <span className={`badge ${sseState === 'CONNECTED' ? 'badge-ok' : 'badge-warn'}`}>
          Live stream: {sseState}
        </span>
      </div>

      {!isNegativeTerminal && (
        <div className="card mb-2">
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(6, 1fr)', gap: '0.5rem', textAlign: 'center' }}>
            {PROGRESS_STEPS.map((step, idx) => (
              <div key={step.key}>
                <div
                  className={`badge ${idx <= stepIndex ? 'badge-ok' : ''}`}
                  style={{ width: '100%', padding: '0.35rem 0.25rem' }}
                >
                  {step.label}
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {isNegativeTerminal && (
        <div className="alert alert-err mb-2">
          This order ended with status <strong>{order.internalStatus || order.status}</strong>.
        </div>
      )}

      {order.paymentStatus === 'PENDING' && !isNegativeTerminal && (
        <div className="card mb-2">
          <div className="row">
            <div>
              <h3 style={{ margin: 0 }}>Complete Payment</h3>
              <p className="muted" style={{ margin: '0.2rem 0 0' }}>
                Order total: <strong>{order.currency} {Number(order.total).toFixed(2)}</strong>.
                Restaurant acceptance and dispatch unlock only after a verified HMAC-signed payment webhook.
              </p>
            </div>
            <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
              <button type="button" className="btn btn-sm" disabled={paying} onClick={handlePayInitiate}>
                {paying ? 'Processing...' : 'Initiate Payment'}
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={paying}
                onClick={() => handleDevWebhook('succeeded')}
              >
                Dev: Simulate Paid Webhook
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={paying}
                onClick={() => handleDevWebhook('failed')}
              >
                Dev: Simulate Failed Webhook
              </button>
            </div>
          </div>
          {payError && <div className="alert alert-err mt-1">{payError}</div>}
          {payMessage && <div className="alert alert-ok mt-1">{payMessage}</div>}
        </div>
      )}

      <div className="grid-2">
        <div className="card">
          <h3>Live Delivery Map &amp; ETA</h3>
          <p className="muted" style={{ marginTop: 0 }}>
            Delivering to: <strong>{order.deliveryAddressLine}, {order.deliveryCity} {order.deliveryPostalCode}</strong>
          </p>
          <DeliveryTrackingMap
            deliveryLocation={{ lat: order.deliveryLatitude, lng: order.deliveryLongitude }}
            riderLocation={riderLocation}
          />
          <p className="mt-1">
            <strong>Rider location:</strong>{' '}
            {riderLocation
              ? `${riderLocation.latitude}, ${riderLocation.longitude}${riderLocation.recordedAt ? ` (${riderLocation.recordedAt})` : ''}`
              : 'Unavailable (waiting for assigned rider GPS ping)'}
          </p>
          <p>
            <strong>ETA:</strong>{' '}
            {eta?.status === 'AVAILABLE'
              ? `${eta.estimatedArrivalAt} (window ${eta.earliestArrivalAt} – ${eta.latestArrivalAt})`
              : `Unavailable${eta?.reason ? ` (${eta.reason})` : ''}`}
          </p>

          <h4 className="mt-2">Order Items</h4>
          {order.items?.length ? (
            <ul>
              {order.items.map((item) => (
                <li key={item.id}>
                  {item.quantity} × {item.itemName} — {order.currency} {Number(item.lineTotal).toFixed(2)}
                </li>
              ))}
            </ul>
          ) : (
            <p className="muted">No items listed.</p>
          )}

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
