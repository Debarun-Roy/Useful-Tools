import { useEffect } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { useAuth }   from '../auth/useAuth'
import { AUTH_STATUS } from '../auth/authLifecycle'
import { recordToolUsage } from '../api/apiClient'
import { recordToolVisit } from '../utils/recordToolVisit'

/**
 * ProtectedRoute — a guard that blocks unauthenticated access to a route.
 *
 * It waits for AuthContext to validate any restored server session. Until
 * authentication is established, the protected page never renders. Once
 * validation settles, unauthenticated users are redirected to /login.
 *
 * The "replace" prop means the redirect replaces the current history entry
 * rather than pushing a new one. This prevents the back button from
 * bouncing the user straight back to the protected page they were redirected
 * away from.
 *
 * IMPORTANT:
 * This is client-side protection only — it controls what React renders.
 * The real security is AuthFilter on the backend, which returns 401 for
 * any /api/* request without a valid server session, regardless of what
 * the React client thinks.
 *
 * USAGE in App.jsx:
 *   <Route path="/dashboard" element={
 *     <ProtectedRoute>
 *       <DashboardPage />
 *     </ProtectedRoute>
 *   } />
 */
export default function ProtectedRoute({ children }) {
  const auth = useAuth()
  const { pathname } = useLocation()
  const ready = auth.isLoggedIn && auth.authStatus === AUTH_STATUS.AUTHENTICATED

  useEffect(() => { if (ready) recordToolVisit(pathname, recordToolUsage) }, [ready, pathname])

  if (auth.authStatus === AUTH_STATUS.INITIALIZING || auth.authStatus === AUTH_STATUS.AUTHENTICATING) {
    return <div role="status" aria-live="polite">Checking session…</div>
  }

  if (!auth.isLoggedIn) {
    return <Navigate to="/login" replace />
  }

  // children is whatever component was passed between the tags,
  // e.g. <DashboardPage /> in the example above.
  return children
}
