import { Navigate } from 'react-router-dom'
import { useAuth } from '../../auth/useAuth'
import { AUTH_STATUS, isProtectedRouteReady } from '../../auth/authLifecycle'

/**
 * AdminRoute — Sprint 17 RBAC.
 *
 * Wraps a route element and enforces admin-only access.
 *
 * - Unauthenticated  → redirect to /login
 * - Authenticated but not admin → redirect to /dashboard
 * - Authenticated admin → renders children
 *
 * Holds the admin page until session restoration settles, then redirects any
 * unauthenticated or non-admin user without mounting protected content.
 */
export default function AdminRoute({ children }) {
  const auth = useAuth()

  if (auth.authStatus === AUTH_STATUS.INITIALIZING || auth.authStatus === AUTH_STATUS.AUTHENTICATING) return null
  if (!isProtectedRouteReady(auth)) return <Navigate to="/login" replace />
  if (!auth.isAdmin) return <Navigate to="/dashboard" replace />

  return children
}
