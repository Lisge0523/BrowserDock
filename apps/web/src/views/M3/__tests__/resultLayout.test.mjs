import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const server = await createServer({
  root: fileURLToPath(new URL('../../../..', import.meta.url)),
  configFile: fileURLToPath(new URL('../../../../vite.config.ts', import.meta.url)),
  appType: 'custom',
  logLevel: 'error',
  server: { middlewareMode: true, hmr: false },
})
after(() => server.close())
const { resultLayout, resultBlocks } = await server.ssrLoadModule('/src/views/M3/resultLayout.ts')

test('a single answer is never squeezed into table cells', () => {
  const code = 'def sum(a, b):\n    return a + b\n'
  const result = { problem: 'Sum', approach: 'addition', python_code: code }
  assert.deepEqual(resultLayout(result).fields, Object.entries(result))
  assert.deepEqual(resultLayout({ items: [result] }).columns, [])
  assert.deepEqual(resultBlocks('python_code', code), [{ type: 'code', language: 'python', text: code }])
})

test('compact records keep their table, extra fields and original order', () => {
  const items = [{ title: 'Book', price: 0 }, { price: null, title: 'Other' }]
  const { fields, rows, columns } = resultLayout({ summary: 'Two books', items })
  assert.deepEqual(fields, [['summary', 'Two books']])
  assert.deepEqual(columns, ['title', 'price'])
  assert.deepEqual(rows, items)
})

test('long, multiline, code, nested and incompatible rows use sections', () => {
  for (const row of [{ text: '书'.repeat(60) }, { text: 'A\nB' }, { code: 'x=1' }, { meta: { price: 1 } },
    { a: 1, b: 2, c: 3, d: 4, e: 5 }]) {
    assert.deepEqual(resultLayout({ extracted: [row, row] }).columns, [])
  }
  assert.deepEqual(resultLayout([{ a: 1 }, { b: 2 }]).columns, [])
  assert.equal(resultLayout({ list: Array(101).fill({ price: 1 }) }).rows.length, 100)
})

test('fenced source and adjacent text are kept separate without interpreting HTML', () => {
  const value = '输入\n```html\n  <script>test()</script>\n```\n输出'
  assert.deepEqual(resultBlocks('answer', value), [
    { type: 'text', text: '输入' },
    { type: 'code', language: 'html', text: '  <script>test()</script>' },
    { type: 'text', text: '输出' },
  ])
})
