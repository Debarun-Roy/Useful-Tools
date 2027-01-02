import { useEffect, useState } from 'react'
import { fetchUsageReport } from '../../api/apiClient'
import { startUsageFeed } from './usageFeed'

// Every request renews the sign-in session, so an unattended page must stop
// asking or the 60-minute session timeout would never apply.
const IDLE_MS = 15 * 60 * 1000
const ACTIVITY = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart']

export const TIME_ZONE = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'

/** The signed-in user's report for the last `days` days, kept up to date while the page is in use. */
export function useUsageFeed(days) {
  const [report, setReport] = useState(null)
  const [status, setStatus] = useState('loading')
  const [visible, setVisible] = useState(() => !document.hidden)
  const [idle, setIdle] = useState(false)

  useEffect(() => {
    const update = () => setVisible(!document.hidden)
    document.addEventListener('visibilitychange', update)
    return () => document.removeEventListener('visibilitychange', update)
  }, [])

  useEffect(() => {
    if (idle) return
    let timer
    const restart = () => {
      clearTimeout(timer)
      timer = setTimeout(() => setIdle(true), IDLE_MS)
    }
    restart()
    ACTIVITY.forEach(name => window.addEventListener(name, restart, { passive: true }))
    return () => {
      clearTimeout(timer)
      ACTIVITY.forEach(name => window.removeEventListener(name, restart))
    }
  }, [idle])

  useEffect(() => {
    if (!visible || idle) return
    return startUsageFeed({
      load: (since, signal) => fetchUsageReport({ days, timeZone: TIME_ZONE, since }, signal),
      onReport: setReport,
      onStatus: setStatus,
    })
  }, [days, visible, idle])

  return { report, status: idle ? 'paused' : status, resume: () => setIdle(false) }
}
