import assert from 'node:assert/strict'
import { loadApiClient, response } from './auth-lifecycle-tests.mjs'

export async function runAccountRecoveryTests() {
  const api = await loadApiClient()
  const originalFetch = globalThis.fetch
  const calls = []
  let reply = response(200, { success: true, data: {} })
  let signedOut = 0
  api.setUnauthorizedHandler(() => { signedOut++ })
  globalThis.fetch = async (url, options) => { calls.push({ url: String(url), ...options }); return reply }
  try {
    await api.resetUserRecoveryCode('some user')
    assert.ok(calls[0].url.endsWith('/admin/users/recovery-code'))
    assert.equal(calls[0].method, 'POST')
    assert.deepEqual(JSON.parse(calls[0].body), { username: 'some user' })

    reply = response(403, { success: false, errorCode: 'INCORRECT_CURRENT_PASSWORD' })
    const { data } = await api.updatePassword('Old&pass#1', 'New+pass#2')
    assert.ok(calls[1].url.endsWith('/auth/update-password'))
    assert.deepEqual(Object.fromEntries(new URLSearchParams(calls[1].body)), {
      current_password: 'Old&pass#1', updated_password: 'New+pass#2',
    })
    assert.equal(data.errorCode, 'INCORRECT_CURRENT_PASSWORD')
    assert.equal(signedOut, 0, 'A mistyped current password must not end the session')
  } finally {
    api.setUnauthorizedHandler(null)
    globalThis.fetch = originalFetch
  }
}
