import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useCart } from '../context/CartContext';

export default function Navbar() {
  const { user, logout } = useAuth();
  const { count } = useCart();
  const navigate = useNavigate();

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  return (
    <header className="nav">
      <div className="nav-inner">
        <Link className="brand" to="/">
          Tomato Live
        </Link>
        <nav className="nav-links" aria-label="Main navigation">
          {!user && (
            <>
              <Link className="nav-link" to="/restaurants">Restaurants</Link>
              <Link className="nav-link" to="/login">Login</Link>
              <Link className="btn btn-sm" to="/register">Register</Link>
            </>
          )}
          {user?.role === 'CUSTOMER' && (
            <>
              <Link className="nav-link" to="/restaurants">Restaurants</Link>
              <Link className="nav-link" to="/cart">Cart {count > 0 ? `(${count})` : ''}</Link>
              <Link className="nav-link" to="/orders">My Orders</Link>
              <Link className="nav-link" to="/notifications">Notifications</Link>
            </>
          )}
          {user?.role === 'RESTAURANT' && (
            <Link className="nav-link" to="/restaurant">Restaurant Dashboard</Link>
          )}
          {user?.role === 'RIDER' && (
            <Link className="nav-link" to="/rider">Rider Dashboard</Link>
          )}
          {user?.role === 'ADMIN' && (
            <>
              <Link className="nav-link" to="/admin">Admin Dashboard</Link>
              <Link className="nav-link" to="/restaurants">Restaurants</Link>
            </>
          )}
          {user && (
            <>
              <span className="badge badge-brand">{user.role}</span>
              <button type="button" className="btn btn-secondary btn-sm" onClick={handleLogout}>
                Logout
              </button>
            </>
          )}
        </nav>
      </div>
    </header>
  );
}
