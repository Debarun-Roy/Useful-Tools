import assert from 'node:assert/strict'
import { normalizeApiBase, resolveApiBase } from '../src/api/apiBase.js'

async function run(name, fn) {
  try {
    await awaitMaybe(fn())
    console.log(`PASS ${name}`)
  } catch (error) {
    console.error(`FAIL ${name}`)
    console.error(error)
    process.exitCode = 1
  }
}

function awaitMaybe(value) {
  if (value && typeof value.then === 'function') {
    return value
  }
  return Promise.resolve(value)
}

await run('resolveApiBase defaults to same-origin api path', () => {
  assert.equal(resolveApiBase(undefined), '/api')
  assert.equal(resolveApiBase(''), '/api')
})

await run('normalizeApiBase trims and removes trailing slashes', () => {
  assert.equal(
    normalizeApiBase(' https://useful-tools-production-2d71.up.railway.app/api/ '),
    'https://useful-tools-production-2d71.up.railway.app/api'
  )
  assert.equal(normalizeApiBase('/api///'), '/api')
})

await run('cross-origin api base is rejected in production-like browser context', () => {
  globalThis.window = {
    location: {
      origin: 'https://usefultools-deba.vercel.app',
    },
  }

  assert.equal(
    resolveApiBase('https://useful-tools-production-2d71.up.railway.app/api'),
    '/api'
  )

  delete globalThis.window
})

await run('Vercel staging build uses same-origin proxy while local development can use direct staging API', () => {
  globalThis.window = {
    location: {
      origin: 'https://usefultools-deba.vercel.app',
    },
  }

  assert.equal(
    resolveApiBase(
      'https://useful-tools-production-2d71.up.railway.app/api',
      'https://talented-acceptance-staging.up.railway.app/api/',
      true,
    ),
    '/api'
  )
  assert.equal(
    resolveApiBase(
      'https://useful-tools-production-2d71.up.railway.app/api',
      'https://talented-acceptance-staging.up.railway.app/api/',
    ),
    'https://talented-acceptance-staging.up.railway.app/api'
  )
  assert.equal(
    resolveApiBase('/api', 'http://staging.invalid/api', true),
    '/api'
  )

  delete globalThis.window
})

await run('local development rejects cross-origin bases and uses its proxy path', () => {
  globalThis.window = {
    location: {
      origin: 'http://localhost:3000',
    },
  }

  assert.equal(resolveApiBase('/api'), '/api')
  assert.equal(resolveApiBase('http://localhost:8080/UsefulTools/api'), '/api')
  assert.equal(resolveApiBase('https://production.invalid/api'), '/api')
  assert.equal(resolveApiBase('/api/api'), '/api/api')

  delete globalThis.window
})

await run('Vercel proxy selects staging only from the staging project environment', async () => {
  const { createVercelConfig } = await import('../vercel.mjs')
  const staging = createVercelConfig({ VITE_API_BASE_STAGING: 'https://talented-acceptance-staging.up.railway.app/api/' })
  const production = createVercelConfig({ VITE_API_BASE: 'https://should-not-override-production.example/api' })

  assert.deepEqual(staging.rewrites[0], {
    source: '/api/:path*',
    destination: 'https://talented-acceptance-staging.up.railway.app/api/:path*',
  })
  assert.deepEqual(production.rewrites[0], {
    source: '/api/:path*',
    destination: 'https://useful-tools-production-2d71.up.railway.app/api/:path*',
  })
  assert.deepEqual(staging.rewrites[1], {
    source: '/:path*',
    destination: '/index.html',
  })
  assert.throws(
    () => createVercelConfig({ VITE_API_BASE_STAGING: 'http://staging.invalid/api' }),
    /HTTPS API base ending in \/api/,
  )
})

const { checkEmoteQuery } = await import('./emote-query.mjs')
await run('Emote URL canonicalization, exact literal queries, bounds and API encoding', checkEmoteQuery)
const { checkPrivateUnicode, checkDraftIsolation } = await import('./emote-private.mjs')
await run('Private Unicode17 golden policy, scalar bounds and caret insertion', checkPrivateUnicode)
await run('Private draft expiry, same-account recovery and identity/logout isolation', checkDraftIsolation)
const { runAuthLifecycleTests } = await import('./auth-lifecycle-tests.mjs')
await run('Auth restore, guest-login ordering, stale 401 handling, Strict Mode single-flight and registered login', runAuthLifecycleTests)
const { runAccountRecoveryTests } = await import('./account-recovery-tests.mjs')
await run('Admin recovery reset and current-password requests match the backend contract', runAccountRecoveryTests)
const { runRecaptchaTests } = await import('./recaptcha-tests.mjs')
await run('Captcha failures are reported as captcha failures, not as an unreachable server', runRecaptchaTests)
const { recordToolVisit } = await import('../src/utils/recordToolVisit.js')
await run('Opening a tool counts once per visit and a failed count is ignored', async () => {
  const sent = []
  const send = path => { sent.push(path); return Promise.reject(new Error('offline')) }
  for (const path of ['/dashboard', '/calculator', '/calculator', '/dashboard', '/calculator', '/profile']) recordToolVisit(path, send)
  await new Promise(resolve => setTimeout(resolve))
  assert.deepEqual(sent, ['/calculator', '/calculator'])
})
