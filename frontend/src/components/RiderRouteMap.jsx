import { useEffect, useMemo, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { MapContainer, Marker, Polyline, Popup, TileLayer, useMap } from 'react-leaflet';

const pickupIcon = L.divIcon({ className: '', html: '<div style="background:#2563eb;color:white;border:2px solid white;border-radius:50%;width:26px;height:26px;display:grid;place-items:center;font-weight:700;box-shadow:0 1px 5px #555">P</div>', iconSize: [26, 26], iconAnchor: [13, 13] });
const dropIcon = L.divIcon({ className: '', html: '<div style="background:#dc2626;color:white;border:2px solid white;border-radius:50%;width:26px;height:26px;display:grid;place-items:center;font-weight:700;box-shadow:0 1px 5px #555">D</div>', iconSize: [26, 26], iconAnchor: [13, 13] });

function FitRoute({ points }) {
  const map = useMap();
  useEffect(() => {
    if (points.length > 1) map.fitBounds(points, { padding: [28, 28] });
    else if (points.length === 1) map.setView(points[0], 15);
  }, [map, points]);
  return null;
}

export default function RiderRouteMap({ pickup, dropoff, stage }) {
  const [position, setPosition] = useState(null);
  const [route, setRoute] = useState([]);
  const [routeInfo, setRouteInfo] = useState(null);
  const [routeState, setRouteState] = useState('Waiting for rider GPS…');
  const target = stage === 'DELIVERY' ? dropoff : pickup;

  useEffect(() => {
    if (!navigator.geolocation) {
      setRouteState('GPS is not supported by this browser.');
      return undefined;
    }
    const watchId = navigator.geolocation.watchPosition(
      (p) => setPosition([p.coords.latitude, p.coords.longitude]),
      (e) => setRouteState('GPS unavailable: ' + e.message),
      { enableHighAccuracy: true, maximumAge: 5000, timeout: 15000 }
    );
    return () => navigator.geolocation.clearWatch(watchId);
  }, []);

  useEffect(() => {
    let cancelled = false;
    async function loadRoute() {
      if (!position || !Number.isFinite(target.lat) || !Number.isFinite(target.lng)) return;
      setRouteState('Calculating road route…');
      try {
        const url = `https://router.project-osrm.org/route/v1/driving/${position[1]},${position[0]};${target.lng},${target.lat}?overview=full&geometries=geojson`;
        const response = await fetch(url);
        if (!response.ok) throw new Error('Routing service unavailable');
        const data = await response.json();
        if (data.code !== 'Ok' || !data.routes?.length) throw new Error('No driving route found');
        const selected = data.routes[0];
        if (!cancelled) {
          setRoute(selected.geometry.coordinates.map(([lng, lat]) => [lat, lng]));
          setRouteInfo({ km: (selected.distance / 1000).toFixed(1), minutes: Math.max(1, Math.round(selected.duration / 60)) });
          setRouteState('Road route updated');
        }
      } catch (e) {
        if (!cancelled) {
          setRoute([]);
          setRouteInfo(null);
          setRouteState(e.message + '. Use external navigation as backup.');
        }
      }
    }
    loadRoute();
    return () => { cancelled = true; };
  }, [position, target.lat, target.lng]);

  const points = useMemo(() => {
    const result = [];
    if (position) result.push(position);
    if (Number.isFinite(target.lat) && Number.isFinite(target.lng)) result.push([target.lat, target.lng]);
    return result;
  }, [position, target.lat, target.lng]);

  if (!Number.isFinite(target.lat) || !Number.isFinite(target.lng)) {
    return <div className="alert alert-info mt-1">Route unavailable: destination coordinates are missing.</div>;
  }

  return (
    <section className="mt-1" aria-label="Rider navigation route">
      <div className="row" style={{ justifyContent: 'space-between', gap: '0.5rem' }}>
        <strong>{stage === 'DELIVERY' ? 'Route to customer' : 'Route to restaurant'}</strong>
        <span className="muted">{routeInfo ? `${routeInfo.km} km · about ${routeInfo.minutes} min` : routeState}</span>
      </div>
      <div className="map-frame" style={{ height: 260, overflow: 'hidden', borderRadius: 12 }}>
        <MapContainer center={points[0] || [target.lat, target.lng]} zoom={14} scrollWheelZoom style={{ height: '100%', width: '100%' }}>
          <TileLayer url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png" attribution="&copy; OpenStreetMap contributors" />
          <FitRoute points={points} />
          {position && <Marker position={position}><Popup>Your live location</Popup></Marker>}
          <Marker position={[pickup.lat, pickup.lng]} icon={pickupIcon}><Popup>Pickup: {pickup.label}</Popup></Marker>
          <Marker position={[dropoff.lat, dropoff.lng]} icon={dropIcon}><Popup>{dropoff.label}</Popup></Marker>
          {route.length > 1 && <Polyline positions={route} pathOptions={{ color: '#2563eb', weight: 5, opacity: 0.85 }} />}
        </MapContainer>
      </div>
      <p className="muted" style={{ fontSize: '0.78rem', marginTop: '0.35rem' }}>
        {routeState}. Route uses the public OSRM demo service; configure a hosted routing provider for production.
      </p>
      <a className="btn btn-secondary btn-sm" href={`https://www.openstreetmap.org/directions?engine=fossgis_osrm_car&route=${position ? `${position[0]}%2C${position[1]}` : `${target.lat}%2C${target.lng}`}%3B${target.lat}%2C${target.lng}`} target="_blank" rel="noreferrer">
        Open turn-by-turn navigation
      </a>
    </section>
  );
}
