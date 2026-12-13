import { useRef, useState, useEffect } from "react";

export type FinanceCheck = { week: number; spend: number; threshold: number; source: string };
type Line = { instruction: string; sku: string; po: string | null; origin: string | null; destination: string;
  mode: string | null; units: number; actionWeek: number; originalArrival: number | null; plannedArrival: number | null; fee: number };
type Entry = { approvalId: string; draftVersion: number; ruleVersion: number; reviewer: string; signOff: string;
  approvedAt: string; netSavings: number; audit: { lines: Line[]; financeChecks: FinanceCheck[] } };
const dollars = (value: number) => value.toLocaleString("en-US", {style:"currency",currency:"USD"});

export function ApprovalPanel({ id, draftVersion, ruleVersion, checks, saved, saving, ready, save, refresh }:{
  id?: string; draftVersion?: number; ruleVersion: number; checks: FinanceCheck[]; saved: boolean; saving: boolean;
  ready: boolean; save: () => void; refresh: () => void;
}) {
  const [name,setName]=useState("");
  const [note,setNote]=useState("");
  const [message,setMessage]=useState("");
  const [busy,setBusy]=useState(false);
  const [approved,setApproved]=useState(false);
  const attempt=useRef({payload:"",id:""});
  async function approve(e: React.FormEvent) {
    e.preventDefault();
    if(!id||!saved||busy||approved)return;
    setBusy(true);setMessage("");
    const payload={draftVersion,ruleVersion,reviewer:name.trim(),signOff:note.trim()};
    const fingerprint=JSON.stringify([id,payload]);
    if(attempt.current.payload!==fingerprint)attempt.current={payload:fingerprint,id:crypto.randomUUID()};
    try {
      const res=await fetch(`/api/drafts/${id}/approvals`,{method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({...payload,requestId:attempt.current.id})});
      const data=await res.json();
      if(!res.ok)throw new Error(data.violations?.[0]?.message||data.message||"Approval failed.");
      setApproved(true);setMessage("Approved and recorded in the allocation ledger.");refresh();
    } catch(e){setMessage((e as Error).message);} finally {setBusy(false);}
  }
  return <section className="panel approval-panel"><h2>Record approval</h2>
    {checks.map(c=><p key={c.week}>W{c.week} expedited freight is {dollars(c.spend)}. Executive sign-off is required above {dollars(c.threshold)} ({c.source}).</p>)}
    {!ready ? <p>Review unresolved operational rules before approval.</p> : !saved ?
      <button disabled={saving} onClick={save}>Save reviewed version</button> :
      <form onSubmit={approve}><label>Reviewer name<input required maxLength={120} value={name} onChange={e=>setName(e.target.value)}/></label>
      <label>{checks.length?"Executive sign-off note":"Approval note (optional)"}<textarea required={!!checks.length} maxLength={4000} value={note} onChange={e=>setNote(e.target.value)}
        placeholder={checks.length?"Explain avoided penalties, lost margin and the carrier limits behind expedited dispatch.":undefined}/></label>
      <button className="primary" disabled={busy||approved||!name.trim()|| (!!checks.length && !note.trim())}>{busy?"Recording…":"Approve plan"}</button></form>}
    <p role="status">{message}</p></section>;
}

export function AllocationLedger({ revision }:{ revision:number }) {
  const [rows,setRows]=useState<Entry[]>([]);
  const [status,setStatus]=useState("Loading approval history…");
  const [reload,setReload]=useState(0);
  useEffect(()=>{
    let active=true;
    fetch("/api/approvals",{cache:"no-store"}).then(async r=>{if(!r.ok)throw Error();return r.json();})
      .then((data:Entry[])=>{if(active){setRows(data);setStatus(data.length?"":"No approved plans yet.");}})
      .catch(()=>{if(active)setStatus("Approval history is unavailable.");});
    return ()=>{active=false;};
  },[revision,reload]);
  return <section className="panel approval-panel"><h2>Allocation ledger</h2><button onClick={()=>setReload(v=>v+1)}>Refresh history</button><p role="status">{status}</p>
    {rows.map(r=><details key={r.approvalId}><summary>{r.reviewer} · {dollars(r.netSavings)} net savings · {new Date(r.approvedAt).toLocaleString()}</summary>
      <p>Draft v{r.draftVersion} · Rules v{r.ruleVersion} · {r.approvalId}</p>{r.signOff && <p>{r.signOff}</p>}
      {r.audit.lines.map((l,i)=><p key={i}>{l.instruction} · {l.units} × {l.sku} · {l.po||l.origin} → {l.destination} · W{l.actionWeek} · arrival {l.plannedArrival===null?"after W41":`W${l.plannedArrival}`} · {l.mode} · {dollars(l.fee)}</p>)}
    </details>)}</section>;
}
