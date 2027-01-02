import { useState } from 'react'
import { duration, fullDay, number, plural, shortDay, successRate, ticks } from './usageFormat'
import styles from './UsagePage.module.css'

const WEEKDAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']
const hour = h => `${String(h).padStart(2, '0')}:00`

/** The same numbers as a chart, for anyone who cannot or would rather not hover. */
function TableView({ columns, rows }) {
  return (
    <details className={styles.tableView}>
      <summary>Show as table</summary>
      <div className={styles.tableScroll} tabIndex={0} role="region" aria-label={`${columns.join(', ')} table`}>
        <table className={styles.table}>
          <thead><tr>{columns.map(c => <th key={c} scope="col">{c}</th>)}</tr></thead>
          <tbody>
            {rows.map(row => (
              <tr key={row[0]}>{row.map((cell, i) => i ? <td key={i}>{cell}</td> : <th key={i} scope="row">{cell}</th>)}</tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  )
}

function DailyColumns({ daily, field, title, noun }) {
  const [active, setActive] = useState(null)
  const scale = ticks(Math.max(...daily.map(d => d[field])))
  const top = scale.at(-1)
  const labelEvery = Math.ceil(daily.length / 6)
  const total = daily.reduce((sum, d) => sum + d[field], 0)
  const point = daily[active]

  function onKeyDown(event) {
    const last = daily.length - 1
    const next = {
      ArrowRight: Math.min(last, (active ?? -1) + 1),
      ArrowLeft: Math.max(0, (active ?? daily.length) - 1),
      Home: 0,
      End: last,
    }[event.key]
    if (next === undefined) return
    event.preventDefault()
    setActive(next)
  }

  return (
    <figure className={styles.chart}>
      <figcaption className={styles.chartTitle}>{title}</figcaption>
      <div
        className={styles.plot}
        role="group"
        tabIndex={0}
        aria-label={`${title}: ${plural(total, noun)} in ${daily.length} days. Use the arrow keys to read each day.`}
        onKeyDown={onKeyDown}
        onBlur={() => setActive(null)}
        onPointerLeave={() => setActive(null)}
      >
        {scale.map(value => (
          <div key={value} className={styles.gridline} style={{ bottom: `${100 * value / top}%` }}>
            <span>{number(value)}</span>
          </div>
        ))}
        <div className={styles.columns}>
          {daily.map((d, i) => (
            <div
              key={d.day}
              className={styles.columnSlot}
              data-active={i === active || undefined}
              onPointerEnter={() => setActive(i)}
              onPointerDown={() => setActive(i)}
            >
              {d[field] > 0 && <div className={styles.column} style={{ height: `${100 * d[field] / top}%` }} />}
            </div>
          ))}
        </div>
        {point && (
          <div
            className={styles.tooltip}
            role="status"
            style={{ left: `${Math.min(85, Math.max(15, 100 * (active + 0.5) / daily.length))}%` }}
          >
            <strong>{plural(point[field], noun)}</strong>
            <span>{fullDay(point.day)}</span>
          </div>
        )}
      </div>
      <div className={styles.xAxis} aria-hidden="true">
        {daily.map((d, i) => (daily.length - 1 - i) % labelEvery === 0 && (
          <span key={d.day} style={{ left: `${100 * (i + 0.5) / daily.length}%` }}>{shortDay(d.day)}</span>
        ))}
      </div>
    </figure>
  )
}

// Two charts rather than one with two scales: actions usually far outnumber opens.
export function DailyCharts({ daily }) {
  return (
    <>
      <div className={styles.dailyPair}>
        <DailyColumns daily={daily} field="opens" title="Tool opens per day" noun="open" />
        <DailyColumns daily={daily} field="actions" title="Actions per day" noun="action" />
      </div>
      <TableView
        columns={['Day', 'Opens', 'Actions']}
        rows={daily.toReversed().map(d => [fullDay(d.day), number(d.opens), number(d.actions)])}
      />
    </>
  )
}

export function TopTools({ tools }) {
  const ranked = tools.filter(tool => tool.opens > 0).slice(0, 8)
  if (!ranked.length) return <p className={styles.quiet}>No tool opens in this period.</p>
  const most = ranked[0].opens
  return (
    <ol className={styles.bars}>
      {ranked.map(tool => (
        <li key={tool.path}>
          <span className={styles.barName}>{tool.name}</span>
          <span className={styles.barTrack} aria-hidden="true">
            <span className={styles.bar} style={{ width: `${100 * tool.opens / most}%` }} />
          </span>
          <span className={styles.barValue}>{number(tool.opens)}</span>
        </li>
      ))}
    </ol>
  )
}

export function HourGrid({ hours }) {
  const [active, setActive] = useState(null)
  const cells = hours.flatMap((row, day) => row.map((count, h) => ({ day, h, count })))
  const busiest = cells.reduce((best, cell) => (cell.count > best.count ? cell : best))
  if (!busiest.count) return <p className={styles.quiet}>No actions in this period.</p>

  const level = count => (count ? Math.ceil(4 * count / busiest.count) : 0)
  const name = cell => `${WEEKDAYS[cell.day]} ${hour(cell.h)}`
  const shown = active ?? busiest

  function onKeyDown(event) {
    const step = { ArrowRight: [0, 1], ArrowLeft: [0, -1], ArrowDown: [1, 0], ArrowUp: [-1, 0] }[event.key]
    if (!step) return
    event.preventDefault()
    const day = Math.min(6, Math.max(0, shown.day + step[0]))
    const h = Math.min(23, Math.max(0, shown.h + step[1]))
    setActive({ day, h, count: hours[day][h] })
  }

  return (
    <>
      <p className={styles.gridReadout} role="status">
        {active ? '' : 'Busiest: '}<strong>{name(shown)}</strong>, {plural(shown.count, 'action')}
      </p>
      <div
        className={styles.hourGrid}
        role="group"
        tabIndex={0}
        aria-label="Actions by weekday and hour. Use the arrow keys to read each hour."
        onKeyDown={onKeyDown}
        onBlur={() => setActive(null)}
        onPointerLeave={() => setActive(null)}
      >
        {hours.map((row, day) => (
          <div key={WEEKDAYS[day]} className={styles.hourRow}>
            <span className={styles.hourLabel} aria-hidden="true">{WEEKDAYS[day]}</span>
            {row.map((count, h) => (
              <span
                key={h}
                className={styles.hourCell}
                data-level={level(count)}
                data-active={(active?.day === day && active.h === h) || undefined}
                onPointerEnter={() => setActive({ day, h, count })}
                onPointerDown={() => setActive({ day, h, count })}
              />
            ))}
          </div>
        ))}
        <div className={styles.hourRow} aria-hidden="true">
          <span className={styles.hourLabel} />
          {[0, 6, 12, 18].map(h => <span key={h} className={styles.hourTick}>{hour(h)}</span>)}
        </div>
      </div>
      <div className={styles.legend} aria-hidden="true">
        Fewer {[0, 1, 2, 3, 4].map(l => <span key={l} className={styles.hourCell} data-level={l} />)} More
      </div>
      <TableView
        columns={['Hour', 'Actions']}
        rows={cells.filter(cell => cell.count).sort((a, b) => b.count - a.count).map(cell => [name(cell), number(cell.count)])}
      />
    </>
  )
}

export function ToolTable({ tools }) {
  return (
    <div className={styles.tableScroll} tabIndex={0} role="region" aria-label="All tools used">
      <table className={styles.table}>
        <thead>
          <tr>
            {['Tool', 'Opens', 'Actions', 'Success', 'Average time', 'Last used'].map(c => <th key={c} scope="col">{c}</th>)}
          </tr>
        </thead>
        <tbody>
          {tools.map(tool => {
            const rate = successRate(tool)
            return (
              <tr key={tool.path}>
                <th scope="row">{tool.name}</th>
                <td>{number(tool.opens)}</td>
                <td>{tool.actions ? number(tool.actions) : '–'}</td>
                <td>{rate == null ? '–' : `${rate}%`}</td>
                <td>{duration(tool.avgMs)}</td>
                <td>{tool.lastUsed ? new Date(tool.lastUsed).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' }) : '–'}</td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
