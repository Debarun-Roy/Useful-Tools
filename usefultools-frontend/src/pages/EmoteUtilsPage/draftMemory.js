// Module memory only. Never serialize drafts to storage, history or telemetry.
let draft = null
export function rememberDraft(identity, value) { draft = { identity, value, expired: false } }
export function expireDraft() { if (draft) draft.expired = true }
export function clearDraft() { draft = null }
export function loginDraft(identity) { if (draft?.identity !== identity) clearDraft() }
export function resumeDraft(identity) { return draft?.identity === identity ? draft.value : null }
export function hasDraft() { return !!draft }
