const WHOLE = new Intl.NumberFormat('en')
const COMPACT = new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 1 })

export const number = value => (value < 10_000 ? WHOLE : COMPACT).format(value)
export const plural = (count, word) => `${WHOLE.format(count)} ${word}${count === 1 ? '' : 's'}`

export function duration(ms) {
  if (ms == null) return '–'
  if (ms < 1) return '<1 ms'
  return ms < 1000 ? `${Math.round(ms)} ms` : `${(ms / 1000).toFixed(1)} s`
}

/** Share of actions that worked, or null when nothing ran. Never rounds a failure up to 100%. */
export function successRate({ actions, failures }) {
  if (!actions) return null
  const rate = 100 * (actions - failures) / actions
  return failures ? Math.min(99.9, Math.round(rate * 10) / 10) : 100
}

/** Change against the previous period in words, e.g. "▲ 25% vs previous 30 days". */
export function change(current, previous, days) {
  if (previous == null) return null
  if (!previous) return current ? 'No earlier activity to compare' : null
  const percent = Math.round(100 * (current - previous) / previous)
  if (!percent) return `Same as previous ${days} days`
  return `${percent > 0 ? '▲' : '▼'} ${WHOLE.format(Math.abs(percent))}% vs previous ${days} days`
}

/** Clean whole-number axis ticks from 0 to at least `max`, five at most. */
export function ticks(max) {
  const rough = Math.max(1, max) / 4
  const power = 10 ** Math.floor(Math.log10(rough))
  const step = Math.max(1, [1, 2, 5, 10].find(n => n * power >= rough) * power)
  return Array.from({ length: Math.ceil(Math.max(1, max) / step) + 1 }, (_, i) => i * step)
}

// Report days are UTC days; format them as such or they shift west of Greenwich.
const utcDay = options => {
  const format = new Intl.DateTimeFormat('en-GB', { ...options, timeZone: 'UTC' })
  return day => format.format(new Date(`${day}T00:00:00Z`))
}
export const shortDay = utcDay({ day: 'numeric', month: 'short' })
export const fullDay = utcDay({ weekday: 'short', day: 'numeric', month: 'short', year: 'numeric' })

export function ago(iso, now) {
  const seconds = Math.max(0, (now - Date.parse(iso)) / 1000)
  if (seconds < 60) return 'just now'
  if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`
  if (seconds < 86_400) return `${Math.floor(seconds / 3600)} h ago`
  return `${plural(Math.floor(seconds / 86_400), 'day')} ago`
}
