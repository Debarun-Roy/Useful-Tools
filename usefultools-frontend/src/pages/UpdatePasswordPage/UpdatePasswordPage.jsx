import { useState }        from 'react'
import { useNavigate }     from 'react-router-dom'
import { updatePassword, logoutUser } from '../../api/apiClient'
import { useAuth }         from '../../auth/useAuth'
import AuthLayout          from '../../components/AuthLayout/AuthLayout'
import LockedResourceOverlay from '../../components/LockedResourceOverlay/LockedResourceOverlay'
import styles              from './UpdatePasswordPage.module.css'

const ERROR_MESSAGES = {
  MISSING_PARAMETERS:    'Please fill in all required fields.',
  INCORRECT_CURRENT_PASSWORD: 'Your current password is incorrect.',
  ACCOUNT_LOCKED:        'Too many failed attempts. Please wait 15 minutes and try again.',
  RATE_LIMITED:          'Too many attempts. Please wait a moment before trying again.',
  PASSWORD_TOO_SHORT:    'New password must be at least 8 characters long.',
  USER_NOT_FOUND:        'Account not found. Please sign out and sign in again.',
  // Sprint 6: password history check
  PASSWORD_RECENTLY_USED: 'This password was recently used. Please choose a different password.',
  INTERNAL_ERROR:        'Something went wrong on our end. Please try again.',
}

function getErrorMessage(errorCode) {
  return ERROR_MESSAGES[errorCode] ?? 'An unexpected error occurred.'
}

export default function UpdatePasswordPage() {

  const { username, logout } = useAuth()
  const navigate = useNavigate()
  const isGuest = username === 'Guest User'

  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword,     setNewPassword]     = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [error,           setError]           = useState('')
  const [success,         setSuccess]         = useState(false)
  const [loading,         setLoading]         = useState(false)

  async function handleSubmit(e) {
    e.preventDefault()

    if (!currentPassword) {
      setError('Please enter your current password.')
      return
    }

    if (!newPassword) {
      setError('Please enter a new password.')
      return
    }

    if (newPassword !== confirmPassword) {
      setError('Passwords do not match. Please re-enter.')
      return
    }

    setLoading(true)
    setError('')

    try {
      const { data } = await updatePassword(currentPassword, newPassword)

      if (data.success) {
        setSuccess(true)
        setTimeout(async () => {
          try { await logoutUser() } catch { /* ignore */ }
          logout()
          navigate('/login')
        }, 2000)
      } else {
        setError(getErrorMessage(data.errorCode))
      }
    } catch {
      setError('Could not reach the server. Please check that Tomcat is running.')
    } finally {
      setLoading(false)
    }
  }

  if (success) {
    return (
      <AuthLayout title="Password updated">
        <div className={styles.success}>
          ✓ Password updated successfully. Redirecting to sign in…
        </div>
      </AuthLayout>
    )
  }

  if (isGuest) {
    return (
      <AuthLayout title="Update password">
        <div style={{ position: 'relative', minHeight: '300px' }}>
          <div style={{ opacity: 0.5, pointerEvents: 'none', userSelect: 'none' }}>
            <form noValidate>
              <div className={styles.field}>
                <span className={styles.label}>Account</span>
                <div className={styles.usernameDisplay}>{username}</div>
              </div>
              <div className={styles.field}>
                <label htmlFor="current-password" className={styles.label}>Current password</label>
                <input
                  id="current-password"
                  type="password"
                  className={styles.input}
                  placeholder="Enter your current password"
                  disabled
                />
              </div>
              <div className={styles.field}>
                <label htmlFor="new-password" className={styles.label}>New password</label>
                <input
                  id="new-password"
                  type="password"
                  className={styles.input}
                  placeholder="At least 8 characters"
                  disabled
                />
              </div>
              <div className={styles.field}>
                <label htmlFor="confirm-password" className={styles.label}>Confirm new password</label>
                <input
                  id="confirm-password"
                  type="password"
                  className={styles.input}
                  placeholder="Re-enter new password"
                  disabled
                />
              </div>
              <button type="submit" className={styles.button} disabled>
                Update password
              </button>
            </form>
          </div>
          <LockedResourceOverlay />
        </div>
      </AuthLayout>
    )
  }

  return (
    <AuthLayout title="Update password">

      <form onSubmit={handleSubmit} noValidate>

        {error && (
          <div className={styles.error} role="alert">
            {error}
          </div>
        )}

        <div className={styles.field}>
          <span className={styles.label}>Account</span>
          <div className={styles.usernameDisplay}>{username}</div>
        </div>

        <div className={styles.field}>
          <label htmlFor="current-password" className={styles.label}>Current password</label>
          <input
            id="current-password"
            type="password"
            className={styles.input}
            value={currentPassword}
            onChange={e => setCurrentPassword(e.target.value)}
            autoComplete="current-password"
            autoFocus
            disabled={loading}
            placeholder="Enter your current password"
          />
        </div>

        <div className={styles.field}>
          <label htmlFor="new-password" className={styles.label}>New password</label>
          <input
            id="new-password"
            type="password"
            className={styles.input}
            value={newPassword}
            onChange={e => setNewPassword(e.target.value)}
            autoComplete="new-password"
            disabled={loading}
            placeholder="At least 8 characters"
          />
        </div>

        <div className={styles.field}>
          <label htmlFor="confirm-password" className={styles.label}>
            Confirm new password
          </label>
          <input
            id="confirm-password"
            type="password"
            className={styles.input}
            value={confirmPassword}
            onChange={e => setConfirmPassword(e.target.value)}
            autoComplete="new-password"
            disabled={loading}
            placeholder="Re-enter new password"
          />
        </div>

        <button
          type="submit"
          className={styles.button}
          disabled={loading}
        >
          {loading ? 'Updating…' : 'Update password'}
        </button>

      </form>

    </AuthLayout>
  )
}
