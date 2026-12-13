"use client";

import { useState } from "react";

type Review = { messageId: string; summary: string; quote: string };

export function MessageReview() {
  const [row, setRow] = useState("1");
  const [review, setReview] = useState<Review | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setBusy(true);
    setReview(null);
    setError("");
    try {
      const response = await fetch(`/api/ops-messages/${Number(row)}/review`, { method: "POST" });
      if (!response.ok) throw new Error();
      setReview(await response.json());
    } catch {
      setError("Message review is unavailable. You can still edit and simulate a plan.");
    } finally {
      setBusy(false);
    }
  }

  return <section className="message-review">
    <p className="review-intro">Read an AI summary and a quote from the original message. Try row 168 for the W34 carrier limit.</p>
    <form onSubmit={submit}>
      <label>Message row (1–240)<input required type="number" min="1" max="240" value={row}
        disabled={busy} onChange={e => { setRow(e.target.value); setReview(null); setError(""); }} /></label>
      <button disabled={busy}>{busy ? "Reading message…" : "Explain message"}</button>
    </form>
    <div aria-live="polite">
      {error && <p>{error}</p>}
      {review && <><p>{review.summary}</p><blockquote>{review.quote}</blockquote><small>Source · {review.messageId}</small></>}
    </div>
  </section>;
}
