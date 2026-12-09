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

// 所有 4xx/5xx 必须 application/problem+json，且 body 必须是 ErrorBody 或其扩展，禁止 inline。
//
// 允许且只允许两种写法：
//   1) `$ref ErrorBody`               —— 普通错误，绝大多数接口用这个
//   2) `allOf[0] = $ref ErrorBody`    —— 扩展错误体，例如
//        ProfileConflictError = allOf[ ErrorBody, { profileId/currentVersion/profileStatus... } ]
//      这是"不污染公共 ErrorBody 又必须带码"的唯一合规解（M1 锁死 ErrorBody 字段，
//      而 C5/C2 的 409 需要额外字段；若把 Profile 字段塞进 ErrorBody，M1/M2/M4 全跟着变胖）。
//
// 为什么必须认第二种：C5 的 createSession / loadProfile / updateProfileStorage 三个 409
// 都用 ProfileConflictError。只认第一种的话，C5 一合进 main 就会把 main 的 CI 打红，
// 而红的原因不是 C5 写错了，是本脚本规则过窄。2026-12-08 七审实测踩到。
//
// 为什么 allOf 必须 >= 2 项：只有一项就是纯包装，应该直接 `$ref ErrorBody`；
// 挡住"包一层 allOf 绕过检查"的写法。allOf 是交集，ErrorBody.required=[code] 在任何
// 情况下都仍然生效，所以放宽到 allOf 不会让"code 可选"混进来。
const badErrors = []
// 从 `#/components/schemas/X` 取回 X 的定义；不是内部引用则返回 null
const derefLocal = (schema) => {
  const ref = schema?.$ref ?? ''
  const m = ref.match(/^#\/components\/schemas\/([^/]+)$/)
  return m ? (schemas[m[1]] ?? null) : null
}
// 判定：ErrorBody 本身，或"以 ErrorBody 为首项的多项 allOf"扩展体
const errorBodyExt = (schema) => {
  if ((schema?.$ref ?? '').endsWith('/ErrorBody')) return true
  // 解引用一层：`$ref ProfileConflictError` → 看 ProfileConflictError 的形状
  const target = derefLocal(schema) ?? schema
  const allOf = target?.allOf
  if (Array.isArray(allOf) && allOf.length >= 2) {
    return (allOf[0]?.$ref ?? '').endsWith('/ErrorBody')
  }
  return false
}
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
      if (!errorBodyExt(media.schema)) {
        badErrors.push(
          `${op.operationId} ${status} 的 schema 既不是 $ref ErrorBody，也不是 allOf[0]=ErrorBody 的扩展体（禁止 inline）`,
        )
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

// ---- C3 事件码：TaskEvent.errorCode 是三套值域的并集 ----
//
// 为什么是 `type:string + nullable + enum` 而不是 `oneOf`：
//   1) `oneOf` 只在 OAS 3.1 配 if/then 才能表达「type 与值域绑定」，3.0 表达不了，
//      所以两支/三支 oneOf 都只是类型联合，不比 enum 多说一句「哪个 type 用哪套」；
//   2) 两支 oneOf 会直接丢第三套（C5 的 profile 三码），是唯一真会打断
//      run.waiting_config 的写法，已写进 CHANGELOG 的被否方案；
//   3) Java 侧（openapi-generator 3.0.3）对 oneOf 支持弱，容器上的 nullable 常被
//      忽略或包成 JsonNullable；enum + nullable 是 3.0 标准组合，两边生成器都稳。
//
// 代价是值复制：RunFailReason / StepErrorCode 加码后并集不会自动跟着变。
// 所以下面用断言机械焊死，不靠人记。
const taskEventCode = schemas.TaskEvent?.properties?.errorCode
if (!taskEventCode) fail('TaskEvent 缺少 errorCode 字段')
if (!Array.isArray(taskEventCode.enum)) {
  fail('TaskEvent.errorCode 必须是 enum（3 套值域并集），裸 type:string 会让前端拼错一个字母就静默丢事件')
}
const C3_UPPER = [...(schemas.RunFailReason?.enum ?? []), ...(schemas.StepErrorCode?.enum ?? [])]
// C5 的 profile 三码：只在 ErrorCode 里存在时纳入要求，保证本分支不依赖 C5 先合
const C5_PROFILE_EVENT_CODES = ['profile-version-conflict', 'profile-not-verified', 'profile-login-required']
const profileEventCodes = codes.filter((c) => C5_PROFILE_EVENT_CODES.includes(c))
const mustCover = [...new Set([...C3_UPPER, ...profileEventCodes])]
// 顺序有意为之：先报「写错/重复」这种诊断性错误，再报「少同步」的覆盖缺失。
// 反过来会让一个错字被淹没在「少了 19 个」的长列表里。
const dupEventCodes = taskEventCode.enum.filter((c, i) => taskEventCode.enum.indexOf(c) !== i)
if (dupEventCodes.length > 0) fail(`TaskEvent.errorCode.enum 有重复值: ${[...new Set(dupEventCodes)].join(', ')}`)
const knownEventCodes = new Set([...codes, ...C3_UPPER])
const unknownEventCodes = taskEventCode.enum.filter((c) => !knownEventCodes.has(c))
if (unknownEventCodes.length > 0) {
  fail(`TaskEvent.errorCode.enum 有不认识的码: ${unknownEventCodes.join(', ')}——既不在 ErrorCode 也不在 RunFailReason/StepErrorCode`)
}
const lostEventCodes = mustCover.filter((c) => !taskEventCode.enum.includes(c))
if (lostEventCodes.length > 0) {
  fail(`TaskEvent.errorCode.enum 少了 ${lostEventCodes.join(', ')}——RunFailReason/StepErrorCode 加码后没同步`)
}
// 两套大写枚举必须互斥：有重叠值就分不清是「终态原因」还是「观察失败原因」
const overlapEventCodes = (schemas.RunFailReason?.enum ?? []).filter((v) =>
  (schemas.StepErrorCode?.enum ?? []).includes(v),
)
if (overlapEventCodes.length > 0) {
  fail(`RunFailReason 与 StepErrorCode 有重叠值: ${overlapEventCodes.join(', ')}——两套必须互斥`)
}

console.log(
  `[contracts] OK — ${requiredContracts.length} 条契约，${operations.length} 个操作，` +
    `${Object.keys(schemas).length} 个 schema，${codes.length} 个错误码（均已写明客户端动作），` +
    `TaskEvent.errorCode 覆盖 ${mustCover.length} 个事件码`,
)
