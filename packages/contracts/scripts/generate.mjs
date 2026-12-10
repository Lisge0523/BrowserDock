/**
 * 类型生成脚本：OpenAPI 单一真源 → TypeScript 类型（零依赖，Node 18+）。
 *
 * 支持：$ref 解引用 / enum 字面量联合 / array / nullable / oneOf / 嵌套对象 / JSDoc 描述与默认值。
 *
 * 边界（写清，避免"以为支持其实没支持"）：
 *   1. 只产 TS，不产 Java DTO —— Java 侧由 openapi-generator 另行生成，禁止手写副本。
 *   2. oneOf 只做类型联合，不做 discriminator 判别辅助。
 *   3. 内联对象超过 3 层降级为 Record<string, unknown>，防止类型爆炸；需要结构就提到 components 里。
 *   4. 不生成运行时校验（Zod 等），校验在后端做，前端只信类型。
 *   5. $ref 旁边的 nullable 在 OAS 3.0 语义上无效，脚本不会补 | null；要可空请把 nullable 写进被引用 schema。
 */
import { readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const specPath = resolve(here, '../openapi/v0.1.json')
const outPath = resolve(here, '../src/types.ts')
const spec = JSON.parse(readFileSync(specPath, 'utf8'))

// 导出给 check.mjs：它要按同一个阈值判断「这次降级是契约允许的，还是生成器的能力边界」。
export const MAX_INLINE_DEPTH = 3
const IDENT = /^[A-Za-z_$][A-Za-z0-9_$]*$/

const refName = (ref) => String(ref).split('/').pop()

/** 把描述与默认值合成一行 JSDoc；两者都没有则返回 null。
 *  必须转义「星号 + 斜杠」这个组合，否则描述里只要出现它就会提前闭合注释块，
 *  后半段变成代码，生成出语法错误的 TS。 */
function docOf(def) {
  const parts = []
  if (def.description) parts.push(String(def.description).replace(/\*\//g, '*\\/').replace(/\s*\n\s*/g, ' '))
  if (def.default !== undefined) parts.push(`默认 ${JSON.stringify(def.default)}`)
  return parts.length > 0 ? parts.join('；') : null
}

/** 联合类型在数组场景必须加括号：('a' | 'b')[] */
function wrapForArray(t) {
  return /[|&\s]/.test(t) ? `(${t})` : t
}

function inlineObject(def, depth) {
  const props = def.properties ?? {}
  if (Object.keys(props).length === 0) return 'Record<string, unknown>'
  if (depth > MAX_INLINE_DEPTH) return 'Record<string, unknown>'
  const required = def.required ?? []
  const body = Object.entries(props)
    .map(([name, child]) => {
      const opt = required.includes(name) ? '' : '?'
      const key = IDENT.test(name) ? name : JSON.stringify(name)
      return `${key}${opt}: ${tsType(child, depth + 1)}`
    })
    .join('; ')
  return `{ ${body} }`
}

function tsType(def, depth = 0) {
  if (!def) return 'unknown'
  if (def.$ref) return refName(def.$ref)

  let t
  if (Array.isArray(def.oneOf) && def.oneOf.length > 0) {
    t = def.oneOf.map((d) => tsType(d, depth + 1)).join(' | ')
  } else if (Array.isArray(def.allOf) && def.allOf.length > 0) {
    t = def.allOf.map((d) => tsType(d, depth + 1)).join(' & ')
  } else if (Array.isArray(def.enum) && def.enum.length > 0) {
    t = def.enum
      .map((v) =>
        typeof v === 'string'
          ? `'${v.replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\n/g, '\\n').replace(/\r/g, '\\r')}'`
          : String(v),
      )
      .join(' | ')
  } else if (def.type === 'array') {
    t = `${wrapForArray(tsType(def.items, depth + 1))}[]`
  } else if (def.type === 'object' || def.properties) {
    t = inlineObject(def, depth)
  } else if (def.type === 'integer' || def.type === 'number') {
    t = 'number'
  } else if (def.type === 'boolean') {
    t = 'boolean'
  } else if (def.type === 'string') {
    t = 'string'
  } else {
    t = 'unknown'
  }

  if (def.nullable) t = `${t} | null`
  return t
}

/**
 * 纯函数：真源 spec → types.ts 的完整文本。
 *
 * 导出出来是给 check.mjs 用的——它拿这份结果与已提交的 src/types.ts 逐字比对，
 * 用来抓「改了 openapi 忘了跑 gen:types」。**必须是同一份实现**：
 * 如果 check 里另写一套比对逻辑，两套迟早对不上，最后谁也不知道该信哪份。
 */
export function renderTypes(spec) {
  const schemas = spec.components?.schemas ?? {}
  const isInterface = (s) => (s.type === 'object' || s.properties) && !s.enum && !s.$ref

  const lines = [
    '// 自动生成，请勿手改。真源：packages/contracts/openapi/v0.1.json',
    '// 重新生成：npm run gen:types',
    '',
  ]

  for (const [name, schema] of Object.entries(schemas)) {
    const doc = docOf(schema)
    if (doc) lines.push(`/** ${doc} */`)

    if (isInterface(schema) && !schema.nullable) {
      lines.push(`export interface ${name} {`)
      const required = schema.required ?? []
      for (const [field, def] of Object.entries(schema.properties ?? {})) {
        const opt = required.includes(field) ? '' : '?'
        const fieldDoc = docOf(def)
        if (fieldDoc) lines.push(`  /** ${fieldDoc} */`)
        const key = IDENT.test(field) ? field : JSON.stringify(field)
        lines.push(`  ${key}${opt}: ${tsType(def, 1)}`)
      }
      lines.push('}', '')
    } else if (isInterface(schema)) {
      // nullable 的对象不能只发 interface —— interface 没法带 | null，
      // 结果就是契约说"失败回 null"、生成出来的类型却说不出 null（Screenshot 就栽在这）。
      // 这种情况改成 type 别名，把 null 显式并进联合。
      lines.push(`export type ${name} = {`)
      const required = schema.required ?? []
      for (const [field, def] of Object.entries(schema.properties ?? {})) {
        const opt = required.includes(field) ? '' : '?'
        const fieldDoc = docOf(def)
        if (fieldDoc) lines.push(`  /** ${fieldDoc} */`)
        const key = IDENT.test(field) ? field : JSON.stringify(field)
        lines.push(`  ${key}${opt}: ${tsType(def, 1)}`)
      }
      lines.push('} | null', '')
    } else {
      lines.push(`export type ${name} = ${tsType(schema, 0)}`, '')
    }
  }

  return `${lines.join('\n').trimEnd()}\n`
}

// 只有在 `node generate.mjs` 直接跑时才写文件；被 check.mjs import 时不能有副作用。
const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href
if (isMain) {
  writeFileSync(outPath, renderTypes(spec), 'utf8')
  console.log(
    `[contracts] generated ${outPath} — ${Object.keys(spec.components?.schemas ?? {}).length} schemas`,
  )
}
