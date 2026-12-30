// 运行前构建 apps/web，提供 playwright-core 和本机 Chrome。只访问本机预览，API 全部使用测试数据。
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { mkdir, writeFile } from 'node:fs/promises'
import { dirname, resolve, join } from 'node:path'
import { pathToFileURL, fileURLToPath } from 'node:url'

const require = createRequire(import.meta.url)
const { chromium } = require('playwright-core')
const root = fileURLToPath(new URL('../../../apps/web/', import.meta.url))
const fromWeb = createRequire(join(root, 'package.json'))
const { preview } = await import(pathToFileURL(resolve(dirname(fromWeb.resolve('vite/package.json')), 'dist/node/index.js')))
const out = resolve(process.argv[2] || 'target/quick-create')
await mkdir(out, { recursive: true })

const cases = [
  { caseId:'books', code:'book-list', title:'整理图书清单', startUrl:'https://books.toscrape.com/',
    goalTemplate:'列出前 {{count}} 本图书的标题和价格。', params:[{ key:'count', label:'图书数量', type:'number', defaultValue:'3', required:true }] },
  { caseId:'example', code:'page-title', title:'读取网页标题', startUrl:'https://example.com/',
    goalTemplate:'提取页面标题和地址。', params:[] },
]
const results = []
const errors = []
const server = await preview({ root, configFile:false, logLevel:'error', preview:{ host:'127.0.0.1',port:0 } })
const base = 'http://127.0.0.1:' + server.httpServer.address().port
let browser
try {
  browser = await chromium.launch({ executablePath:process.env.MINI_BROWSER || undefined, headless:true })
  for (const [width,height,colorScheme] of [[1366,768,'light'], [390,844,'dark'], [320,740,'light']]) {
    const page = await browser.newPage({ locale:'zh-CN', viewport:{width,height}, colorScheme })
    page.setDefaultTimeout(6000)
    page.on('pageerror', e => errors.push(e.message))
    await page.addInitScript(() => {
      localStorage.setItem('mb.token','fixture')
      localStorage.setItem('mb.projectId','demo')
    })
    await page.route('**/*', route => {
      const url = new URL(route.request().url())
      if (url.origin !== base) return route.abort()
      if (!url.pathname.startsWith('/api')) return route.continue()
      if (route.request().method() !== 'GET') errors.push('unexpected write: ' + url.pathname)
      const list = items => ({ items,total:items.length,page:0,size:20 })
      const json = url.pathname.endsWith('/cases') ? list(cases)
        : url.pathname.endsWith('/projects') ? list([{id:'demo',name:'演示项目',role:'OWNER'}])
        : url.pathname.endsWith('/auth/me') ? {id:1,displayName:'演示用户',email:'demo@example.com'} : list([])
      return route.fulfill({ json })
    })
    const capture = async label => {
      await page.waitForTimeout(250)
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)
      assert.ok(overflow <= 1)
      await page.screenshot({ path:join(out, label+'-'+width+'.png') })
    }
    try {
      await page.goto(base)
      await page.locator('.first-library .case-card').first().waitFor()
      await capture('home')
      await page.locator('.adjust-case').click()
      const input = page.locator('.case-config input[type=number]')
      await input.fill('')
      const useCase = page.getByRole('button',{name:'使用此案例'})
      assert.ok(await useCase.isDisabled())
      await input.fill('7')
      assert.equal(await page.locator('.goal-preview').textContent(),'列出前 7 本图书的标题和价格。')
      await useCase.scrollIntoViewIfNeeded()
      await capture('params')
      await useCase.click()
      await page.waitForURL('**/tasks/new**')
      await page.waitForFunction(() => document.querySelector('textarea')?.value.includes('前 7 本'))
      assert.equal(await page.locator('input[type=number]').first().inputValue(),'7')
      await page.goto(base)
      const goal = '提取网页标题并整理成列表'
      await page.locator('.first-library textarea').fill(goal)
      await page.getByRole('button',{ name:'继续设置' }).click()
      await page.waitForURL('**/tasks/new**')
      await page.waitForFunction(v => document.querySelector('textarea')?.value === v,goal)
      results.push({width,height,colorScheme,params:true,goal:true,overflow:false})
    } catch (ex) {
      await page.screenshot({ path:join(out, 'failure-'+width+'.png') })
      throw ex
    } finally { await page.close() }
  }
  assert.deepEqual(errors, [])
  await writeFile(join(out,'quick-create.json'),JSON.stringify(results,null,2))
  console.log(results)
} finally {
  await browser?.close()
  server.httpServer.close()
}
