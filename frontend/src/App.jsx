import { Navigate, Route, Routes } from 'react-router-dom';
import Navbar from './components/Navbar';
import ProtectedRoute from './components/ProtectedRoute';
import { AuthProvider } from './context/AuthContext';
import { CartProvider } from './context/CartContext';
import AdminDashboardPage from './pages/admin/AdminDashboardPage';
import LoginPage from './pages/auth/LoginPage';
import RegisterPage from './pages/auth/RegisterPage';
import CartPage from './pages/customer/CartPage';
import NotificationsPage from './pages/customer/NotificationsPage';
import OrderTrackingPage from './pages/customer/OrderTrackingPage';
import OrdersPage from './pages/customer/OrdersPage';
import RestaurantDetailPage from './pages/customer/RestaurantDetailPage';
import RestaurantsPage from './pages/customer/RestaurantsPage';
import RestaurantDashboardPage from './pages/restaurant/RestaurantDashboardPage';
import RiderDashboardPage from './pages/rider/RiderDashboardPage';

export default function App() {
  return (
    <AuthProvider>
      <CartProvider>
        <Navbar />
        <Routes>
          <Route path="/" element={<Navigate to="/restaurants" replace />} />
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/restaurants" element={<RestaurantsPage />} />
          <Route path="/restaurants/:id" element={<RestaurantDetailPage />} />

          <Route
            path="/cart"
            element={
              <ProtectedRoute roles={['CUSTOMER', 'ADMIN']}>
                <CartPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/orders"
            element={
              <ProtectedRoute roles={['CUSTOMER', 'ADMIN']}>
                <OrdersPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/orders/:id"
            element={
              <ProtectedRoute roles={['CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN']}>
                <OrderTrackingPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/notifications"
            element={
              <ProtectedRoute roles={['CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN']}>
                <NotificationsPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/restaurant"
            element={
              <ProtectedRoute roles={['RESTAURANT', 'ADMIN']}>
                <RestaurantDashboardPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/rider"
            element={
              <ProtectedRoute roles={['RIDER', 'ADMIN']}>
                <RiderDashboardPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/admin"
            element={
              <ProtectedRoute roles={['ADMIN']}>
                <AdminDashboardPage />
              </ProtectedRoute>
            }
          />
        </Routes>
      </CartProvider>
    </AuthProvider>
  );
}
