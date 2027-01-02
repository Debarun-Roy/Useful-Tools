// Each value is styled by the [data-board] blocks in UsagePage.module.css.
export const BOARD_STYLES = [
  { value: 'executive', label: 'Executive',    swatch: ['#ffffff', '#2563eb'] },
  { value: 'control',   label: 'Control Room', swatch: ['#141a21', '#cf8a22'] },
  { value: 'bento',     label: 'Bento',        swatch: ['#e4defa', '#5b4bd6'] },
  { value: 'glass',     label: 'Glass',        swatch: ['#4a2a80', '#36a8cf'] },
  { value: 'editorial', label: 'Editorial',    swatch: ['#fbfaf7', '#b3261e'] },
]

const STORAGE_KEY = 'usefultools.usage-style'

export function savedBoardStyle() {
  try {
    const saved = localStorage.getItem(STORAGE_KEY)
    if (BOARD_STYLES.some(style => style.value === saved)) return saved
  } catch { /* Storage can be blocked; the default still works. */ }
  return BOARD_STYLES[0].value
}

export function saveBoardStyle(value) {
  try { localStorage.setItem(STORAGE_KEY, value) } catch { /* Applies to this visit only. */ }
}
