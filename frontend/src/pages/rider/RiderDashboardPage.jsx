import { useCallback, useEffect, useRef, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import { useAuth } from '../../context/AuthContext';
import RiderRouteMap from '../../components/RiderRouteMap';

export default function RiderDashboardPage() {
  const { profile } = useAuth();
  const riderId = profile?.riderId;
  const [availability, setAvailability] = useState('OFFLINE');
  const [offers, setOffers] = useState([]);
  const [assignments, setAssignments] = useState([]);
  const [tab, setTab] = useState('active');
  const [gpsStatus, setGpsStatus] = useState('GPS idle (switch ONLINE to share location)');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [confirmingOrderId, setConfirmingOrderId] = useState(null);
  // Redis keeps the last accepted sequence per rider across browser reloads.
  // Seed each page session with epoch milliseconds so the first ping is newer
  // than legacy in-memory counters from earlier sessions.
  const seqRef = useRef(Date.now());
  const watchIdRef = useRef(null);
  const heartbeatIntervalRef = useRef(null);
  const locationRequestInFlightRef = useRef(false);
  const lastLocationSentAtRef = useRef(0);

  const loadData = useCallback(async () => {
    if (!riderId) return;
    try {
      const [offersRes, assignRes, availabilityRes] = await Promise.all([
        api.get(`/api/riders/${riderId}/offers`),
        api.get(`/api/riders/${riderId}/assignments`),
        api.get(`/api/riders/${riderId}/availability`),
      ]);
      setOffers(Array.isArray(offersRes.data?.offers) ? offersRes.data.offers : []);
      setAssignments(Array.isArray(assignRes.data) ? assignRes.data : []);
      setAvailability(availabilityRes.data?.status || 'OFFLINE');
      setError('');
    } catch (err) {
      setError(extractApiError(err));
    }
  }, [riderId]);

  useEffect(() => {
    seqRef.current = Math.max(seqRef.current, Date.now());
    loadData();
    const refreshId = window.setInterval(loadData, 5000);
    return () => window.clearInterval(refreshId);
  }, [loadData]);

  const stopGps = useCallback(() => {
    if (watchIdRef.current !== null && navigator.geolocation) {
      navigator.geolocation.clearWatch(watchIdRef.current);
      watchIdRef.current = null;
    }
    if (heartbeatIntervalRef.current !== null) {
      window.clearInterval(heartbeatIntervalRef.current);
      heartbeatIntervalRef.current = null;
    }
    locationRequestInFlightRef.current = false;
    setGpsStatus('GPS stopped (offline)');
  }, []);

  const startGps = useCallback(() => {
    if (!riderId || watchIdRef.current !== null) return;
    if (!navigator.geolocation) {
      setGpsStatus('Geolocation is not supported by this browser/device.');
      return;
    }
    setGpsStatus('Requesting location permission...');

    // watchPosition may not emit repeatedly while a rider is stationary.
    // Keep a separate heartbeat by requesting a fresh browser position every
    // 15 seconds; this stays safely inside the backend's 60-second timeout.
    const sendPosition = async (pos) => {
      if (locationRequestInFlightRef.current) return;
      const now = Date.now();
      if (now - lastLocationSentAtRef.current < 4000) return;
      lastLocationSentAtRef.current = now;
      locationRequestInFlightRef.current = true;
      seqRef.current = Math.max(seqRef.current + 1, now);
      setGpsStatus(`Sending GPS update (${pos.coords.latitude.toFixed(4)}, ${pos.coords.longitude.toFixed(4)})...`);
      try {
        await api.post(`/api/riders/${riderId}/location`, {
          latitude: pos.coords.latitude,
          longitude: pos.coords.longitude,
          // Use the current ping time, not a possibly cached position timestamp.
          timestamp: new Date().toISOString(),
          sequenceNumber: seqRef.current,
          accuracyMeters: pos.coords.accuracy ?? null,
          speedMps: pos.coords.speed ?? null,
          headingDegrees: pos.coords.heading ?? null,
        });
        setGpsStatus(`GPS accepted by server (${pos.coords.latitude.toFixed(4)}, ${pos.coords.longitude.toFixed(4)}) · heartbeat active`);
        setError('');
      } catch (err) {
        const message = extractApiError(err);
        setGpsStatus(`GPS update rejected: ${message}`);
        setError(message);
      } finally {
        locationRequestInFlightRef.current = false;
      }
    };

    const requestFreshPosition = () => {
      if (locationRequestInFlightRef.current) return;
      navigator.geolocation.getCurrentPosition(
        sendPosition,
        (geoErr) => setGpsStatus(`GPS refresh unavailable: ${geoErr.message}`),
        { enableHighAccuracy: true, maximumAge: 0, timeout: 10000 }
      );
    };

    watchIdRef.current = navigator.geolocation.watchPosition(
      sendPosition,
      (geoErr) => setGpsStatus(`GPS permission denied or unavailable: ${geoErr.message}`),
      { enableHighAccuracy: true, maximumAge: 3000, timeout: 10000 }
    );
    heartbeatIntervalRef.current = window.setInterval(requestFreshPosition, 15000);
  }, [riderId]);

  useEffect(() => {
    if (availability === 'ONLINE') startGps();
    else stopGps();
  }, [availability, startGps, stopGps]);

  useEffect(() => stopGps, [stopGps]);

  const toggleAvailability = async (nextStatus) => {
    if (!riderId) return;
    setError('');
    setNotice('');
    try {
      const { data } = await api.post(`/api/riders/${riderId}/availability`, { status: nextStatus });
      setAvailability(data.status);
      if (data.status === 'ONLINE') startGps();
      else stopGps();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  const respondOffer = async (offerId, action) => {
    setError('');
    setNotice('');
    try {
      await api.post(`/api/riders/${riderId}/offers/${offerId}/${action}`);
      setNotice(`Offer ${action}ed successfully.`);
      await loadData();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  const updateOrderStatus = async (orderId, status) => {
    if (confirmingOrderId) return;
    setError('');
    setNotice('');
    if (status === 'DELIVERED') {
      const confirmed = window.confirm('Confirm that you have physically handed this order to the customer? This will complete the delivery.');
      if (!confirmed) return;
    }
    setConfirmingOrderId(orderId);
    try {
      await api.post(`/api/orders/${orderId}/status`, { status });
      setNotice(status === 'DELIVERED'
        ? 'Delivery confirmed. The customer has been notified.'
        : 'Pickup confirmed. Continue to the customer address.');
      await loadData();
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setConfirmingOrderId(null);
    }
  };

  const activeDeliveries = assignments.filter(
    (a) => a.assignmentStatus === 'ASSIGNED' || a.assignmentStatus === 'PICKED_UP'
  );
  const completedDeliveries = assignments.filter(
    (a) => a.assignmentStatus !== 'ASSIGNED' && a.assignmentStatus !== 'PICKED_UP'
  );

  return (
    <div className="container">
      <div className="row mb-2">
        <h1>Rider Dashboard</h1>
        <span className={`badge ${availability === 'ONLINE' ? 'badge-ok' : ''}`}>{availability}</span>
      </div>

      {!riderId && <div className="card empty">No rider profile is linked to this account.</div>}
      {error && <div className="alert alert-err" role="alert">{error}</div>}
      {notice && <div className="alert alert-ok">{notice}</div>}

      {riderId && (
        <>
          <div className="card mb-2 row">
            <div>
              <strong>Availability &amp; GPS</strong>
              <div className="muted">{gpsStatus}</div>
            </div>
            <div className="row">
              <button type="button" className="btn btn-sm" onClick={() => toggleAvailability('ONLINE')}>
                Go ONLINE
              </button>
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => toggleAvailability('OFFLINE')}>
                Go OFFLINE
              </button>
              <button type="button" className="btn btn-secondary btn-sm" onClick={loadData}>
                Refresh
              </button>
            </div>
          </div>

          <h3>Incoming Delivery Offers (30s expiry window)</h3>
          {offers.length === 0 ? (
            <div className="card empty mb-2">No active pending offers right now.</div>
          ) : (
            <div className="grid mb-2">
              {offers.map((offer) => (
                <article key={offer.offer_id} className="card">
                  <strong>Offer {offer.offer_id.slice(0, 8)}</strong>
                  <p className="muted mt-1">Order: {offer.order_id}</p>
                  <div className="row mt-2">
                    <button type="button" className="btn btn-sm" onClick={() => respondOffer(offer.offer_id, 'accept')}>
                      Accept
                    </button>
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => respondOffer(offer.offer_id, 'reject')}>
                      Reject
                    </button>
                  </div>
                </article>
              ))}
            </div>
          )}

          <div className="row mb-1 mt-2">
            <h3 style={{ margin: 0 }}>Deliveries</h3>
            <div style={{ display: 'flex', gap: '0.5rem' }}>
              <button
                type="button"
                className={`btn btn-sm ${tab === 'active' ? '' : 'btn-secondary'}`}
                onClick={() => setTab('active')}
              >
                Active ({activeDeliveries.length})
              </button>
              <button
                type="button"
                className={`btn btn-sm ${tab === 'history' ? '' : 'btn-secondary'}`}
                onClick={() => setTab('history')}
              >
                History ({completedDeliveries.length})
              </button>
            </div>
          </div>

          {(tab === 'active' ? activeDeliveries : completedDeliveries).length === 0 ? (
            <div className="card empty">
              {tab === 'active' ? 'No active deliveries assigned.' : 'No completed deliveries yet.'}
            </div>
          ) : (
            <div className="grid">
              {(tab === 'active' ? activeDeliveries : completedDeliveries).map((a) => (
                <article key={a.assignmentId} className="card">
                  <div className="row">
                    <strong>{a.orderNumber}</strong>
                    <span className="badge badge-brand">{a.assignmentStatus}</span>
                  </div>
                  <p className="muted mt-1" style={{ margin: '0.4rem 0' }}>
                    <strong>Pickup:</strong> {a.restaurantName} ({a.restaurantAddress})
                  </p>
                  <p className="muted" style={{ margin: '0.2rem 0' }}>
                    <strong>Drop-off:</strong> {a.deliveryAddressLine}, {a.deliveryCity} {a.deliveryPostalCode}
                  </p>
                  {a.customerNotes && (
                    <p className="muted" style={{ margin: '0.2rem 0' }}>
                      <strong>Notes:</strong> {a.customerNotes}
                    </p>
                  )}
                  <RiderRouteMap
                    pickup={{ lat: a.restaurantLatitude, lng: a.restaurantLongitude, label: a.restaurantName }}
                    dropoff={{ lat: a.deliveryLatitude, lng: a.deliveryLongitude, label: 'Customer delivery' }}
                    stage={a.assignmentStatus === 'PICKED_UP' ? 'DELIVERY' : 'PICKUP'}
                  />
                  <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap', marginTop: '0.75rem' }}>
                    <a
                      className="btn btn-secondary btn-sm"
                      href={`https://www.openstreetmap.org/?mlat=${a.restaurantLatitude}&mlon=${a.restaurantLongitude}#map=16/${a.restaurantLatitude}/${a.restaurantLongitude}`}
                      target="_blank"
                      rel="noreferrer"
                    >
                      Navigate Pickup
                    </a>
                    <a
                      className="btn btn-secondary btn-sm"
                      href={`https://www.openstreetmap.org/?mlat=${a.deliveryLatitude}&mlon=${a.deliveryLongitude}#map=16/${a.deliveryLatitude}/${a.deliveryLongitude}`}
                      target="_blank"
                      rel="noreferrer"
                    >
                      Navigate Drop-off
                    </a>
                    {a.assignmentStatus === 'ASSIGNED' && (
                      <button type="button" className="btn btn-sm" disabled={Boolean(confirmingOrderId)} onClick={() => updateOrderStatus(a.orderId, 'PICKED_UP')}>
                        {confirmingOrderId === a.orderId ? 'Updating...' : 'Confirm Pickup'}
                      </button>
                    )}
                    {a.assignmentStatus === 'PICKED_UP' && (
                      <button type="button" className="btn btn-sm" disabled={Boolean(confirmingOrderId)} onClick={() => updateOrderStatus(a.orderId, 'DELIVERED')}>
                        {confirmingOrderId === a.orderId ? 'Confirming delivery...' : 'Confirm Delivered'}
                      </button>
                    )}
                  </div>
                </article>
              ))}
            </div>
          )}
        </>
      )}
    </div>
  );
}
