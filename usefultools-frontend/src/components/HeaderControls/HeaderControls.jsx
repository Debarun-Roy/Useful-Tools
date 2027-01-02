import ThemePicker from '../ThemePicker/ThemePicker'
import UserMenu from '../UserMenu/UserMenu'
import styles from './HeaderControls.module.css'

/**
 * HeaderControls — the right-hand side of every tool header: theme selector
 * and account menu, for guests and registered users alike.
 *
 * Set `onSurface` when the header uses the page surface colour instead of the
 * dark app-header colour, so the selector stays readable in every theme.
 * All other props go to UserMenu.
 */
export default function HeaderControls({ onSurface = false, ...userMenu }) {
  return (
    <div className={onSurface ? `${styles.controls} ${styles.onSurface}` : styles.controls}>
      <ThemePicker />
      <UserMenu variant="light" {...userMenu} />
    </div>
  )
}
