/**
 * 类型生成脚本（骨架版）。
 * 现状：从 OpenAPI 单一真源生成 TS 类型到 src/types.ts。
 * 边界：Java DTO 生成暂未接入，Week 1 由 M2/M3 认领人补 openapi-generator；
 *       在接入前，禁止手写 Java DTO 副本，否则契约会漂移。
 */
import { readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const specPath = resolve(here, '../openapi/v0.1.json')
const outPath = resolve(here, '../src/types.ts')
const spec = JSON.parse(readFileSync(specPath, 'utf8'))

const lines = [
  '// 自动生成，请勿手改。真源：packages/contracts/openapi/v0.1.json',
  '',
]

for (const [name, schema] of Object.entries(spec.components?.schemas ?? {})) {
  lines.push(`export interface ${name} {`)
  for (const [field, def] of Object.entries(schema.properties ?? {})) {
    const optional = (schema.required ?? []).includes(field) ? '' : '?'
    const tsType = def.type === 'integer' || def.type === 'number'
      ? 'number'
      : def.type === 'object' ? 'Record<string, unknown>' : 'string'
    if (def.description) lines.push(`  /** ${def.description} */`)
    lines.push(`  ${field}${optional}: ${tsType}`)
  }
  lines.push('}', '')
}

writeFileSync(outPath, lines.join('\n'), 'utf8')
console.log(`[contracts] generated ${outPath}`)
