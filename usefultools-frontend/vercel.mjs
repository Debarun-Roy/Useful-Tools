const PRODUCTION_API_BASE = 'https://useful-tools-production-2d71.up.railway.app/api'

function configuredStagingApiBase(value) {
  if (!value?.trim()) return null

  const target = new URL(value.trim())
  if (target.protocol !== 'https:' || target.pathname.replace(/\/+$/, '') !== '/api' || target.search || target.hash) {
    throw new Error('VITE_API_BASE_STAGING must be an HTTPS API base ending in /api')
  }

  return `${target.origin}/api`
}

export function createVercelConfig(env = process.env) {
  const apiBase = configuredStagingApiBase(env.VITE_API_BASE_STAGING) || PRODUCTION_API_BASE
  return {
    rewrites: [
      { source: '/api/:path*', destination: `${apiBase}/:path*` },
      { source: '/:path*', destination: '/index.html' },
    ],
  }
}

export const config = createVercelConfig()
