import { useRef, useState } from "react";

export function AddOpsMessage({ published }:{published:()=>void}) {
  const [body,setBody]=useState("");
  const [busy,setBusy]=useState(false);
  const [result,setResult]=useState("");
  const key=useRef("");
  async function submit(e:React.FormEvent){
    e.preventDefault();setBusy(true);setResult("");
    key.current ||= crypto.randomUUID();
    try{
      const res=await fetch("/api/ops-messages",{method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({requestId:key.current,body:body.trim()})});
      const data=await res.json();
      if(!res.ok)throw Error(data.message||"Extraction failed. Retry this message.");
      const rules=data.rules.map((r:{kind:string;quote:string})=>r.kind+" · "+r.quote).join("\n");
      setResult(`${data.messageId} · Rules v${data.ruleVersion}\n${rules||"No actionable rule."}`+
        (data.conflicts.length?`\nApproval blocked by ${data.conflicts.join(", ")}.`:""));
      setBody("");key.current="";published();
    }catch(e){setResult((e as Error).message);}finally{setBusy(false);}
  }
  return <section><h3>Add ops message</h3><form onSubmit={submit}><label>Operational update<textarea required maxLength={6000} disabled={busy} value={body}
    onChange={e=>{key.current="";setBody(e.target.value);}}/></label><button disabled={busy||!body.trim()}>{busy?"Extracting rules…":"Extract and publish"}</button></form>
    <p className="rule-result" role="status">{result}</p></section>;
}
