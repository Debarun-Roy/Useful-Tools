import { useState } from 'react'
import styles from './RecoveryCodeReveal.module.css'

/*
 * Shows a newly issued recovery code. The server only keeps a hash, so this is
 * the user's one chance to save it: continuing requires an acknowledgement.
 */
export default function RecoveryCodeReveal({ code, warning, onContinue }) {
  const [copied,       setCopied]       = useState(false)
  const [acknowledged, setAcknowledged] = useState(false)

  function handleCopyCode() {
    navigator.clipboard.writeText(code).then(() => {
      setCopied(true)
      setTimeout(() => setCopied(false), 2000)
    })
  }

  return (
    <>
      <div className={styles.recoveryWarning}>{warning}</div>

      <div className={styles.recoveryCodeBox}>
        <code className={styles.recoveryCodeValue}>{code}</code>
        <button
          type="button"
          className={styles.copyButton}
          onClick={handleCopyCode}
        >
          {copied ? 'Copied' : 'Copy'}
        </button>
      </div>

      <label className={styles.acknowledgeRow}>
        <input
          type="checkbox"
          checked={acknowledged}
          onChange={e => setAcknowledged(e.target.checked)}
        />
        I've saved this recovery code somewhere safe.
      </label>

      <button
        type="button"
        className={styles.button}
        disabled={!acknowledged}
        onClick={onContinue}
      >
        Continue to sign in
      </button>
    </>
  )
}
