import assert from 'node:assert/strict'
import { CaptchaError, normalizeSiteKey, requestCaptchaToken } from '../src/auth/recaptcha.js'

export async function runRecaptchaTests() {
  assert.equal(normalizeSiteKey(' site-key\n'), 'site-key')
  assert.equal(normalizeSiteKey(undefined), '')

  const actions = []
  const token = await requestCaptchaToken(async action => { actions.push(action); return 'token' }, 'login')
  assert.equal(token, 'token')
  assert.deepEqual(actions, ['login'])

  const failures = [
    () => { throw new Error('Invalid site key or not loaded in api.js') },
    () => Promise.reject(null),
    async () => '',
    () => new Promise(() => {}),
  ]
  const logged = []
  const originalError = console.error
  console.error = (...args) => logged.push(args)
  try {
    for (const execute of failures) {
      await assert.rejects(requestCaptchaToken(execute, 'register', 20), CaptchaError)
    }
  } finally {
    console.error = originalError
  }
  assert.equal(logged.length, failures.length, 'Each failure leaves its cause in the browser console')
}
