import assert from 'node:assert/strict'
import { test } from 'node:test'
import { startUsageFeed } from '../src/pages/UsagePage/usageFeed.js'
import { change, duration, number, successRate, ticks } from '../src/pages/UsagePage/usageFormat.js'

const ok = version => ({ status: 200, data: { success: true, data: { version } } })

/** Runs the feed against scripted answers and resolves once they are used up. */
function play(answers) {
  const seen = { since: [], reports: [], statuses: [], waits: [] }
  return new Promise(resolve => {
    const stop = startUsageFeed({
      load: async since => {
        seen.since.push(since)
        const answer = answers.shift()
        if (answer instanceof Error) throw answer
        return answer
      },
      onReport: report => seen.reports.push(report.version),
      onStatus: status => {
        seen.statuses.push(status)
        if (!answers.length) { stop(); resolve(seen) }
      },
      wait: async ms => { seen.waits.push(ms) },
    })
  })
}

test('each request carries the version already shown', async () => {
  const seen = await play([ok('a-1'), ok('a-2'), ok('a-2')])
  assert.deepEqual(seen.since, [null, 'a-1', 'a-2'])
  assert.deepEqual(seen.reports, ['a-1', 'a-2', 'a-2'])
})

test('failures back off, keep the version and recover', async () => {
  const seen = await play([ok('a-1'), new Error('offline'), { status: 503, data: {} }, ok('a-2'), new Error('offline')])
  assert.deepEqual(seen.statuses, ['live', 'retrying', 'retrying', 'live', 'retrying'])
  assert.deepEqual(seen.since, [null, 'a-1', 'a-1', 'a-1', 'a-2'])
  assert.deepEqual(seen.waits.slice(0, 4), [1000, 2000, 4000, 1000])
})

test('a refused request stops the feed', async () => {
  const seen = await play([{ status: 401, data: { success: false } }])
  await new Promise(resolve => setTimeout(resolve, 5))
  assert.deepEqual(seen.statuses, ['error'])
  assert.equal(seen.since.length, 1)
})

test('stopping cancels the open request and reports nothing more', async () => {
  let signal
  const calls = []
  const stop = startUsageFeed({
    load: (since, s) => { signal = s; return new Promise((_, reject) => s.addEventListener('abort', () => reject(new Error('aborted')))) },
    onReport: () => calls.push('report'),
    onStatus: status => calls.push(status),
  })
  stop()
  await new Promise(resolve => setTimeout(resolve, 5))
  assert.equal(signal.aborted, true)
  assert.deepEqual(calls, [])
})

test('numbers never overstate', () => {
  assert.equal(successRate({ actions: 0, failures: 0 }), null)
  assert.equal(successRate({ actions: 10_000, failures: 1 }), 99.9)
  assert.equal(change(5, 4, 7), '▲ 25% vs previous 7 days')
  assert.equal(change(0, 4, 7), '▼ 100% vs previous 7 days')
  assert.equal(change(5, 0, 7), 'No earlier activity to compare')
  assert.equal(change(5, undefined, 90), null)
  assert.equal(duration(null), '–')
  assert.equal(number(1284), '1,284')
  assert.equal(number(12_940), '12.9K')
})

test('axis ticks are whole numbers that cover the maximum', () => {
  for (const max of [0, 1, 3, 4, 5, 9, 17, 99, 101, 2500]) {
    const scale = ticks(max)
    assert.equal(scale[0], 0)
    assert.ok(scale.at(-1) >= Math.max(1, max) && scale.length <= 5 && scale.every(Number.isInteger), `${max}: ${scale}`)
  }
})
