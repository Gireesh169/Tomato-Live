import { createContext, useContext, useMemo, useState } from 'react';

const CartContext = createContext(null);

export function computeCartTotals(items) {
  const subtotal = items.reduce((sum, item) => sum + Number(item.price) * item.quantity, 0);
  const count = items.reduce((sum, item) => sum + item.quantity, 0);
  return { subtotal: Math.round(subtotal * 100) / 100, count };
}

export function CartProvider({ children }) {
  const [restaurant, setRestaurant] = useState(null);
  const [items, setItems] = useState([]);

  const addItem = (targetRestaurant, menuItem) => {
    if (restaurant && restaurant.id !== targetRestaurant.id) {
      setRestaurant(targetRestaurant);
      setItems([{ ...menuItem, quantity: 1 }]);
      return;
    }
    setRestaurant(targetRestaurant);
    setItems((prev) => {
      const existing = prev.find((i) => i.id === menuItem.id);
      if (existing) {
        return prev.map((i) => (i.id === menuItem.id ? { ...i, quantity: i.quantity + 1 } : i));
      }
      return [...prev, { ...menuItem, quantity: 1 }];
    });
  };

  const updateQuantity = (menuItemId, quantity) => {
    if (quantity <= 0) {
      setItems((prev) => {
        const next = prev.filter((i) => i.id !== menuItemId);
        if (next.length === 0) setRestaurant(null);
        return next;
      });
      return;
    }
    setItems((prev) => prev.map((i) => (i.id === menuItemId ? { ...i, quantity } : i)));
  };

  const clearCart = () => {
    setRestaurant(null);
    setItems([]);
  };

  const totals = useMemo(() => computeCartTotals(items), [items]);

  return (
    <CartContext.Provider value={{ restaurant, items, ...totals, addItem, updateQuantity, clearCart }}>
      {children}
    </CartContext.Provider>
  );
}

export function useCart() {
  const ctx = useContext(CartContext);
  if (!ctx) throw new Error('useCart must be used inside CartProvider');
  return ctx;
}
