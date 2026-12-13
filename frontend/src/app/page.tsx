"use client";

import { ApprovalPanel, AllocationLedger, type FinanceCheck } from "./ApprovalPanel";
import { AddOpsMessage } from "./AddOpsMessage";
import { PlannerChat } from "./PlannerChat";
import { MessageReview } from "./MessageReview";
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";

type Costs = { lostMargin: number; compliance: number; freight: number; poFees: number; holding: number; overflow: number };
type PromotionRisk = { promoId: string; sku: string; dc: string; week: number; shortUnits: number; placement: string };
type Summary = { promotionRisks: PromotionRisk[]; regions: { dc: string; shortUnits: number; overflowCost: number; eolProducts: number; stockOnHand: number }[]; costs: Costs; totalCost: number; fillRate: number; demandUnits: number; fulfilledUnits: number; stockoutDcWeeks: number; overflowDcWeeks: number; terminalInTransitUnits: number; deferredUnits: number };
type Sku = { id: string; name: string; category: string; tier: string; lifecycle: string; margin: number; holding: number };
type RegionIssue = { dc: string; shortUnits: number; overflowCost: number; eolProducts: number; stockOnHand: number };
type Product = { regions: RegionIssue[]; sku: Sku; totalCost: number; shortUnits: number; shortageWeeks: number; overflowWeeks: number };
type Portfolio = { promotionWeeks: number[]; backendVersion?: string; snapshotId: string; ruleStatus: string; engineVersion: string; baseline: Summary; products: Product[]; dcs: string[]; sourceCounts: Record<string, number>; warnings: string[] };
type Balance = { sku: string; dc: string; week: number; opening: number; factoryReceipts: number; transferIn: number; transferOut: number; demand: number; fulfilled: number; shortUnits: number; ending: number; wos: number | null; overflowUnits: number; costs: Costs };
type Po = { id: string; sku: string; dc: string; week: number; units: number; status: string; canPull: boolean; canDefer: boolean };
type History = { week: string; region_dc: string; sell_in_units: string; sell_out_units: string; edi_feed_status: string };
type Detail = { sku: Sku; balances: Balance[]; purchaseOrders: Po[]; history: History[]; historySummary: { dc: string; validSellOutWeeks: number; averageSellOut: number | null; recentSixWeekAverageSellOut: number | null; recentValidWeeks: number }[] };
export type Action = { type: "TRANSFER" | "PULL_FORWARD" | "DEFER"; sku?: string; fromDc?: string; toDc?: string; mode?: string; week?: number; units: number; poId?: string };
type ServerDraft = { id: string; snapshotId: string; version: number; actions: Action[] };
type Comparison = { baseline: Summary; ruleVersion:number; ruleStatus:string; financeChecks:FinanceCheck[]; warnings:string[]; draftVersion: number; snapshotId: string; planned: Summary; netSavings: number; balances: Balance[] };
type ApiError = { message?: string; requestId?: string; violations?: { message: string }[] };
const money = (value: number) => new Intl.NumberFormat("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 0 }).format(value);
const count = (value: number) => new Intl.NumberFormat("en-US").format(value);
const percent = (value: number) => `${(value * 100).toFixed(1)}%`;
const costLabels: [keyof Costs, string][] = [["lostMargin", "Lost gross margin"], ["compliance", "Retailer compliance"], ["freight", "Transfer freight"], ["poFees", "PO adjustment fees"], ["holding", "Base holding"], ["overflow", "Extra storage cost ($)"]];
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
  const [selected, setSelected] = useState("");
  const [dc, setDc] = useState("Northeast");
  const [activeStep, setActiveStep] = useState(1);
  const [showChanges, setShowChanges] = useState(false);
  const [productChosen, setProductChosen] = useState(false);
  const [issue, setIssue] = useState<{ region: string; kind: "all" | "shortage" | "overflow" | "eol" } | null>(null);
  const [selectedIssue, setSelectedIssue] = useState<{ region: string; kind: "all" | "shortage" | "overflow" | "eol" } | null>(null);
  const [query, setQuery] = useState("");

  const [category, setCategory] = useState("all");
  const [actions, setActions] = useState<Action[]>([]);
  const [comparison, setComparison] = useState<Comparison | null>(null);
  const [status, setStatus] = useState<"idle" | "calculating" | "stale" | "current">("idle");
  const [error, setError] = useState("");
  const [detailError, setDetailError] = useState("");
  const [loading, setLoading] = useState(true);
  const [assistant, setAssistant] = useState(true);
  const [messageReview, setMessageReview] = useState(false);
  const [formType, setFormType] = useState<Action["type"]>("TRANSFER");
  const [from, setFrom] = useState("West");
  const [to, setTo] = useState("Northeast");
  const [mode, setMode] = useState("Expedited_Team");
  const [week, setWeek] = useState(34);
  const [units, setUnits] = useState(20);
  const [poId, setPoId] = useState("");
  const [storageNotice, setStorageNotice] = useState("");
  const [serverDraft, setServerDraft] = useState<ServerDraft | null>(null);
  const [savedEdit,setSavedEdit]=useState(-1);
  const [ledgerRevision,setLedgerRevision]=useState(0);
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
            setSavedEdit(version.current);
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
    if (!portfolio || !selected) { setDetail(null); setPoId(""); return; }
    let active = true; setDetail(null); setPoId(""); setDetailError("");
    getJson<Detail>(`/api/products/${encodeURIComponent(selected)}`).then(d => { if (active) { setDetail(d); setPoId(""); } }).catch(e => { if (active) setDetailError(e.message); });
    return () => { active = false; };
  }, [selected, portfolio]);

  function updateDraft(next: Action[]) {
    setActiveStep(3); setProductChosen(true); version.current++; setActions(next); setComparison(null); setStatus(next.length ? "stale" : "idle"); setError("");
    if (portfolio) try { localStorage.setItem("allocation-draft-v1", JSON.stringify({ snapshotId: portfolio.snapshotId, actions: next })); setStorageNotice("Draft saved on this device. It has not been approved."); } catch { setStorageNotice("Unable to save locally. Export the draft before leaving this tab."); }
  }
  async function simulate(proposed = actions) {
    if (!portfolio) return;
    const current = version.current; setStatus("calculating"); setError("");
    try {
      const result = await getJson<Comparison>("/api/simulations", { method: "POST", body: JSON.stringify({ snapshotId: portfolio.snapshotId, draftVersion: current, actions: proposed }) });
      if (version.current === current && result.draftVersion === current) { setComparison(result); setStatus("current"); goToStep(4); }
    } catch (e) { if (version.current === current) { setError((e as Error).message); setStatus("stale"); } }
  }
  function addAction(e: React.FormEvent) {
    e.preventDefault();
    if (!selected) return;
    if (!Number.isInteger(units) || units <= 0) { setError("Enter a positive whole number of units."); return; }
    if (formType === "TRANSFER") {
      if (from === to) { setError("Choose different source and destination warehouses."); return; }
      setShowChanges(true);
      updateDraft([...actions, { type: formType, sku: selected, fromDc: from, toDc: to, mode, week, units }]);
    } else {
      if (!poId) { setError("Choose a purchase order line."); return; }
      setShowChanges(true);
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
      setSavedEdit(submitted);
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
  const [navigation, setNavigation] = useState<{ step: number } | null>(null);
  useLayoutEffect(() => {
    if (!navigation) return;
    const target = document.getElementById(["", "regional-issues", "portfolio", "draft", "results"][navigation.step]);
    target?.focus({ preventScroll: true });
    target?.scrollIntoView({ behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "instant" : "smooth", block: "start" });
  }, [navigation]);
  function goToStep(step: number) {
    setActiveStep(step);
    setNavigation({ step });
  }
  const [riskTarget, setRiskTarget] = useState<{ risk: PromotionRisk; view: string } | null>(null);
  useEffect(() => {
    if (!riskTarget || selected !== riskTarget.risk.sku || dc !== riskTarget.risk.dc) return;
    if (riskTarget.view === "baseline" && detail?.sku.id !== selected) return;
    const row = document.getElementById(`${riskTarget.view}-week-${riskTarget.risk.week}`);
    if (row) {
      row.focus({ preventScroll: true });
      row.scrollIntoView({ block: "center" });
      setRiskTarget(null);
    }
  }, [riskTarget, selected, dc, detail]);

  function openPromotion(risk: PromotionRisk) {
    setSelected(risk.sku);
    setDc(risk.dc);
    setProductChosen(true);
    setIssue(null);
    setSelectedIssue(null);
    setQuery("");
    setCategory("all");
    setActiveStep(comparison ? 4 : 3);
    setRiskTarget({ risk, view: comparison ? "planned" : "baseline" });
  }
  function clearProduct() {
    setSelected(""); setDetail(null); setProductChosen(false); setSelectedIssue(null); setShowChanges(false); setDetailError(""); setActiveStep(2);
  }
  function openIssue(region: string, kind: "all" | "shortage" | "overflow" | "eol") {
    clearProduct();
    setIssue({ region, kind }); setQuery(""); setCategory("all");
    setProductChosen(false); goToStep(2);
  }
  function chooseProduct(sku: string) {
    setSelected(sku); setSelectedIssue(issue); setProductChosen(true); setShowChanges(false);
    if (issue && issue.region !== "all") {
      setDc(issue.region); setFormType("TRANSFER");
      if (issue.kind === "shortage") { setTo(issue.region); if (from === issue.region) setFrom(portfolio!.dcs.find(d => d !== issue.region)!); }
      else { setFrom(issue.region); if (to === issue.region) setTo(portfolio!.dcs.find(d => d !== issue.region)!); }
    }
    goToStep(3);
  }
  const issueLabel = (kind: string) => ({ all: "All issues", shortage: "Demand shortfall", overflow: "Extra storage cost", eol: "End-of-life stock" }[kind] || "All issues");
  const regionalValue = (p: Product) => p.regions?.find(r => r.dc === issue?.region);
  const changeFilter = (region: string, kind: "all" | "shortage" | "overflow" | "eol") => {
    clearProduct(); setIssue(region === "all" && kind === "all" ? null : { region, kind });
  };
  const products = useMemo(() => {
    const filtered = portfolio?.products.filter(p => {
      const regions = (p.regions || []).filter(r => !issue || issue.region === "all" || r.dc === issue.region);
      return (!issue || issue.kind === "all" || regions.some(r => issue.kind === "shortage" ? r.shortUnits > 0 : issue.kind === "overflow" ? r.overflowCost > 0 : r.eolProducts > 0))
        && `${p.sku.id} ${p.sku.name}`.toLowerCase().includes(query.toLowerCase())
        && (category === "all" || p.sku.category === category);
    }) || [];
    const score = (p: Product) => (p.regions || []).filter(r => issue?.region === "all" || r.dc === issue?.region)
      .reduce((sum,r) => sum + (issue?.kind === "shortage" ? r.shortUnits : issue?.kind === "eol" ? r.eolProducts : r.overflowCost), 0);
    return issue ? filtered.sort((a,b) => score(b)-score(a) || a.sku.id.localeCompare(b.sku.id)) : filtered;
  }, [portfolio, issue, query, category]);
  const rows = (detail?.balances || []).filter(b => b.dc === dc);
  const projectedRows = (comparison?.balances || []).filter(b => b.sku === selected && b.dc === dc);
  const planned = comparison?.planned;
  const outcomeRegion = selectedIssue?.region !== "all" ? selectedIssue?.region : undefined;
  const beforeShort = outcomeRegion ? portfolio?.baseline.regions.find(r=>r.dc===outcomeRegion)?.shortUnits ?? 0 : (portfolio?.baseline.demandUnits ?? 0)-(portfolio?.baseline.fulfilledUnits ?? 0);
  const afterShort = outcomeRegion ? planned?.regions.find(r=>r.dc===outcomeRegion)?.shortUnits ?? 0 : (planned?.demandUnits ?? 0)-(planned?.fulfilledUnits ?? 0);
  const shortChange = beforeShort - afterShort;
  const history = detail?.history.filter(h => h.region_dc === dc) || [];
  const historyStats = detail?.historySummary.find(h => h.dc === dc);

  return <div className="shell"><a className="skip-link" href="#main-content">Skip to workbench</a>
    <div className="workspace">
    <main id="main-content">
      <div className="page-heading planner-header"><h1>Inventory planner</h1>{!assistant && <button disabled={!portfolio} aria-controls="planner-assistant"
        onClick={() => { setAssistant(true); requestAnimationFrame(() => document.getElementById("planner-question")?.focus()); }}>Open AI assistant</button>}</div>
      {portfolio && <FinancialOverview baseline={comparison?.baseline ?? portfolio.baseline} planned={planned} savings={comparison?.netSavings} openPromotion={openPromotion}/>}
      {(comparison?.ruleStatus ?? portfolio?.ruleStatus) === "PENDING_EXTRACTION" && <p role="status" className="planning-notice">
        Starter message review is pending. Simulations are provisional and approval is blocked. Refresh to check progress.
      </p>}
      {portfolio && <section id="planner-assistant" className="panel chat-panel" hidden={!assistant}>
        <div className="chat-heading"><h2>Planning assistant</h2><button onClick={() => setAssistant(false)}>Hide AI assistant</button></div>
        <PlannerChat snapshotId={portfolio.snapshotId} actions={actions} version={version.current}
          onApply={(additions, previewVersion, removeIndices = []) => {
            if (previewVersion !== version.current) return;
            const removed = new Set(removeIndices);
            const proposed = [...actions.filter((_, i) => !removed.has(i)), ...additions];
            const action = additions[0] ?? actions[removeIndices[0]];
            setSelected(action.sku!); setDc(action.toDc!); setSelectedIssue(null); setShowChanges(true);
            updateDraft(proposed);
            void simulate(proposed);
          }}/>
      </section>}
      <section aria-labelledby="allocation-workbench-title">
      <h2 id="allocation-workbench-title" className="workbench-heading">Allocation workbench</h2>
      <nav className="workflow-nav" aria-label="Planning progress"><ol className="workflow-steps">
        {["Regional issues", "Choose product", "Adjustments", "Results"].map((label, index) => {
          const step = index + 1;
          const complete = step === 1 ? !!issue : step === 2 ? productChosen : step === 3 ? !!comparison && status === "current" : false;
          const available = !!portfolio && (step < 3 || (step === 3 ? productChosen : !!comparison && status === "current"));
          return <li key={step} className={complete ? "step-complete" : ""}>
            <button type="button" disabled={!available} aria-current={activeStep === step ? "step" : undefined} aria-label={`${step}. ${label}${complete ? ", completed" : ""}`} onClick={() => goToStep(step)}>
              <span className="step-dot" aria-hidden="true">{complete ? "✓" : step}</span><span className="step-label">{label}</span>
            </button>
          </li>;
        })}
      </ol></nav>
      {error && !portfolio && <div className="error" role="alert">{error} {!portfolio && <button onClick={load}>Retry connection</button>}</div>}
      {loading && !portfolio && <div className="empty" role="status">Loading inventory and baseline results…</div>}
      {portfolio && <>
<section className="panel regional-issues" id="regional-issues" tabIndex={-1} aria-labelledby="regional-title">
 <div className="section-heading"><div><h2 id="regional-title">1. Find a regional issue</h2><p>Without adjustments · W34–W41 · select a value to see affected products</p></div></div>
 <div className="table-scroll"><table><thead><tr><th>Region / warehouse</th><th className="numeric">Demand shortfall (units)</th><th className="numeric">Extra storage cost ($)</th><th className="numeric" title="Distinct end-of-life products with stock on hand at the start of W34">End-of-life products</th></tr></thead><tbody>
 {portfolio.baseline.regions.map(region => <tr key={region.dc} className={issue?.region === region.dc ? "selected-row" : ""}><th scope="row">{region.dc}</th>
 <td className="numeric">{region.shortUnits > 0 ? <button className="issue-link" aria-label={`${region.dc} demand shortfall: ${count(region.shortUnits)} units`} aria-pressed={issue?.region === region.dc && issue.kind === "shortage"} onClick={() => openIssue(region.dc,"shortage")}>{count(region.shortUnits)}</button> : "0"}</td>
 <td className="numeric">{region.overflowCost > 0 ? <button className="issue-link" aria-label={`${region.dc} extra storage cost: ${money(region.overflowCost)}`} aria-pressed={issue?.region === region.dc && issue.kind === "overflow"} onClick={() => openIssue(region.dc,"overflow")}>{money(region.overflowCost)}</button> : money(0)}</td><td className="numeric">{region.eolProducts > 0 ? <button className="issue-link" aria-label={`${region.dc} end-of-life products: ${region.eolProducts}`} aria-pressed={issue?.region === region.dc && issue.kind === "eol"} onClick={() => openIssue(region.dc,"eol")}>{count(region.eolProducts)}</button> : "0"}</td></tr>)}
 </tbody></table></div><p className="item-notes">Demand shortfall is demand that available stock cannot meet. Extra storage cost is charged on stock above 10 weeks of average demand, not necessarily a physically full warehouse. End-of-life counts include only products with stock on hand at the start of W34.</p>
 </section><div className={`planning-grid ${selected ? "" : "awaiting-product"}`}>        <section className="panel portfolio" id="portfolio" tabIndex={-1}><div className="section-heading"><div><h2>2. Choose an affected product</h2></div><span>{issue ? `${products.length} affected products` : `${products.length} of ${portfolio.products.length} products`}</span></div>{selected && <div className="selection-summary"><span>Selected: <strong>{selected}</strong></span><button onClick={clearProduct}>Clear selection</button></div>}<div className="filters"><label>Find a product<input value={query} onChange={e => setQuery(e.target.value)} placeholder="SKU or product name" type="search"/></label><label className={issue && issue.region !== "all" ? "active-filter" : ""}>Region<select aria-label="Region" value={issue?.region || "all"} onChange={e => changeFilter(e.target.value, issue?.kind || "all")}><option value="all">All regions</option>{portfolio.dcs.map(region => <option key={region}>{region}</option>)}</select></label><label className={issue && issue.kind !== "all" ? "active-filter" : ""}>Issue<select aria-label="Issue" value={issue?.kind || "all"} onChange={e => changeFilter(issue?.region || "all", e.target.value as "all" | "shortage" | "overflow" | "eol")}><option value="all">All issues</option><option value="shortage">Demand shortfall</option><option value="overflow">Extra storage cost</option><option value="eol">End-of-life stock</option></select></label><label>Category<select value={category} onChange={e => setCategory(e.target.value)}><option value="all">All categories</option>{[...new Set(portfolio.products.map(p => p.sku.category))].sort().map(c => <option key={c}>{c}</option>)}</select></label>{issue && <button className="reset-filters" onClick={() => {clearProduct();setIssue(null);setQuery("");setCategory("all");}}>Show all products</button>}</div><p className="scroll-hint" id="portfolio-scroll-hint">Scroll horizontally to view shortage and cost columns →</p><div className="table-scroll product-table" tabIndex={0} role="region" aria-label="Product selection table" aria-describedby="portfolio-scroll-hint"><table><thead><tr><th>Product</th><th>Category / lifecycle</th><th className="numeric">Demand shortfall (units)</th><th className="numeric">Extra storage cost ($)</th>{issue?.kind === "eol" && <th className="numeric" title="Stock on hand at the start of W34">Stock on hand (units)</th>}<th className="numeric">Cost across all regions</th><th className="product-action">Select</th></tr></thead><tbody>{products.map(p => <tr key={p.sku.id} className={selected === p.sku.id ? "selected-row" : ""}><td><div className="product-name"><strong>{p.sku.id}</strong><span>{p.sku.name}</span></div></td><td data-label="Category / lifecycle">{p.sku.category}<small>{p.sku.lifecycle}</small></td><td data-label="Demand shortfall (units)" className={`numeric ${p.shortUnits ? "negative" : ""}`}>{count(issue && issue.region !== "all" ? regionalValue(p)?.shortUnits ?? 0 : p.shortUnits)}</td><td data-label="Extra storage cost" className="numeric">{money(issue && issue.region !== "all" ? regionalValue(p)?.overflowCost ?? 0 : (p.regions || []).reduce((sum,r)=>sum+r.overflowCost,0))}</td>{issue?.kind === "eol" && <td data-label="Stock on hand (units)" className="numeric">{count((p.regions || []).filter(r=>!issue || issue.region === "all" || r.dc === issue.region).reduce((sum,r)=>sum+r.stockOnHand,0))}</td>}<td data-label="Cost across all regions" className="numeric">{money(p.totalCost)}</td><td className="product-action"><button className="product-link choose-product" data-sku={p.sku.id} onClick={() => chooseProduct(p.sku.id)} aria-label={`Choose ${p.sku.id}`} aria-pressed={selected === p.sku.id}>{selected === p.sku.id ? "Selected" : "Choose"}</button></td></tr>)}</tbody></table>{products.length === 0 && <div className="empty">No products match these filters.</div>}</div></section>
{selected && <>        <section className="current-inventory" id="item"><div className="panel item-panel"><div className="section-heading"><div><div className="eyebrow">Current inventory by warehouse</div><h2>{detail?.sku.name || selected}</h2><p>{selected} · {detail?.sku.lifecycle || "Loading"}</p></div><span className="status-pill">Without adjustments</span></div>{detailError && <p className="error" role="alert">{detailError}</p>}<div className="dc-tabs" aria-label="Distribution center">{portfolio.dcs.map(d => <button key={d} onClick={() => setDc(d)} aria-pressed={dc === d}>{d}</button>)}</div><p className="scroll-hint" id="inventory-scroll-hint">Scroll horizontally to view all inventory columns →</p><div className="table-scroll inventory-scroll" tabIndex={0} role="region" aria-label="Weekly inventory table" aria-describedby="inventory-scroll-hint"><table className="waterfall"><colgroup><col className="week-column"/><col/><col/><col className="transfer-column"/><col/><col/><col/><col/></colgroup><caption>Eight-week inventory without adjustments · {dc}</caption><thead><tr><th>Week</th><th>Opening</th><th>Factory in</th><th>Transfer in / out</th><th>Demand</th><th>Short</th><th>Ending</th><th title="Weeks of supply">Weeks of supply</th></tr></thead><tbody>{rows.map(r => <tr key={r.week} id={`baseline-week-${r.week}`} tabIndex={-1}><th scope="row"><span className="week-label">W{r.week}{portfolio.promotionWeeks?.includes(r.week) && <small>Promo</small>}</span></th><td>{count(r.opening)}</td><td>{count(r.factoryReceipts)}</td><td>{count(r.transferIn)} / {count(r.transferOut)}</td><td>{count(r.demand)}</td><td className={r.shortUnits ? "negative" : ""}>{count(r.shortUnits)}</td><td>{count(r.ending)}</td><td>{r.wos === null ? r.ending > 0 ? "Unbounded" : "—" : r.wos.toFixed(1)}</td></tr>)}</tbody></table></div><div className="item-notes">Same-week receipts can satisfy retail demand, but cannot fund another outbound transfer. Weeks of supply uses this product/warehouse’s eight-week average demand.</div>
          <WeeklyCosts rows={rows} label="Baseline weekly costs"/>
          <details><summary>104-week retailer history · {dc}</summary><div className="history-summary"><span>Valid POS weeks <strong>{historyStats?.validSellOutWeeks ?? "—"} / 104</strong></span><span>Average sell-out <strong>{historyStats?.averageSellOut?.toFixed(1) ?? "No valid feeds"}</strong></span><span>Recent six weeks <strong>{historyStats?.recentSixWeekAverageSellOut?.toFixed(1) ?? "No valid feeds"}</strong><small>{historyStats?.recentValidWeeks} valid observations</small></span></div><HistoryChart rows={history}/><div className="table-scroll history-table"><table><thead><tr><th>Week</th><th className="numeric">Sell-in</th><th className="numeric">Consumer sell-out</th><th>EDI status</th></tr></thead><tbody>{history.map(h => <tr key={h.week}><td>{h.week}</td><td className="numeric">{count(Number(h.sell_in_units))}</td><td className="numeric">{h.edi_feed_status === "MISSING_FEED" ? "Missing · excluded" : count(Number(h.sell_out_units))}</td><td>{h.edi_feed_status}</td></tr>)}</tbody></table></div></details>
          <details><summary>Open factory PO lines · {detail?.purchaseOrders.length || 0}</summary><div className="table-scroll history-table"><table><thead><tr><th>PO / DC</th><th>Arrival</th><th className="numeric">Units</th><th>Status</th><th>Pull / defer</th></tr></thead><tbody>{detail?.purchaseOrders.map(p => <tr key={p.id}><td>{p.id}<small>{p.dc}</small></td><td>W{p.week}</td><td className="numeric">{count(p.units)}</td><td>{p.status}</td><td>{p.canPull ? "Allowed" : "Locked"} / {p.canDefer ? "Allowed" : "Locked"}</td></tr>)}</tbody></table></div></details>
        </div></section><aside className="panel draft-panel" id="draft" tabIndex={-1}><div className="section-heading"><h2>3. Add adjustments</h2>{showChanges && <span aria-live="polite">{actions.length} {actions.length === 1 ? "action" : "actions"}</span>}</div><form onSubmit={addAction}><label>Action<select aria-label="Action" value={formType} onChange={e => { setFormType(e.target.value as Action["type"]); setPoId(""); }}><option value="TRANSFER">Move stock between warehouses</option><option value="PULL_FORWARD">Bring a purchase order forward one week</option><option value="DEFER">Delay a purchase order until after W41</option></select></label><p className="muted">Product: <strong>{selected}</strong>{selectedIssue && <> · {selectedIssue.region}<br/>{`Selected from: ${issueLabel(selectedIssue.kind).toLowerCase()}.`}</>}</p>{formType === "TRANSFER" ? <><div className="form-pair"><label>From<select aria-label="From" value={from} onChange={e => setFrom(e.target.value)}>{portfolio.dcs.map(d => <option key={d}>{d}</option>)}</select></label><label>To<select aria-label="To" value={to} onChange={e => setTo(e.target.value)}>{portfolio.dcs.map(d => <option key={d}>{d}</option>)}</select></label></div><div className="form-pair"><label>Ship week<select aria-label="Ship week" value={week} onChange={e => setWeek(Number(e.target.value))}>{Array.from({length:8},(_,i)=>i+34).map(w => <option value={w} key={w}>W{w}</option>)}</select></label><label>Mode<select aria-label="Mode" value={mode} onChange={e => setMode(e.target.value)}><option value="Standard_LTL">Standard</option><option value="Expedited_Team">Expedited</option></select></label></div></> : <label>Purchase order<select aria-label="Purchase order" value={poId} onChange={e => setPoId(e.target.value)} required><option value="">Select a PO</option>{[dc, ...portfolio.dcs.filter(region => region !== dc)].map(region => <optgroup key={region} label={`${region}${region === dc ? " · selected region" : ""}`}>{(detail?.purchaseOrders || []).filter(p => p.dc === region).map(p => <option key={p.id} value={p.id} disabled={formType === "PULL_FORWARD" ? !p.canPull : !p.canDefer}>{p.id} · {p.dc} · W{p.week} · {p.units} units{(formType === "PULL_FORWARD" ? !p.canPull : !p.canDefer) ? " · locked" : ""}</option>)}</optgroup>)}</select></label>}<label>Quantity<input type="number" min="1" max="1000000" step="1" value={units} onChange={e => setUnits(Number(e.target.value))} required/></label><button className="secondary full-width add-to-draft" type="submit">Add adjustment</button></form><p className="draft-status action-help">{formType === "TRANSFER" ? "Standard arrives next week; expedited arrives in the ship week." : formType === "PULL_FORWARD" ? "Move the selected quantity one week earlier. Locked orders cannot be changed; adjustment fees may apply." : "Move the selected quantity beyond W41. This postpones delivery; it does not cancel the order."}</p>{!showChanges && actions.length > 0 && <button className="full-width review-existing" onClick={() => setShowChanges(true)}>Review existing changes ({actions.length})</button>}{error && <div className="error draft-error" role="alert">{error}</div>}{showChanges && actions.length > 0 && <><h3 className="proposed-title">Proposed changes</h3><ol className="actions">{actions.map((a,i) => <li key={i}><div><strong>{a.type === "TRANSFER" ? `${a.units} units · ${a.sku}` : `${a.type === "DEFER" ? "Defer" : "Pull"} ${a.units} units`}</strong><small>{a.type === "TRANSFER" ? `${a.fromDc} → ${a.toDc} · W${a.week}` : a.poId}</small><small>{a.mode === "Standard_LTL" ? "Standard shipping" : a.mode === "Expedited_Team" ? "Expedited shipping" : ""}</small></div><button onClick={() => updateDraft(actions.filter((_,j)=>i!==j))} aria-label={`Remove action ${i+1}`}>Remove</button></li>)}</ol><button className="primary full-width" disabled={status === "calculating"} onClick={() => void simulate()}>{status === "calculating" ? "Simulating eight weeks…" : "Simulate changes"}</button><p className="draft-status" role="status">{status === "current" ? "Simulation current" : status === "stale" ? "Changes added. Simulate again to refresh results." : "Simulate to compare these changes."}</p><div className="draft-tools"><button onClick={saveServerDraft} disabled={saving || draftLoadFailed}>{saving ? "Saving…" : "Save plan"}</button><button onClick={exportDraft}>Download plan (JSON)</button></div><button className="clear-changes" onClick={() => updateDraft([])}>Clear all changes</button><p className="draft-status">Save plan keeps an editable copy you can reopen using this page’s URL. Download exports a JSON file.</p><small className="muted">{storageNotice || "Draft actions stay on this device. No order has been approved."}</small></>}</aside></>}</div>
{comparison && status === "current" && <><section id="results" tabIndex={-1} aria-labelledby="results-title"><div className="section-heading"><div><h2 id="results-title">4. Review results</h2><p>All products · eight-week impact compared with making no changes</p></div></div><p className="outcome-summary" role="status">{outcomeRegion || "Overall"} demand shortfall {shortChange === 0 ? "is unchanged" : `${shortChange > 0 ? "reduced" : "increased"} by ${count(Math.abs(shortChange))} units`}. Across the full plan: {comparison.netSavings >= 0 ? "estimated savings" : "additional cost"} of {money(Math.abs(comparison.netSavings))}.</p><p className="planning-notice">Approval records these instructions for leadership review.</p>        <ApprovalPanel key={version.current+"-"+comparison.ruleVersion} id={serverDraft?.id} draftVersion={serverDraft?.version}
          ruleVersion={comparison.ruleVersion} ready={comparison.ruleStatus==="VERIFIED"} checks={comparison.financeChecks} saved={savedEdit===version.current}
          saving={saving} save={saveServerDraft} refresh={()=>setLedgerRevision(v=>v+1)}/>
        {comparison.warnings.map(w=><p key={w} role="status">{w}</p>)}
        <section className="metrics" aria-label="Eight-week summary">
          <div><span>Cost without changes</span><strong>{money(comparison.baseline.totalCost)}</strong><small>Eight-week cost + lost margin</small></div>
          <div><span>Cost with changes</span><strong>{planned ? money(planned.totalCost) : "—"}</strong><small>Eight-week simulated cost</small></div>
          <div><span>Estimated savings</span><strong className={comparison ? comparison.netSavings >= 0 ? "positive" : "negative" : ""}>{comparison ? money(comparison.netSavings) : "—"}</strong><small>Cost without changes minus cost with changes</small></div>
          <div><span>Demand fulfilled</span><strong>{percent((planned || portfolio.baseline).fillRate)}</strong><small>{count((planned || portfolio.baseline).demandUnits - (planned || portfolio.baseline).fulfilledUnits)} unfilled units</small></div>
        </section>
        <section className="bridge-region"><div className="panel"><div className="section-heading"><h2>Cost comparison</h2><span>W34—W41 · USD</span></div><table><thead><tr><th>Cost component</th><th className="numeric">Without changes</th><th className="numeric">With changes</th></tr></thead><tbody>{costLabels.map(([key, label]) => <tr key={key}><td>{label}</td><td className="numeric">{money(comparison.baseline.costs[key])}</td><td className="numeric">{planned ? money(planned.costs[key]) : "—"}</td></tr>)}</tbody></table></div><div className="panel horizon"><div className="section-heading"><h2>Inventory impact</h2><span>{planned ? "Proposed" : "Baseline"}</span></div><dl><div><dt>Warehouse-weeks with shortages</dt><dd>{(planned || portfolio.baseline).stockoutDcWeeks} / 40</dd></div><div><dt>Warehouse-weeks with excess stock</dt><dd>{(planned || portfolio.baseline).overflowDcWeeks} / 40</dd></div><div><dt>Units in transit after W41</dt><dd>{count((planned || portfolio.baseline).terminalInTransitUnits)}</dd></div><div><dt>PO units deferred beyond W41</dt><dd>{count((planned || portfolio.baseline).deferredUnits)}</dd></div></dl><p className="muted">Deferrals postpone supply; they do not cancel the order or eliminate its future costs.</p></div></section>
        <section className="panel portfolio" aria-label="Impact by warehouse">
          <div className="section-heading"><h2>Impact by warehouse</h2><span>{planned ? "Simulated draft" : "Baseline"} · W34–W41</span></div>
          <div className="table-scroll"><table>
            <thead><tr><th>Distribution center</th><th className="numeric">Demand shortfall (units)</th><th className="numeric">Extra storage cost ($)</th></tr></thead>
            <tbody>{(planned || portfolio.baseline).regions.map(region => <tr key={region.dc}>
              <th scope="row">{region.dc}</th><td className="numeric">{count(region.shortUnits)}</td>
              <td className="numeric">{money(region.overflowCost)}</td>
            </tr>)}</tbody>
          </table></div>
        </section>
{selected && <section className="panel"><div className="section-heading"><h2>Projected inventory · {selected} · {dc}</h2></div><p className="scroll-hint">Scroll horizontally to view all inventory columns →</p><div className="table-scroll inventory-scroll" tabIndex={0} role="region" aria-label="Projected inventory table" ><table className="waterfall"><colgroup><col className="week-column"/><col/><col/><col className="transfer-column"/><col/><col/><col/><col/></colgroup><caption>Projected inventory · {dc}</caption><thead><tr><th>Week</th><th>Opening</th><th>Factory in</th><th>Transfer in / out</th><th>Demand</th><th>Short</th><th>Ending</th><th title="Weeks of supply">Weeks of supply</th></tr></thead><tbody>{projectedRows.map(r => <tr key={r.week} id={`planned-week-${r.week}`} tabIndex={-1}><th scope="row"><span className="week-label">W{r.week}{portfolio.promotionWeeks?.includes(r.week) && <small>Promo</small>}</span></th><td>{count(r.opening)}</td><td>{count(r.factoryReceipts)}</td><td>{count(r.transferIn)} / {count(r.transferOut)}</td><td>{count(r.demand)}</td><td className={r.shortUnits ? "negative" : ""}>{count(r.shortUnits)}</td><td>{count(r.ending)}</td><td>{r.wos === null ? r.ending > 0 ? "Unbounded" : "—" : r.wos.toFixed(1)}</td></tr>)}</tbody></table></div><WeeklyCosts rows={projectedRows} label="Planned weekly costs"/></section>}</section></>}
        <AllocationLedger revision={ledgerRevision}/>
        <footer><button onClick={() => setMessageReview(!messageReview)} aria-expanded={messageReview}>Review operations messages</button><details><summary>Technical details &amp; sources</summary><p className="backend-version">Backend {portfolio.backendVersion ?? "version unavailable"}</p><p>Snapshot <code>{portfolio.snapshotId.slice(0,12)}</code> · engine {portfolio.engineVersion}</p>{Object.entries(portfolio.sourceCounts).map(([file,n])=><div key={file}><code>{file}</code> — {count(n)} records</div>)}</details></footer>
      </>}
      </section>
    </main></div>
    {messageReview && <aside className="assistant" aria-label="Operations message review"><div className="section-heading"><h2>Operations message review</h2><button onClick={()=>setMessageReview(false)}>Close</button></div><AddOpsMessage published={()=>{version.current++;setComparison(null);setStatus(actions.length?"stale":"idle");void load();}}/><MessageReview /><button onClick={()=>{setMessageReview(false);document.getElementById("draft")?.scrollIntoView({behavior:"smooth"});}}>Continue with manual planning</button></aside>}
  </div>;
}
function FinancialOverview({ baseline, planned, savings, openPromotion }: {
  baseline: Summary; planned?: Summary; savings?: number; openPromotion: (risk: PromotionRisk) => void
}) {
  const risks = (planned ?? baseline).promotionRisks ?? [];
  const riskButton = (risk: PromotionRisk) => (
    <button key={risk.promoId} type="button" onClick={() => openPromotion(risk)}>
      {risk.sku} · {risk.dc} · W{risk.week} · {count(risk.shortUnits)} units short · {risk.placement}
    </button>
  );
  const metrics = [
    ["Eight-week cost", money(baseline.totalCost), planned && money(planned.totalCost)],
    ["Demand fulfilled", percent(baseline.fillRate), planned && percent(planned.fillRate)],
    ["Stockout DC-weeks", count(baseline.stockoutDcWeeks), planned && count(planned.stockoutDcWeeks)],
    ["Overflow DC-weeks", count(baseline.overflowDcWeeks), planned && count(planned.overflowDcWeeks)],
  ];
  return <section className="panel" aria-label="Portfolio financial overview">
    <div className="section-heading"><h2>Portfolio financial overview</h2><span>W34–W41 · all warehouses</span></div>
    <div className="table-scroll"><table><thead><tr><th>Measure</th><th>Baseline</th><th>Planned</th></tr></thead>
      <tbody>{metrics.map(([label, before, after]) => <tr key={label}><th scope="row">{label}</th><td>{before}</td><td>{after ?? "—"}</td></tr>)}
        <tr><th scope="row">Net allocation savings</th><td>—</td><td>{savings === undefined ? "—" : money(savings)}</td></tr>
      </tbody></table></div>
    {risks.length > 0 && <section className="promotion-risks" aria-label="Zero-grace promotion shortages">
      <h3>Promotion shortfall · no grace period</h3>
      <p>{planned ? "Simulated plan" : "Baseline"} · Select a promotion to see its inventory for that week.</p>
      {riskButton(risks[0])}
      {risks.length > 1 && <details><summary>{risks.length - 1} more affected promotions</summary>
        {risks.slice(1).map(riskButton)}
      </details>}
    </section>}
    <details><summary>Cost components</summary><table><thead><tr><th>Component</th><th>Baseline</th><th>Planned</th></tr></thead>
      <tbody>{costLabels.map(([key,label]) => <tr key={key}><th scope="row">{label}</th><td>{money(baseline.costs[key])}</td><td>{planned ? money(planned.costs[key]) : "—"}</td></tr>)}</tbody></table></details>
  </section>;
}

function WeeklyCosts({ rows, label }: { rows: Balance[]; label: string }) {
  const dollars = new Intl.NumberFormat("en-US", {style:"currency", currency:"USD"});
  return <details><summary>{label}</summary><div className="table-scroll"><table aria-label={label}>
    <thead><tr><th>Week</th>{costLabels.map(([key, name]) => <th key={key}>{name}</th>)}</tr></thead>
    <tbody>{rows.map(row => <tr key={row.week}><th scope="row">W{row.week}</th>
      {costLabels.map(([key]) => <td key={key}>{dollars.format(row.costs[key])}</td>)}</tr>)}</tbody>
  </table></div></details>;
}

function HistoryChart({ rows }: { rows: History[] }) {
  if (!rows.length) return null;
  const max=Math.max(1,...rows.map(r=>Number(r.sell_in_units)),...rows.filter(r=>r.edi_feed_status!=="MISSING_FEED").map(r=>Number(r.sell_out_units)));
  const x=(i:number)=>40+i*600/Math.max(1,rows.length-1),y=(n:number)=>150-n/max*125;
  const sellIn=rows.map((r,i)=>`${i?"L":"M"}${x(i)},${y(Number(r.sell_in_units))}`).join(" ");
  let gap=true;const sellOut=rows.map((r,i)=>{if(r.edi_feed_status==="MISSING_FEED"){gap=true;return "";}const segment=`${gap?"M":"L"}${x(i)},${y(Number(r.sell_out_units))}`;gap=false;return segment;}).join(" ");
  return <div className="history-chart"><div className="chart-legend"><span>— Sell-in</span><span className="positive">— Consumer sell-out</span><span>Gaps = missing EDI feed</span></div><svg viewBox="0 0 680 185" role="img" aria-label="104-week sell-in and consumer sell-out history, with missing EDI observations shown as gaps"><line x1="40" y1="150" x2="640" y2="150" stroke="var(--border)"/><text x="4" y="28">{max}</text><text x="20" y="153">0</text><path d={sellIn} fill="none" stroke="var(--ink)" strokeWidth="2"/><path d={sellOut} fill="none" stroke="var(--positive)" strokeWidth="2"/><text x="40" y="177">{rows[0].week}</text><text x="640" y="177" textAnchor="end">{rows[rows.length-1].week}</text></svg></div>;
}
