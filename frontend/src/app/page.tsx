"use client";

import { MessageReview } from "./MessageReview";
import { useEffect, useMemo, useRef, useState } from "react";

type Costs = { lostMargin: number; compliance: number; freight: number; poFees: number; holding: number; overflow: number };
type Summary = { regions: { dc: string; shortUnits: number; overflowCost: number }[]; costs: Costs; totalCost: number; fillRate: number; demandUnits: number; fulfilledUnits: number; stockoutDcWeeks: number; overflowDcWeeks: number; terminalInTransitUnits: number; deferredUnits: number };
type Sku = { id: string; name: string; category: string; tier: string; lifecycle: string; margin: number; holding: number };
type Product = { sku: Sku; totalCost: number; shortUnits: number; shortageWeeks: number; overflowWeeks: number };
type Portfolio = { backendVersion?: string; snapshotId: string; ruleStatus: string; engineVersion: string; baseline: Summary; products: Product[]; dcs: string[]; sourceCounts: Record<string, number>; warnings: string[] };
type Balance = { sku: string; dc: string; week: number; opening: number; factoryReceipts: number; transferIn: number; transferOut: number; demand: number; fulfilled: number; shortUnits: number; ending: number; wos: number | null; overflowUnits: number; costs: Costs };
type Po = { id: string; sku: string; dc: string; week: number; units: number; status: string; canPull: boolean; canDefer: boolean };
type History = { week: string; region_dc: string; sell_in_units: string; sell_out_units: string; edi_feed_status: string };
type Detail = { sku: Sku; balances: Balance[]; purchaseOrders: Po[]; history: History[]; historySummary: { dc: string; validSellOutWeeks: number; averageSellOut: number | null; recentSixWeekAverageSellOut: number | null; recentValidWeeks: number }[] };
type Action = { type: "TRANSFER" | "PULL_FORWARD" | "DEFER"; sku?: string; fromDc?: string; toDc?: string; mode?: string; week?: number; units: number; poId?: string };
type ServerDraft = { id: string; snapshotId: string; version: number; actions: Action[] };
type Comparison = { draftVersion: number; snapshotId: string; planned: Summary; netSavings: number; balances: Balance[] };
type ApiError = { message?: string; requestId?: string; violations?: { message: string }[] };
const money = (value: number) => new Intl.NumberFormat("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 0 }).format(value);
const count = (value: number) => new Intl.NumberFormat("en-US").format(value);
const percent = (value: number) => `${(value * 100).toFixed(1)}%`;
const costLabels: [keyof Costs, string][] = [["lostMargin", "Lost gross margin"], ["compliance", "Retailer compliance"], ["freight", "Transfer freight"], ["poFees", "PO adjustment fees"], ["holding", "Base holding"], ["overflow", "Overflow storage"]];
async function getJson<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, { ...init, headers: { "Content-Type": "application/json", ...init?.headers } });
  if (!res.ok) {
    const body: ApiError = await res.json().catch(() => ({}));
    throw new Error([body.message || `Request failed (${res.status})`, ...(body.violations || []).map(v => v.message), body.requestId ? `Reference: ${body.requestId}` : ""].filter(Boolean).join(" · "));
  }
  return res.json();
}

export default function Workbench() {
  const [portfolio, setPortfolio] = useState<Portfolio | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [selected, setSelected] = useState("AP-RF01");
  const [dc, setDc] = useState("Northeast");
  const [query, setQuery] = useState("");
  const [cohort, setCohort] = useState("all");
  const [category, setCategory] = useState("all");
  const [actions, setActions] = useState<Action[]>([]);
  const [comparison, setComparison] = useState<Comparison | null>(null);
  const [status, setStatus] = useState<"idle" | "calculating" | "stale" | "current">("idle");
  const [error, setError] = useState("");
  const [detailError, setDetailError] = useState("");
  const [loading, setLoading] = useState(true);
  const [assistant, setAssistant] = useState(false);
  const [formType, setFormType] = useState<Action["type"]>("TRANSFER");
  const [from, setFrom] = useState("West");
  const [to, setTo] = useState("Northeast");
  const [mode, setMode] = useState("Expedited_Team");
  const [week, setWeek] = useState(34);
  const [units, setUnits] = useState(20);
  const [poId, setPoId] = useState("");
  const [storageNotice, setStorageNotice] = useState("");
  const [serverDraft, setServerDraft] = useState<ServerDraft | null>(null);
  const [saving, setSaving] = useState(false);
  const [draftLoadFailed, setDraftLoadFailed] = useState(false);
  const version = useRef(0);
  const bootstrapped = useRef(false);

  async function load() {
    setLoading(true); setError("");
    try {
      const p = await getJson<Portfolio>("/api/portfolio"); setPortfolio(p);
      if (!bootstrapped.current) {
        bootstrapped.current = true;
        const draftId = new URLSearchParams(window.location.search).get("draft");
        if (draftId) {
          try {
            const saved = await getJson<ServerDraft>(`/api/drafts/${encodeURIComponent(draftId)}`);
            if (saved.snapshotId !== p.snapshotId) throw new Error("The saved draft uses an older snapshot.");
            setServerDraft(saved);
            setActions(saved.actions);
            version.current++;
            setStatus("stale");
            setStorageNotice(`Opened server draft · version ${saved.version}.`);
          } catch (e) {
            setError((e as Error).message);
            setDraftLoadFailed(true);
          }
          return;
        }
        try {
          const saved = localStorage.getItem("allocation-draft-v1");
          if (saved) {
            const parsed = JSON.parse(saved);
            if (parsed.snapshotId === p.snapshotId && Array.isArray(parsed.actions) && parsed.actions.length <= 1000 && parsed.actions.every((a: Action) => a && ["TRANSFER", "PULL_FORWARD", "DEFER"].includes(a.type) && Number.isInteger(a.units) && a.units > 0)) {
              setActions(parsed.actions); version.current++; setStatus(parsed.actions.length ? "stale" : "idle");
              setStorageNotice("Draft restored from this device. Simulate to refresh its results.");
            } else setStorageNotice("An older snapshot’s draft was not restored.");
          }
        } catch { setStorageNotice("Local draft storage is unavailable. Keep this tab open until you export your actions."); }
      }
    } catch (e) { setError((e as Error).message); } finally { setLoading(false); }
  }
  useEffect(() => { void load(); }, []);
  useEffect(() => {
    if (!portfolio) return;
    let active = true; setDetail(null); setPoId(""); setDetailError("");
    getJson<Detail>(`/api/products/${encodeURIComponent(selected)}`).then(d => { if (active) { setDetail(d); setPoId(d.purchaseOrders[0]?.id || ""); } }).catch(e => { if (active) setDetailError(e.message); });
    return () => { active = false; };
  }, [selected, portfolio]);

  function updateDraft(next: Action[]) {
    version.current++; setActions(next); setComparison(null); setStatus(next.length ? "stale" : "idle"); setError("");
    if (portfolio) try { localStorage.setItem("allocation-draft-v1", JSON.stringify({ snapshotId: portfolio.snapshotId, actions: next })); setStorageNotice("Draft saved on this device. It has not been approved."); } catch { setStorageNotice("Unable to save locally. Export the draft before leaving this tab."); }
  }
  async function simulate() {
    if (!portfolio) return;
    const current = version.current; setStatus("calculating"); setError("");
    try {
      const result = await getJson<Comparison>("/api/simulations", { method: "POST", body: JSON.stringify({ snapshotId: portfolio.snapshotId, draftVersion: current, actions }) });
      if (version.current === current && result.draftVersion === current) { setComparison(result); setStatus("current"); }
    } catch (e) { if (version.current === current) { setError((e as Error).message); setStatus("stale"); } }
  }
  function addAction(e: React.FormEvent) {
    e.preventDefault();
    if (!Number.isInteger(units) || units <= 0) { setError("Enter a positive whole number of units."); return; }
    if (formType === "TRANSFER") {
      if (from === to) { setError("Choose different source and destination warehouses."); return; }
      updateDraft([...actions, { type: formType, sku: selected, fromDc: from, toDc: to, mode, week, units }]);
    } else {
      if (!poId) { setError("Choose a purchase order line."); return; }
      updateDraft([...actions, { type: formType, units, poId }]);
    }
  }
  async function saveServerDraft() {
    if (!portfolio || saving || draftLoadFailed) return;
    setSaving(true);
    const submitted = version.current;
    try {
      const id = serverDraft?.id ?? crypto.randomUUID();
      const saved = await getJson<ServerDraft>(`/api/drafts/${id}`, {
        method: "PUT",
        body: JSON.stringify({ snapshotId: portfolio.snapshotId, expectedVersion: serverDraft?.version ?? 0, actions }),
      });
      setServerDraft(saved);
      const link = new URL(window.location.href);
      link.searchParams.set("draft", saved.id);
      window.history.replaceState(null, "", link);
      setStorageNotice(version.current === submitted
        ? `Saved version ${saved.version}. Reopen this URL to review it.`
        : `Saved version ${saved.version}. Your latest edits are still local.`);
      setError("");
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSaving(false);
    }
  }
  function exportDraft() {
    const blob = new Blob([JSON.stringify({ snapshotId: portfolio?.snapshotId, actions }, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob); const a = document.createElement("a"); a.href = url; a.download = "allocation-draft.json"; a.click(); URL.revokeObjectURL(url);
  }
  const products = useMemo(() => portfolio?.products.filter(p => `${p.sku.id} ${p.sku.name}`.toLowerCase().includes(query.toLowerCase()) && (category === "all" || p.sku.category === category) && (cohort === "all" || cohort === "shortage" && p.shortUnits > 0 || cohort === "overflow" && p.overflowWeeks > 0 || cohort === "eol" && p.sku.lifecycle === "EOL")) || [], [portfolio, query, cohort, category]);
  const rows = (comparison?.balances.filter(b => b.sku === selected) || detail?.balances || []).filter(b => b.dc === dc);
  const planned = comparison?.planned;
  const history = detail?.history.filter(h => h.region_dc === dc) || [];
  const historyStats = detail?.historySummary.find(h => h.dc === dc);

  return <div className="shell"><a className="skip-link" href="#main-content">Skip to workbench</a>
    <aside className="sidebar"><div className="wordmark">CA<span>CHANNEL ALLOCATION</span></div><div className="nav-label">Planning workspace</div><a className="nav-active" href="#portfolio">Portfolio & scenarios</a><a href="#item">Product detail</a><a href="#draft">Draft actions <span>{actions.length}</span></a><div className="sidebar-foot"><span className="cycle-dot"/> W34 planning snapshot<br/><small>8 weeks · 5 distribution centers</small><p>Inventory simulations<br/>Original source data</p></div></aside>
    <div className="workspace"><header className="topbar"><div>Operations <span>/</span> Allocation workbench<small className="backend-version">Backend {portfolio?.backendVersion ?? (loading ? "loading…" : "version unavailable")}</small></div><button onClick={() => setAssistant(!assistant)} aria-expanded={assistant}>Open assistant</button></header>
    <main id="main-content">
      <div className="page-heading"><div><div className="eyebrow">Planning horizon · W34—W41</div><h1>Inventory, in the right place.</h1><p>Find regional exceptions. Compare a draft against doing nothing.</p></div><span className="status-pill">Development preview</span></div>
      {error && !portfolio && <div className="error" role="alert">{error} {!portfolio && <button onClick={load}>Retry connection</button>}</div>}
      {loading && !portfolio && <div className="empty" role="status">Loading inventory and baseline results…</div>}
      {portfolio && <>
        <div className="guardrail"><strong>Approval is blocked</strong><span>Operational constraints have not been extracted and verified. This preview checks inventory, PO locks and base costs; carrier, finance and physical-capacity validation is still pending.</span></div>
        <section className="metrics" aria-label="Eight-week summary">
          <div><span>Baseline cost</span><strong>{money(portfolio.baseline.totalCost)}</strong><small>Eight-week cost + lost margin</small></div>
          <div><span>Planned cost</span><strong>{planned ? money(planned.totalCost) : "—"}</strong><small>{status === "stale" ? "Draft changed · simulate again" : status === "calculating" ? "Calculating…" : planned ? "Current simulated draft" : "Simulate a draft to compare"}</small></div>
          <div><span>Net allocation savings</span><strong className={comparison ? comparison.netSavings >= 0 ? "positive" : "negative" : ""}>{comparison ? money(comparison.netSavings) : "—"}</strong><small>Baseline less planned cost</small></div>
          <div><span>Portfolio fill rate</span><strong>{percent((planned || portfolio.baseline).fillRate)}</strong><small>{count((planned || portfolio.baseline).demandUnits - (planned || portfolio.baseline).fulfilledUnits)} unfilled units</small></div>
        </section>
        <section className="bridge-region"><div className="panel"><div className="section-heading"><h2>Financial bridge</h2><span>W34—W41 · USD</span></div><table><thead><tr><th>Cost component</th><th className="numeric">Baseline</th><th className="numeric">Planned</th></tr></thead><tbody>{costLabels.map(([key, label]) => <tr key={key}><td>{label}</td><td className="numeric">{money(portfolio.baseline.costs[key])}</td><td className="numeric">{planned ? money(planned.costs[key]) : "—"}</td></tr>)}</tbody></table></div><div className="panel horizon"><div className="section-heading"><h2>Service & horizon</h2><span>{planned ? "Proposed" : "Baseline"}</span></div><dl><div><dt>DC-weeks with a stockout</dt><dd>{(planned || portfolio.baseline).stockoutDcWeeks} / 40</dd></div><div><dt>DC-weeks with overflow</dt><dd>{(planned || portfolio.baseline).overflowDcWeeks} / 40</dd></div><div><dt>Units in transit after W41</dt><dd>{count((planned || portfolio.baseline).terminalInTransitUnits)}</dd></div><div><dt>PO units deferred beyond W41</dt><dd>{count((planned || portfolio.baseline).deferredUnits)}</dd></div></dl><p className="muted">Deferrals postpone supply; they do not cancel the order or eliminate its future costs.</p></div></section>
        <section className="panel portfolio" aria-label="Regional exposure">
          <div className="section-heading"><h2>Regional exposure</h2><span>{planned ? "Simulated draft" : "Baseline"} · W34–W41</span></div>
          <div className="table-scroll"><table>
            <thead><tr><th>Distribution center</th><th className="numeric">Unfilled units</th><th className="numeric">Overflow storage</th></tr></thead>
            <tbody>{(planned || portfolio.baseline).regions.map(region => <tr key={region.dc}>
              <th scope="row">{region.dc}</th><td className="numeric">{count(region.shortUnits)}</td>
              <td className="numeric">{money(region.overflowCost)}</td>
            </tr>)}</tbody>
          </table></div>
        </section>
        <section className="panel portfolio" id="portfolio"><div className="section-heading"><div><h2>Portfolio exceptions</h2><p>Baseline exposure · highest eight-week cost first</p></div><span>{products.length} of {portfolio.products.length} products</span></div><div className="filters"><label>Find a product<input value={query} onChange={e => setQuery(e.target.value)} placeholder="SKU or product name" type="search"/></label><label>Exception<select value={cohort} onChange={e => setCohort(e.target.value)}><option value="all">All products</option><option value="shortage">Unfilled demand</option><option value="overflow">Overflow storage</option><option value="eol">End of life</option></select></label><label>Category<select value={category} onChange={e => setCategory(e.target.value)}><option value="all">All categories</option>{[...new Set(portfolio.products.map(p => p.sku.category))].sort().map(c => <option key={c}>{c}</option>)}</select></label></div><p className="scroll-hint" id="portfolio-scroll-hint">Scroll horizontally to view shortage and cost columns →</p><div className="table-scroll product-table" tabIndex={0} role="region" aria-label="Product exceptions table" aria-describedby="portfolio-scroll-hint"><table><thead><tr><th>Product</th><th>Category / lifecycle</th><th className="numeric">Unfilled units</th><th className="numeric">Overflow SKU/DC-weeks</th><th className="numeric">Baseline cost</th></tr></thead><tbody>{products.map(p => <tr key={p.sku.id} className={selected === p.sku.id ? "selected-row" : ""}><td><button className="product-link" onClick={() => setSelected(p.sku.id)} aria-pressed={selected === p.sku.id}>{p.sku.id}<span>{p.sku.name}</span></button></td><td>{p.sku.category}<small>{p.sku.lifecycle}</small></td><td className={`numeric ${p.shortUnits ? "negative" : ""}`}>{count(p.shortUnits)}</td><td className="numeric">{p.overflowWeeks || "—"}</td><td className="numeric">{money(p.totalCost)}</td></tr>)}</tbody></table>{products.length === 0 && <div className="empty">No products match these filters.</div>}</div></section>
        <section className="detail-grid" id="item"><div className="panel item-panel"><div className="section-heading"><div><div className="eyebrow">Product workspace</div><h2>{detail?.sku.name || selected}</h2><p>{selected} · {detail?.sku.lifecycle || "Loading"}</p></div><span className="status-pill">{comparison ? "Proposed balances" : "Baseline balances"}</span></div>{detailError && <p className="error" role="alert">{detailError}</p>}<div className="dc-tabs" aria-label="Distribution center">{portfolio.dcs.map(d => <button key={d} onClick={() => setDc(d)} aria-pressed={dc === d}>{d}</button>)}</div><p className="scroll-hint" id="inventory-scroll-hint">Scroll horizontally to view all inventory columns →</p><div className="table-scroll inventory-scroll" tabIndex={0} role="region" aria-label="Weekly inventory table" aria-describedby="inventory-scroll-hint"><table className="waterfall"><colgroup><col className="week-column"/><col/><col/><col className="transfer-column"/><col/><col/><col/><col/></colgroup><caption>Eight-week inventory roll-forward · {dc}</caption><thead><tr><th>Week</th><th>Opening</th><th>Factory in</th><th>Transfer in / out</th><th>Demand</th><th>Short</th><th>Ending</th><th>WOS</th></tr></thead><tbody>{rows.map(r => <tr key={r.week}><th scope="row"><span className="week-label">W{r.week}{[35,36,39,40].includes(r.week) && <small>Promo</small>}</span></th><td>{count(r.opening)}</td><td>{count(r.factoryReceipts)}</td><td>{count(r.transferIn)} / {count(r.transferOut)}</td><td>{count(r.demand)}</td><td className={r.shortUnits ? "negative" : ""}>{count(r.shortUnits)}</td><td>{count(r.ending)}</td><td>{r.wos === null ? r.ending > 0 ? "Unbounded" : "—" : r.wos.toFixed(1)}</td></tr>)}</tbody></table></div><div className="item-notes">Same-week receipts can satisfy retail demand, but cannot fund another outbound transfer. WOS uses this product/DC’s eight-week average demand.</div>
          <details><summary>104-week retailer history · {dc}</summary><div className="history-summary"><span>Valid POS weeks <strong>{historyStats?.validSellOutWeeks ?? "—"} / 104</strong></span><span>Average sell-out <strong>{historyStats?.averageSellOut?.toFixed(1) ?? "No valid feeds"}</strong></span><span>Recent six weeks <strong>{historyStats?.recentSixWeekAverageSellOut?.toFixed(1) ?? "No valid feeds"}</strong><small>{historyStats?.recentValidWeeks} valid observations</small></span></div><HistoryChart rows={history}/><div className="table-scroll history-table"><table><thead><tr><th>Week</th><th className="numeric">Sell-in</th><th className="numeric">Consumer sell-out</th><th>EDI status</th></tr></thead><tbody>{history.map(h => <tr key={h.week}><td>{h.week}</td><td className="numeric">{count(Number(h.sell_in_units))}</td><td className="numeric">{h.edi_feed_status === "MISSING_FEED" ? "Missing · excluded" : count(Number(h.sell_out_units))}</td><td>{h.edi_feed_status}</td></tr>)}</tbody></table></div></details>
          <details><summary>Open factory PO lines · {detail?.purchaseOrders.length || 0}</summary><div className="table-scroll history-table"><table><thead><tr><th>PO / DC</th><th>Arrival</th><th className="numeric">Units</th><th>Status</th><th>Pull / defer</th></tr></thead><tbody>{detail?.purchaseOrders.map(p => <tr key={p.id}><td>{p.id}<small>{p.dc}</small></td><td>W{p.week}</td><td className="numeric">{count(p.units)}</td><td>{p.status}</td><td>{p.canPull ? "Allowed" : "Locked"} / {p.canDefer ? "Allowed" : "Locked"}</td></tr>)}</tbody></table></div></details>
        </div><aside className="panel draft-panel" id="draft"><div className="section-heading"><h2>Draft actions</h2><span aria-live="polite">{actions.length} {actions.length === 1 ? "action" : "actions"}</span></div><form onSubmit={addAction}><label>Action<select value={formType} onChange={e => setFormType(e.target.value as Action["type"])}><option value="TRANSFER">Transfer inventory</option><option value="PULL_FORWARD">Pull factory PO one week earlier</option><option value="DEFER">Defer factory PO beyond W41</option></select></label><p className="muted">Product: <strong>{selected}</strong></p>{formType === "TRANSFER" ? <><div className="form-pair"><label>From<select value={from} onChange={e => setFrom(e.target.value)}>{portfolio.dcs.map(d => <option key={d}>{d}</option>)}</select></label><label>To<select value={to} onChange={e => setTo(e.target.value)}>{portfolio.dcs.map(d => <option key={d}>{d}</option>)}</select></label></div><div className="form-pair"><label>Ship week<select value={week} onChange={e => setWeek(Number(e.target.value))}>{Array.from({length:8},(_,i)=>i+34).map(w => <option value={w} key={w}>W{w}</option>)}</select></label><label>Mode<select value={mode} onChange={e => setMode(e.target.value)}><option value="Standard_LTL">Standard</option><option value="Expedited_Team">Expedited</option></select></label></div></> : <label>Factory PO line<select value={poId} onChange={e => setPoId(e.target.value)} required><option value="">Select a PO</option>{detail?.purchaseOrders.map(p => <option key={p.id} value={p.id}>{p.id} · {p.dc} · W{p.week} · {p.units} units</option>)}</select></label>}<label>Quantity<input type="number" min="1" max="1000000" step="1" value={units} onChange={e => setUnits(Number(e.target.value))} required/></label><button className="secondary full-width add-to-draft" type="submit">Add to draft</button></form><p className="draft-status">Standard arrives next week; expedited arrives in the ship week.</p>{error && <div className="error draft-error" role="alert">{error}</div>}{actions.length > 0 && <><ol className="actions">{actions.map((a,i) => <li key={i}><div><strong>{a.type === "TRANSFER" ? `${a.units} units · ${a.sku}` : `${a.type === "DEFER" ? "Defer" : "Pull"} ${a.units} units`}</strong><small>{a.type === "TRANSFER" ? `${a.fromDc} → ${a.toDc} · W${a.week}` : a.poId}</small><small>{a.mode?.replaceAll("_"," ")}</small></div><button onClick={() => updateDraft(actions.filter((_,j)=>i!==j))} aria-label={`Remove action ${i+1}`}>Remove</button></li>)}</ol><button className="primary full-width" disabled={status === "calculating"} onClick={simulate}>{status === "calculating" ? "Simulating eight weeks…" : "Simulate eight-week impact"}</button><p className="draft-status" role="status">{status === "current" ? "Simulation current · operational validation pending" : status === "stale" ? "Draft changed. Recalculate before reviewing costs." : "Approval requires a verified operational rule set."}</p><button className="full-width" disabled title="Operational extraction and approval ledger are not complete">Approve plan · unavailable</button><div className="draft-tools"><button onClick={saveServerDraft} disabled={saving || draftLoadFailed}>{saving ? "Saving…" : "Save draft"}</button><button onClick={exportDraft}>Export draft</button><button onClick={() => updateDraft([])} disabled={!actions.length}>Clear draft</button></div><small className="muted">{storageNotice || "Draft actions stay on this device. No order has been approved."}</small></>}</aside></section>
        <footer><span>Snapshot <code>{portfolio.snapshotId.slice(0,12)}</code> · engine {portfolio.engineVersion}</span><details><summary>Source manifest</summary>{Object.entries(portfolio.sourceCounts).map(([file,n])=><div key={file}><code>{file}</code> — {count(n)} records</div>)}</details></footer>
      </>}
    </main></div>
    {assistant && <aside className="assistant" aria-label="Operations message review"><div className="section-heading"><h2>Operations message review</h2><button onClick={()=>setAssistant(false)}>Close</button></div><MessageReview /><p>Planning stays available.</p><button onClick={()=>{setAssistant(false);document.getElementById("draft")?.scrollIntoView({behavior:"smooth"});}}>Continue with manual planning</button></aside>}
  </div>;
}
function HistoryChart({ rows }: { rows: History[] }) {
  if (!rows.length) return null;
  const max=Math.max(1,...rows.map(r=>Number(r.sell_in_units)),...rows.filter(r=>r.edi_feed_status!=="MISSING_FEED").map(r=>Number(r.sell_out_units)));
  const x=(i:number)=>40+i*600/Math.max(1,rows.length-1),y=(n:number)=>150-n/max*125;
  const sellIn=rows.map((r,i)=>`${i?"L":"M"}${x(i)},${y(Number(r.sell_in_units))}`).join(" ");
  let gap=true;const sellOut=rows.map((r,i)=>{if(r.edi_feed_status==="MISSING_FEED"){gap=true;return "";}const segment=`${gap?"M":"L"}${x(i)},${y(Number(r.sell_out_units))}`;gap=false;return segment;}).join(" ");
  return <div className="history-chart"><div className="chart-legend"><span>— Sell-in</span><span className="positive">— Consumer sell-out</span><span>Gaps = missing EDI feed</span></div><svg viewBox="0 0 680 185" role="img" aria-label="104-week sell-in and consumer sell-out history, with missing EDI observations shown as gaps"><line x1="40" y1="150" x2="640" y2="150" stroke="var(--border)"/><text x="4" y="28">{max}</text><text x="20" y="153">0</text><path d={sellIn} fill="none" stroke="var(--ink)" strokeWidth="2"/><path d={sellOut} fill="none" stroke="var(--positive)" strokeWidth="2"/><text x="40" y="177">{rows[0].week}</text><text x="640" y="177" textAnchor="end">{rows[rows.length-1].week}</text></svg></div>;
}
