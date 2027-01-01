import { useEffect, useReducer, useRef, useState } from 'react'
import { AuthContext } from './AuthContextStore'
import { advanceAuthEpoch, clearCsrfToken, currentAuthEpoch, fetchCsrfToken, setCsrfToken, setUnauthorizedHandler, validateSession } from '../api/apiClient'
import { expireDraft, clearDraft, loginDraft } from '../pages/EmoteUtilsPage/draftMemory'
import { authReducer, initialAuthState, isProtectedRouteReady, restoreSession, shouldExpireSession, shouldShowExpiredSessionNotice, singleFlight } from './authLifecycle'

const ROLE_STORAGE_KEY = '_ut_role'

export function AuthProvider({ children }) {
  const [authState, reactDispatch] = useReducer(authReducer, { ...initialAuthState, epoch: currentAuthEpoch() })
  const authStateRef = useRef(authState)
  const authEpochRef = useRef(currentAuthEpoch())
  const restorePromiseRef = useRef(null)
  const [authNotice, setAuthNotice] = useState(null)

  function dispatch(action) {
    authStateRef.current = authReducer(authStateRef.current, action)
    reactDispatch(action)
  }

  function clearStoredIdentity() {
    try { localStorage.removeItem('username') } catch { /* Storage may be unavailable. */ }
    try { localStorage.removeItem(ROLE_STORAGE_KEY) } catch { /* Storage may be unavailable. */ }
    clearCsrfToken()
  }

  function storeIdentity(name, userRole) {
    try {
      localStorage.setItem('username', name)
      localStorage.setItem(ROLE_STORAGE_KEY, userRole)
    } catch {
      // The backend session and in-memory auth state remain authoritative.
      // Session restoration validates the server session on every app load.
    }
  }

  // ── Unauthorized handler ─────────────────────────────────────────────────
  useEffect(() => {
    const handler = ({ path, authEpoch: requestEpoch }) => {
      if (!shouldExpireSession({
        state: authStateRef.current,
        requestEpoch,
        currentEpoch: authEpochRef.current,
        path,
      })) return

      const epoch = advanceAuthEpoch()
      authEpochRef.current = epoch
      dispatch({ type: 'SESSION_EXPIRED', requestEpoch, epoch })
      expireDraft()
      setAuthNotice(
        'Your session has expired. Please sign in again.'
      )
      clearStoredIdentity()
    }
    setUnauthorizedHandler(handler)
    return () => setUnauthorizedHandler(null)
  }, [])

  // ── Revalidate persisted identity before rendering protected routes ──────
  useEffect(() => {
    const epoch = authEpochRef.current
    let hasPersistedIdentity = false
    try { hasPersistedIdentity = Boolean(localStorage.getItem('username')) } catch { /* Storage may be unavailable. */ }
    let active = true

    singleFlight(restorePromiseRef, () => restoreSession({
      validateSession,
      fetchCsrfToken,
    })).then(result => {
      if (!active || epoch !== authEpochRef.current) return
      if (result.authenticated) {
        setCsrfToken(result.csrfToken)
        storeIdentity(result.username, result.role)
        dispatch({ type: 'SESSION_RESTORED', epoch, username: result.username, role: result.role })
        setAuthNotice(null)
      } else {
        expireDraft()
        clearStoredIdentity()
        dispatch({ type: 'SESSION_RESTORE_FAILED', epoch })
        setAuthNotice(shouldShowExpiredSessionNotice({
          expired: result.expired,
          hasPersistedIdentity,
        }) ? 'Your session has expired. Please sign in again.' : null)
      }
    }).catch(() => {
      if (!active || epoch !== authEpochRef.current) return
      expireDraft()
      clearStoredIdentity()
      dispatch({ type: 'SESSION_RESTORE_FAILED', epoch })
      setAuthNotice(hasPersistedIdentity ? 'Unable to verify your saved session. Please sign in again.' : null)
    })

    return () => { active = false }
  }, [])

  // ── Login / logout ────────────────────────────────────────────────────────

  /**
   * @param {string} name   The authenticated username.
   * @param {string} token  The CSRF token from the login response body.
   * @param {string} userRole  The user's role from the login response body.
   *                           Defaults to 'user' if not provided (backward-compat).
   */
  function login(name, token, userRole) {
    const resolvedRole = userRole || 'user'
    const epoch = authEpochRef.current
    loginDraft(JSON.stringify([name, resolvedRole]))
    storeIdentity(name, resolvedRole)
    if (token) setCsrfToken(token)
    dispatch({ type: 'AUTHENTICATION_SUCCEEDED', epoch, username: name, role: resolvedRole })
    clearAuthNotice()
  }

  function beginAuthentication() {
    const epoch = advanceAuthEpoch()
    authEpochRef.current = epoch
    clearStoredIdentity()
    clearDraft()
    setAuthNotice(null)
    dispatch({ type: 'AUTHENTICATION_STARTED', epoch })
  }

  function failAuthentication() {
    const epoch = authEpochRef.current
    clearStoredIdentity()
    dispatch({ type: 'AUTHENTICATION_FAILED', epoch })
  }

  function logout() {
    const epoch = advanceAuthEpoch()
    authEpochRef.current = epoch
    clearDraft()
    clearStoredIdentity()
    clearAuthNotice()
    dispatch({ type: 'LOGGED_OUT', epoch })
  }

  function clearAuthNotice() {
    setAuthNotice(null)
  }

  return (
    <AuthContext.Provider value={{
      username: authState.username,
      role: authState.role,
      authStatus: authState.status,
      isLoggedIn: isProtectedRouteReady(authState),
      isAdmin:    authState.role === 'admin',
      isGuest:    authState.role === 'guest',
      authNotice,
      clearAuthNotice,
      login,
      beginAuthentication,
      failAuthentication,
      logout,
    }}>
      {children}
    </AuthContext.Provider>
  )
}
