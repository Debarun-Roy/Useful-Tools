import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import path from 'node:path'
import { chromium } from '@playwright/test'

const dist = path.resolve('dist')
const backendCatalogFixture = JSON.parse(await readFile(
  path.resolve('../Useful-Tools/src/main/resources/backendsupport/catalog.json'), 'utf8',
))
const server = createServer(async (request, response) => {
  try {
    const pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname)
    const file = path.resolve(dist, `.${pathname}`)
    assert.ok(file === dist || file.startsWith(dist + path.sep), 'Requested file must stay in the build directory')
    let actual = pathname === '/' ? path.join(dist, 'index.html') : file
    let data
    try {
      data = await readFile(actual)
    } catch (error) {
      if (path.extname(actual)) throw error
      actual = path.join(dist, 'index.html')
      data = await readFile(actual)
    }
    const mime = {
      '.css': 'text/css', '.html': 'text/html', '.ico': 'image/x-icon', '.js': 'text/javascript',
      '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml', '.woff2': 'font/woff2',
    }
    response.writeHead(200, { 'content-type': mime[path.extname(actual)] || 'application/octet-stream' })
    response.end(data)
  } catch {
    response.writeHead(404)
    response.end('Not found')
  }
})

await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
const origin = `http://127.0.0.1:${server.address().port}`
const channel = process.env.BROWSER_CHANNEL
let browser

function fulfilled(route, status, data, headers = {}) {
  return route.fulfill({
    status,
    contentType: 'application/json',
    headers,
    body: JSON.stringify(data),
  })
}

async function installRoutes(page, { guestLoginSucceeds, emoteEnabled = false, backendSupportEnabled = false }) {
  const requests = []
  await page.route('**/*', route => {
    const url = new URL(route.request().url())
    if (url.origin === origin) return route.continue()
    if (url.hostname === 'fonts.googleapis.com') return route.fulfill({ contentType: 'text/css', body: '' })
    return route.abort()
  })
  await page.route('**/api/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    const pathName = url.pathname.replace(/^\/api/, '')
    const cookie = request.headers().cookie || ''
    requests.push({ origin: url.origin, path: pathName, method: request.method(), cookie })

    if (pathName === '/auth/login-guest') {
      if (!guestLoginSucceeds) {
        return fulfilled(route, 401, { success: false, error: 'Guest access is unavailable.' })
      }
      return fulfilled(route, 200, {
        success: true,
        data: { username: 'Guest User', csrfToken: 'synthetic-browser-token', isGuest: true, role: 'guest' },
      }, { 'set-cookie': 'JSESSIONID=synthetic-guest-session; Path=/; HttpOnly; SameSite=Lax' })
    }

    if (pathName === '/auth/session-status') {
      if (!cookie.includes('JSESSIONID=synthetic-guest-session')) {
        return fulfilled(route, 200, { success: true, data: { authenticated: false } })
      }
      return fulfilled(route, 200, {
        success: true,
        data: { authenticated: true, username: 'Guest User', role: 'guest' },
      })
    }

    if (pathName === '/auth/csrf-token') {
      if (!cookie.includes('JSESSIONID=synthetic-guest-session')) {
        return fulfilled(route, 401, { success: false, errorCode: 'UNAUTHENTICATED' })
      }
      return fulfilled(route, 200, { success: true, data: { csrfToken: 'synthetic-restored-token' } })
    }

    if (pathName === '/tools/status') {
      return fulfilled(route, 200, { success: true, data: { toggles: {
        '/emote-utils': emoteEnabled,
        '/backend-support': backendSupportEnabled,
      } } })
    }

    if (pathName === '/backend-support/catalog') {
      const catalog = structuredClone(backendCatalogFixture)
      catalog.access = {
        enabled: backendSupportEnabled,
        configured: true,
        adminPreview: false,
        sampleOnly: true,
        canValidate: backendSupportEnabled,
        canCustom: false,
      }
      catalog.generation = { schemaVersion: '0.2.0-b1', templateVersion: '0.2.0-b1', module: 'schema', canGenerate: false, canExport: false, targets: ['sqlite', 'postgresql'] }
      catalog.generationModules = ['migration', 'view', 'evaluator', 'etl', 'rest'].map(module => ({
        module, schemaVersion: '0.2.0-b1', templateVersion: `${module}-0.2.0-b1`,
        canGenerate: false, canExport: false, targets: ['sqlite', 'postgresql'], supported: [],
      }))
      catalog.generationModules.find(item => item.module === 'rest').python = { schemaVersion: '0.2.0-b1', templateVersion: 'rest-0.2.0-b1' }
      return fulfilled(route, 200, { success: true, data: catalog })
    }

    if (pathName === '/emotes/categories') {
      if (!emoteEnabled) return fulfilled(route, 403, { success: false, errorCode: 'TOOL_DISABLED' })
      return fulfilled(route, 200, { success: true, data: {
        catalogVersion: 'synthetic-v1',
        categories: [{ type: 'emoji', id: 'people', label: 'People', count: 1, subgroups: [] }],
      } })
    }

    if (pathName === '/emotes/catalog') {
      return fulfilled(route, 200, { success: true, data: {
        catalogVersion: 'synthetic-v1', items: [], total: 0, limit: 60, offset: 0, hasMore: false,
      } })
    }

    if (pathName === '/backend-support/validate') {
      return fulfilled(route, 200, { success: true, data: {
        result: { schemaVersion: '0.1.0', valid: true, findings: [] },
        sampleRequest: { sampleId: 'synthetic' },
      } })
    }

    return fulfilled(route, 200, { success: true, data: {} })
  })
  return requests
}

try {
  browser = await chromium.launch({ headless: true, args: ['--no-proxy-server'], ...(channel ? { channel } : {}) })
  const context = await browser.newContext()
  await context.addInitScript(() => {
    const key = '__test_block_auth_identity_storage'
    if (sessionStorage.getItem(key) === null) sessionStorage.setItem(key, 'true')
    const originalSetItem = Storage.prototype.setItem
    Storage.prototype.setItem = function (name, value) {
      if (sessionStorage.getItem(key) === 'true' && (name === 'username' || name === '_ut_role')) {
        throw new DOMException('Synthetic storage quota failure', 'QuotaExceededError')
      }
      return originalSetItem.call(this, name, value)
    }
  })

  const page = await context.newPage()
  const errors = []
  const dashboardNavigations = []
  page.on('pageerror', error => errors.push(error.message))
  page.on('framenavigated', frame => {
    if (frame === page.mainFrame() && new URL(frame.url()).pathname === '/dashboard') dashboardNavigations.push(frame.url())
  })
  const requests = await installRoutes(page, { guestLoginSucceeds: true })

  await page.goto(`${origin}/login`, { waitUntil: 'networkidle' })
  assert.equal((await page.locator('#root').innerText()).includes('Your session has expired'), false, 'A first-time unauthenticated visitor should not see an expiry notice')
  await page.getByRole('button', { name: 'Continue as Guest' }).click()
  await page.waitForURL(url => url.pathname === '/dashboard')
  try {
    await page.getByText('Guest User', { exact: false }).first().waitFor()
  } catch (error) {
    console.error('Dashboard render diagnostic:', JSON.stringify({
      url: page.url(), body: (await page.locator('#root').innerText().catch(() => '')).slice(0, 500),
      requests: requests.map(request => `${request.method} ${request.path}`), errors,
    }))
    throw error
  }
  await page.waitForFunction(() => document.body.innerText.includes('Guest User'))
  await page.waitForFunction(() => performance.getEntriesByType('resource').some(entry => entry.name.includes('/assets/dashboard-')))

  assert.equal(dashboardNavigations.length, 1, 'A successful guest login should navigate once')
  assert.equal(await page.getByRole('button', { name: 'Continue as Guest' }).count(), 0, 'Login should no longer be rendered')
  assert.equal(await page.evaluate(() => localStorage.getItem('username')), null, 'Auth works when local identity storage is unavailable')
  assert.ok(requests.every(request => request.origin === origin), 'API calls should stay on the frontend origin')
  const dashboardRequest = requests.find(request => request.path === '/tools/status')
  assert.ok(dashboardRequest, 'Dashboard initialization should request tool status')
  assert.match(dashboardRequest.cookie, /JSESSIONID=synthetic-guest-session/, 'Dashboard request reuses the guest session cookie')
  assert.equal(requests.some(request => request.path === '/emotes/categories'), false, 'Dashboard initialization must not load EmoteUtils categories')
  const disabledEmoteCard = page.locator('[role="button"]').filter({ hasText: 'EmoteUtils' }).first()
  assert.equal(await disabledEmoteCard.getAttribute('aria-disabled'), 'true', 'Dashboard should respect disabled EmoteUtils status')
  await disabledEmoteCard.evaluate(element => element.click())
  assert.equal(new URL(page.url()).pathname, '/dashboard', 'Disabled EmoteUtils should not open')
  const disabledBackendCard = page.locator('[role="button"]').filter({ hasText: 'Backend Support' }).first()
  assert.match(await disabledBackendCard.innerText(), /Disabled or unavailable/, 'Dashboard should respect disabled BackendSupport status')
  await page.waitForTimeout(15_100)
  assert.equal(requests.some(request => request.path === '/emotes/categories'), false, 'Disabled EmoteUtils must not poll its categories endpoint')

  await page.evaluate(() => sessionStorage.setItem('__test_block_auth_identity_storage', 'false'))
  await page.reload({ waitUntil: 'networkidle' })
  await page.waitForURL(url => url.pathname === '/dashboard')
  await page.getByText('Guest User', { exact: false }).first().waitFor()
  assert.ok(requests.some(request => request.path === '/auth/session-status' && request.cookie.includes('JSESSIONID=synthetic-guest-session')))
  assert.ok(requests.some(request => request.path === '/auth/csrf-token' && request.cookie.includes('JSESSIONID=synthetic-guest-session')))

  const normalPage = await context.newPage()
  const normalRequests = await installRoutes(normalPage, { guestLoginSucceeds: true })
  await normalPage.goto(`${origin}/login`, { waitUntil: 'networkidle' })
  await normalPage.evaluate(() => sessionStorage.setItem('__test_block_auth_identity_storage', 'false'))
  await normalPage.getByRole('button', { name: 'Continue as Guest' }).click()
  await normalPage.waitForURL(url => url.pathname === '/dashboard')
  await normalPage.getByText('Guest User', { exact: false }).first().waitFor()
  assert.equal(await normalPage.evaluate(() => localStorage.getItem('username')), 'Guest User')
  assert.ok(normalRequests.every(request => request.origin === origin), 'Staging proxy calls should stay on the frontend origin')
  assert.ok(normalRequests.some(request => request.path === '/tools/status' && request.cookie.includes('JSESSIONID=synthetic-guest-session')))

  await normalPage.goto(`${origin}/admin`, { waitUntil: 'networkidle' })
  await normalPage.waitForURL(url => url.pathname === '/dashboard')
  assert.equal(await normalPage.getByRole('heading', { name: /admin/i }).count(), 0, 'Guests remain excluded from the admin route')

  const enabledContext = await browser.newContext()
  const enabledPage = await enabledContext.newPage()
  const enabledRequests = await installRoutes(enabledPage, {
    guestLoginSucceeds: true,
    emoteEnabled: true,
    backendSupportEnabled: true,
  })
  await enabledPage.goto(`${origin}/login`, { waitUntil: 'networkidle' })
  await enabledPage.getByRole('button', { name: 'Continue as Guest' }).click()
  await enabledPage.waitForURL(url => url.pathname === '/dashboard')
  await enabledPage.getByText('Guest User', { exact: false }).first().waitFor()
  assert.equal(enabledRequests.some(request => request.path === '/emotes/categories'), false, 'Enabled categories stay lazy until EmoteUtils is opened')
  const backendCard = enabledPage.locator('[role="button"]').filter({ hasText: 'Backend Support' }).first()
  await backendCard.waitFor()
  assert.match(await backendCard.innerText(), /Enabled/, 'Backend Support dashboard access reflects backend catalog capability')

  const firstCategories = enabledPage.waitForResponse(response => response.url().includes('/api/emotes/categories?'))
  await enabledPage.locator('[role="button"]').filter({ hasText: 'EmoteUtils' }).first().click()
  await firstCategories
  await enabledPage.getByRole('heading', { name: 'EmoteUtils' }).waitFor()
  await enabledPage.getByRole('button', { name: 'People (1)' }).waitFor()
  assert.equal(enabledRequests.filter(request => request.path === '/emotes/categories').length, 1, 'Opening EmoteUtils loads category metadata once')

  const nextCatalog = enabledPage.waitForResponse(response => response.url().includes('/api/emotes/catalog?'))
  await enabledPage.getByRole('searchbox', { name: 'Search names or expressions' }).fill('smile')
  await nextCatalog
  assert.equal(enabledRequests.filter(request => request.path === '/emotes/categories').length, 1, 'Search changes reuse cached category metadata')
  await enabledPage.waitForTimeout(15_100)
  assert.equal(enabledRequests.filter(request => request.path === '/emotes/categories').length, 1, 'EmoteUtils does not poll category metadata after its initial load')

  await enabledPage.locator('[role="button"]').filter({ hasText: 'Backend Support' }).first().click()
  await enabledPage.waitForURL(url => url.pathname === '/backend-support')
  await enabledPage.getByText('Guest access: immutable built-in samples only.', { exact: true }).waitFor()
  const sampleValidation = enabledPage.getByRole('button', { name: 'Load and validate sample' })
  assert.equal(await sampleValidation.isDisabled(), false, 'Guest sample validation should be available')
  await sampleValidation.click()
  await enabledPage.getByText('Specification valid for B1 checks. No code was generated.', { exact: true }).waitFor()
  assert.ok(enabledRequests.some(request => request.path === '/backend-support/validate' && request.method === 'POST'))
  assert.equal(enabledRequests.some(request => request.path === '/backend-support/generate' || request.path === '/backend-support/export'), false, 'Guests must not access generation or export')
  await enabledContext.close()

  const failedPage = await context.newPage()
  const failedRequests = await installRoutes(failedPage, { guestLoginSucceeds: false })
  await failedPage.goto(`${origin}/login`, { waitUntil: 'networkidle' })
  await failedPage.getByRole('button', { name: 'Continue as Guest' }).click()
  await failedPage.getByRole('alert').getByText('Guest access is unavailable.').waitFor()
  assert.equal(new URL(failedPage.url()).pathname, '/login')
  assert.equal(await failedPage.getByRole('button', { name: 'Continue as Guest' }).count(), 1)
  assert.equal(failedRequests.some(request => request.path === '/tools/status'), false, 'Failed login must not initialize dashboard APIs')
  const expiredContext = await browser.newContext()
  await expiredContext.addInitScript(() => localStorage.setItem('username', 'previous-session-user'))
  const expiredPage = await expiredContext.newPage()
  await installRoutes(expiredPage, { guestLoginSucceeds: false })
  await expiredPage.goto(`${origin}/login`, { waitUntil: 'networkidle' })
  await expiredPage.getByText('Your session has expired. Please sign in again.', { exact: true }).waitFor()
  await expiredContext.close()

  assert.deepEqual(errors, [])

  console.log('PASS browser guest flow: auth restoration, first-visit expiry handling, staging tool visibility, lazy category loading, disabled polling prevention, category cache reuse, dashboard navigation, failed-login handling')
} finally {
  if (browser) await browser.close()
  await new Promise(resolve => server.close(resolve))
}
