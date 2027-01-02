// Every protected page that is a tool; other pages are not counted.
const TOOL_PATHS = new Set([
  '/emote-utils', '/backend-support', '/calculator', '/analyser', '/vault', '/converter',
  '/text-utils', '/encoding', '/code-utils', '/web-dev', '/image-tools', '/dev-utils',
  '/time-utils', '/formatter', '/regex-builder', '/data-viz', '/markdown', '/color-tools',
  '/placeholder', '/sql-formatter', '/bulk-converter',
])

let lastPath = null

/**
 * Counts one use each time a user opens a tool. Call it for every protected
 * page: leaving for the dashboard is what makes the next visit count again,
 * while tab and filter changes inside a tool do not.
 */
export function recordToolVisit(pathname, send) {
  if (pathname === lastPath) return
  lastPath = pathname
  if (TOOL_PATHS.has(pathname)) Promise.resolve(send(pathname)).catch(() => { /* Usage counts are optional. */ })
}
