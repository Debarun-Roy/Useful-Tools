import { useEffect, useRef, useState } from 'react'
import { fetchMyEmotes, saveMyEmote, deleteMyEmote, fetchEmoteCatalog } from '../../api/apiClient'
import { ValueDialog } from './EmoteUtilsPage'
import { KINDS, CATEGORIES, scalarCount, byteCount, validateDraft, insertSequence } from './privateValidation'
import { rememberDraft, clearDraft, resumeDraft } from './draftMemory'
import styles from './EmoteUtilsPage.module.css'

const blank = { name: '', value: '', kind: 'ascii', categoryId: 'custom', tags: [] }
const errorText = response => {
  const code = response?.data?.errorCode
  return ({ DUPLICATE_VALUE: 'You already saved this exact expression. Review My creations.', QUOTA_EXCEEDED: 'Your library has 500 entries. Delete an entry before saving another.', RATE_LIMITED: `Too many attempts. Wait ${response.retryAfter || 60} seconds before trying again.`, REVISION_CONFLICT: 'This expression changed in another tab. Reload for review; your draft is preserved.', REVISION_EXHAUSTED: 'This expression cannot be edited again. Copy your draft before deleting it.', NOT_FOUND: 'This expression no longer exists. Your draft is preserved.', INVALID_VALUE: 'The exact expression does not meet the character rules.', INVALID_FIELD: 'Check the name, type, category and tags.', INVALID_BODY: 'The submitted fields could not be accepted.', DB_UNAVAILABLE: 'Storage is unavailable. Your draft is preserved.', TOOL_DISABLED: 'EmoteUtils has been disabled.', UNAUTHENTICATED: 'Your session expired. Sign in with the same account to resume your draft.' })[code] || 'The outcome is uncertain. Reload for review before attempting another write.'
}
function guardResponse(response) { if (response.status === 403) window.dispatchEvent(new Event('emote-availability')); if (!response.data?.success) throw response; return response.data.data }

export function EmoteWorkbench({ identity, isGuest, children, onSignIn }) {
  const [view, setView] = useState('catalog'), [editor, setEditor] = useState(null), [refresh, setRefresh] = useState(0)
  const resume = resumeDraft(identity), heading = useRef(null)
  function close() { const origin = editor?.origin; setEditor(null); requestAnimationFrame(() => (origin?.isConnected ? origin : heading.current)?.focus()) }
  return <>
    <nav className={styles.actions} aria-label="Expression views" ref={heading} tabIndex={-1}>
      <button aria-pressed={view === 'catalog'} onClick={() => setView('catalog')}>Catalog</button>
      <button aria-pressed={view === 'mine'} onClick={() => setView('mine')}>My creations</button>
      <button onClick={e => setEditor({ entry: { ...blank }, origin: e.currentTarget })}>Create expression</button>
      {resume && !editor && <button onClick={e => setEditor({ entry: resume, origin: e.currentTarget })}>Resume unsaved expression</button>}
    </nav>
    {view === 'catalog' ? children((entry, origin) => setEditor({ entry: { ...blank, name: entry.name, value: entry.value, kind: entry.kind }, origin })) : isGuest ? <section className={styles.state}><h2>Guest creations are temporary</h2><p>Compose, preview and copy in memory. Sign in to save a private library.</p><button onClick={onSignIn}>Sign in to save</button></section> : <PrivateLibrary key={refresh} onEdit={(entry, origin) => setEditor({ entry, origin })} />}
    {editor && <Composer entry={editor.entry} identity={identity} isGuest={isGuest} onSignIn={onSignIn} onClose={close} onSaved={() => { clearDraft(); close(); setView('mine'); setRefresh(n => n + 1) }} />}
  </>
}

function Modal({ title, children, onClose }) {
  const ref = useRef(null)
  useEffect(() => { const dialog = ref.current; dialog.showModal(); dialog.querySelector('input,button,textarea')?.focus(); return () => dialog.close() }, [])
  function keyboard(e) {
    if (e.key !== 'Tab') return
    const controls = [...ref.current.querySelectorAll('input,select,textarea,button,a[href]')].filter(el => !el.disabled && el.getClientRects().length), first = controls[0], last = controls.at(-1)
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last?.focus() }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first?.focus() }
  }
  return <dialog ref={ref} className={`${styles.dialog} ${styles.creator}`} aria-labelledby="private-dialog-title" onKeyDown={keyboard} onCancel={e => { e.preventDefault(); onClose() }}><h2 id="private-dialog-title">{title}</h2>{children}</dialog>
}

function Composer({ entry, identity, isGuest, onClose, onSaved, onSignIn }) {
  const [draft, setDraft] = useState(entry), [mode, setMode] = useState('Free text'), [message, setMessage] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false), [review, setReview] = useState(null)
  const [search, setSearch] = useState(''), [offset, setOffset] = useState(0), [choices, setChoices] = useState(null)
  const valueRef = useRef(null), selection = useRef([0, 0]), composing = useRef(false), life = useRef(null), pending = useRef(false), copySeq = useRef(0)
  const dirty = JSON.stringify(draft) !== JSON.stringify(entry), errors = validateDraft(draft)
  useEffect(() => { const controller = new AbortController(); life.current = controller; return () => { controller.abort(); life.current = null } }, [])
  useEffect(() => { if (dirty && !isGuest) rememberDraft(identity, draft) }, [draft, dirty, identity, isGuest])
  useEffect(() => {
    if (!dirty) return
    const unload = e => { e.preventDefault(); e.returnValue = '' }
    window.addEventListener('beforeunload', unload)
    return () => window.removeEventListener('beforeunload', unload)
  }, [dirty])
  useEffect(() => {
    if (mode !== 'Emoji assistance') return
    const controller = new AbortController()
    fetchEmoteCatalog({ type: 'emoji', q: search, limit: '12', offset: String(offset) }, controller.signal).then(r => { if (!controller.signal.aborted) setChoices({ key: `${search}|${offset}`, data: guardResponse(r) }) }).catch(() => { if (!controller.signal.aborted) setChoices({ key: `${search}|${offset}`, error: true }) })
    return () => controller.abort()
  }, [mode, search, offset])
  function change(patch) { setDraft(d => ({ ...d, ...patch })); setMessage(''); copySeq.current++ }
  function close() { if (busy || dirty && !window.confirm('Discard this unsaved expression?')) return; clearDraft(); onClose() }
  function insert(value) {
    if (composing.current) return
    const result = insertSequence(draft.value, value, ...selection.current); change({ value: result.value }); selection.current = [result.caret, result.caret]
    requestAnimationFrame(() => { if (life.current) { valueRef.current?.focus(); valueRef.current?.setSelectionRange(result.caret, result.caret) } })
  }
  async function copy() {
    const token = life.current, seq = ++copySeq.current
    try { await navigator.clipboard.writeText(draft.value); if (life.current === token && seq === copySeq.current) setMessage('Copied preview') }
    catch { if (life.current === token && seq === copySeq.current) { setMessage('Copy was not completed. Select the exact expression and use your device’s Copy command.'); valueRef.current?.focus(); valueRef.current?.select() } }
  }
  async function save(e) {
    e.preventDefault(); if (pending.current || uncertain || Object.keys(errors).length || isGuest) return
    pending.current = true; setBusy(true); setMessage('Saving…'); const token = life.current
    try { const r = await saveMyEmote(draft, token.signal); if (life.current !== token) return; guardResponse(r); onSaved() }
    catch (e) { if (life.current === token) { setMessage(errorText(e)); if (!e?.status || e.status >= 500 || e.status === 409 || e.status === 404) setUncertain(true) } }
    finally { if (life.current === token) { pending.current = false; setBusy(false) } }
  }
  async function reload() {
    if (pending.current) return
    const token = life.current; pending.current = true; setBusy(true)
    try {
      let found = null
      for (let page = 0; page < 500; page += 100) { const data = guardResponse(await fetchMyEmotes({ limit: '100', offset: String(page) }, token.signal)); if (life.current !== token) return; found = data.items.find(item => draft.id ? item.id === draft.id : item.value === draft.value); if (found || !data.hasMore) break }
      setReview(found || { missing: true }); setMessage(found ? 'Current saved expression loaded for review. Your draft remains below.' : 'No matching saved expression exists. Review your draft before explicitly saving again.')
    } catch (e) { if (life.current === token) setMessage(errorText(e)) }
    finally { if (life.current === token) { pending.current = false; setBusy(false) } }
  }
  const activeChoices = choices?.key === `${search}|${offset}` ? choices : null
  return <Modal title={draft.id ? 'Edit expression' : 'Create expression'} onClose={close}>
    <form onSubmit={save}>
      <label>Creator mode<select value={mode} onChange={e => setMode(e.target.value)}>{['Free text', 'Kaomoji fragments', 'Emoji assistance'].map(m => <option key={m}>{m}</option>)}</select></label>
      <label>Name<input value={draft.name} onChange={e => change({ name: e.target.value })} aria-invalid={!!errors.name} aria-describedby="name-error" /></label><p id="name-error">{errors.name}</p>
      <label>Creation type<select value={draft.kind} onChange={e => change({ kind: e.target.value })}>{KINDS.map(k => <option key={k}>{k}</option>)}</select></label>
      <label>Private category<select value={draft.categoryId} onChange={e => change({ categoryId: e.target.value })}>{CATEGORIES.map(c => <option key={c}>{c}</option>)}</select></label>
      <label>Exact expression<textarea aria-label="Exact expression" ref={valueRef} value={draft.value} wrap="off" spellCheck={false} onChange={e => change({ value: e.target.value })} onSelect={e => { selection.current = [e.target.selectionStart, e.target.selectionEnd] }} onCompositionStart={() => { composing.current = true }} onCompositionEnd={() => { composing.current = false }} aria-invalid={!!errors.value} aria-describedby="value-error value-count" /></label>
      <p id="value-error">{errors.value}</p><p id="value-count">{scalarCount(draft.value)} / 256 Unicode characters · {byteCount(draft.value)} UTF-8 bytes</p>
      <label>Tags (comma separated)<input value={draft.tags.join(',')} onChange={e => change({ tags: e.target.value ? e.target.value.split(',') : [] })} aria-invalid={!!errors.tags} aria-describedby="tags-error" /></label><p id="tags-error">{errors.tags}</p>
      {mode === 'Kaomoji fragments' && <fieldset><legend>Insert editable fragments</legend>{[['Eyes', '＾'], ['Mouth', 'ω'], ['Arms', 'ノ'], ['Frame', '( )']].map(([name, value]) => <button type="button" key={name} onClick={() => { change({ kind: 'kaomoji' }); insert(value) }}>{name}: {value}</button>)}</fieldset>}
      {mode === 'Emoji assistance' && <section aria-label="Emoji assistance"><label>Find supported emoji<input type="search" value={search} onChange={e => { setSearch([...e.target.value].slice(0, 100).join('')); setOffset(0) }} /></label>
        {!activeChoices ? <p>Loading supported sequences…</p> : activeChoices.error ? <p role="alert">Catalog unavailable. Free text remains available.</p> : <><div className={styles.choices}>{activeChoices.data.items.map(item => <button type="button" key={item.id} aria-label={`Insert ${item.name}`} onClick={() => { change({ kind: 'emoji' }); insert(item.value) }}>{item.value} {item.name}</button>)}</div><div className={styles.actions}><button type="button" disabled={!offset} onClick={() => setOffset(n => n - 12)}>Previous emoji</button><button type="button" disabled={!activeChoices.data.hasMore} onClick={() => setOffset(n => n + 12)}>Next emoji</button></div></>}
      </section>}
      <p>Custom composition preview. Rendering varies by platform; a combination may display as several glyphs.</p><pre className={styles.exactPreview}>{draft.value}</pre>
      <p role="status">{message}</p>
      {uncertain && <button type="button" disabled={busy} onClick={reload}>Reload for review</button>}
      {review && <section aria-label="Current saved expression"><h3>Review current version</h3><pre className={styles.exactPreview}>{review.missing ? 'No saved match' : review.value}</pre><button type="button" onClick={() => { if (!review.missing) setDraft(review); else setDraft(d => ({ ...d, id: undefined, revision: undefined })); setReview(null); setUncertain(false); setMessage('Reviewed. Save only when you are ready.') }}>{review.missing ? 'Keep draft as a new expression' : 'Use saved version (replace draft)'}</button></section>}
      <div className={styles.actions}><button type="button" disabled={!!errors.value} onClick={copy}>Copy preview</button>{isGuest ? <button type="button" onClick={onSignIn}>Sign in to save</button> : <button type="submit" disabled={busy || uncertain || !!Object.keys(errors).length}>Save expression</button>}<button type="button" disabled={busy} onClick={close}>Cancel creation</button></div>
      {isGuest && <p>Guest previews live only in memory. Signing in does not automatically save or transfer this draft.</p>}
    </form>
  </Modal>
}

function PrivateLibrary({ onEdit }) {
  const [q, setQ] = useState(''), [offset, setOffset] = useState(0), [attempt, setAttempt] = useState(0), [state, setState] = useState(null), [dialog, setDialog] = useState(null), [message, setMessage] = useState(''), [busy, setBusy] = useState(false), [uncertain, setUncertain] = useState(false)
  const life = useRef(null), seq = useRef(0), heading = useRef(null), pending = useRef(false), key = `${q}|${offset}|${attempt}`
  useEffect(() => {
    const controller = new AbortController(); life.current = controller
    fetchMyEmotes({ q, limit: '60', offset: String(offset) }, controller.signal).then(r => { if (controller.signal.aborted) return; const data = guardResponse(r); if (offset && offset >= data.total) { setOffset(Math.max(0, Math.floor((data.total - 1) / 60) * 60)); return } setState({ key, data }) }).catch(e => { if (!controller.signal.aborted) setState({ key, error: errorText(e) }) })
    return () => { controller.abort(); life.current = null }
  }, [q, offset, attempt, key])
  const active = state?.key === key ? state : null
  function close() { const origin = dialog?.origin; seq.current++; setDialog(null); setMessage(''); requestAnimationFrame(() => (origin?.isConnected ? origin : heading.current)?.focus()) }
  async function copy(entry, origin) { const token = life.current, n = ++seq.current; setMessage('Copying…'); try { await navigator.clipboard.writeText(entry.value); if (life.current === token && n === seq.current) setMessage(`Copied ${entry.name}`) } catch { if (life.current === token && n === seq.current) { setDialog(previous => ({ mode: 'value', entry, origin: previous?.origin || origin, manual: true })); setMessage('Copy was not completed. Select the exact text to copy manually.') } } }
  async function remove() {
    if (pending.current || uncertain) return
    const token = life.current; pending.current = true; setBusy(true)
    try { guardResponse(await deleteMyEmote(dialog.entry, token.signal)); if (life.current !== token) return; close(); setOffset(0); setAttempt(n => n + 1) }
    catch (e) { if (life.current === token) { setMessage(errorText(e)); if (!e.status || e.status >= 500 || [404, 409].includes(e.status)) setUncertain(true) } }
    finally { if (life.current === token) { pending.current = false; setBusy(false) } }
  }
  return <section aria-label="My creations"><h2 tabIndex={-1} ref={heading}>My creations</h2><p>Private to this account. Changes can shift pages; every successful write refreshes the list.</p>
    <label>Search my creations<input type="search" value={q} onChange={e => { setQ([...e.target.value].slice(0, 100).join('')); setOffset(0); close() }} /></label>
    {!active ? <p role="status">Loading private expressions…</p> : active.error ? <div role="alert"><p>{active.error}</p><button onClick={() => setAttempt(n => n + 1)}>Retry private list</button></div> : <><p>{active.data.total} private expressions</p>{!active.data.total && <p>Your private library is empty or no entries match.</p>}
      <ul className={styles.grid}>{active.data.items.map(entry => <li className={`${styles.card} ${styles.privateCard}`} key={entry.id} data-private-id={entry.id}><div className={styles.preview} aria-hidden="true">{entry.value}</div><h3 title={entry.name}>{entry.name}</h3><div className={styles.actions}><button aria-label={`Copy ${entry.name}`} onClick={e => copy(entry, e.currentTarget)}>Copy</button><button aria-label={`Expand ${entry.name}`} onClick={e => { seq.current++; setMessage(''); setDialog({ mode: 'value', entry, origin: e.currentTarget }) }}>Expand</button></div><div className={styles.actions}><button aria-label={`Edit ${entry.name}`} onClick={e => onEdit(entry, e.currentTarget)}>Edit</button><button aria-label={`Delete ${entry.name}`} onClick={e => { setUncertain(false); setMessage(''); setDialog({ mode: 'delete', entry, origin: e.currentTarget }) }}>Delete</button></div></li>)}</ul>
      <nav className={styles.paging} aria-label="Private pages"><button disabled={!offset} onClick={() => { close(); setOffset(n => n - 60) }}>Previous private page</button><button disabled={!active.data.hasMore} onClick={() => { close(); setOffset(n => n + 60) }}>Next private page</button></nav></>}
    {!dialog && <p role="status">{message}</p>}
    {dialog?.mode === 'value' && <ValueDialog entry={dialog.entry} feedback={message} manual={dialog.manual} onCopy={e => copy(dialog.entry, e.currentTarget)} onClose={close} />}
    {dialog?.mode === 'delete' && <Modal title={`Delete ${dialog.entry.name}?`} onClose={() => { if (!busy) close() }}><p>This removes this private expression from your account.</p><p role="status">{message}</p>{uncertain && <button onClick={() => { close(); setAttempt(n => n + 1) }}>Reload library for review</button>}<div className={styles.actions}><button disabled={busy || uncertain} onClick={remove}>Confirm delete</button><button disabled={busy} onClick={close}>Cancel delete</button></div></Modal>}
  </section>
}
