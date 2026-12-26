import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../api/client';

const EMPTY_FORM = {
  name: '',
  description: '',
  price: '',
  currency: 'INR',
  available: true,
};

export default function MenuManager({ restaurantId, restaurantName }) {
  const [items, setItems] = useState([]);
  const [form, setForm] = useState(EMPTY_FORM);
  const [editingId, setEditingId] = useState(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const loadMenu = useCallback(async () => {
    if (!restaurantId) return;
    setLoading(true);
    setError('');
    try {
      const { data } = await api.get(`/api/restaurants/${restaurantId}/menu/manage`);
      setItems(data);
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setLoading(false);
    }
  }, [restaurantId]);

  useEffect(() => {
    loadMenu();
  }, [loadMenu]);

  const startEdit = (item) => {
    setEditingId(item.id);
    setForm({
      name: item.name || '',
      description: item.description || '',
      price: String(item.price ?? ''),
      currency: item.currency || 'INR',
      available: Boolean(item.available),
    });
    setNotice('');
    setError('');
  };

  const resetForm = () => {
    setEditingId(null);
    setForm(EMPTY_FORM);
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setSaving(true);
    setError('');
    setNotice('');
    const payload = {
      name: form.name.trim(),
      description: form.description.trim() || null,
      price: Number(form.price),
      currency: form.currency.trim().toUpperCase(),
      available: form.available,
    };
    try {
      if (editingId) {
        await api.put(`/api/restaurants/${restaurantId}/menu/${editingId}`, payload);
        setNotice('Menu item updated.');
      } else {
        await api.post(`/api/restaurants/${restaurantId}/menu`, payload);
        setNotice('Menu item added.');
      }
      resetForm();
      await loadMenu();
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setSaving(false);
    }
  };

  const toggleAvailability = async (item) => {
    setError('');
    setNotice('');
    try {
      await api.patch(`/api/restaurants/${restaurantId}/menu/${item.id}/availability`, {
        available: !item.available,
      });
      await loadMenu();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  const handleDelete = async (item) => {
    setError('');
    setNotice('');
    try {
      await api.delete(`/api/restaurants/${restaurantId}/menu/${item.id}`);
      if (editingId === item.id) resetForm();
      setNotice('Menu item deleted.');
      await loadMenu();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  return (
    <div className="card mt-2">
      <div className="row mb-2">
        <div>
          <h2 style={{ margin: 0 }}>Menu — {restaurantName || 'Restaurant'}</h2>
          <p className="muted" style={{ margin: '0.2rem 0 0' }}>
            Only available items appear on the public customer page.
          </p>
        </div>
        <button type="button" className="btn btn-secondary btn-sm" onClick={loadMenu}>
          Refresh Menu
        </button>
      </div>

      {error && <div className="alert alert-err" role="alert">{error}</div>}
      {notice && <div className="alert alert-ok" role="status">{notice}</div>}

      <form onSubmit={handleSubmit} className="card mb-2">
        <h3 style={{ marginTop: 0 }}>{editingId ? 'Edit Menu Item' : 'Add Menu Item'}</h3>
        <div className="grid">
          <div className="field">
            <label htmlFor="menu-name">Item Name</label>
            <input
              id="menu-name"
              required
              maxLength={200}
              value={form.name}
              onChange={(e) => setForm({ ...form, name: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="menu-price">Price</label>
            <input
              id="menu-price"
              type="number"
              min="0"
              step="0.01"
              required
              value={form.price}
              onChange={(e) => setForm({ ...form, price: e.target.value })}
            />
          </div>
          <div className="field">
            <label htmlFor="menu-currency">Currency</label>
            <input
              id="menu-currency"
              required
              maxLength={3}
              pattern="[A-Za-z]{3}"
              value={form.currency}
              onChange={(e) => setForm({ ...form, currency: e.target.value.toUpperCase() })}
            />
          </div>
        </div>
        <div className="field">
          <label htmlFor="menu-description">Description</label>
          <input
            id="menu-description"
            maxLength={2000}
            value={form.description}
            onChange={(e) => setForm({ ...form, description: e.target.value })}
          />
        </div>
        <div className="row">
          <label style={{ display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
            <input
              type="checkbox"
              checked={form.available}
              onChange={(e) => setForm({ ...form, available: e.target.checked })}
            />
            Available for customers
          </label>
          <div style={{ display: 'flex', gap: '0.5rem' }}>
            {editingId && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={resetForm}>
                Cancel
              </button>
            )}
            <button type="submit" className="btn btn-sm" disabled={saving}>
              {saving ? 'Saving...' : editingId ? 'Save Item' : 'Add Item'}
            </button>
          </div>
        </div>
      </form>

      {loading && <div className="muted">Loading menu items...</div>}
      {!loading && items.length === 0 && (
        <div className="empty">No menu items yet for this restaurant.</div>
      )}

      {!loading && items.length > 0 && (
        <div className="grid">
          {items.map((item) => (
            <article key={item.id} className="card">
              <div className="row">
                <strong>{item.name}</strong>
                <span className={`badge ${item.available ? 'badge-ok' : 'badge-warn'}`}>
                  {item.available ? 'Available' : 'Unavailable'}
                </span>
              </div>
              <p className="muted mt-1">{item.description || 'No description'}</p>
              <div className="row mt-1">
                <strong>
                  {item.currency} {Number(item.price).toFixed(2)}
                </strong>
              </div>
              <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap', marginTop: '0.75rem' }}>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => startEdit(item)}>
                  Edit
                </button>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => toggleAvailability(item)}>
                  {item.available ? 'Mark Unavailable' : 'Mark Available'}
                </button>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => handleDelete(item)}>
                  Delete
                </button>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  );
}
