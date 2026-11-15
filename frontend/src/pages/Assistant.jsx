import { useEffect, useState } from 'react';
import { api } from '../api.js';

// The server keeps the conversation (per login session); this page only shows the current visit's messages.
export default function Assistant() {
  const [messages, setMessages] = useState([]);
  const [draft, setDraft] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    window.scrollTo(0, document.body.scrollHeight);
  }, [messages, busy]);

  async function send(e) {
    e.preventDefault();
    const text = draft.trim();
    setDraft('');
    setMessages((m) => [...m, { from: 'you', text }]);
    setBusy(true);
    try {
      const { reply } = await api('/assistant/chat', { method: 'POST', json: { message: text } });
      setMessages((m) => [...m, { from: 'assistant', text: reply }]);
    } catch (err) {
      setMessages((m) => [...m, { from: 'error', text: err.message }]);
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <h1>Rental assistant</h1>
      <p className="muted">
        Ask about equipment, open slots, your rentals, or shop policies. It books or cancels only after you confirm.
      </p>
      <div className="chat">
        {messages.map((m, i) => <p key={i} className={`bubble ${m.from}`}>{m.text}</p>)}
        {busy && <p className="muted">Thinking…</p>}
      </div>
      <form className="composer" onSubmit={send}>
        <input value={draft} onChange={(e) => setDraft(e.target.value)} maxLength={2000} autoFocus
          aria-label="Message" placeholder="e.g. Is a generator free next week?" />
        <button disabled={busy || !draft.trim()}>Send</button>
      </form>
    </>
  );
}
