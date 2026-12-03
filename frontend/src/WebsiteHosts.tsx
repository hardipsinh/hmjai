import { useEffect, useRef, useState } from "react";
import { api, friendlyError } from "./api";

export default function WebsiteHosts() {
  const [value, setValue] = useState("");
  const [saved, setSaved] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const live = useRef(true);
  async function load() {
    setLoading(true);
    setError("");
    try {
      const result = await api<{ hosts: string[] }>("/admin/knowledge-policy");
      if (live.current) {
        const text = (result.hosts ?? []).join("\n");
        setValue(text);
        setSaved(text);
      }
    } catch (failure) {
      if (live.current) setError(friendlyError(failure));
    } finally {
      if (live.current) setLoading(false);
    }
  }
  useEffect(() => {
    live.current = true;
    void load();
    return () => { live.current = false; };
  }, []);
  async function save(event: React.FormEvent) {
    event.preventDefault();
    setSaving(true);
    setError("");
    setNotice("");
    try {
      const hosts = value.split(/[\s,]+/).filter(Boolean);
      const result = await api<{ hosts: string[] }>("/admin/knowledge-policy", {
        method: "PUT", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ hosts }),
      });
      if (live.current) {
        const text = result.hosts.join("\n");
        setValue(text);
        setSaved(text);
        setNotice("Website hosts saved and applied immediately. You can now add matching pages to the Knowledge library.");
      }
    } catch (failure) {
      if (live.current) setError(friendlyError(failure));
    } finally {
      if (live.current) setSaving(false);
    }
  }
  return <section className="website-hosts" aria-labelledby="website-hosts-title">
    <h3 id="website-hosts-title">Knowledge access</h3>
    <p className="field-help">Approve websites for the Knowledge library and Online-assisted chat.
      Changes apply when saved. No application restart or model activation is needed.</p>
    <form className="admin-form" onSubmit={(event) => void save(event)}>
      <label htmlFor="approved-hosts">Approved website hosts</label>
      <textarea id="approved-hosts" rows={4} value={value} disabled={loading || saving}
        placeholder={"openjdk.org\ndocs.spring.io"} spellCheck={false}
        onChange={(event) => { setValue(event.target.value); setNotice(""); }}
        aria-describedby="approved-hosts-help" />
      <p id="approved-hosts-help" className="field-help">One exact hostname per line or separated by commas.
        Enter docs.spring.io, without https:// or a path. Subdomains need their own entry.
        An empty list blocks new website downloads. Only public HTTPS pages are supported.</p>
      <button className="primary-button" type="submit" disabled={loading || saving || value === saved}>
        {saving ? "Saving website hosts…" : "Save website hosts"}
      </button>
    </form>
    {loading && <p className="field-help" role="status">Loading website hosts…</p>}
    {notice && <p className="admin-notice" role="status">{notice}</p>}
    {error && <><p className="error-text" role="alert">{error}</p>
      <button type="button" className="secondary-button" onClick={() => void load()}>Reload website hosts</button></>}
  </section>;
}
