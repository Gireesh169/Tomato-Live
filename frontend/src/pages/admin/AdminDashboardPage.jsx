import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';
import MenuManager from '../../components/MenuManager';
import AdminRidersPanel from './AdminRidersPanel';
import AdminOrdersPanel from './AdminOrdersPanel';

const STATUS_OPTIONS = ['PENDING_APPROVAL', 'ACTIVE', 'PAUSED', 'SUSPENDED', 'CLOSED'];

const EMPTY_RESTAURANT_FORM = {
  name: '',
  slug: '',
  description: '',
  phone: '',
  email: '',
  addressLine: '',
  city: '',
  postalCode: '',
  countryCode: 'IN',
  latitude: '',
  longitude: '',
  timezone: 'Asia/Kolkata',
  prepTimeMinutes: '20',
  status: 'ACTIVE',
  acceptingOrders: true,
};

export default function AdminDashboardPage() {
  const [tab, setTab] = useState('restaurants');
  const [metrics, setMetrics] = useState(null);
  const [metricsError, setMetricsError] = useState('');

  const [restaurants, setRestaurants] = useState([]);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [loadingRestaurants, setLoadingRestaurants] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const [form, setForm] = useState(EMPTY_RESTAURANT_FORM);
  const [editingId, setEditingId] = useState(null);
  const [showForm, setShowForm] = useState(false);
  const [saving, setSaving] = useState(false);
  const [selectedRestaurant, setSelectedRestaurant] = useState(null);

  const loadMetrics = useCallback(async () => {
    setMetricsError('');
    try {
      const { data } = await api.get('/api/evaluation/metrics');
      setMetrics(data);
    } catch (err) {
      setMetricsError(extractApiError(err));
    }
  }, []);

  const loadRestaurants = useCallback(async () => {
    setLoadingRestaurants(true);
    setError('');
    try {
      const params = {};
      if (search.trim()) params.q = search.trim();
      if (statusFilter) params.status = statusFilter;
      const { data } = await api.get('/api/admin/restaurants', { params });
      setRestaurants(data);
      setSelectedRestaurant((prev) => (prev ? data.find((r) => r.id === prev.id) || prev : null));
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setLoadingRestaurants(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    loadMetrics();
  }, [loadMetrics]);

  useEffect(() => {
    loadRestaurants();
  }, [loadRestaurants]);

  const openCreateForm = () => {
    setEditingId(null);
    setForm(EMPTY_RESTAURANT_FORM);
    setShowForm(true);
    setNotice('');
    setError('');
  };

  const openEditForm = (r) => {
    setEditingId(r.id);
    setForm({
      name: r.name || '',
      slug: r.slug || '',
      description: r.description || '',
      phone: r.phone || '',
      email: r.email || '',
      addressLine: r.addressLine || '',
      city: r.city || '',
      postalCode: r.postalCode || '',
      countryCode: r.countryCode || 'IN',
      latitude: String(r.latitude ?? ''),
      longitude: String(r.longitude ?? ''),
      timezone: r.timezone || 'Asia/Kolkata',
      prepTimeMinutes: String(r.prepTimeMinutes ?? '20'),
      status: r.status || 'ACTIVE',
      acceptingOrders: Boolean(r.acceptingOrders),
    });
    setShowForm(true);
    setNotice('');
    setError('');
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setSaving(true);
    setError('');
    setNotice('');
    const payload = {
      name: form.name.trim(),
      slug: form.slug.trim() || null,
      description: form.description.trim() || null,
      phone: form.phone.trim() || null,
      email: form.email.trim() || null,
      addressLine: form.addressLine.trim(),
      city: form.city.trim(),
      postalCode: form.postalCode.trim(),
      countryCode: form.countryCode.trim().toUpperCase(),
      latitude: Number(form.latitude),
      longitude: Number(form.longitude),
      timezone: form.timezone.trim() || 'Asia/Kolkata',
      prepTimeMinutes: Number(form.prepTimeMinutes),
      status: form.status,
      acceptingOrders: form.acceptingOrders,
    };
    try {
      if (editingId) {
        await api.put(`/api/admin/restaurants/${editingId}`, payload);
        setNotice('Restaurant updated.');
      } else {
        const { data } = await api.post('/api/admin/restaurants', payload);
        setNotice(`Restaurant "${data.name}" created.`);
        setSelectedRestaurant(data);
      }
      setShowForm(false);
      setEditingId(null);
      setForm(EMPTY_RESTAURANT_FORM);
      await loadRestaurants();
    } catch (err) {
      setError(extractApiError(err));
    } finally {
      setSaving(false);
    }
  };

  const toggleActive = async (r) => {
    setError('');
    setNotice('');
    const nextStatus = r.status === 'ACTIVE' ? 'PAUSED' : 'ACTIVE';
    try {
      await api.patch(`/api/admin/restaurants/${r.id}/status`, {
        status: nextStatus,
        acceptingOrders: nextStatus === 'ACTIVE',
      });
      setNotice(`Restaurant "${r.name}" set to ${nextStatus}.`);
      await loadRestaurants();
    } catch (err) {
      setError(extractApiError(err));
    }
  };

  return (
    <div className="container">
      <div className="row mb-2">
        <div>
          <h1 style={{ margin: 0 }}>Admin Operations Dashboard</h1>
          <p className="muted" style={{ margin: '0.25rem 0 0' }}>
            Manage restaurants, menus, and inspect live PostgreSQL invariant metrics.
          </p>
        </div>
        <div style={{ display: 'flex', gap: '0.5rem' }}>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'orders' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('orders')}
          >
            Orders
          </button>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'restaurants' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('restaurants')}
          >
            Restaurants & Menus
          </button>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'riders' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('riders')}
          >
            Riders
          </button>
          <button
            type="button"
            className={`btn btn-sm ${tab === 'metrics' ? '' : 'btn-secondary'}`}
            onClick={() => setTab('metrics')}
          >
            Platform Metrics
          </button>
        </div>
      </div>

      {tab === 'orders' && <AdminOrdersPanel />}

      {tab === 'riders' && <AdminRidersPanel />}

      {tab === 'metrics' && (
        <>
          {metricsError && <div className="alert alert-err" role="alert">{metricsError}</div>}
          {!metrics && !metricsError && <div className="card">Loading platform metrics...</div>}
          {metrics && (
            <div className="grid">
              {Object.entries(metrics).map(([key, value]) => (
                <div key={key} className="card">
                  <div className="muted">{key}</div>
                  <div style={{ fontSize: '1.6rem', fontWeight: 800, marginTop: '0.25rem' }}>{String(value)}</div>
                </div>
              ))}
            </div>
          )}
        </>
      )}

      {tab === 'restaurants' && (
        <>
          {error && <div className="alert alert-err" role="alert">{error}</div>}
          {notice && <div className="alert alert-ok" role="status">{notice}</div>}

          <div className="card mb-2 row" style={{ gap: '0.75rem', flexWrap: 'wrap' }}>
            <div style={{ display: 'flex', gap: '0.5rem', flex: 1, minWidth: '240px' }}>
              <input
                type="search"
                placeholder="Search by name, city, slug, or email..."
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                aria-label="Search restaurants"
                style={{ flex: 1 }}
              />
              <select
                value={statusFilter}
                onChange={(e) => setStatusFilter(e.target.value)}
                aria-label="Filter by status"
              >
                <option value="">All statuses</option>
                {STATUS_OPTIONS.map((s) => (
                  <option key={s} value={s}>{s}</option>
                ))}
              </select>
            </div>
            <div style={{ display: 'flex', gap: '0.5rem' }}>
              <button type="button" className="btn btn-secondary btn-sm" onClick={loadRestaurants}>
                Refresh
              </button>
              <button type="button" className="btn btn-sm" onClick={openCreateForm}>
                + Add Restaurant
              </button>
            </div>
          </div>

          {showForm && (
            <form onSubmit={handleSubmit} className="card mb-2">
              <div className="row mb-2">
                <h2 style={{ margin: 0 }}>{editingId ? 'Edit Restaurant' : 'Add Restaurant'}</h2>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => { setShowForm(false); setEditingId(null); }}
                >
                  Close
                </button>
              </div>
              <div className="grid">
                <div className="field">
                  <label htmlFor="rest-name">Name *</label>
                  <input id="rest-name" required maxLength={200} value={form.name}
                    onChange={(e) => setForm({ ...form, name: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-slug">Slug (optional)</label>
                  <input id="rest-slug" maxLength={120} value={form.slug}
                    onChange={(e) => setForm({ ...form, slug: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-email">Email</label>
                  <input id="rest-email" type="email" maxLength={255} value={form.email}
                    onChange={(e) => setForm({ ...form, email: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-phone">Phone</label>
                  <input id="rest-phone" maxLength={32} value={form.phone}
                    onChange={(e) => setForm({ ...form, phone: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-address">Address *</label>
                  <input id="rest-address" required maxLength={255} value={form.addressLine}
                    onChange={(e) => setForm({ ...form, addressLine: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-city">City *</label>
                  <input id="rest-city" required maxLength={100} value={form.city}
                    onChange={(e) => setForm({ ...form, city: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-postal">Postal Code *</label>
                  <input id="rest-postal" required maxLength={32} value={form.postalCode}
                    onChange={(e) => setForm({ ...form, postalCode: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-country">Country Code (2-letter) *</label>
                  <input id="rest-country" required maxLength={2} pattern="[A-Za-z]{2}" value={form.countryCode}
                    onChange={(e) => setForm({ ...form, countryCode: e.target.value.toUpperCase() })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-lat">Latitude *</label>
                  <input id="rest-lat" type="number" step="any" min="-90" max="90" required value={form.latitude}
                    onChange={(e) => setForm({ ...form, latitude: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-lng">Longitude *</label>
                  <input id="rest-lng" type="number" step="any" min="-180" max="180" required value={form.longitude}
                    onChange={(e) => setForm({ ...form, longitude: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-prep">Prep Time (min) *</label>
                  <input id="rest-prep" type="number" min="1" max="240" required value={form.prepTimeMinutes}
                    onChange={(e) => setForm({ ...form, prepTimeMinutes: e.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="rest-status">Status *</label>
                  <select id="rest-status" value={form.status}
                    onChange={(e) => setForm({ ...form, status: e.target.value })}>
                    {STATUS_OPTIONS.map((s) => (
                      <option key={s} value={s}>{s}</option>
                    ))}
                  </select>
                </div>
              </div>
              <div className="field">
                <label htmlFor="rest-desc">Description</label>
                <input id="rest-desc" maxLength={2000} value={form.description}
                  onChange={(e) => setForm({ ...form, description: e.target.value })} />
              </div>
              <div className="row">
                <label style={{ display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
                  <input
                    type="checkbox"
                    checked={form.acceptingOrders}
                    onChange={(e) => setForm({ ...form, acceptingOrders: e.target.checked })}
                  />
                  Accepting orders
                </label>
                <button type="submit" className="btn btn-sm" disabled={saving}>
                  {saving ? 'Saving...' : editingId ? 'Save Changes' : 'Create Restaurant'}
                </button>
              </div>
            </form>
          )}

          {loadingRestaurants && <div className="card">Loading restaurants...</div>}
          {!loadingRestaurants && restaurants.length === 0 && (
            <div className="card empty">No restaurants match the current filter. Click "+ Add Restaurant" to create one.</div>
          )}

          {!loadingRestaurants && restaurants.length > 0 && (
            <div className="grid">
              {restaurants.map((r) => (
                <article key={r.id} className="card">
                  <div className="row">
                    <h3 style={{ margin: 0 }}>{r.name}</h3>
                    <span className={`badge ${r.status === 'ACTIVE' ? 'badge-ok' : 'badge-warn'}`}>
                      {r.status}
                    </span>
                  </div>
                  <p className="muted mt-1">{r.description || `${r.addressLine}, ${r.city} ${r.postalCode}`}</p>
                  <p className="muted" style={{ fontSize: '0.85rem', margin: '0.25rem 0' }}>
                    {r.city} · ({r.latitude}, {r.longitude}) · Prep ~{r.prepTimeMinutes}m
                    {r.phone ? ` · ${r.phone}` : ''}
                    {r.email ? ` · ${r.email}` : ''}
                  </p>
                  <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap', marginTop: '0.75rem' }}>
                    <button type="button" className="btn btn-sm" onClick={() => setSelectedRestaurant(r)}>
                      Manage Menu
                    </button>
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => openEditForm(r)}>
                      Edit
                    </button>
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => toggleActive(r)}>
                      {r.status === 'ACTIVE' ? 'Deactivate' : 'Activate'}
                    </button>
                  </div>
                </article>
              ))}
            </div>
          )}

          {selectedRestaurant && (
            <MenuManager
              restaurantId={selectedRestaurant.id}
              restaurantName={selectedRestaurant.name}
            />
          )}
        </>
      )}
    </div>
  );
}
