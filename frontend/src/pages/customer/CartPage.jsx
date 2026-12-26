import { useCallback, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import DeliveryMapPicker from '../../components/DeliveryMapPicker';
import { useCart } from '../../context/CartContext';

export default function CartPage() {
  const { restaurant, items, subtotal, updateQuantity, clearCart } = useCart();
  const navigate = useNavigate();

  const [selectedLocation, setSelectedLocation] = useState(null);
  const [locationConfirmed, setLocationConfirmed] = useState(false);
  const [address, setAddress] = useState('');
  const [city, setCity] = useState('');
  const [postalCode, setPostalCode] = useState('');
  const [notes, setNotes] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const handleLocationChange = useCallback((coords) => {
    setSelectedLocation(coords);
    setLocationConfirmed(false);
    setError('');
  }, []);

  const handleAddressResolved = useCallback(({ addressLine, city: resolvedCity, postalCode: resolvedPostal }) => {
    if (addressLine) setAddress(addressLine);
    if (resolvedCity) setCity(resolvedCity);
    if (resolvedPostal) setPostalCode(resolvedPostal);
  }, []);

  const handleConfirmLocation = () => {
    if (!selectedLocation) {
      setError('Please search for an address, use your current location, or drop a pin on the map.');
      return;
    }
    setLocationConfirmed(true);
    setError('');
  };

  if (!restaurant || items.length === 0) {
    return (
      <div className="container">
        <div className="card empty">
          Your cart is empty. <Link to="/restaurants">Browse restaurants</Link>
        </div>
      </div>
    );
  }

  const canPlaceOrder =
    locationConfirmed &&
    selectedLocation !== null &&
    address.trim().length > 0 &&
    city.trim().length > 0 &&
    postalCode.trim().length > 0 &&
    !submitting;

  const viewportCenter =
    Number.isFinite(restaurant.latitude) && Number.isFinite(restaurant.longitude)
      ? { lat: restaurant.latitude, lng: restaurant.longitude }
      : null;

  const handleCheckout = async (e) => {
    e.preventDefault();
    if (!locationConfirmed || !selectedLocation) {
      setError('Please select and confirm your delivery location on the map before placing your order.');
      return;
    }
    setError('');
    setSubmitting(true);
    try {
      const idempotencyKey = `ui-${crypto.randomUUID()}`;
      const { data } = await api.post(
        '/api/orders',
        {
          restaurantId: restaurant.id,
          items: items.map((i) => ({ menuItemId: i.id, quantity: i.quantity })),
          deliveryAddressLine: address.trim(),
          deliveryCity: city.trim(),
          deliveryPostalCode: postalCode.trim(),
          deliveryLatitude: selectedLocation.lat,
          deliveryLongitude: selectedLocation.lng,
          customerNotes: notes.trim() || null,
        },
        { headers: { 'Idempotency-Key': idempotencyKey } }
      );
      clearCart();
      navigate(`/orders/${data.id}`);
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="container">
      <h1>Checkout — {restaurant.name}</h1>
      <div className="grid-2">
        <div className="card">
          <h3>Items</h3>
          {items.map((item) => (
            <div key={item.id} className="row mb-1">
              <div>
                <strong>{item.name}</strong>
                <div className="muted">
                  {item.currency} {Number(item.price).toFixed(2)} each
                </div>
              </div>
              <div className="row">
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => updateQuantity(item.id, item.quantity - 1)}
                >
                  -
                </button>
                <span>{item.quantity}</span>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => updateQuantity(item.id, item.quantity + 1)}
                >
                  +
                </button>
              </div>
            </div>
          ))}
          <hr style={{ border: 0, borderTop: '1px solid var(--border)', margin: '0.75rem 0' }} />
          <div className="row">
            <strong>Estimated Subtotal</strong>
            <strong>
              {items[0].currency} {subtotal.toFixed(2)}
            </strong>
          </div>
          <p className="muted mt-1">Final total (tax &amp; delivery fee) is calculated strictly by the backend.</p>
        </div>

        <div className="card">
          <h3>Delivery Location</h3>
          <p className="muted" style={{ marginTop: 0 }}>
            Search your address, use current location, or drag the pin to your exact doorstep.
          </p>

          <DeliveryMapPicker
            viewportCenter={viewportCenter}
            selectedLocation={selectedLocation}
            confirmed={locationConfirmed}
            onLocationChange={handleLocationChange}
            onConfirm={handleConfirmLocation}
            onAddressResolved={handleAddressResolved}
          />

          <hr style={{ border: 0, borderTop: '1px solid var(--border)', margin: '1rem 0' }} />

          {error && (
            <div className="alert alert-err" role="alert">
              {error}
            </div>
          )}

          <form onSubmit={handleCheckout}>
            <div className="field">
              <label htmlFor="addr">Address line (flat / house / street)</label>
              <input
                id="addr"
                required
                maxLength={255}
                value={address}
                onChange={(e) => setAddress(e.target.value)}
              />
            </div>
            <div className="grid-2">
              <div className="field">
                <label htmlFor="city">City</label>
                <input
                  id="city"
                  required
                  maxLength={100}
                  value={city}
                  onChange={(e) => setCity(e.target.value)}
                />
              </div>
              <div className="field">
                <label htmlFor="zip">Postal code</label>
                <input
                  id="zip"
                  required
                  maxLength={32}
                  value={postalCode}
                  onChange={(e) => setPostalCode(e.target.value)}
                />
              </div>
            </div>
            <div className="field">
              <label htmlFor="notes">Delivery instructions (optional)</label>
              <textarea
                id="notes"
                rows={2}
                maxLength={500}
                placeholder="e.g., Ring bell, leave with security, landmark..."
                value={notes}
                onChange={(e) => setNotes(e.target.value)}
              />
            </div>
            <button type="submit" className="btn" disabled={!canPlaceOrder} style={{ width: '100%' }}>
              {submitting
                ? 'Placing order...'
                : locationConfirmed
                  ? 'Place Order'
                  : 'Confirm location above to place order'}
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
