import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { logoutUser } from '../../api/apiClient'
import { useAuth } from '../../auth/useAuth'
import AppHeader from '../../components/AppHeader/AppHeader'
import LockedResourceOverlay from '../../components/LockedResourceOverlay/LockedResourceOverlay'
import { BOARD_STYLES, saveBoardStyle, savedBoardStyle } from './boardStyles'
import { DailyCharts, HourGrid, ToolTable, TopTools } from './UsageCharts'
import { ago, change, duration, number, plural, successRate } from './usageFormat'
import { TIME_ZONE, useUsageFeed } from './useUsageFeed'
import styles from './UsagePage.module.css'

const PERIODS = [7, 30, 90]

const STATUS_TEXT = {
  loading: 'Loading',
  live: 'Live',
  retrying: 'Reconnecting',
  paused: 'Paused while you were away',
  error: 'Updates stopped',
}

export default function UsagePage() {
  const { username, logout } = useAuth()
  const navigate = useNavigate()
  const isGuest = username === 'Guest User'

  async function handleLogout() {
    try { await logoutUser() } catch { /* The local sign-out below still applies. */ }
    logout()
    navigate('/login')
  }

  return (
    <div className={styles.page}>
      <AppHeader username={username} onLogout={handleLogout} onBack={() => navigate('/profile')} backLabel="Profile" glyph="📈" />
      {isGuest
        ? <main className={styles.locked}><LockedResourceOverlay /></main>
        : <UsageBoard />}
    </div>
  )
}

function UsageBoard() {
  const [days, setDays] = useState(30)
  const [board, setBoard] = useState(savedBoardStyle)
  const { report, status, resume } = useUsageFeed(days)

  function chooseBoard(value) {
    setBoard(value)
    saveBoardStyle(value)
  }

  return (
    <main className={styles.board} data-board={board}>
      <div className={styles.inner}>
        <div className={styles.titleRow}>
          <h1 className={styles.title}>Your detailed usage</h1>
          <p className={styles.status} data-status={status}>
            <span className={styles.statusDot} aria-hidden="true" />
            <span role="status">{STATUS_TEXT[status]}</span>
            {status === 'paused' && <button type="button" className={styles.resume} onClick={resume}>Resume</button>}
            {status !== 'paused' && report && (
              <span className={styles.updated}>Updated {new Date(report.generatedAt).toLocaleTimeString()}</span>
            )}
          </p>
        </div>

        <div className={styles.controls}>
          <Choices legend="Period" name="usage-period" value={days} onChange={setDays}
            options={PERIODS.map(p => ({ value: p, label: `${p} days` }))} />
          <Choices legend="Dashboard style" name="usage-style" value={board} onChange={chooseBoard} options={BOARD_STYLES} />
        </div>

        {!report && status === 'error' && <p className={styles.notice} role="alert">Your usage could not be loaded. Reload the page to try again.</p>}
        {!report && status === 'retrying' && <p className={styles.notice}>The server can't be reached right now. This page keeps trying.</p>}
        {!report && status === 'loading' && <p className={styles.notice}>Loading your usage…</p>}
        {/* While another period loads, the previous numbers stay in place, dimmed. */}
        {report && <Report report={report} stale={report.windowDays !== days} />}
      </div>
    </main>
  )
}

function Choices({ legend, name, value, onChange, options }) {
  return (
    <fieldset className={styles.choices}>
      <legend>{legend}</legend>
      <div className={styles.choiceRow}>
        {options.map(option => (
          <label key={option.value} className={styles.choice}>
            <input type="radio" name={name} checked={option.value === value} onChange={() => onChange(option.value)} />
            <span>
              {option.swatch && (
                <i className={styles.swatch} aria-hidden="true"
                  style={{ background: `linear-gradient(135deg, ${option.swatch[0]} 50%, ${option.swatch[1]} 50%)` }} />
              )}
              {option.label}
            </span>
          </label>
        ))}
      </div>
    </fieldset>
  )
}

function Tile({ label, value, of, note, meter, lead }) {
  return (
    <section className={`${styles.card} ${styles.tile}`} data-lead={lead || undefined}>
      <h2 className={styles.tileLabel}>{label}</h2>
      <p className={styles.tileValue}>{value}{of != null && <span className={styles.tileOf}> of {of}</span>}</p>
      {meter != null && (
        <div className={styles.meter} aria-hidden="true"><span style={{ width: `${Math.min(100, 100 * meter)}%` }} /></div>
      )}
      {note && <p className={styles.tileNote}>{note}</p>}
    </section>
  )
}

function Card({ title, area, children }) {
  return (
    <section className={styles.card} data-area={area}>
      <h2 className={styles.cardTitle}>{title}</h2>
      {children}
    </section>
  )
}

function Report({ report, stale }) {
  const { totals, previous, streak, windowDays, toolCount, daily, tools, hours, recent } = report
  const rate = successRate(totals)
  const compare = field => change(totals[field], previous?.[field], windowDays)
  const now = Date.parse(report.generatedAt)

  return (
    <div className={styles.report} data-stale={stale || undefined} aria-busy={stale}>
      {!tools.length && (
        <p className={styles.notice}>
          Nothing recorded in the last {windowDays} days yet. Open any tool and the numbers appear here by themselves.
        </p>
      )}
      <div className={styles.tiles}>
        <Tile lead label="Tool opens" value={number(totals.opens)} note={compare('opens')} />
        <Tile label="Actions run" value={number(totals.actions)}
          note={compare('actions') ?? (totals.avgMs == null ? null : `${duration(totals.avgMs)} on average`)} />
        <Tile label="Tools used" value={totals.toolsUsed} of={toolCount} meter={totals.toolsUsed / toolCount} />
        <Tile label="Active days" value={totals.activeDays} of={windowDays} meter={totals.activeDays / windowDays} />
        <Tile label="Success rate" value={rate == null ? '–' : `${rate}%`}
          note={rate == null ? 'No actions yet' : totals.failures ? `${number(totals.failures)} of ${plural(totals.actions, 'action')} failed` : 'No failed actions'} />
        <Tile label="Current streak" value={plural(streak.current, 'day')} note={`Longest in 90 days: ${plural(streak.longest, 'day')}`} />
      </div>

      {tools.length > 0 && <div className={styles.cards}>
        <Card title="Activity over time" area="daily"><DailyCharts daily={daily} /></Card>
        <Card title="Most opened tools" area="top"><TopTools tools={tools} /></Card>
        <Card title="When you work" area="hours"><HourGrid hours={hours} /></Card>
        <Card title="Latest actions" area="recent">
          {recent.length ? (
            <ul className={styles.recent}>
              {recent.map(item => (
                <li key={item.id}>
                  <span><strong>{item.label}</strong><small>{item.tool}{item.success ? '' : ' · Failed'}</small></span>
                  <time dateTime={item.at}>{ago(item.at, now)}</time>
                </li>
              ))}
            </ul>
          ) : <p className={styles.quiet}>No actions yet.</p>}
        </Card>
        <Card title="Every tool you used" area="table"><ToolTable tools={tools} /></Card>
      </div>}

      <p className={styles.footnote}>
        An open is one visit to a tool. An action is one operation run inside it; EmoteUtils and Backend Support
        record opens only. This page shows your own usage only, and counts are kept for 90 days. Days run from midnight to
        midnight UTC; “When you work” uses your time zone ({TIME_ZONE}).
      </p>
    </div>
  )
}
