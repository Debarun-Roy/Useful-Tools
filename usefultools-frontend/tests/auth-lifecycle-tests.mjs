import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import {
  AUTH_STATUS,
  authReducer,
  getGuestLoginIdentity,
  initialAuthState,
  isProtectedRouteReady,
  restoreSession,
  shouldExpireSession,
  shouldShowExpiredSessionNotice,
  singleFlight,
} from '../src/auth/authLifecycle.js'

export function response(status, data) {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: new Headers({ 'Content-Type': 'application/json' }),
    text: async () => JSON.stringify(data),
  }
}

export async function loadApiClient() {
  const apiBaseSource = await readFile(new URL('../src/api/apiBase.js', import.meta.url), 'utf8')
  const apiBaseUrl = `data:text/javascript;base64,${Buffer.from(apiBaseSource).toString('base64')}`
  let source = await readFile(new URL('../src/api/apiClient.js', import.meta.url), 'utf8')
  source = source
    .replace("'./apiBase'", JSON.stringify(apiBaseUrl))
    .replaceAll('import.meta.env.VITE_API_BASE_STAGING', 'undefined')
    .replaceAll('import.meta.env.VITE_API_BASE', 'undefined')
    .replaceAll('import.meta.env.PROD', 'false')
  return import(`data:text/javascript;base64,${Buffer.from(source).toString('base64')}`)
}

export async function runAuthLifecycleTests() {
  let state = { ...initialAuthState }
  assert.equal(isProtectedRouteReady(state), false)

  let validationCalls = 0
  const empty = await restoreSession({
    validateSession: async () => { validationCalls++; return { status: 401, data: { success: false } } },
    fetchCsrfToken: async () => { throw new Error('must not fetch CSRF after an unauthenticated session') },
  })
  assert.equal(empty.authenticated, false)
  assert.equal(validationCalls, 1, 'The backend session, not local storage, decides whether a user is authenticated')
  assert.equal(shouldShowExpiredSessionNotice({ expired: true, hasPersistedIdentity: false }), false)
  assert.equal(shouldShowExpiredSessionNotice({ expired: true, hasPersistedIdentity: true }), true)
  assert.equal(shouldShowExpiredSessionNotice({ expired: false, hasPersistedIdentity: true }), false)

  const guestBody = { success: true, data: { username: 'Guest User', csrfToken: 'synthetic-csrf-token', isGuest: true, role: 'guest' } }
  assert.deepEqual(getGuestLoginIdentity(guestBody), {
    username: 'Guest User', csrfToken: 'synthetic-csrf-token', role: 'guest',
  })
  assert.equal(getGuestLoginIdentity({ success: false, data: guestBody.data }), null)
  assert.equal(getGuestLoginIdentity({ success: true, data: { ...guestBody.data, isGuest: false } }), null)
  assert.equal(getGuestLoginIdentity({ success: true, data: { ...guestBody.data, csrfToken: '' } }), null)

  const calls = []
  const restored = await restoreSession({
    validateSession: async () => {
      calls.push('session-status')
      return { status: 200, data: { success: true, data: { authenticated: true, username: 'Guest User', role: 'guest' } } }
    },
    fetchCsrfToken: async () => {
      calls.push('csrf-token')
      return { status: 200, data: { success: true, data: { csrfToken: 'synthetic-csrf-token' } } }
    },
  })
  assert.deepEqual(calls, ['session-status', 'csrf-token'])
  assert.equal(restored.username, 'Guest User')
  assert.equal(restored.role, 'guest')
  const noCsrf = async () => { throw new Error('CSRF must not be requested without a session') }
  for (const [answer, expired] of [
    [{ status: 200, data: { success: true, data: { authenticated: false } } }, true],
    [{ status: 401, data: { success: false } }, true],
    [{ status: 500, data: { success: false } }, false],
  ]) {
    assert.deepEqual(await restoreSession({ validateSession: async () => answer, fetchCsrfToken: noCsrf }),
      { authenticated: false, expired })
  }
  assert.equal(isProtectedRouteReady(state), false)

  const api = await loadApiClient()
  const originalFetch = globalThis.fetch
  let epoch = api.advanceAuthEpoch()
  state = authReducer(state, { type: 'AUTHENTICATION_STARTED', epoch })
  assert.equal(state.status, AUTH_STATUS.AUTHENTICATING)
  assert.equal(isProtectedRouteReady(state), false)

  let finishLogin
  const order = []
  const fetchCalls = []
  globalThis.fetch = (url, options) => {
    fetchCalls.push({ url, options })
    order.push(String(url).endsWith('/auth/login-guest') ? 'guest-login' : `protected:${String(url).split('/api')[1]}`)
    if (String(url).endsWith('/auth/login-guest')) {
      return new Promise(resolve => { finishLogin = () => resolve(response(200, { success: true, data: { username: 'Guest User', role: 'guest', csrfToken: 'test-response-token' } })) })
    }
    return Promise.resolve(response(200, { success: true, data: {} }))
  }
  try {
    const loginPending = api.loginAsGuest().then(({ data }) => {
      state = authReducer(state, { type: 'AUTHENTICATION_SUCCEEDED', epoch, username: data.data.username, role: data.data.role })
    })

    assert.deepEqual(order, ['guest-login'])
    assert.equal(isProtectedRouteReady(state), false)
    assert.equal(fetchCalls[0].options.credentials, 'include')

    finishLogin()
    await loginPending
    assert.equal(isProtectedRouteReady(state), true)

    const protectedPaths = [
      '/tools/status',
      '/search/trending?limit=6',
      '/emotes/categories?type=all',
      '/backend-support/catalog',
    ]
    await Promise.all(protectedPaths.map(path => api.request(path)))
    assert.deepEqual(order, [
      'guest-login',
      'protected:/tools/status',
      'protected:/search/trending?limit=6',
      'protected:/emotes/categories?type=all',
      'protected:/backend-support/catalog',
    ])
    assert.ok(fetchCalls.slice(1).every(call => call.options.credentials === 'include'))
  } finally {
    globalThis.fetch = originalFetch
  }

  const unauthenticatedState = { status: AUTH_STATUS.UNAUTHENTICATED, username: null, role: null, epoch: 7 }
  assert.equal(shouldExpireSession({ state: unauthenticatedState, requestEpoch: 7, currentEpoch: 7, path: '/tools/status' }), false)
  const authenticatedState = { status: AUTH_STATUS.AUTHENTICATED, username: 'Guest User', role: 'guest', epoch: 8 }
  assert.equal(shouldExpireSession({ state: authenticatedState, requestEpoch: 8, currentEpoch: 8, path: '/tools/status' }), true)
  assert.equal(shouldExpireSession({ state: authenticatedState, requestEpoch: 8, currentEpoch: 9, path: '/tools/status' }), false)
  assert.equal(shouldExpireSession({ state: authenticatedState, requestEpoch: 8, currentEpoch: 8, path: '/auth/session-status' }), false)

  let responseState = { status: AUTH_STATUS.UNAUTHENTICATED, username: null, role: null, epoch: api.currentAuthEpoch() }
  let responseEpoch = api.currentAuthEpoch()
  let handlerEvents = 0
  api.setUnauthorizedHandler(event => {
    handlerEvents++
    if (!shouldExpireSession({ state: responseState, requestEpoch: event.authEpoch, currentEpoch: responseEpoch, path: event.path })) return
    const nextEpoch = api.advanceAuthEpoch()
    responseEpoch = nextEpoch
    responseState = authReducer(responseState, { type: 'SESSION_EXPIRED', requestEpoch: event.authEpoch, epoch: nextEpoch })
  })
  globalThis.fetch = async () => response(401, { success: false, errorCode: 'UNAUTHENTICATED' })
  try {
    await api.validateSession()
    await api.fetchCsrfToken({ suppressUnauthorized: true })
    assert.equal(handlerEvents, 0, 'Expected session bootstrap 401s are handled by restore logic')

    await api.request('/tools/status')
    assert.equal(handlerEvents, 1)
    assert.equal(responseState.status, AUTH_STATUS.UNAUTHENTICATED)

    responseState = { status: AUTH_STATUS.AUTHENTICATED, username: 'Guest User', role: 'guest', epoch: responseEpoch }
    await api.request('/tools/status')
    assert.equal(responseState.status, AUTH_STATUS.UNAUTHENTICATED)

    const staleEpoch = responseEpoch
    let releaseStaleResponse
    globalThis.fetch = () => new Promise(resolve => { releaseStaleResponse = () => resolve(response(401, { success: false })) })
    const staleRequest = api.request('/tools/status')
    responseEpoch = api.advanceAuthEpoch()
    responseState = { status: AUTH_STATUS.AUTHENTICATED, username: 'Guest User', role: 'guest', epoch: responseEpoch }
    releaseStaleResponse()
    await staleRequest
    assert.equal(responseState.status, AUTH_STATUS.AUTHENTICATED)
    assert.equal(staleEpoch !== responseEpoch, true)
  } finally {
    api.setUnauthorizedHandler(null)
    globalThis.fetch = originalFetch
  }

  let starts = 0
  const flight = { current: null }
  const first = singleFlight(flight, async () => { starts++; return 'restored' })
  const second = singleFlight(flight, async () => { starts++; return 'duplicate' })
  assert.equal(first, second)
  assert.equal(await second, 'restored')
  assert.equal(starts, 1)

  const failedLoginEpoch = 10
  const failed = authReducer(
    { status: AUTH_STATUS.AUTHENTICATING, username: null, role: null, epoch: failedLoginEpoch },
    { type: 'AUTHENTICATION_FAILED', epoch: failedLoginEpoch },
  )
  assert.equal(failed.status, AUTH_STATUS.UNAUTHENTICATED)
  assert.equal(isProtectedRouteReady(failed), false)

  const registered = authReducer(state, {
    type: 'AUTHENTICATION_SUCCEEDED', epoch: state.epoch, username: 'registered-user', role: 'user',
  })
  assert.equal(isProtectedRouteReady(registered), true)
  assert.equal(registered.username, 'registered-user')
  assert.equal(registered.role, 'user')

  const lateRestore = authReducer(registered, {
    type: 'SESSION_RESTORED', epoch: registered.epoch - 1, username: 'old-guest', role: 'guest',
  })
  assert.equal(lateRestore, registered, 'A late bootstrap result cannot overwrite a later login')
}
