import React, { useState } from 'react'
import { useNavigate, Link }   from 'react-router-dom'
import { useGoogleReCaptcha } from 'react-google-recaptcha-v3'
import { loginUser, loginAsGuest } from '../../api/apiClient'
import { useAuth }             from '../../auth/useAuth'
import { getGuestLoginIdentity } from '../../auth/authLifecycle'
import { CaptchaError, requestCaptchaToken } from '../../auth/recaptcha'
import AuthLayout              from '../../components/AuthLayout/AuthLayout'
import styles                  from './LoginPage.module.css'

const ERROR_MESSAGES = {
  MISSING_CREDENTIALS: 'Please enter both username and password.',
  USER_NOT_FOUND:      'No account found for that username. Try registering.',
  INVALID_CREDENTIALS: 'Incorrect password. Please try again.',
  ACCOUNT_LOCKED:      null, // Use the server message directly (contains time remaining).
  CAPTCHA_REQUIRED:       'Captcha verification is required.',
  CAPTCHA_INVALID:        'Captcha verification failed. Please try again.',
  CAPTCHA_NOT_CONFIGURED: 'Captcha verification is unavailable right now. Please try again later.',
  RATE_LIMITED:        'Too many login attempts. Please wait a moment before trying again.',
  INTERNAL_ERROR:      'Something went wrong on our end. Please try again.',
}

function getErrorMessage(errorCode, serverMessage) {
  if (errorCode === 'ACCOUNT_LOCKED') {
    return serverMessage || 'Account temporarily locked. Please try again later.'
  }
  return ERROR_MESSAGES[errorCode] ?? 'An unexpected error occurred.'
}

export default function LoginPage() {

  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [error,    setError]    = useState('')
  const [loading,  setLoading]  = useState(false)

  const { login, beginAuthentication, failAuthentication, authNotice, clearAuthNotice } = useAuth()
  const { executeRecaptcha } = useGoogleReCaptcha()
  const navigate = useNavigate()

  async function handleSubmit(e) {
    e.preventDefault()

    if (!username.trim() || !password) {
      setError('Please enter both username and password.')
      return
    }

    if (!import.meta.env.VITE_RECAPTCHA_SITE_KEY) {
      setError('Captcha is unavailable: independent development configuration is required.');
      return
    }

    if (!executeRecaptcha) {
      setError('Captcha is still loading. Please wait a moment and try again.')
      return
    }

    setLoading(true)
    setError('')
    let authenticationStarted = false

    try {
      const recaptchaToken = await requestCaptchaToken(executeRecaptcha, 'login')
      beginAuthentication()
      authenticationStarted = true
      const { data } = await loginUser(username.trim(), password, recaptchaToken)

      if (data.success) {
        // Pass the csrfToken from the response body so AuthContext can store
        // it in sessionStorage.  In cross-origin deployments (Vercel → Railway)
        // the XSRF-TOKEN cookie cannot be read from document.cookie, so the
        // token must come via the response body instead.
        // Role lives inside the data envelope (data.data.role) — Sprint 17.
        login(data.data.username, data.data.csrfToken, data.data.role)
        authenticationStarted = false
        navigate('/dashboard')
      } else {
        failAuthentication()
        authenticationStarted = false
        setError(getErrorMessage(data.errorCode, data.error))
      }
    } catch (err) {
      if (authenticationStarted) failAuthentication()
      setError(err instanceof CaptchaError
        ? err.message
        : 'Could not reach the server. Please check that Tomcat is running.')
    } finally {
      setLoading(false)
    }
  }

  async function handleGuestLogin() {
    setLoading(true)
    setError('')
    let authenticationStarted = false
    let responseReceived = false

    try {
      beginAuthentication()
      authenticationStarted = true
      const { data } = await loginAsGuest()
      responseReceived = true
      const guest = getGuestLoginIdentity(data)

      if (guest) {
        login(guest.username, guest.csrfToken, guest.role)
        authenticationStarted = false
        navigate('/dashboard')
      } else {
        failAuthentication()
        authenticationStarted = false
        setError(data.error || 'Failed to start guest session.')
      }
    } catch {
      if (authenticationStarted) failAuthentication()
      setError(responseReceived
        ? 'Guest login succeeded, but the application could not finish opening your session. Please try again.'
        : 'Could not reach the server. Please check that Tomcat is running.')
    } finally {
      setLoading(false)
    }
  }

  const localCaptchaUnavailable = import.meta.env.MODE === 'development' && !import.meta.env.VITE_RECAPTCHA_SITE_KEY

  return (
    <AuthLayout title="Sign in">
      {localCaptchaUnavailable && <p role="status">Local account login, registration and captcha recovery are unavailable until independent localhost reCAPTCHA keys are configured. Guest access remains available.</p>}

      <form onSubmit={handleSubmit} noValidate>

        {error && (
          <div className={styles.error} role="alert">
            {error}
          </div>
        )}

        {authNotice && (
          <div className={styles.notice} role="status">
            {authNotice}
          </div>
        )}

        <div className={styles.field}>
          <label htmlFor="username" className={styles.label}>Username</label>
          <input
            id="username"
            type="text"
            className={styles.input}
            value={username}
            onChange={e => {
              clearAuthNotice()
              setUsername(e.target.value)
            }}
            autoComplete="username"
            autoFocus
            disabled={loading}
            placeholder="Enter your username"
          />
        </div>

        <div className={styles.field}>
          <label htmlFor="password" className={styles.label}>Password</label>
          <div className={styles.passwordWrapper}>
            <input
              id="password"
              type={showPassword ? "text" : "password"}
              className={styles.input}
              value={password}
              onChange={e => {
                clearAuthNotice()
                setPassword(e.target.value)
              }}
              autoComplete="current-password"
              disabled={loading}
              placeholder="Enter your password"
            />
            <button
              type="button"
              className={styles.passwordToggle}
              onClick={() => setShowPassword(!showPassword)}
              disabled={loading}
              aria-label={showPassword ? "Hide password" : "Show password"}
              aria-pressed={showPassword}
            >
              {showPassword ? 'Hide' : 'Show'}
            </button>
          </div>
        </div>

        <div className={styles.forgotRow}>
          <Link to="/forgot-password" className={styles.forgotLink}>Forgot password?</Link>
        </div>

        <button
          type="submit"
          className={styles.button}
          disabled={loading}
        >
          {loading ? 'Signing in…' : 'Sign in'}
        </button>

        <button
          type="button"
          className={styles.guestButton}
          onClick={handleGuestLogin}
          disabled={loading}
        >
          {loading ? 'Starting guest session…' : 'Continue as Guest'}
        </button>

        <p className={styles.helperText}>
          This site is protected by reCAPTCHA. Verifying will not show a
          checkbox — it runs automatically when you sign in.
        </p>

      </form>

      <p className={styles.footer}>
        Don't have an account?{' '}
        <Link to="/register">Create one</Link>
      </p>

    </AuthLayout>
  )
}
