/**
 * 契约自检脚本（零依赖，Node 18+ 可跑）。
 * 校验 C1-C6 六条契约都在 openapi 文件中有对应声明，防止"冻结了但没落地"。
 */
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const specPath = resolve(here, '../openapi/v0.1.json')
const spec = JSON.parse(readFileSync(specPath, 'utf8'))

const requiredContracts = ['C1', 'C2', 'C3', 'C4', 'C5', 'C6']
const declared = spec['x-contracts'] ?? {}
const missing = requiredContracts.filter((id) => !declared[id])

if (missing.length > 0) {
  console.error(`[contracts] 缺失契约声明: ${missing.join(', ')}`)
  process.exit(1)
}

// 检查每个 operationId 唯一，避免生成客户端时方法名冲突
const operations = Object.values(spec.paths ?? {}).flatMap((item) =>
  Object.values(item).map((op) => op?.operationId).filter(Boolean),
)
const dupes = operations.filter((id, i) => operations.indexOf(id) !== i)
if (dupes.length > 0) {
  console.error(`[contracts] operationId 重复: ${[...new Set(dupes)].join(', ')}`)
  process.exit(1)
}

console.log(`[contracts] OK — ${requiredContracts.length} 条契约，${operations.length} 个操作`)
