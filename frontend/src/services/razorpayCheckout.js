const RAZORPAY_SCRIPT_SRC = 'https://checkout.razorpay.com/v1/checkout.js';

let scriptPromise = null;

export function loadRazorpayScript() {
  if (typeof window !== 'undefined' && window.Razorpay) {
    return Promise.resolve(true);
  }
  if (scriptPromise) {
    return scriptPromise;
  }
  scriptPromise = new Promise((resolve) => {
    const script = document.createElement('script');
    script.src = RAZORPAY_SCRIPT_SRC;
    script.async = true;
    script.onload = () => resolve(true);
    script.onerror = () => {
      scriptPromise = null;
      resolve(false);
    };
    document.body.appendChild(script);
  });
  return scriptPromise;
}

/**
 * Opens official Razorpay Checkout using ONLY public metadata returned by the backend.
 * Never handles or stores key secrets, card numbers, or CVVs.
 */
export async function openRazorpayCheckout({
  keyId,
  orderId,
  amountSubunits,
  currency,
  orderNumber,
  prefill,
  onSuccess,
  onDismiss,
  onFailure,
}) {
  const loaded = await loadRazorpayScript();
  if (!loaded || !window.Razorpay) {
    throw new Error('Unable to load Razorpay Checkout script. Check your internet connection.');
  }

  const options = {
    key: keyId,
    amount: amountSubunits,
    currency: currency || 'INR',
    name: 'Tomato Live',
    description: `Order ${orderNumber}`,
    order_id: orderId,
    prefill: prefill || {},
    theme: { color: '#e23744' },
    modal: {
      ondismiss: () => {
        if (onDismiss) onDismiss();
      },
    },
    handler: (response) => {
      if (onSuccess) onSuccess(response);
    },
  };

  const rzp = new window.Razorpay(options);
  rzp.on('payment.failed', (resp) => {
    if (onFailure) {
      onFailure(resp?.error?.description || 'Payment failed in Razorpay Checkout.');
    }
  });
  rzp.open();
}
