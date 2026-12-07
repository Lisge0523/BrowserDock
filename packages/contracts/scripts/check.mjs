/**
 * 契约自检脚本（零依赖，Node 18+ 可跑）。
 * 校验 C1-C6 六条契约都在 openapi 文件中有对应声明，防止"冻结了但没落地"。
 * 另校验错误码容器：4xx/5xx 必须引用 ErrorBody、code 必填、码表与枚举一致。
 */
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const specPath = resolve(here, '../openapi/v0.1.json')
const readmePath = resolve(here, '../README.md')
const spec = JSON.parse(readFileSync(specPath, 'utf8'))

const fail = (msg) => {
  console.error(`[contracts] ${msg}`)
  process.exit(1)
}

const requiredContracts = ['C1', 'C2', 'C3', 'C4', 'C5', 'C6']
const declared = spec['x-contracts'] ?? {}
const missing = requiredContracts.filter((id) => !declared[id])

if (missing.length > 0) fail(`缺失契约声明: ${missing.join(', ')}`)

// 检查每个 operationId 唯一，避免生成客户端时方法名冲突
const operations = Object.values(spec.paths ?? {}).flatMap((item) =>
  Object.values(item).map((op) => op?.operationId).filter(Boolean),
)
const dupes = operations.filter((id, i) => operations.indexOf(id) !== i)
if (dupes.length > 0) fail(`operationId 重复: ${[...new Set(dupes)].join(', ')}`)

// ---- 错误码容器 ----
const schemas = spec.components?.schemas ?? {}

if (!schemas.ErrorBody) fail('缺少 ErrorBody schema')
if (!schemas.ErrorCode) fail('缺少 ErrorCode schema（错误码封闭枚举）')

// code 必须必填：全组按码分支，可选就等于没有分支依据
const requiredFields = schemas.ErrorBody.required ?? []
if (!requiredFields.includes('code')) {
  fail('ErrorBody.required 必须包含 code，否则生成的 TS 是 code?: ErrorCode，调用方只能按 HTTP 状态猜')
}

// 所有 4xx/5xx 必须 application/problem+json + $ref ErrorBody，禁止 inline
const badErrors = []
for (const item of Object.values(spec.paths ?? {})) {
  for (const [method, op] of Object.entries(item)) {
    if (!['get', 'post', 'put', 'patch', 'delete'].includes(method)) continue
    for (const [status, resp] of Object.entries(op.responses ?? {})) {
      if (!/^[45]\d{2}$/.test(status)) continue
      const media = resp.content?.['application/problem+json']
      if (!media) {
        badErrors.push(`${op.operationId} ${status} 未使用 application/problem+json`)
        continue
      }
      const ref = media.schema?.$ref ?? ''
      if (!ref.endsWith('/ErrorBody')) {
        badErrors.push(`${op.operationId} ${status} 的 schema 不是 $ref ErrorBody（禁止 inline）`)
      }
    }
  }
}
if (badErrors.length > 0) fail(`错误响应不合规:\n  - ${badErrors.join('\n  - ')}`)

// 枚举值：kebab-case + 唯一
const codes = schemas.ErrorCode.enum ?? []
if (codes.length === 0) fail('ErrorCode.enum 为空')
const KEBAB = /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/
const badNames = codes.filter((c) => !KEBAB.test(c))
if (badNames.length > 0) fail(`ErrorCode 不合命名规则（要求 kebab-case）: ${badNames.join(', ')}`)
const dupCodes = codes.filter((c, i) => codes.indexOf(c) !== i)
if (dupCodes.length > 0) fail(`ErrorCode 重复: ${[...new Set(dupCodes)].join(', ')}`)

// 每个码必须在 README 码表里有一行说明（新增码必须写"客户端该做什么"）
const readme = readFileSync(readmePath, 'utf8')
const tableStart = readme.indexOf('### 码表')
if (tableStart < 0) fail('README.md 缺少「### 码表」小节')
const table = readme.slice(tableStart)
const documented = new Set(
  [...table.matchAll(/^\|\s*`([a-z][a-z0-9-]*)`\s*\|/gm)].map((m) => m[1]),
)
const undocumented = codes.filter((c) => !documented.has(c))
if (undocumented.length > 0) fail(`ErrorCode 有码但 README 码表无说明: ${undocumented.join(', ')}`)
const phantom = [...documented].filter((c) => !codes.includes(c))
if (phantom.length > 0) fail(`README 码表写了但 ErrorCode 枚举里没有: ${phantom.join(', ')}`)

console.log(
  `[contracts] OK — ${requiredContracts.length} 条契约，${operations.length} 个操作，` +
    `${codes.length} 个错误码（均已写明客户端动作）`,
)
