// Pause between two requests, so a burst of activity cannot become a burst of requests.
export const MIN_GAP_MS = 1000
const MAX_BACKOFF_MS = 60_000

function pause(ms, signal) {
  return new Promise(resolve => {
    if (signal.aborted) return resolve()
    const timer = setTimeout(resolve, ms)
    signal.addEventListener('abort', () => { clearTimeout(timer); resolve() }, { once: true })
  })
}

/**
 * Keeps a usage report current by long polling. The first request answers at
 * once; each later one carries the version already shown, and the server holds
 * it until something changes or about 25 seconds pass.
 *
 * load(since, signal) resolves to { status, data } like apiClient's request().
 * onStatus gets 'live', 'retrying' (still trying) or 'error' (gave up).
 * Returns a function that stops the feed and cancels the open request.
 */
export function startUsageFeed({ load, onReport, onStatus, wait = pause }) {
  const controller = new AbortController()
  const { signal } = controller

  async function run() {
    let since = null
    let failures = 0
    while (!signal.aborted) {
      let result = null
      try {
        result = await load(since, signal)
      } catch { /* No connection: handled as a failed attempt below. */ }
      if (signal.aborted) return

      if (result?.status === 200 && result.data?.success) {
        failures = 0
        since = result.data.data.version
        onReport(result.data.data)
        onStatus('live')
        await wait(MIN_GAP_MS, signal)
      } else if (result && result.status >= 400 && result.status < 500) {
        // Signed out (apiClient handles the redirect) or refused: retrying cannot help.
        onStatus('error')
        return
      } else {
        failures += 1
        onStatus('retrying')
        await wait(Math.min(1000 * 2 ** failures, MAX_BACKOFF_MS), signal)
      }
    }
  }

  run()
  return () => controller.abort()
}
