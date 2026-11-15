import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { api, formatMoney } from '../api.js';

export default function Home({ user }) {
  const [summary, setSummary] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    api('/home').then(setSummary, (e) => setError(e.message));
  }, []);

  if (error) return <p className="error">{error}</p>;
  if (!summary) return <p className="muted">Loading…</p>;

  return (
    <>
      <h1>{summary.application}</h1>
      {user?.role === 'ADMIN' && <ReturnNotices />}
      <div className="tiles">
        <div className="tile"><strong>{summary.equipmentCount}</strong>Equipment</div>
        <div className="tile"><strong>{summary.providerCount}</strong>Providers</div>
        <div className="tile"><strong>{summary.availableSlotCount}</strong>Open slots</div>
      </div>

      <h2>Featured equipment</h2>
      <ul className="cards">
        {summary.featuredEquipment.map((item) => (
          <li key={item.serviceId} className="card">
            <strong>{item.name}</strong>
            <span className="muted">{item.category} · {item.providerName}</span>
            <span>{formatMoney(item.dailyRate)}/day</span>
            <Link to={`/slots?serviceId=${item.serviceId}`}>See open slots</Link>
          </li>
        ))}
      </ul>
    </>
  );
}

// Admin only: runs the hourly return-due agent now and shows the reminders it sent.
function ReturnNotices() {
  const [notices, setNotices] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function run() {
    setBusy(true);
    setError('');
    try {
      setNotices(await api('/admin/return-notices', { method: 'POST' }));
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel agent">
      <h2>Return-due agent</h2>
      <p className="muted">Every hour it reminds customers whose rentals are due back within 24 hours.</p>
      <button onClick={run} disabled={busy}>{busy ? 'Running…' : 'Run now'}</button>
      {error && <p className="error">{error}</p>}
      {notices?.length === 0 && <p className="muted">No reminders were due.</p>}
      {notices?.length > 0 && (
        <ul>
          {notices.map((n) => <li key={n.appointmentId}><strong>Appointment {n.appointmentId}:</strong> {n.message}</li>)}
        </ul>
      )}
    </section>
  );
}
