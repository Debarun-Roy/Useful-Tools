export const CAPTCHA_TIMEOUT_MS = 20_000

const CAPTCHA_FAILED_MESSAGE =
  'The captcha check could not run, so your details were not sent. ' +
  'Turn off any ad or script blocker for this site, reload the page and try again. ' +
  'If it still fails, captcha may not be set up for this site address.'

export class CaptchaError extends Error {
  constructor(cause) {
    super(CAPTCHA_FAILED_MESSAGE, { cause })
    this.name = 'CaptchaError'
  }
}

// A key pasted with surrounding whitespace is unknown to Google, which then
// rejects every captcha request.
export function normalizeSiteKey(value) {
  return value?.trim() || ''
}

/**
 * Gets a reCAPTCHA token before an API call. Google rejects with an Error, null
 * or nothing at all, for example when the site key does not allow the page's
 * domain. Every case becomes a CaptchaError, so that pages never report it as
 * an unreachable server.
 */
export async function requestCaptchaToken(executeRecaptcha, action, timeoutMs = CAPTCHA_TIMEOUT_MS) {
  let timer
  try {
    const token = await Promise.race([
      executeRecaptcha(action),
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('Timed out waiting for reCAPTCHA')), timeoutMs)
      }),
    ])
    if (!token) throw new Error('reCAPTCHA returned no token')
    return token
  } catch (cause) {
    console.error(
      `reCAPTCHA failed for "${action}" on ${globalThis.location?.hostname ?? 'unknown host'}. ` +
      'Check that VITE_RECAPTCHA_SITE_KEY is a v3 site key and that this domain is listed for it.',
      cause ?? '(Google gave no reason)'
    )
    throw new CaptchaError(cause)
  } finally {
    clearTimeout(timer)
  }
}
