import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import markerIcon2x from 'leaflet/dist/images/marker-icon-2x.png';
import markerIcon from 'leaflet/dist/images/marker-icon.png';
import markerShadow from 'leaflet/dist/images/marker-shadow.png';
import { MapContainer, Marker, TileLayer, useMap, useMapEvents } from 'react-leaflet';
import { extractApiError } from '../api/client';
import { MAP_CONFIG, reverseGeocode, searchAddresses } from '../services/mapService';

const deliveryIcon = L.icon({
  iconRetinaUrl: markerIcon2x,
  iconUrl: markerIcon,
  shadowUrl: markerShadow,
  iconSize: [25, 41],
  iconAnchor: [12, 41],
  popupAnchor: [1, -34],
  shadowSize: [41, 41],
});

function MapViewportSync({ center, zoom }) {
  const map = useMap();
  useEffect(() => {
    if (center && Number.isFinite(center[0]) && Number.isFinite(center[1])) {
      map.setView(center, zoom ?? map.getZoom(), { animate: true });
    }
  }, [map, center, zoom]);
  return null;
}

function MapClickHandler({ onSelect }) {
  useMapEvents({
    click(e) {
      onSelect(e.latlng.lat, e.latlng.lng);
    },
  });
  return null;
}

/**
 * Interactive delivery location picker using Leaflet + React Leaflet.
 *
 * Privacy & data integrity:
 * - Requests browser geolocation strictly on explicit button click.
 * - Does not continuously track the customer.
 * - Never auto-confirms a default or hardcoded customer coordinate.
 * - Proxies address search & reverse geocoding through the Spring Boot backend.
 */
export default function DeliveryMapPicker({
  viewportCenter,
  selectedLocation,
  confirmed,
  onLocationChange,
  onConfirm,
  onAddressResolved,
}) {
  const [query, setQuery] = useState('');
  const [suggestions, setSuggestions] = useState([]);
  const [searching, setSearching] = useState(false);
  const [locating, setLocating] = useState(false);
  const [resolving, setResolving] = useState(false);
  const [accuracyMeters, setAccuracyMeters] = useState(null);
  const [statusMessage, setStatusMessage] = useState('');
  const [errorMessage, setErrorMessage] = useState('');
  const [recenterTarget, setRecenterTarget] = useState(null);
  const markerRef = useRef(null);

  const initialCenter = useMemo(() => {
    if (selectedLocation) return [selectedLocation.lat, selectedLocation.lng];
    if (viewportCenter && Number.isFinite(viewportCenter.lat) && Number.isFinite(viewportCenter.lng)) {
      return [viewportCenter.lat, viewportCenter.lng];
    }
    return [20.5937, 78.9629]; // Country-level India overview only (never saved as delivery location).
  }, [selectedLocation, viewportCenter]);

  const initialZoom = selectedLocation ? 16 : viewportCenter ? 13 : 5;

  const resolveCoordinates = useCallback(
    async (lat, lng, sourceLabel) => {
      setResolving(true);
      setErrorMessage('');
      setStatusMessage(sourceLabel ? `${sourceLabel} — looking up street address...` : 'Looking up street address...');
      try {
        const result = await reverseGeocode(lat, lng);
        if (result) {
          onAddressResolved({
            addressLine: result.addressLine || '',
            city: result.city || '',
            postalCode: result.postalCode || '',
            displayName: result.displayName || '',
          });
          setStatusMessage('Address found. Review the details below and click Confirm Delivery Location.');
        } else {
          setStatusMessage('Pin updated. Street address was not found — please fill in address details below.');
        }
      } catch (err) {
        setErrorMessage(extractApiError(err));
        setStatusMessage('Pin updated. You can enter your address details manually below.');
      } finally {
        setResolving(false);
      }
    },
    [onAddressResolved]
  );

  const handlePinMove = useCallback(
    (lat, lng, sourceLabel = 'Pin moved') => {
      const roundedLat = Number(lat.toFixed(6));
      const roundedLng = Number(lng.toFixed(6));
      setAccuracyMeters(null);
      onLocationChange({ lat: roundedLat, lng: roundedLng });
      setRecenterTarget([roundedLat, roundedLng]);
      resolveCoordinates(roundedLat, roundedLng, sourceLabel);
    },
    [onLocationChange, resolveCoordinates]
  );

  const handleSearch = async (e) => {
    if (e) e.preventDefault();
    const trimmed = query.trim();
    if (trimmed.length < 3) {
      setErrorMessage('Enter at least 3 characters to search for an address.');
      return;
    }
    setSearching(true);
    setErrorMessage('');
    setSuggestions([]);
    try {
      const results = await searchAddresses(trimmed);
      setSuggestions(results);
      if (results.length === 0) {
        setStatusMessage('No matching addresses found. Try adding a landmark or city name.');
      } else {
        setStatusMessage('');
      }
    } catch (err) {
      setErrorMessage(extractApiError(err));
    } finally {
      setSearching(false);
    }
  };

  const handleSelectSuggestion = (item) => {
    const lat = Number(item.latitude.toFixed(6));
    const lng = Number(item.longitude.toFixed(6));
    setSuggestions([]);
    setQuery(item.displayName);
    setAccuracyMeters(null);
    setErrorMessage('');
    onLocationChange({ lat, lng });
    onAddressResolved({
      addressLine: item.addressLine || '',
      city: item.city || '',
      postalCode: item.postalCode || '',
      displayName: item.displayName || '',
    });
    setRecenterTarget([lat, lng]);
    setStatusMessage('Selected from search. Drag the pin if needed, then click Confirm Delivery Location.');
  };

  const handleUseCurrentLocation = () => {
    if (!navigator.geolocation) {
      setErrorMessage('Your browser does not support location services. Search for your address instead.');
      return;
    }
    setLocating(true);
    setErrorMessage('');
    setStatusMessage('Requesting one-time location access to pin your delivery address...');

    navigator.geolocation.getCurrentPosition(
      (position) => {
        const lat = Number(position.coords.latitude.toFixed(6));
        const lng = Number(position.coords.longitude.toFixed(6));
        const accuracy = Number.isFinite(position.coords.accuracy) ? Math.round(position.coords.accuracy) : null;
        setLocating(false);
        setAccuracyMeters(accuracy);
        onLocationChange({ lat, lng });
        setRecenterTarget([lat, lng]);
        resolveCoordinates(lat, lng, 'Current location pinned');
      },
      (geoErr) => {
        setLocating(false);
        setStatusMessage('');
        if (geoErr.code === geoErr.PERMISSION_DENIED) {
          setErrorMessage('Location permission denied. Search for your address or click directly on the map.');
        } else if (geoErr.code === geoErr.TIMEOUT) {
          setErrorMessage('Location request timed out. Please try again or search for your address.');
        } else {
          setErrorMessage('Location is currently unavailable. Please search for your address or drop a pin on the map.');
        }
      },
      { enableHighAccuracy: true, timeout: 10000, maximumAge: 0 }
    );
  };

  const handleRecenter = () => {
    if (selectedLocation) {
      setRecenterTarget([selectedLocation.lat, selectedLocation.lng]);
    } else if (viewportCenter) {
      setRecenterTarget([viewportCenter.lat, viewportCenter.lng]);
    }
  };

  const markerEvents = useMemo(
    () => ({
      dragend() {
        const marker = markerRef.current;
        if (marker != null) {
          const { lat, lng } = marker.getLatLng();
          handlePinMove(lat, lng, 'Pin dragged');
        }
      },
    }),
    [handlePinMove]
  );

  return (
    <div className="map-picker">
      <div className="map-search-row">
        <input
          type="search"
          aria-label="Search delivery address"
          placeholder="Search street, area, or landmark in India..."
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              e.preventDefault();
              handleSearch();
            }
          }}
        />
        <button type="button" className="btn btn-secondary btn-sm" onClick={handleSearch} disabled={searching}>
          {searching ? 'Searching...' : 'Search'}
        </button>
      </div>

      {suggestions.length > 0 && (
        <ul className="map-suggestions" role="listbox" aria-label="Address suggestions">
          {suggestions.map((item, idx) => (
            <li key={`${item.latitude}-${item.longitude}-${idx}`}>
              <button type="button" onClick={() => handleSelectSuggestion(item)}>
                {item.displayName}
              </button>
            </li>
          ))}
        </ul>
      )}

      <div className="row mt-1 mb-1">
        <button
          type="button"
          className="btn btn-secondary btn-sm"
          onClick={handleUseCurrentLocation}
          disabled={locating}
        >
          {locating ? 'Locating...' : 'Use My Current Location'}
        </button>
        <button type="button" className="btn btn-secondary btn-sm" onClick={handleRecenter}>
          Recenter Map
        </button>
      </div>
      <p className="muted" style={{ fontSize: '0.8rem', margin: '0 0 0.6rem' }}>
        Location access is requested once only to pin your delivery address. We never track you continuously.
      </p>

      <div className="map-frame">
        <MapContainer center={initialCenter} zoom={initialZoom} scrollWheelZoom style={{ height: '100%', width: '100%' }}>
          <TileLayer url={MAP_CONFIG.tileUrl} attribution={MAP_CONFIG.tileAttribution} />
          <MapViewportSync center={recenterTarget} zoom={selectedLocation ? 16 : 13} />
          <MapClickHandler onSelect={(lat, lng) => handlePinMove(lat, lng, 'Pin placed')} />
          {selectedLocation && (
            <Marker
              draggable
              position={[selectedLocation.lat, selectedLocation.lng]}
              icon={deliveryIcon}
              eventHandlers={markerEvents}
              ref={markerRef}
            />
          )}
        </MapContainer>
      </div>

      {errorMessage && <div className="alert alert-err mt-1" role="alert">{errorMessage}</div>}
      {statusMessage && !errorMessage && <div className="alert alert-info mt-1" role="status">{statusMessage}</div>}

      <div className="row mt-1">
        <div>
          <span className={`badge ${confirmed ? 'badge-ok' : selectedLocation ? 'badge-warn' : ''}`}>
            {confirmed
              ? 'Delivery location confirmed'
              : selectedLocation
                ? 'Pin selected — please confirm'
                : 'No delivery pin selected'}
          </span>
          {accuracyMeters !== null && (
            <span className="muted" style={{ marginLeft: '0.5rem', fontSize: '0.82rem' }}>
              GPS accuracy ±{accuracyMeters} m
            </span>
          )}
          {resolving && (
            <span className="muted" style={{ marginLeft: '0.5rem', fontSize: '0.82rem' }}>
              Resolving address...
            </span>
          )}
        </div>
        <button
          type="button"
          className="btn btn-sm"
          disabled={!selectedLocation || resolving}
          onClick={onConfirm}
        >
          {confirmed ? 'Location Confirmed' : 'Confirm Delivery Location'}
        </button>
      </div>
    </div>
  );
}
