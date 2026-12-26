import { useEffect } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import markerIcon2x from 'leaflet/dist/images/marker-icon-2x.png';
import markerIcon from 'leaflet/dist/images/marker-icon.png';
import markerShadow from 'leaflet/dist/images/marker-shadow.png';
import { MapContainer, Marker, Popup, TileLayer, useMap } from 'react-leaflet';
import { MAP_CONFIG } from '../services/mapService';

const destinationIcon = L.icon({
  iconRetinaUrl: markerIcon2x,
  iconUrl: markerIcon,
  shadowUrl: markerShadow,
  iconSize: [25, 41],
  iconAnchor: [12, 41],
  popupAnchor: [1, -34],
  shadowSize: [41, 41],
});

const riderIcon = L.divIcon({
  className: 'rider-marker-icon',
  html: '<div style="background:#15803d;color:#fff;border:2px solid #fff;border-radius:999px;width:28px;height:28px;display:flex;align-items:center;justify-content:center;font-size:12px;font-weight:700;box-shadow:0 2px 6px rgba(0,0,0,0.3)">R</div>',
  iconSize: [28, 28],
  iconAnchor: [14, 14],
});

function FitBoundsHelper({ delivery, rider }) {
  const map = useMap();
  useEffect(() => {
    const points = [];
    if (delivery) points.push([delivery.lat, delivery.lng]);
    if (rider) points.push([rider.lat, rider.lng]);
    if (points.length === 2) {
      map.fitBounds(points, { padding: [40, 40], maxZoom: 16 });
    } else if (points.length === 1) {
      map.setView(points[0], 15);
    }
  }, [map, delivery, rider]);
  return null;
}

export default function DeliveryTrackingMap({ deliveryLocation, riderLocation }) {
  const hasDelivery =
    deliveryLocation && Number.isFinite(deliveryLocation.lat) && Number.isFinite(deliveryLocation.lng);
  const hasRider =
    riderLocation && Number.isFinite(riderLocation.latitude) && Number.isFinite(riderLocation.longitude);

  if (!hasDelivery && !hasRider) {
    return <div className="muted">Map unavailable — coordinates missing for this order.</div>;
  }

  const center = hasRider
    ? [riderLocation.latitude, riderLocation.longitude]
    : [deliveryLocation.lat, deliveryLocation.lng];

  return (
    <div className="map-frame mt-1">
      <MapContainer center={center} zoom={15} scrollWheelZoom style={{ height: '100%', width: '100%' }}>
        <TileLayer url={MAP_CONFIG.tileUrl} attribution={MAP_CONFIG.tileAttribution} />
        <FitBoundsHelper
          delivery={hasDelivery ? deliveryLocation : null}
          rider={hasRider ? { lat: riderLocation.latitude, lng: riderLocation.longitude } : null}
        />
        {hasDelivery && (
          <Marker position={[deliveryLocation.lat, deliveryLocation.lng]} icon={destinationIcon}>
            <Popup>Delivery destination</Popup>
          </Marker>
        )}
        {hasRider && (
          <Marker position={[riderLocation.latitude, riderLocation.longitude]} icon={riderIcon}>
            <Popup>
              Rider live location
              {riderLocation.recordedAt ? ` (${riderLocation.recordedAt})` : ''}
            </Popup>
          </Marker>
        )}
      </MapContainer>
    </div>
  );
}
