import { useCallback, useEffect, useState } from 'react';
import { api, extractApiError } from '../../api/client';

const EMPTY = { fullName: '', email: '', temporaryPassword: '', phone: '', vehicleType: 'MOTORCYCLE', vehiclePlate: '', maxConcurrentOrders: 1 };

export default function AdminRidersPanel() {
  const [riders, setRiders] = useState([]);
  const [form, setForm] = useState(EMPTY);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const loadRiders = useCallback(async () => {
    try { const { data } = await api.get('/api/admin/riders'); setRiders(data); }
    catch (err) { setError(extractApiError(err)); }
  }, []);
  useEffect(() => { loadRiders(); }, [loadRiders]);

  const submit = async (event) => {
    event.preventDefault(); setBusy(true); setError(''); setNotice('');
    try {
      const { data } = await api.post('/api/admin/riders', {
        ...form, fullName: form.fullName.trim(), email: form.email.trim(),
        phone: form.phone.trim(), vehiclePlate: form.vehiclePlate.trim() || null,
        maxConcurrentOrders: Number(form.maxConcurrentOrders),
      });
      setNotice(`Created rider account for ${data.fullName} (${data.email}). Share the temporary password securely.`);
      setForm(EMPTY); await loadRiders();
    } catch (err) { setError(extractApiError(err)); }
    finally { setBusy(false); }
  };

  return <section>
    {error && <div className="alert alert-err" role="alert">{error}</div>}
    {notice && <div className="alert alert-ok" role="status">{notice}</div>}
    <form className="card mb-2" onSubmit={submit}>
      <h2>Create Rider Account</h2>
      <p className="muted">The rider signs in with this email and temporary password. Share the password through a secure channel.</p>
      <div className="grid">
        <div className="field"><label htmlFor="rider-name">Full name *</label><input id="rider-name" required minLength={2} maxLength={150} value={form.fullName} onChange={e => setForm({...form,fullName:e.target.value})}/></div>
        <div className="field"><label htmlFor="rider-email">Email *</label><input id="rider-email" type="email" required value={form.email} onChange={e => setForm({...form,email:e.target.value})}/></div>
        <div className="field"><label htmlFor="rider-password">Temporary password *</label><input id="rider-password" type="password" required minLength={8} maxLength={72} value={form.temporaryPassword} onChange={e => setForm({...form,temporaryPassword:e.target.value})}/><small className="muted">Must include uppercase, lowercase and a number.</small></div>
        <div className="field"><label htmlFor="rider-phone">Phone *</label><input id="rider-phone" required minLength={7} maxLength={32} value={form.phone} onChange={e => setForm({...form,phone:e.target.value})}/></div>
        <div className="field"><label htmlFor="rider-vehicle">Vehicle *</label><select id="rider-vehicle" value={form.vehicleType} onChange={e => setForm({...form,vehicleType:e.target.value})}><option value="BICYCLE">Bicycle</option><option value="SCOOTER">Scooter</option><option value="MOTORCYCLE">Motorcycle</option><option value="CAR">Car</option></select></div>
        <div className="field"><label htmlFor="rider-plate">Vehicle plate</label><input id="rider-plate" maxLength={32} value={form.vehiclePlate} onChange={e => setForm({...form,vehiclePlate:e.target.value})}/></div>
        <div className="field"><label htmlFor="rider-capacity">Concurrent orders</label><input id="rider-capacity" type="number" min="1" max="5" value={form.maxConcurrentOrders} onChange={e => setForm({...form,maxConcurrentOrders:e.target.value})}/></div>
      </div>
      <button className="btn btn-sm" type="submit" disabled={busy}>{busy ? 'Creating...' : 'Create Rider'}</button>
    </form>
    <div className="row mb-1"><h2>Registered Riders ({riders.length})</h2><button className="btn btn-secondary btn-sm" type="button" onClick={loadRiders}>Refresh</button></div>
    {riders.length === 0 ? <div className="card empty">No riders created yet.</div> :
      <div className="grid">{riders.map(r => <article className="card" key={r.riderId}>
        <div className="row"><strong>{r.fullName}</strong><span className="badge">{r.onboardingStatus}</span></div>
        <p className="muted">{r.email} · {r.phone}</p><p className="muted">{r.vehicleType}{r.vehiclePlate ? ` · ${r.vehiclePlate}` : ''} · Capacity {r.maxConcurrentOrders}</p>
        <small className="muted">Rider ID: {r.riderId}</small>
      </article>)}</div>}
  </section>;
}
