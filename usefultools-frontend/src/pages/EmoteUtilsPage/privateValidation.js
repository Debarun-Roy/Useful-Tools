import policy from './unicode17.json' with { type: 'json' }

export const KINDS = ['ascii', 'kaomoji', 'symbol', 'emoji']
export const CATEGORIES = 'happy wink playful sad surprised neutral confused angry cool affection sleepy embarrassed actions animals hearts stars arrows math music marks shapes decorative custom'.split(' ')
function flags(cp) {
  let low = 0, high = policy.ranges.length - 1
  while (low <= high) { const mid = (low + high) >>> 1, [a, b, f] = policy.ranges[mid]; if (cp < a) high = mid - 1; else if (cp > b) low = mid + 1; else return f }
  return 0
}
export const scalarCount = value => [...value].length
export const byteCount = value => new TextEncoder().encode(value).length
export function textError(value, payload = true) {
  const cps = [...value].map(c => c.codePointAt(0)); let visible = false
  for (const cp of cps) {
    const f = flags(cp), exception = payload && (cp === 0x200d || cp >= 0xfe00 && cp <= 0xfe0f || cp >= 0xe0100 && cp <= 0xe01ef || cp >= 0xe0020 && cp <= 0xe007f)
    if (f & 1 || f & 2 && !exception) return 'Remove unsupported, control or invisible characters. Exact text will never be silently changed.'
    if (!(f & 14) && !exception) visible = true
  }
  if (!visible) return 'Include at least one visible character.'
  if (payload) for (let i = 0; i < cps.length; i++) if (cps[i] >= 0xe0000 && cps[i] <= 0xe007f) {
    const start = i
    while (i + 1 < cps.length && cps[i + 1] >= 0xe0000 && cps[i + 1] <= 0xe007f) i++
    if (!start || !policy.tagSequences.includes(String.fromCodePoint(...cps.slice(start - 1, i + 1)))) return 'Use a complete supported subdivision flag sequence.'
  }
  return ''
}
export function trimName(value) { const chars = [...value]; while (chars.length && flags(chars[0].codePointAt(0)) & 8) chars.shift(); while (chars.length && flags(chars.at(-1).codePointAt(0)) & 8) chars.pop(); return chars.join('') }
export function validateDraft(draft) {
  const errors = {}, nameError = textError(draft.name, false), valueError = textError(draft.value)
  if (nameError || scalarCount(trimName(draft.name)) > 80) errors.name = nameError || 'Use 1–80 characters for the name.'
  if (valueError || scalarCount(draft.value) > 256 || byteCount(draft.value) > 2048 || draft.kind === 'ascii' && [...draft.value].some(c => c.codePointAt(0) > 127)) errors.value = valueError || 'Use at most 256 characters; ASCII expressions accept ASCII characters only.'
  if (!KINDS.includes(draft.kind) || !CATEGORIES.includes(draft.categoryId)) errors.category = 'Choose a supported type and category.'
  if (draft.tags.length > 10 || draft.tags.some(t => textError(t, false) || scalarCount(trimName(t)) > 30)) errors.tags = 'Use up to ten tags, each 1–30 visible characters.'
  return errors
}
// Selection offsets are UTF-16; snap away from the middle of a surrogate pair.
export function insertSequence(value, sequence, start, end) {
  const split = n => n > 0 && n < value.length && /[\uD800-\uDBFF]/.test(value[n - 1]) && /[\uDC00-\uDFFF]/.test(value[n])
  const a = split(start) ? start - 1 : start, b = split(end) ? end + 1 : end
  return { value: value.slice(0, a) + sequence + value.slice(b), caret: a + sequence.length }
}
