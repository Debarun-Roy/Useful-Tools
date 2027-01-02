import ThemePicker from '../ThemePicker/ThemePicker'
import UserMenu from '../UserMenu/UserMenu'
import styles from './HeaderControls.module.css'

/**
 * HeaderControls — the right-hand side of every tool header: theme selector
 * and account menu, for guests and registered users alike.
 *
 * Set `onSurface` when the header uses the page surface colour instead of the
 * dark app-header colour, so the selector stays readable in every theme.
 * `children` (the dashboard's Admin button) sit between the two.
 * All other props go to UserMenu.
 *
 * On phones the stylesheet arranges the whole header in two rows: brand and
 * account on top, navigation and theme below. It expects the header's first
 * child to wrap the brand, followed by any navigation buttons.
 */
export default function HeaderControls({ onSurface = false, children, ...userMenu }) {
  return (
    <div className={onSurface ? `${styles.controls} ${styles.onSurface}` : styles.controls}>
      <ThemePicker />
      {children}
      <UserMenu variant="light" {...userMenu} />
    </div>
  )
}
