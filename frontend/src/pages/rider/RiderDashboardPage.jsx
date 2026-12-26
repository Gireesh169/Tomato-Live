import { useCallback, useEffect, useRef, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import { useAuth } from '../../context/AuthContext';

export default function RiderDashboardPage() {
  const { profile } = useAuth();
  const riderId = profile?.riderId;
  const [availability, setAvailability] = useState('OFFLINE');
  const [offers, setOffers] = useState([]);
  const [gpsStatus, setGpsStatus] = useState('GPS idle (switch ONLINE to share location)');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const seqRef = useRef(0);
  const watchIdRef = useRef(null);

  const loadOffers = useCallback(async () => {
    if (!riderId) return;
    try {
      const { data } = await api.get(`/api/riders/${riderId}/offers`);
      setOffers(data.offers || []);
    } catch (err) {
      setError(extractApiError(err));
    }
  }, [riderId]);

  useEffect(() => {
    loadOffers();
  }, [loadOffers]);

  const stopGps = useCallback(() => {
    if (watchIdRef.current !== null && navigator.geolocation) {
      navigator.geolocation.clearWatch(watchIdRef.current);
      watchIdRef.current = null;
    }
    setGpsStatus('GPS stopped (offline)');
  }, []);

  const startGps = useCallback(() => {
    if (!riderId) return;
    if (!navigator.geolocation) {
      setGpsStatus('Geolocation is not supported by this browser/device.');
      return;
    }
    setGpsStatus('Requesting location permission...');
    watchIdRef.current = navigator.geolocation.watchPosition(
      async (pos) => {
        seqRef.current += 1;
        setGpsStatus(`Sharing live GPS (${pos.coords.latitude.toFixed(4)}, ${pos.coords.longitude.toFixed(4)})`);
        try {
          await api.post(`/api/riders/${riderId}/location`, {
            latitude: pos.coords.latitude,
            longitude: pos.coords.longitude,
            timestamp: new Date(pos.timestamp).toISOString(),
            sequenceNumber: seqRef.current,
            accuracyMeters: pos.coords.accuracy ?? null,
            speedMps: pos.coords.speed ?? null,
            headingDegrees: pos.coords.heading ?? null,
          });
        } catch (err) {
          setError(extractApiError(err));
        }
      },
      (geoErr) => {
        setGpsStatus(`GPS permission denied or unavailable: ${geoErr.message}`);
      },
      { enableHighAccuracy: true, maximumAge: 3000, timeout: 10000 }
    );
  }, [riderId]);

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
      await loadOffers();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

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
              <button type="button" className="btn btn-secondary btn-sm" onClick={loadOffers}>
                Refresh Offers
              </button>
            </div>
          </div>

          <h3>Incoming Delivery Offers</h3>
          {offers.length === 0 ? (
            <div className="card empty">No active pending offers right now.</div>
          ) : (
            <div className="grid">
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
        </>
      )}
    </div>
  );
}
