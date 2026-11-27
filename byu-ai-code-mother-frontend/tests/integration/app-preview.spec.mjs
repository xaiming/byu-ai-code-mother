import { test, expect } from '@playwright/test'
import { readFile, writeFile } from 'node:fs/promises'

test('真实后端：创建、AI 生成、保存后自动预览、CSS 和 JavaScript 交互', async ({ page }) => {
  test.skip(
    !process.env.PREVIEW_TEST_CREDENTIALS,
    '请通过 PREVIEW_TEST_CREDENTIALS 指定本地测试账号文件',
  )
  const credentials = JSON.parse(await readFile(process.env.PREVIEW_TEST_CREDENTIALS, 'utf8'))
  const staticResponses = []
  page.on('response', (response) => {
    if (/\/(?:html|multi_file)_\d+\//.test(new URL(response.url()).pathname)) {
      staticResponses.push({
        url: response.url(),
        status: response.status(),
        contentType: response.headers()['content-type'],
        server: response.headers().server,
      })
    }
  })
  await page.goto('/user/login')
  await page.getByRole('textbox', { name: '账号' }).fill(credentials.userAccount)
  await page.getByLabel('密码', { exact: false }).fill(credentials.userPassword)
  await page
    .locator('.auth-card')
    .getByRole('button', { name: /登\s*录/, exact: true })
    .click()
  await expect(page).toHaveURL('/')
  console.info('真实后端登录成功，准备创建验证应用')
  const prompt =
    '创建一个用于预览联调的极简中文网页。必须生成 index.html、style.css、script.js 三个完整文件。' +
    'HTML 中必须用相对地址 ./style.css 和 ./script.js 引用外部文件，包含 UTF-8 meta，不使用任何网络资源。' +
    'h1 文本必须严格为“应用预览联调成功”。页面包含 id="preview-button" 的按钮，文本为“验证交互”，' +
    '以及 id="preview-status" 的段落，初始文本为“等待交互验证”。' +
    'style.css 必须设置 body 的 background-color 为 #edf7f1，页面使用居中的白色卡片和绿色按钮。' +
    'script.js 使用 addEventListener 绑定按钮点击事件，将 preview-status 的文本严格改成“交互验证成功”。' +
    '代码保持简短，不使用内联 CSS 和内联 JS，不需要额外功能。'
  await page.getByRole('textbox', { name: '描述你想创建的应用' }).fill(prompt)
  await page.getByRole('button', { name: '创建应用', exact: true }).click()
  await expect(page).toHaveURL(/\/app\/chat\/\d+/)
  const appId = new URL(page.url()).pathname.split('/').at(-1)
  console.info(`已创建验证应用 ${appId}，等待真实 AI 生成`)
  // 不注入模拟 SSE，等待真实后端生成、落盘并发送 done 后再检查 iframe。
  const frame = page.frameLocator('iframe')
  await expect(page.locator('iframe').or(page.locator('.generation-error'))).toBeVisible({
    timeout: 240000,
  })
  await expect(page.locator('.generation-error')).toHaveCount(0)
  await expect(frame.getByRole('heading', { name: '应用预览联调成功', exact: true })).toBeVisible({
    timeout: 240000,
  })
  await expect(page.locator('.generation-error')).toHaveCount(0)
  await expect(frame.locator('body')).toHaveCSS('background-color', 'rgb(237, 247, 241)')
  await frame.locator('#preview-button').click()
  await expect(frame.locator('#preview-status')).toHaveText('交互验证成功')
  expect(
    staticResponses.some(
      (response) =>
        response.url.includes('/style.css') &&
        response.status === 200 &&
        response.contentType.includes('text/css'),
    ),
  ).toBe(true)
  expect(
    staticResponses.some(
      (response) =>
        response.url.includes('/script.js') &&
        response.status === 200 &&
        response.contentType.includes('javascript'),
    ),
  ).toBe(true)
  const previewUrl = (await page.locator('iframe').getAttribute('src')).split('?')[0]
  const expectedPreviewOrigin = new URL(
    process.env.VITE_PREVIEW_BASE_URL || 'http://127.0.0.1:8082',
  ).origin
  expect(new URL(previewUrl).origin).toBe(expectedPreviewOrigin)
  expect(
    staticResponses
      .filter((response) => response.status === 200)
      .every((response) => response.server?.startsWith('nginx/')),
  ).toBe(true)
  await page.screenshot({ path: 'test-results/preview-integration.png', fullPage: true })
  await writeFile(
    'test-results/preview-integration-result.json',
    JSON.stringify(
      {
        appId,
        previewUrl,
        staticResponses,
        css: 'rgb(237, 247, 241)',
        interaction: '交互验证成功',
      },
      null,
      2,
    ),
  )
  // 重新打开已有应用，也必须读取真实文件，且不重新调用生成。
  await page.reload()
  await expect(frame.getByRole('heading', { name: '应用预览联调成功', exact: true })).toBeVisible()
  await frame.locator('#preview-button').click()
  await expect(frame.locator('#preview-status')).toHaveText('交互验证成功')
})
