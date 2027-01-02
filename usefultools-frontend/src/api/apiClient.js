/**
 * apiClient.js — single place for all HTTP calls to the backend.
 *
 * Cross-origin CSRF fix (Vercel frontend / Railway backend):
 *
 *   Problem: In same-origin deployments the frontend reads the XSRF-TOKEN
 *   cookie from document.cookie and attaches it as X-XSRF-TOKEN.  In
 *   cross-origin deployments the XSRF-TOKEN cookie belongs to the Railway
 *   domain; JavaScript running on the Vercel domain cannot read it via
 *   document.cookie — the browser's same-origin policy forbids this.
 *
 *   Solution: A module-level variable (_csrfToken) is used as the primary
 *   source.  AuthContext sets it via setCsrfToken() immediately after login
 *   (the token is now included in the login response body).  sessionStorage
 *   is used as a persistence layer so page refreshes within the same browser
 *   session do not require a new login.  On first load after a refresh,
 *   AuthContext calls fetchCsrfToken() (GET /api/auth/csrf-token) to
 *   retrieve the token from the still-valid server session.  The original
 *   cookie-based fallback remains for same-origin (local dev) deployments.
 *
 * Sprint 15 additions — 7 new exports at the bottom of this file:
 *   logActivity / fetchActivityList / clearActivity  → unified activity log
 *   fetchFavorites / toggleFavorite / removeFavorite / reorderFavorites
 */

/**
 * apiClient.js — unified HTTP client for UsefulTools frontend
 *
 * Includes:
 *   Sprint 15 → activity log + favorites
 *   Sprint 17 → admin APIs + tool toggles + headers inspector
 *
 * Maintains:
 *   cross-origin CSRF compatibility
 *   sessionStorage persistence
 *   unauthorized handler support
 */

import { resolveApiBase } from './apiBase'

const BASE = resolveApiBase(
  import.meta.env.VITE_API_BASE,
  import.meta.env.VITE_API_BASE_STAGING,
  import.meta.env.PROD
)

let unauthorizedHandler = null
let authEpoch = 0

export function currentAuthEpoch() {
  return authEpoch
}

export function advanceAuthEpoch() {
  authEpoch += 1
  return authEpoch
}


// ─────────────────────────────────────────────────────────────
// CSRF TOKEN STATE
// ─────────────────────────────────────────────────────────────

let _csrfToken = ''
const CSRF_STORAGE_KEY = '_ut_xsrf'

export function setCsrfToken(token) {
  _csrfToken = token || ''
  if (_csrfToken) {
    try {
      sessionStorage.setItem(CSRF_STORAGE_KEY, _csrfToken)
    } catch {
      // Session storage can be blocked; CSRF still works through fallbacks.
    }
  }
}

export function clearCsrfToken() {
  _csrfToken = ''
  try {
    sessionStorage.removeItem(CSRF_STORAGE_KEY)
  } catch {
    // Ignore blocked storage during logout cleanup.
  }
}

function getCsrfToken() {
  if (_csrfToken) return _csrfToken

  try {
    const stored = sessionStorage.getItem(CSRF_STORAGE_KEY)
    if (stored) {
      _csrfToken = stored
      return stored
    }
  } catch {
    // Session storage may be unavailable in hardened browser contexts.
  }

  try {
    const match = document.cookie
      .split('; ')
      .find(row => row.startsWith('XSRF-TOKEN='))

    if (match) return decodeURIComponent(match.split('=')[1])
  } catch {
    // Cookie access may be unavailable cross-origin or in restricted contexts.
  }

  return ''
}


// ─────────────────────────────────────────────────────────────
// UNAUTHORIZED HANDLER
// ─────────────────────────────────────────────────────────────

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
}

export function registerUnauthorizedHandler(handler) {
  setUnauthorizedHandler(handler)

  return () => {
    if (unauthorizedHandler === handler) {
      unauthorizedHandler = null
    }
  }
}


// ─────────────────────────────────────────────────────────────
// CORE REQUEST HELPER
// ─────────────────────────────────────────────────────────────

async function parseResponseBody(response) {
  const raw = await response.text()
  if (!raw) return {}

  try {
    return JSON.parse(raw)
  } catch {
    return { success: false, error: raw }
  }
}

export async function request(
  path,
  { method = 'GET', body = null, isForm = false, isJson = false, signal, jsonText = null, binary = false, suppressUnauthorized = false } = {}
) {

  const requestEpoch = authEpoch

  const headers = {}

  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    const token = getCsrfToken()
    if (token) headers['X-XSRF-TOKEN'] = token
  }

  let encodedBody

  if (isForm && body) {
    headers['Content-Type'] =
      'application/x-www-form-urlencoded'

    encodedBody =
      body instanceof URLSearchParams
        ? body.toString()
        : new URLSearchParams(body).toString()
  }

  else if (isJson && body) {
    headers['Content-Type'] = 'application/json'
    encodedBody = JSON.stringify(body)
  }

  if (jsonText !== null) {
    headers['Content-Type'] = 'application/json'
    encodedBody = jsonText
  }

  const response = await fetch(`${BASE}${path}`, {
    method,
    credentials: 'include',
    signal,
    headers,
    body: encodedBody
  })

  if (binary && response.ok && response.headers.get('Content-Type')?.split(';')[0] === 'application/zip') {
    return { status: response.status, blob: await response.blob() }
  }
  const data = await parseResponseBody(response)

  if (
    response.status === 401 &&
    unauthorizedHandler &&
    !suppressUnauthorized
  ) {
    unauthorizedHandler({ path, status: 401, data, authEpoch: requestEpoch })
  }

  return { status: response.status, data, retryAfter: response.headers.get('Retry-After') }
}


// ─────────────────────────────────────────────────────────────
// AUTHENTICATION
// ─────────────────────────────────────────────────────────────

export const loginUser =
  (username, password, recaptchaToken = '') =>
    request('/auth/login', {
      method: 'POST',
      isForm: true,
      body: { username, password, recaptchaToken }
    })

export const loginAsGuest =
  () => request('/auth/login-guest', { method: 'POST' })

export const registerUser =
  (username, password, recaptchaToken = '') =>
    request('/auth/register', {
      method: 'POST',
      isForm: true,
      body: { username, password, recaptchaToken }
    })

// ── Forgot password (3-step: captcha -> recovery code -> new password) ──

export const verifyForgotPasswordCaptcha =
  (username, recaptchaToken) =>
    request('/auth/forgot-password/captcha', {
      method: 'POST',
      isForm: true,
      body: { username, recaptchaToken }
    })

export const verifyRecoveryCode =
  (username, recoveryCode) =>
    request('/auth/forgot-password/recovery-code', {
      method: 'POST',
      isForm: true,
      body: { username, recoveryCode }
    })

export const requestPasswordReset =
  (username, recoveryCode, newPassword) =>
    request('/auth/forgot-password', {
      method: 'POST',
      isForm: true,
      body: { username, recoveryCode, newPassword }
    })

export const updatePassword =
  (currentPassword, updatedPassword) =>
    request('/auth/update-password', {
      method: 'POST',
      isForm: true,
      body: {
        current_password: currentPassword,
        updated_password: updatedPassword
      }
    })

export const logoutUser =
  () => request('/auth/logout', { method: 'POST' })

export const fetchCsrfToken =
  ({ suppressUnauthorized = false } = {}) => request('/auth/csrf-token', { suppressUnauthorized })

export const validateSession =
  () => request('/auth/session-status', { suppressUnauthorized: true })


// ─────────────────────────────────────────────────────────────
// USER PROFILE
// ─────────────────────────────────────────────────────────────

export const fetchUserProfile =
  () => request('/user/profile')

// Detailed usage dashboard. With `since` (the version of the last report) the
// server holds the request until the numbers change, for about 25 seconds.
export const fetchUsageReport =
  ({ days, timeZone, since }, signal) => {
    const params = new URLSearchParams({ window: days, tz: timeZone })
    if (since) params.append('since', since)
    return request(`/user/usage?${params}`, { signal })
  }

// "Delete My Data" — wipes usage data, keeps the account/login intact.
// The target user is derived from the session server-side; no username
// is (or should be) sent from the client.
export const deleteUserData =
  () => request('/user/delete-data', { method: 'DELETE' })

// "Remove My Account" — deletes the account and all its data, then signs
// the browser out server-side. Same session-derived-user note as above.
export const removeUserAccount =
  () => request('/user/remove-account', { method: 'DELETE' })


// ─────────────────────────────────────────────────────────────
// CALCULATORS
// ─────────────────────────────────────────────────────────────

function evaluateStandard(path, expression) {
  return request(path, {
    method: 'POST',
    isJson: true,
    body: { expression }
  })
}

export const evaluateSimple =
  expr => evaluateStandard('/calculator/simple', expr)

export const evaluateIntermediate =
  expr => evaluateStandard('/calculator/intermediate', expr)

export const evaluateBoolean =
  expr => evaluateStandard('/calculator/boolean', expr)

export const evaluateTrig =
  expr => evaluateStandard('/calculator/trig', expr)

export const evaluateCombined =
  expr => evaluateStandard('/calculator/combined', expr)

export const evaluateComplex =
  operation =>
    request('/calculator/complex', {
      method: 'POST',
      isJson: true,
      body: { operation }
    })


// ─────────────────────────────────────────────────────────────
// MATRIX / STATS / EQUATION / POLYNOMIAL / PROBABILITY
// ─────────────────────────────────────────────────────────────

export const calculateMatrix =
  (operation, size, matrix1, matrix2 = null) =>
    request('/calculator/matrix', {
      method: 'POST',
      isJson: true,
      body: {
        operation,
        size,
        matrix1,
        ...(matrix2 ? { matrix2 } : {})
      }
    })

export const calculateStats =
  data =>
    request('/calculator/stats', {
      method: 'POST',
      isJson: true,
      body: { data }
    })

export const solveEquation =
  equation =>
    request('/calculator/solve', {
      method: 'POST',
      isJson: true,
      body: { equation }
    })

export const calculateProbability =
  (distribution, params) =>
    request('/calculator/probability', {
      method: 'POST',
      isJson: true,
      body: { distribution, params }
    })

export const calculatePolynomial =
  (operation, coefficients, x = null) =>
    request('/calculator/polynomial', {
      method: 'POST',
      isJson: true,
      body: {
        operation,
        coefficients,
        ...(x !== null ? { x } : {})
      }
    })


    // ─────────────────────────────────────────────────────────────
// FINANCIAL CALCULATORS
// ─────────────────────────────────────────────────────────────

export const calculateEMI = (principal, annualRate, tenure, tenureUnit = 'years') =>
  request('/calculator/emi', {
    method: 'POST',
    isJson: true,
    body: { principal, annualRate, tenure, tenureUnit },
  })

export const calculateTax = (income, regime = 'new', deductions = 0) =>
  request('/calculator/tax', {
    method: 'POST',
    isJson: true,
    body: { income, regime, deductions },
  })

export const calculateCompoundInterest = (principal, rate, time, frequency = 'annually') =>
  request('/calculator/compound-interest', {
    method: 'POST',
    isJson: true,
    body: { principal, rate, time, frequency },
  })

export const calculateSalaryBreakdown = (
  basicSalary,
  hra = 0,
  da = 0,
  allowances = 0,
  pfContribution = 0,
  professionalTax = 0,
  otherDeductions = 0
) =>
  request('/calculator/salary-breakdown', {
    method: 'POST',
    isJson: true,
    body: {
      basicSalary,
      hra,
      da,
      allowances,
      pfContribution,
      professionalTax,
      otherDeductions,
    },
  })


// ─────────────────────────────────────────────────────────────
// EXPRESSION VALIDATION
// ─────────────────────────────────────────────────────────────

export const validateExpression = (expr, mode = 'simple') =>
  request(
    `/calculator/validate?expr=${encodeURIComponent(expr)}&mode=${encodeURIComponent(mode)}`
  )


// ─────────────────────────────────────────────────────────────
// NUMBER ANALYZER
// ─────────────────────────────────────────────────────────────

export const classifyNumber = (number) =>
  request('/analyzer/classify', {
    method: 'POST',
    isForm: true,
    body: { number },
  })

export const fetchBaseRepresentation = (number, choice) =>
  request('/analyzer/base-representation', {
    method: 'POST',
    isForm: true,
    body: { number, choice },
  })

export const fetchAllSeries = (terms) =>
  request('/analyzer/series/all', {
    method: 'POST',
    isJson: true,
    body: { terms },
  })

export const fetchSelectedSeries = (terms, choiceMap) =>
  request('/analyzer/series/selected', {
    method: 'POST',
    isJson: true,
    body: { terms, choiceMap },
  })

export const performBaseArithmetic = (number1, number2, base, operation) =>
  request('/analyzer/base-arithmetic', {
    method: 'POST',
    isJson: true,
    body: { number1, number2, base, operation },
  })


// ─────────────────────────────────────────────────────────────
// PASSWORD VAULT
// ─────────────────────────────────────────────────────────────

export const generatePassword = (_username, platform, length, customize = 'auto', customFields = {}) => {
  const params = new URLSearchParams()

  params.append('platform', platform)
  params.append('length', String(length))
  params.append('customize_password', customize)

  if (customize === 'custom') {
    Object.keys(customFields).forEach(key => {
      params.append('customization_checkboxes', key)
      params.append(key, String(customFields[key]))
    })
  }

  return request('/passwords/generate', {
    method: 'POST',
    isForm: true,
    body: params,
  })
}

export const savePassword = (_username, platform, password) =>
  request('/passwords/save', {
    method: 'POST',
    isForm: true,
    body: { platform, password },
  })

export const fetchAllPasswords = () =>
  request('/passwords/fetch?choice=All+Passwords')

export const fetchPlatformPassword = (platform) =>
  request(`/passwords/fetch?choice=Single&platform=${encodeURIComponent(platform)}`)

export const exportVaultEntries = () =>
  request('/passwords/export')

export const fetchGeneratedPasswordHistory = (page = 0, size = 12) =>
  request(`/passwords/generated-history?page=${page}&size=${size}`)

export const deleteVaultEntry = (platform) =>
  request(`/passwords/delete?platform=${encodeURIComponent(platform)}`, {
    method: 'DELETE',
  })

export const updateVaultEntry = (platform, password) =>
  request('/passwords/update', {
    method: 'PUT',
    isJson: true,
    body: { platform, password },
  })


// ─────────────────────────────────────────────────────────────
// HISTORY ENDPOINTS
// ─────────────────────────────────────────────────────────────

export const fetchCalculationHistory = (page = 0, size = 20) =>
  request(`/calculator/history?page=${page}&size=${size}`)

export const fetchFinancialHistory = (type, page = 0, size = 10) =>
  request(
    `/calculator/financial-history?type=${encodeURIComponent(type)}&page=${page}&size=${size}`
  )

// ─────────────────────────────────────────────────────────────
// ACTIVITY LOG
// ─────────────────────────────────────────────────────────────

export const logActivity =
  (summary, toolName, payload) =>
    request('/activity/log', {
      method: 'POST',
      isJson: true,
      body: { toolName, summary, payload }
    })

export const fetchActivityList =
  ({ tool, limit = 10, offset = 0 } = {}) => {

    const params = new URLSearchParams()

    if (tool) params.append('tool', tool)

    params.append('limit', limit)
    params.append('offset', offset)

    return request(`/activity/list?${params}`)
  }

export const clearActivity =
  tool =>
    request(
      `/activity/clear${tool ? `?tool=${tool}` : ''}`,
      { method: 'DELETE' }
    )


// ─────────────────────────────────────────────────────────────
// FAVORITES
// ─────────────────────────────────────────────────────────────

export const fetchFavorites =
  () => request('/favorites/list')

export const toggleFavorite =
  toolPath =>
    request('/favorites/toggle', {
      method: 'POST',
      isJson: true,
      body: { toolPath }
    })

export const removeFavorite =
  toolPath =>
    request('/favorites/toggle', {
      method: 'DELETE',
      isJson: true,
      body: { toolPath }
    })

export const reorderFavorites =
  orderedPaths =>
    request('/favorites/reorder', {
      method: 'PUT',
      isJson: true,
      body: { orderedPaths }
    })


// ─────────────────────────────────────────────────────────────
// UNIT CONVERTER (SPRINT 26)
// ─────────────────────────────────────────────────────────────

// Fetches the full unit-conversion reference table once. UnitConverterPage
// calls this on mount and does all grouping, filtering, and conversion
// arithmetic client-side — this is a plain GET, no CSRF token needed, and
// reachable by guest sessions like the calculators/analyzers.
export const fetchUnits =
  () => request('/units/list')


// ─────────────────────────────────────────────────────────────
// ADMIN APIs (SPRINT 17)
// ─────────────────────────────────────────────────────────────

export const fetchToolStatus =
  (signal) => request('/tools/status', { signal })

export const fetchAdminUsers =
  () => request('/admin/users')

export const updateUserRole =
  (username, role) =>
    request('/admin/users', {
      method: 'PUT',
      isJson: true,
      body: { username, role }
    })

export const deleteAdminUser =
  username =>
    request('/admin/users', {
      method: 'DELETE',
      isJson: true,
      body: { username }
    })

export const resetUserRecoveryCode =
  username =>
    request('/admin/users/recovery-code', {
      method: 'POST',
      isJson: true,
      body: { username }
    })

export const fetchAdminToolToggles =
  () => request('/admin/tool-toggles')

export const updateToolToggle = async (toolPath, enabled) => {
  const result = await request('/admin/tool-toggles', { method: 'PUT', isJson: true, body: { toolPath, enabled } })
  if (toolPath === '/emote-utils' && result.data?.success) {
    window.dispatchEvent(new Event('emote-availability'))
    try { localStorage.setItem('emote-availability', String(Date.now())) } catch { /* periodic checks still apply */ }
  }
  return result
}


// ─────────────────────────────────────────────────────────────
// WEB DEV TOOL
// ─────────────────────────────────────────────────────────────

export const fetchRequestHeaders =
  () => request('/webdev/request-headers')


// ─────────────────────────────────────────────────────────────
// FEEDBACK
// ─────────────────────────────────────────────────────────────

export const submitFeedback =
  feedbackData =>
    request('/feedback/submit', {
      method: 'POST',
      isJson: true,
      body: feedbackData
    })

    // ─────────────────────────────────────────────────────────────
// METRICS LOG (SPRINT 18)
// ─────────────────────────────────────────────────────────────
 
/**
 * Fire-and-forget single metric record.
 *
 * @param {object} payload
 *   toolName         {string}            required; one of MetricsDAO.VALID_TOOL_NAMES
 *   executionTimeMs  {number}            required; wall-clock duration
 *   memoryBytes      {number|null}       optional; used JS heap delta on Chromium
 *   latencyMs        {number|null}       optional; usually null for client-side
 *   success          {boolean}           optional; defaults to true
 *   errorCode        {string|null}       optional; opaque machine-readable label
 *
 * @returns {Promise<{status:number, data:object}>}
 *   Caller typically does not await this. Errors are swallowed by the
 *   logMetric utility in utils/logMetric.js.
 */
export const logMetric = (payload) =>
  request('/metrics/log', {
    method: 'POST',
    isJson: true,
    body:   payload,
  })
 
 
// ─────────────────────────────────────────────────────────────
// ADMIN ANALYTICS (SPRINT 18)
// ─────────────────────────────────────────────────────────────
 
/**
 * Fetch the aggregated admin analytics dashboard.
 *
 * @param {string} [window='7d']  One of '24h', '7d', '30d', 'all'.
 *   Unknown values are coerced server-side to '7d'.
 *
 * @returns {Promise<{status:number, data:object}>}
 *   data.data shape: { window, overall, topSlow, mostFailing, mostPopular, perTool }
 */
export const fetchAdminAnalytics = (window = '7d') =>
  request(`/admin/analytics?window=${encodeURIComponent(window)}`)

// ─────────────────────────────────────────────────────────────
// ADMIN FEEDBACK (read-only listing for admins)
// ─────────────────────────────────────────────────────────────

/**
 * Fetch a page of submitted feedback for the admin Feedback view.
 *
 * @param {object} [params]
 * @param {number} [params.limit=25]   Page size, server caps at 200.
 * @param {number} [params.offset=0]   Row offset (newest-first ordering).
 *
 * @returns {Promise<{status:number, data:object}>}
 *   data.data shape: { summary, limit, offset, total, entries[] }
 */
export const fetchAdminFeedback = ({ limit = 25, offset = 0 } = {}) => {
  const params = new URLSearchParams()
  params.append('limit',  limit)
  params.append('offset', offset)
  return request(`/admin/feedback?${params}`)
}


// ─────────────────────────────────────────────────────────────
// API FORMATTER (SPRINT 21)
// ─────────────────────────────────────────────────────────────

export const formatContent = (content, format) =>
  request('/formatter/format', {
    method: 'POST',
    isJson: true,
    body: { content, format },
  })

export const minifyContent = (content, format) =>
  request('/formatter/minify', {
    method: 'POST',
    isJson: true,
    body: { content, format },
  })

export const validateContent = (content, format) =>
  request('/formatter/validate', {
    method: 'POST',
    isJson: true,
    body: { content, format },
  })

export const getContentStats = (content, format) =>
  request('/formatter/stats', {
    method: 'POST',
    isJson: true,
    body: { content, format },
  })

export const validateAgainstSchema = (json, schema) =>
  request('/validator/schema', {
    method: 'POST',
    isJson: true,
    body: { json, schema },
  })

export const getSchemaTemplates = (category) => {
  const path = category
    ? `/validator/templates?category=${encodeURIComponent(category)}`
    : '/validator/templates'
  return request(path)
}

export const getSchemaTemplate = (name) =>
  request(`/validator/template/${encodeURIComponent(name)}`)


// REGEX BUILDER (SPRINT 22)

export const getRegexPatterns = () =>
  request('/regex/patterns')

export const getSavedRegexPatterns = () =>
  request('/regex/user')

export const validateRegexPattern = (pattern) =>
  request('/regex/validate', {
    method: 'POST',
    isJson: true,
    body: { pattern },
  })

export const testRegexPattern = (pattern, testString) =>
  request('/regex/test', {
    method: 'POST',
    isJson: true,
    body: { pattern, testString },
  })

export const explainRegexPattern = (pattern) =>
  request('/regex/explain', {
    method: 'POST',
    isJson: true,
    body: { pattern },
  })

export const saveRegexPattern = ({ pattern, description, category, exampleString }) =>
  request('/regex/save', {
    method: 'POST',
    isJson: true,
    body: { pattern, description, category, exampleString },
  })

export const deleteRegexPattern = (id) =>
  request(`/regex/user/${encodeURIComponent(id)}`, {
    method: 'DELETE',
  })

// B1 specification preview; no generation or export.
export const fetchBackendCatalog = (signal) => request('/backend-support/catalog', { signal })
export const validateBackendSpec = (body, signal) => request('/backend-support/validate', { method: 'POST', body, isJson: true, signal })
export const validateBackendDraft = (text, signal) => request('/backend-support/validate', { method: 'POST', jsonText: '{"request":' + text + '}', signal })

// B2: literal JSON preserves duplicate keys for strict server decoding.
export const generateBackendSchema = (text, signal) => request('/backend-support/generate', { method: 'POST', jsonText: '{"request":' + text + '}', signal })
export const exportBackendSchema = (text, digest, signal) => request('/backend-support/export', { method: 'POST', jsonText: '{"request":' + text + ',"expectedDigest":' + JSON.stringify(digest) + '}', signal, binary: true })

// Bounded catalog reads use the shared credentialed/session-aware client.
export const fetchEmoteCategories = (params = {}, signal) => request(`/emotes/categories?${new URLSearchParams(params)}`, { signal })
export const fetchEmoteCatalog = (params, signal) => request(`/emotes/catalog?${new URLSearchParams(params)}`, { signal })
export const fetchMyEmotes = (params = {}, signal) => request(`/emotes/mine?${new URLSearchParams(params)}`, { signal })
export const saveMyEmote = (entry, signal) => {
  const { id, revision, name, value, kind, categoryId, tags } = entry
  return request(`/emotes/mine${id ? `/${encodeURIComponent(id)}` : ''}`, { method: id ? 'PUT' : 'POST', isJson: true, body: { name, value, kind, categoryId, tags, ...(id ? { revision } : {}) }, signal })
}
export const deleteMyEmote = (entry, signal) => request(`/emotes/mine/${encodeURIComponent(entry.id)}?revision=${entry.revision}`, { method: 'DELETE', signal })

// ── Tool usage (Trending this week, For you) ──

export const recordToolUsage =
  (toolPath) => request('/search/record-usage', { method: 'POST', isJson: true, body: { toolPath } })
