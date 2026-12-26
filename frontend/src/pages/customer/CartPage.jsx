import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import { useCart } from '../../context/CartContext';

export default function CartPage() {
  const { restaurant, items, subtotal, updateQuantity, clearCart } = useCart();
  const navigate = useNavigate();
  const [address, setAddress] = useState('');
  const [city, setCity] = useState('');
  const [postalCode, setPostalCode] = useState('');
  const [lat, setLat] = useState('');
  const [lng, setLng] = useState('');
  const [notes, setNotes] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  if (!restaurant || items.length === 0) {
    return (
      <div className="container">
        <div className="card empty">
          Your cart is empty. <Link to="/restaurants">Browse restaurants</Link>
        </div>
      </div>
    );
  }

  const handleCheckout = async (e) => {
    e.preventDefault();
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
          deliveryLatitude: Number(lat),
          deliveryLongitude: Number(lng),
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
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => updateQuantity(item.id, item.quantity - 1)}>
                  -
                </button>
                <span>{item.quantity}</span>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => updateQuantity(item.id, item.quantity + 1)}>
                  +
                </button>
              </div>
            </div>
          ))}
          <hr style={{ border: 0, borderTop: '1px solid var(--border)', margin: '0.75rem 0' }} />
          <div className="row">
            <strong>Estimated Subtotal</strong>
            <strong>{items[0].currency} {subtotal.toFixed(2)}</strong>
          </div>
          <p className="muted mt-1">Final total (tax &amp; delivery fee) is calculated strictly by the backend.</p>
        </div>

        <div className="card">
          <h3>Delivery Details</h3>
          {error && <div className="alert alert-err" role="alert">{error}</div>}
          <form onSubmit={handleCheckout}>
            <div className="field">
              <label htmlFor="addr">Address line</label>
              <input id="addr" required value={address} onChange={(e) => setAddress(e.target.value)} />
            </div>
            <div className="grid-2">
              <div className="field">
                <label htmlFor="city">City</label>
                <input id="city" required value={city} onChange={(e) => setCity(e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="zip">Postal code</label>
                <input id="zip" required value={postalCode} onChange={(e) => setPostalCode(e.target.value)} />
              </div>
            </div>
            <div className="grid-2">
              <div className="field">
                <label htmlFor="lat">Delivery latitude</label>
                <input id="lat" type="number" step="any" min="-90" max="90" required value={lat} onChange={(e) => setLat(e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="lng">Delivery longitude</label>
                <input id="lng" type="number" step="any" min="-180" max="180" required value={lng} onChange={(e) => setLng(e.target.value)} />
              </div>
            </div>
            <div className="field">
              <label htmlFor="notes">Notes (optional)</label>
              <textarea id="notes" rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} />
            </div>
            <button type="submit" className="btn" disabled={submitting} style={{ width: '100%' }}>
              {submitting ? 'Placing order...' : 'Place Order'}
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
