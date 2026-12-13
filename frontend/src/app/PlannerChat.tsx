import { useEffect, useRef, useState } from "react";
import type { Action } from "./page";

type TransferStep = { action: Action; arrivalWeek: number; freight: number };
type Reply = { answer: string; scenario: Action | null; canAdd: boolean; steps?: TransferStep[]; removeIndices?: number[] };
type Exchange = Reply & { removals: Action[]; question: string; version: number };
type Props = {
  snapshotId: string; actions: Action[]; version: number;
  onApply: (additions: Action[], version: number, removeIndices?: number[]) => void;
};

export function PlannerChat({ snapshotId, actions, version, onApply }: Props) {
  const [turns, setTurns] = useState<Exchange[]>([]);
  const [question, setQuestion] = useState("");
  const [pending, setPending] = useState("");
  const [error, setError] = useState("");
  const transcript = useRef<HTMLDivElement>(null);
  const latest = turns.at(-1);
  const followUp = latest && latest.version === version && latest.scenario;
  useEffect(() => {
    if (transcript.current) transcript.current.scrollTop = transcript.current.scrollHeight;
  }, [turns, pending]);

  async function send(text: string) {
    text = text.trim();
    if (!text || pending) return;
    setPending(text);
    setError("");
    try {
      const history = turns.filter(turn => turn.version === version).slice(-6)
        .map(({ question, scenario }) => ({ question, scenario }));
      const res = await fetch("/api/assistant", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ snapshotId, question: text, actions, history }),
      });
      if (!res.ok) throw new Error();
      const reply: Reply = await res.json();
      setTurns(current => [...current, { ...reply, removals: (reply.removeIndices ?? []).map(i => actions[i]), question: text, version }]);
      setQuestion("");
    } catch {
      setQuestion(text);
      setError("The assistant couldn’t finish this turn. Retry your question or use the manual planner below. Your draft is still available.");
    } finally {
      setPending("");
    }
  }

  return <div className="planner-chat">
    <div className="chat-transcript" ref={transcript} role="log" aria-label="Planning conversation">
      {turns.map((turn, i) => <div className="exchange" key={i}>
        <p className="chat-question"><strong>You</strong>{turn.question}</p>
        <p><strong>Assistant</strong>{turn.answer}</p>
        {!!turn.removals.length && <details><summary>Review {turn.removals.length} transfers to remove</summary>
          <ul>{turn.removals.map((a, i) => <li key={i}>W{a.week} · {a.sku} · {a.fromDc} → {a.toDc} · {a.mode} · {a.units} units</li>)}</ul>
        </details>}
        {!!turn.steps?.length && <details>
          <summary>View all {turn.steps.length} recommended transfers</summary>
          <div className="table-scroll"><table aria-label="Recommended transfers">
            <thead><tr>{["Ship", "Arrive", "Product", "From", "To", "Mode", "Units", "Freight"].map(label => <th key={label}>{label}</th>)}</tr></thead>
            <tbody>{turn.steps.map(({action, arrivalWeek, freight}, index) => <tr key={index}>
              <td>W{action.week}</td><td>W{arrivalWeek}</td><td>{action.sku}</td><td>{action.fromDc}</td><td>{action.toDc}</td>
              <td>{action.mode === "Standard_LTL" ? "Standard" : "Expedited"}</td><td>{action.units}</td>
              <td>{freight.toLocaleString("en-US", {style:"currency", currency:"USD"})}</td>
            </tr>)}</tbody>
          </table></div>
        </details>}
      </div>)}
      {pending && <p role="status">{pending}<br/>Checking your question…</p>}
    </div>
    {error && <p role="alert">{error}</p>}
    {latest && latest.version !== version && <p className="muted">The draft has changed since this preview. Start a new question for the current draft.</p>}
    {latest?.canAdd && latest.scenario && latest.version === version &&
      <button className="primary" disabled={!!pending} onClick={() => onApply([latest.scenario!], latest.version)}>Add to draft and review results</button>}
    {latest?.canAdd && (!!latest.steps?.length || !!latest.removals.length) && latest.version === version &&
      <button className="primary" disabled={!!pending} onClick={() => onApply((latest.steps ?? []).map(step => step.action), latest.version, latest.removeIndices)}>{latest.removals.length ? `Remove ${latest.removals.length} and add ${latest.steps?.length ?? 0} transfers to draft` : `Add ${latest.steps?.length} transfers to draft`}</button>}
    <form onSubmit={e => { e.preventDefault(); void send(question); }}>
      <div className="chat-compose"><input id="planner-question" aria-label="Message AI assistant" required maxLength={1600} value={question} disabled={!!pending}
        onChange={e => setQuestion(e.target.value)} placeholder="Ask about all products, a region or a specific SKU"/>
        <button className="primary" disabled={!!pending || !question.trim()}>Send</button></div>
    </form>
    <div className="chat-prompts">
      {!latest && <button disabled={!!pending} onClick={() => void send("Did Coastal sell less in W31?")}>Compare Coastal’s W31 sales</button>}
      {actions.length > 0 && <button disabled={!!pending} onClick={() => void send("Compare fulfillment plans for my current draft by full eight-week cost.")}>Compare fulfillment plans</button>}
      {actions.length > 0 && <button disabled={!!pending} onClick={() => void send("Draft the approval note for this plan.")}>Draft approval note</button>}
      {!latest && <button disabled={!!pending} onClick={() => void send("How can we reach 100% forecast fulfillment?")}>How can we reach 100% fulfillment?</button>}
      {!latest && <button disabled={!!pending} onClick={() => void send("How should I deal with end-of-life products across the regions?")}>Explore end-of-life stock</button>}
      {!followUp && <button disabled={!!pending} onClick={() => void send("Can I ship 651 units of AP-RF01 from West to Northeast in W34 using standard freight?")}>Try the W34 fridge transfer</button>}
      {followUp && latest.scenario?.week !== 35 && <button disabled={!!pending} onClick={() => void send("What if I wait until W35?")}>What if I wait until W35?</button>}
      {followUp && latest.canAdd && <button disabled={!!pending} onClick={() => void send("How much would that save over eight weeks?")}>How much would that save?</button>}
    </div>
  </div>;
}
