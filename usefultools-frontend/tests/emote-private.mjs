import assert from 'node:assert/strict'
import fs from 'node:fs/promises'
import { textError, validateDraft, insertSequence, byteCount, scalarCount } from '../src/pages/EmoteUtilsPage/privateValidation.js'
import { rememberDraft, expireDraft, clearDraft, resumeDraft, loginDraft } from '../src/pages/EmoteUtilsPage/draftMemory.js'
export async function checkPrivateUnicode() {
  const fixtures = JSON.parse(await fs.readFile(new URL('../../docs/03_EmoteUtils/e0/fixtures.json', import.meta.url), 'utf8'))
  for (const item of fixtures.values) assert.equal(!validateDraft({ name: 'Fixture', value: item.value, kind: 'emoji', categoryId: 'custom', tags: [] }).value, item.accept, item.id)
  assert(textError('\ud800'))
  const draft = { name: ' x ', value: '😀'.repeat(256), kind: 'emoji', categoryId: 'custom', tags: [] }
  assert.deepEqual(validateDraft(draft), {}); assert.equal(scalarCount(draft.value), 256); assert.equal(byteCount(draft.value), 1024)
  assert(validateDraft({ ...draft, value: draft.value + 'x' }).value)
  assert(validateDraft({ ...draft, name: '\tx' }).name)
  assert(validateDraft({ ...draft, tags: Array(11).fill('tag') }).tags)
  assert.deepEqual(insertSequence('a😀b', '👍🏽', 2, 2), { value: 'a👍🏽b', caret: 5 })
  assert.deepEqual(insertSequence('abc', ':))', 1, 2), { value: 'a:))c', caret: 4 })
}
export function checkDraftIsolation() {
  clearDraft(); rememberDraft('A', { value: 'private' }); expireDraft(); assert.equal(resumeDraft('B'), null); loginDraft('A'); assert.equal(resumeDraft('A').value, 'private')
  loginDraft('B'); assert.equal(resumeDraft('A'), null); rememberDraft('A', { value: 'private' }); clearDraft(); assert.equal(resumeDraft('A'), null)
}
