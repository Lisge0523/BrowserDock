// 用 psql 的只读事务和合成行验证实际核验脚本，无需建表。参数为 Docker 容器、用户和库名。
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const [container = 'deploy-postgres-1', user = 'minibrowser', db = 'minibrowser'] = process.argv.slice(2)
const source = readFileSync(new URL('./check-run-evidence.sql', import.meta.url), 'utf8')
const query = source.match(/WITH target AS \([\s\S]+?FROM counts c LEFT JOIN target t ON true;/)?.[0]
assert.ok(query, '找不到截图判定查询，请同步更新测试入口')

const cases = [
  // 名称、已执行步数、截图步号、失败原因、期望判定
  ['first', 0, [0], 'LOGIN_REQUIRED', 'MATCHED'],
  ['finish', 0, [0], '', 'MATCHED'],
  ['ordinary', 2, [1, 2], '', 'MATCHED'],
  ['terminal', 2, [1, 2, 2], 'LOGIN_REQUIRED', 'MATCHED'],
  ['model', 1, [1, 1], 'MODEL_ERROR', 'MATCHED'],
  ['missing', 2, [2, 2], 'LOGIN_REQUIRED', 'CHECK_STEPS'],
  ['outside', 2, [0, 1, 2], 'LOGIN_REQUIRED', 'CHECK_STEPS'],
  ['success-duplicate', 2, [1, 2, 2], '', 'CHECK_STEPS'],
  ['early-duplicate', 2, [1, 1, 2], 'LOGIN_REQUIRED', 'CHECK_STEPS'],
  ['three', 1, [1, 1, 1], 'LOGIN_REQUIRED', 'CHECK_STEPS'],
  ['same-key', 1, [1, 1], 'LOGIN_REQUIRED', 'CHECK_STEPS'],
  ['unpaired', 1, [1], '', 'PAIR_MISMATCH'],
  ['empty', 1, [], '', 'NO_FRAME'],
  ['unknown', 0, [], '', 'RUN_NOT_FOUND'],
  // 最后一列标记慢决策帧的事件序号，历史数据可缺省。
  ['decision-zero', 0, [0, 0], '', 'MATCHED', [1, 2]],
  ['decision-and-terminal', 0, [0, 0], 'MODEL_ERROR', 'MATCHED', [1]],
  ['decision-mix', 2, [0, 1, 1, 2, 2], '', 'MATCHED', [1, 3, 5]],
  ['decision-missing', 2, [1, 2], '', 'CHECK_STEPS', [1]],
  ['decision-only', 1, [1], '', 'CHECK_STEPS', [1]],
  ['decision-outside', 1, [1, 2], '', 'CHECK_STEPS', [2]],
  ['decision-negative', 1, [-1, 1], '', 'CHECK_STEPS', [1]],
  ['decision-duplicate', 1, [0, 1, 1], '', 'CHECK_STEPS', [1]],
  ['zero-duplicate', 0, [0, 0], '', 'CHECK_STEPS'],
]

const fixtures = cases.map(([name, steps, frames, code, , decisions = []]) => `
WITH agent_run AS (
  SELECT 'fixture' AS id, '${code ? 'FAILED' : 'SUCCEEDED'}' AS status, ${steps} AS steps_used,
         '${code}' AS error_code WHERE '${name}' <> 'unknown'
), agent_run_event AS (
  SELECT 'fixture' AS run_id, 'artifact.screenshot' AS type, seq, step,
         CASE WHEN seq = ANY(ARRAY[${decisions.join(',')}]::int[])
              THEN '{"captureReason":"decision"}' ELSE NULL END AS payload,
         'snap-' || ${name === 'same-key' ? '1' : 'seq'} AS screenshot_key
  FROM unnest(ARRAY[${frames.join(',')}]::int[]) WITH ORDINALITY AS f(step, seq)
), agent_run_artifact AS (
  SELECT run_id, 'SCREENSHOT' AS kind, seq, step, screenshot_key AS artifact_key, true AS is_evidence,
         '/api/runs/fixture/artifacts/content?seq=' || seq AS content_path
  FROM agent_run_event WHERE '${name}' <> 'unpaired'
), ${query.slice('WITH '.length)}`)

const result = spawnSync('docker', ['exec', '-i', container, 'psql', '-XqAt', '-U', user, '-d', db,
  '-v', 'ON_ERROR_STOP=1', '-v', 'run_id=fixture'], {
  input: ['BEGIN READ ONLY;', ...fixtures, 'COMMIT;'].join('\n'), encoding: 'utf8',
})
if (result.error) throw result.error
assert.equal(result.status, 0, result.stderr)
const rows = result.stdout.trim().split(/\r?\n/)
assert.equal(rows.length, cases.length)
cases.forEach(([name, , , , expected], i) => {
  test(name, () => assert.equal(rows[i].split('|').at(-1), expected))
})
