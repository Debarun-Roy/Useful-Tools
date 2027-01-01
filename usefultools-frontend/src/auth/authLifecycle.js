export const AUTH_STATUS = Object.freeze({
  INITIALIZING: 'initializing',
  UNAUTHENTICATED: 'unauthenticated',
  AUTHENTICATING: 'authenticating',
  AUTHENTICATED: 'authenticated',
})

export const initialAuthState = Object.freeze({
  status: AUTH_STATUS.INITIALIZING,
  username: null,
  role: null,
  epoch: 0,
})

export function authReducer(state, action) {
  switch (action.type) {
    case 'AUTHENTICATION_STARTED':
      return { status: AUTH_STATUS.AUTHENTICATING, username: null, role: null, epoch: action.epoch }
    case 'AUTHENTICATION_SUCCEEDED':
    case 'SESSION_RESTORED':
      if (action.epoch !== state.epoch) return state
      return {
        status: AUTH_STATUS.AUTHENTICATED,
        username: action.username,
        role: action.role || 'user',
        epoch: action.epoch,
      }
    case 'AUTHENTICATION_FAILED':
    case 'SESSION_RESTORE_FAILED':
      if (action.epoch !== state.epoch) return state
      return { status: AUTH_STATUS.UNAUTHENTICATED, username: null, role: null, epoch: action.epoch }
    case 'LOGGED_OUT':
      return { status: AUTH_STATUS.UNAUTHENTICATED, username: null, role: null, epoch: action.epoch }
    case 'SESSION_EXPIRED':
      if (state.status !== AUTH_STATUS.AUTHENTICATED || state.epoch !== action.requestEpoch) return state
      return { status: AUTH_STATUS.UNAUTHENTICATED, username: null, role: null, epoch: action.epoch }
    default:
      return state
  }
}

export function isProtectedRouteReady(state) {
  return state.status === AUTH_STATUS.AUTHENTICATED && Boolean(state.username)
}

export function getGuestLoginIdentity(body) {
  const guest = body?.data
  if (body?.success !== true || guest?.isGuest !== true || guest?.role !== 'guest') return null
  if (typeof guest.username !== 'string' || !guest.username.trim()) return null
  if (typeof guest.csrfToken !== 'string' || !guest.csrfToken) return null
  return { username: guest.username, csrfToken: guest.csrfToken, role: 'guest' }
}

export function shouldShowExpiredSessionNotice({ expired, hasPersistedIdentity }) {
  return Boolean(expired && hasPersistedIdentity)
}

const EXPECTED_AUTH_401_PATHS = new Set([
  '/auth/login',
  '/auth/login-guest',
  '/auth/register',
  '/auth/forgot-password',
  '/auth/forgot-password/captcha',
  '/auth/forgot-password/recovery-code',
  '/auth/session-status',
])

export function shouldExpireSession({ state, requestEpoch, currentEpoch, path }) {
  const normalizedPath = String(path || '').split('?')[0]
  return state.status === AUTH_STATUS.AUTHENTICATED &&
    state.epoch === requestEpoch &&
    currentEpoch === requestEpoch &&
    !EXPECTED_AUTH_401_PATHS.has(normalizedPath)
}

export async function restoreSession({ validateSession, fetchCsrfToken }) {
  const session = await validateSession()
  if (session.status !== 200 || !session.data?.success || !session.data.data?.authenticated) {
    // Older backends answer 401 when there is no session.
    const noSession = session.data?.success === true && session.data.data?.authenticated === false
    return { authenticated: false, expired: noSession || session.status === 401 }
  }

  const csrf = await fetchCsrfToken({ suppressUnauthorized: true })
  if (csrf.status !== 200 || !csrf.data?.success || !csrf.data.data?.csrfToken) {
    return { authenticated: false, expired: csrf.status === 401 || csrf.status === 404 }
  }

  return {
    authenticated: true,
    username: session.data.data.username,
    role: session.data.data.role || 'user',
    csrfToken: csrf.data.data.csrfToken,
  }
}

export function singleFlight(ref, start) {
  if (!ref.current) ref.current = Promise.resolve().then(start)
  return ref.current
}
