function stripTrailingSlashes(value) {
  return value.replace(/\/+$/, '')
}

function getWindowOrigin() {
  if (typeof window === 'undefined' || !window.location?.origin) {
    return null
  }

  return window.location.origin
}

export function normalizeApiBase(value, { allowCrossOrigin = false } = {}) {
  if (!value || !value.trim()) {
    return '/api'
  }

  const normalized = stripTrailingSlashes(value.trim())

  if (!/^https?:\/\//i.test(normalized)) {
    return normalized
  }

  const currentOrigin = getWindowOrigin()
  if (!currentOrigin) {
    return normalized
  }

  let apiOrigin
  try {
    apiOrigin = new URL(normalized).origin
  } catch {
    return '/api'
  }

  if (apiOrigin === currentOrigin) {
    return normalized
  }

  // Local staging development can call Railway directly. A Vercel production
  // build uses the project-scoped staging rewrite so its session cookie is
  // first-party to the browser.
  if (allowCrossOrigin) {
    try {
      if (new URL(normalized).protocol === 'https:') return normalized
    } catch {
      return '/api'
    }
  }

  console.warn(
    `Ignoring cross-origin VITE_API_BASE "${normalized}" and using same-origin "/api" instead.`
  )
  return '/api'
}

export function resolveApiBase(envValue, stagingEnvValue, useStagingProxy = false) {
  if (stagingEnvValue && stagingEnvValue.trim()) {
    if (useStagingProxy) return '/api'
    return normalizeApiBase(stagingEnvValue, { allowCrossOrigin: true })
  }
  return normalizeApiBase(envValue)
}
