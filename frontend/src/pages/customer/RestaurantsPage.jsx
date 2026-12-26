import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';

export default function RestaurantsPage() {
  const [restaurants, setRestaurants] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    api
      .get('/api/restaurants')
      .then(({ data }) => active && setRestaurants(data))
      .catch((err) => active && setError(extractApiError(err)))
      .finally(() => active && setLoading(false));
    return () => {
      active = false;
    };
  }, []);

  return (
    <div className="container">
      <div className="row mb-2">
        <div>
          <h1 style={{ margin: 0 }}>Restaurants</h1>
          <p className="muted">Live active restaurants loaded from PostgreSQL.</p>
        </div>
      </div>

      {loading && <div className="card">Loading restaurants...</div>}
      {error && <div className="alert alert-err" role="alert">{error}</div>}
      {!loading && !error && restaurants.length === 0 && (
        <div className="card empty">No active restaurants are currently registered in the database.</div>
      )}

      <div className="grid">
        {restaurants.map((r) => (
          <article key={r.id} className="card">
            <div className="row">
              <h3 style={{ margin: 0 }}>{r.name}</h3>
              <span className={`badge ${r.acceptingOrders ? 'badge-ok' : 'badge-warn'}`}>
                {r.acceptingOrders ? 'Open' : 'Paused'}
              </span>
            </div>
            <p className="muted mt-1">{r.description || `${r.addressLine}, ${r.city}`}</p>
            <div className="row mt-2">
              <span className="muted">Prep ~{r.prepTimeMinutes} min</span>
              <Link className="btn btn-sm" to={`/restaurants/${r.id}`}>
                View Menu
              </Link>
            </div>
          </article>
        ))}
      </div>
    </div>
  );
}
