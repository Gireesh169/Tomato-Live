import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api, extractApiError } from '../../api/client';
import { useCart } from '../../context/CartContext';

export default function RestaurantDetailPage() {
  const { id } = useParams();
  const { addItem, count } = useCart();
  const [restaurant, setRestaurant] = useState(null);
  const [menu, setMenu] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    Promise.all([api.get(`/api/restaurants/${id}`), api.get(`/api/restaurants/${id}/menu`)])
      .then(([restRes, menuRes]) => {
        if (!active) return;
        setRestaurant(restRes.data);
        setMenu(menuRes.data);
      })
      .catch((err) => active && setError(extractApiError(err)))
      .finally(() => active && setLoading(false));
    return () => {
      active = false;
    };
  }, [id]);

  if (loading) return <div className="container"><div className="card">Loading menu...</div></div>;
  if (error) return <div className="container"><div className="alert alert-err">{error}</div></div>;
  if (!restaurant) return null;

  return (
    <div className="container">
      <div className="card mb-2 row">
        <div>
          <h1 style={{ margin: 0 }}>{restaurant.name}</h1>
          <p className="muted" style={{ margin: '0.25rem 0 0' }}>
            {restaurant.addressLine}, {restaurant.city} {restaurant.postalCode}
          </p>
        </div>
        {count > 0 && (
          <Link className="btn" to="/cart">
            View Cart ({count})
          </Link>
        )}
      </div>

      {menu.length === 0 ? (
        <div className="card empty">No available menu items for this restaurant yet.</div>
      ) : (
        <div className="grid">
          {menu.map((item) => (
            <article key={item.id} className="card">
              <h3 style={{ margin: '0 0 0.25rem' }}>{item.name}</h3>
              <p className="muted">{item.description || 'Freshly prepared'}</p>
              <div className="row mt-2">
                <strong>
                  {item.currency} {Number(item.price).toFixed(2)}
                </strong>
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={!restaurant.acceptingOrders}
                  onClick={() => addItem(restaurant, item)}
                >
                  Add to Cart
                </button>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  );
}
