import { useCallback, useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import DeliveryTrackingMap from '../../components/DeliveryTrackingMap';
import {
  getOrderPayment,
  getPaymentOptions,
  initiatePayment,
  simulatePaymentWebhook,
} from '../../services/paymentService';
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

export function resolvePaymentState(payment, order) {
  const status = payment?.status || order?.paymentStatus;
  if (status === 'CAPTURED') return 'CAPTURED';
  if (status === 'FAILED') return 'FAILED';
  if (payment?.providerOrderId || status === 'PENDING' && payment) return 'PENDING';
  return 'NOT_INITIATED';
}

function paymentBadgeClass(state) {
  if (state === 'CAPTURED') return 'badge-ok';
  if (state === 'FAILED') return 'badge-err';
  if (state === 'PENDING') return 'badge-warn';
  return '';
}

export default function OrderTrackingPage() {
  const { id } = useParams();
  const [order, setOrder] = useState(null);
  const [payment, setPayment] = useState(null);
  const [paymentOptions, setPaymentOptions] = useState({ provider: 'unknown', devSimulationEnabled: false });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [sseState, setSseState] = useState('CONNECTING');
  const [riderLocation, setRiderLocation] = useState(null);
  const [eta, setEta] = useState(null);
  const [trackingClock, setTrackingClock] = useState(Date.now());

  const [payAction, setPayAction] = useState('');
  const [payMessage, setPayMessage] = useState('');
  const [payError, setPayError] = useState('');

  const [question, setQuestion] = useState('');
  const [chat, setChat] = useState([]);
  const [asking, setAsking] = useState(false);

  useEffect(() => {
    const timer = window.setInterval(() => setTrackingClock(Date.now()), 5000);
    return () => window.clearInterval(timer);
  }, []);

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

  const fetchPaymentDetails = useCallback(async () => {
    try {
      const [payData, opts] = await Promise.all([
        getOrderPayment(id),
        getPaymentOptions(id).catch(() => ({ provider: 'unknown', devSimulationEnabled: false })),
      ]);
      setPayment(payData);
      setPaymentOptions(opts);
    } catch {
      // Keep order view resilient if payment lookup fails transiently.
    }
  }, [id]);

  const refreshAll = useCallback(async () => {
    await Promise.all([fetchOrder(), fetchPaymentDetails()]);
  }, [fetchOrder, fetchPaymentDetails]);

  useEffect(() => {
    let active = true;
    refreshAll();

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
          refreshAll();
        }
      },
    });

    return () => {
      active = false;
      unsubscribe();
    };
  }, [id, refreshAll]);

  const handleInitiatePayment = async () => {
    if (payAction) return;
    setPayAction('initiate');
    setPayError('');
    setPayMessage('');
    try {
      const data = await initiatePayment(id);
      const ref = data?.providerOrderId ? ` (${data.providerOrderId})` : '';
      setPayMessage(
        `Payment initiated via ${data?.provider || 'provider'}${ref}. Status is ${data?.status || 'PENDING'} until verified via signed webhook.`
      );
      await refreshAll();
    } catch (err) {
      setPayError(extractApiError(err));
    } finally {
      setPayAction('');
    }
  };

  const handleSimulate = async (outcome) => {
    if (payAction) return;
    setPayAction(outcome);
    setPayError('');
    setPayMessage('');
    try {
      await simulatePaymentWebhook(id, outcome);
      if (outcome === 'succeeded') {
        setPayMessage('Simulated signed payment webhook processed. Refreshing verified status...');
      } else {
        setPayMessage('Simulated failed payment webhook processed. Order remains unconfirmed.');
      }
      await refreshAll();
    } catch (err) {
      setPayError(extractApiError(err));
    } finally {
      setPayAction('');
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
  const paymentState = resolvePaymentState(payment, order);
  const providerName = payment?.provider || paymentOptions.provider || 'unconfigured';
  // The backend is the source of truth: it only advertises simulation when its
  // local-dev flag or the isolated demo deployment is explicitly enabled.
  const showDevSimulation =
    paymentOptions.devSimulationEnabled &&
    paymentState === 'PENDING' &&
    !isNegativeTerminal;
  const busy = Boolean(payAction);
  const riderLocationAgeMs = riderLocation?.recordedAt
    ? Math.max(0, trackingClock - Date.parse(riderLocation.recordedAt))
    : null;
  const riderLocationStale = riderLocationAgeMs !== null && riderLocationAgeMs > 30000;

  return (
    <div className="container">
      <div className="row mb-2">
        <div>
          <h1 style={{ margin: 0 }}>Order {order.orderNumber}</h1>
          <span className="muted">
            Status: <strong>{order.status}</strong> ({order.internalStatus}) · Payment:{' '}
            <strong>{paymentState}</strong> · Total:{' '}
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

      <div className="card mb-2" aria-label="Payment Status">
        <div className="row" style={{ alignItems: 'flex-start' }}>
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
              <h3 style={{ margin: 0 }}>Payment</h3>
              <span className={`badge ${paymentBadgeClass(paymentState)}`}>{paymentState}</span>
            </div>
            <p className="muted" style={{ margin: '0.35rem 0 0' }}>
              Amount: <strong>{order.currency} {Number(order.total).toFixed(2)}</strong> · Provider:{' '}
              <strong>{providerName}</strong>
              {payment?.providerOrderId ? ` · Ref: ${payment.providerOrderId}` : ''}
            </p>
            {paymentState === 'NOT_INITIATED' && !isNegativeTerminal && (
              <p className="muted" style={{ margin: '0.2rem 0 0', fontSize: '0.84rem' }}>
                Initiate payment to create a pending payment reference. Orders are confirmed only after backend webhook verification.
              </p>
            )}
            {paymentOptions.devSimulationEnabled && (
              <p className="muted" style={{ margin: '0.2rem 0 0', fontSize: '0.84rem' }}>
                Demo payment only: no money will be charged. Simulated outcomes are recorded for this order.
              </p>
            )}
            {paymentState === 'PENDING' && !isNegativeTerminal && (
              <p className="muted" style={{ margin: '0.2rem 0 0', fontSize: '0.84rem' }}>
                Waiting for verified payment webhook before restaurant preparation and rider dispatch can start.
              </p>
            )}
            {paymentState === 'CAPTURED' && (
              <p className="muted" style={{ margin: '0.2rem 0 0', fontSize: '0.84rem' }}>
                Payment verified by backend{payment?.capturedAt ? ` at ${payment.capturedAt}` : ''}.
              </p>
            )}
            {paymentState === 'FAILED' && (
              <p className="muted" style={{ margin: '0.2rem 0 0', fontSize: '0.84rem' }}>
                Payment failed. Restaurant preparation and rider dispatch remain blocked.
              </p>
            )}
          </div>

          <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
            {paymentState === 'NOT_INITIATED' && !isNegativeTerminal && (
              <button
                type="button"
                className="btn btn-sm"
                disabled={busy}
                onClick={handleInitiatePayment}
              >
                {payAction === 'initiate' ? 'Initiating...' : 'Initiate Payment'}
              </button>
            )}
            {showDevSimulation && (
              <>
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={busy}
                  onClick={() => handleSimulate('succeeded')}
                >
                  {payAction === 'succeeded' ? 'Simulating...' : 'Simulate Success'}
                </button>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  disabled={busy}
                  onClick={() => handleSimulate('failed')}
                >
                  {payAction === 'failed' ? 'Simulating...' : 'Simulate Failure'}
                </button>
              </>
            )}
          </div>
        </div>
        {payError && <div className="alert alert-err mt-1" role="alert">{payError}</div>}
        {payMessage && !payError && <div className="alert alert-info mt-1" role="status">{payMessage}</div>}
      </div>

      <div className="grid-2">
        <div className="card">
          <h3>Live Delivery Map &amp; ETA</h3>
          <p className="muted" style={{ marginTop: 0 }}>
            Delivering to: <strong>{order.deliveryAddressLine}, {order.deliveryCity} {order.deliveryPostalCode}</strong>
          </p>
          <DeliveryTrackingMap
            deliveryLocation={{ lat: order.deliveryLatitude, lng: order.deliveryLongitude }}
            riderLocation={riderLocation}
            riderLocationStale={riderLocationStale}
          />
          <p className="mt-1">
            <strong>Rider location:</strong>{' '}
            {!riderLocation
              ? 'Unavailable (waiting for assigned rider GPS ping)'
              : riderLocationStale
                ? `Last location received ${Math.floor(riderLocationAgeMs / 1000)} seconds ago. Waiting for a fresh GPS update.`
                : `Live · updated ${riderLocation.recordedAt ? new Date(riderLocation.recordedAt).toLocaleTimeString() : 'just now'}`}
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
