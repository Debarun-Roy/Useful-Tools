import { useCallback, useEffect, useState } from 'react'
import { fetchToolStatus } from '../api/apiClient'
import { useAuth } from '../auth/useAuth'

// The tool-status response controls page visibility. Actual EmoteUtils reads
// still go through backend authorization when the user opens the tool.
export default function useEmoteAccess() {
  const { username, role } = useAuth()
  const identity = JSON.stringify([username, role])
  const [state, setState] = useState({ identity: null, status: 'checking' })
  const [revision, setRevision] = useState(0)
  const refresh = useCallback(() => setRevision(n => n + 1), [])
  useEffect(() => {
    let alive = true, controller, running = false
    const check = async () => {
      if (!alive || !username || running) return
      running = true
      setState({ identity, status: 'checking' })
      const current = new AbortController(); controller = current
      try {
        const { status, data } = await fetchToolStatus(current.signal)
        const enabled = data?.success && data.data?.toggles?.['/emote-utils']
        const known = typeof data?.data?.toggles?.['/emote-utils'] === 'boolean'
        if (alive && !current.signal.aborted) {
          setState({ identity, status: status === 401 ? 'expired' : status === 403 ? 'disabled' : status === 200 && data?.success && known ? (enabled ? 'enabled' : 'disabled') : 'unavailable' })
        }
      } catch {
        if (alive && !current.signal.aborted) setState({ identity, status: navigator.onLine ? 'unavailable' : 'offline' })
      } finally {
        if (controller === current) running = false
      }
    }
    const changed = () => { void check() }
    queueMicrotask(check)
    const offline = () => { controller?.abort(); setState({ identity, status: 'offline' }) }
    window.addEventListener('offline', offline); window.addEventListener('focus', changed); window.addEventListener('online', changed)
    window.addEventListener('emote-availability', check)
    return () => {
      alive = false; controller?.abort()
      window.removeEventListener('offline', offline); window.removeEventListener('focus', check); window.removeEventListener('online', check)
      window.removeEventListener('emote-availability', check)
    }
  }, [identity, username, role, revision])
  return { status: state.identity === identity ? state.status : 'checking', refresh, identity }
}
