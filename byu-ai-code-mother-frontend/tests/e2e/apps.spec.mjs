import { test, expect } from '@playwright/test'
import { readFile } from 'node:fs/promises'

const APP_ID = '1980000000000000001'
const OTHER_ID = '1980000000000000002'
const historyPath = `/chatHistory/app/${APP_ID}`
const downloadPath = `/app/download/${APP_ID}`
const rebuildPath = '/app/rebuild'
const vueBuildError = 'Vue 项目构建失败，请查看后端日志'
const sourceZip = Buffer.from('504b0506000000000000000000000000000000000000', 'hex')
const adminHistoryPath = '/chatHistory/admin/list/page'
const user = { id: '1000000000000000001', userName: '创作者', userRole: 'user' }
const profilePath = '/user/profile'
const avatarUrl = 'https://assets.example.com/avatars/42/new.png'
const avatarPng = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aR5sAAAAASUVORK5CYII=',
  'base64',
)
const app = {
  id: APP_ID,
  userId: user.id,
  appName: '我的个人博客',
  initPrompt: '帮我创建一个个人博客',
  codeGenType: 'multi_file',
  priority: 0,
  createTime: '2026-11-16T10:00:00',
  user,
}

function historyRecord(sequence, messageType, message) {
  return {
    id: `1990000000000000${String(sequence).padStart(3, '0')}`,
    appId: APP_ID,
    userId: user.id,
    messageType,
    message,
    createTime: '2026-11-16T10:00:00',
  }
}

function completedHistory(reply = '网站代码已生成。') {
  return [historyRecord(1, 'user', app.initPrompt), historyRecord(2, 'ai', reply)]
}

const stateByPage = new WeakMap()

async function mockApi(page, options = {}) {
  const state = {
    requests: [],
    role: options.role || 'user',
    profile: { ...user, userAccount: 'member', userRole: options.role || 'user' },
    app: { ...app, ...options.app },
    myCount: options.myCount || 1,
    preview: options.preview ?? true,
    failure: options.failure || '',
    history: options.history || [],
    historyFailure: options.historyFailure || '',
    downloadFailure: options.downloadFailure || '',
    hasGeneratedCode: options.history?.some((record) => record.messageType === 'ai') ?? false,
    hasVueSource: false,
  }
  stateByPage.set(page, state)
  const previewEditor = options.editablePreview
    ? '<a id="articles" href="#list">查看文章</a></body></html>' +
      (await readFile(new URL('../../../deploy/nginx/preview-editor.html', import.meta.url), 'utf8'))
    : '</body></html>'
  await page.route(/^http:\/\/(localhost|127\.0\.0\.1):8082\//, async (route) => {
    await route.fulfill({
      status: state.preview ? 200 : 404,
      headers: { 'access-control-allow-origin': '*', 'cache-control': 'no-store' },
      contentType: 'text/html; charset=UTF-8',
      body: state.preview
        ? '<!DOCTYPE html><html lang="zh"><body style="font-family: sans-serif; padding: 36px; background: #f5faf7"><h1>我的个人博客</h1><p>分享技术、生活和思考</p>' +
          previewEditor
        : 'Not found',
    })
  })
  await page.route(/^http:\/\/(localhost|127\.0\.0\.1):8123\/api\//, async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname.replace('/api', '')
    const headers = {
      'access-control-allow-origin': 'http://127.0.0.1:5174',
      'access-control-allow-credentials': 'true',
      'access-control-allow-headers': '*',
      'access-control-allow-methods': 'GET, POST, HEAD, OPTIONS',
    }
    if (request.method() === 'OPTIONS') {
      await route.fulfill({ status: 204, headers })
      return
    }
    if (path === profilePath) {
      state.requests.push({ path, body: request.postDataBuffer()?.toString('utf8'), url })
      state.profile = { ...state.profile, userName: '新昵称', userProfile: '新的自我介绍', userAvatar: avatarUrl }
      await route.fulfill({ headers, json: { code: 0, data: state.profile } })
      return
    }
    const body = request.postDataJSON() || {}
    state.requests.push({ path, body, url })
    let data
    if (path === '/user/get/login') {
      if (state.role === 'guest') {
        await route.fulfill({ headers, json: { code: 40100, message: '请先登录' } })
        return
      }
      data = { ...state.profile, userRole: state.role }
    } else if (path === '/app/add') data = APP_ID
    else if (path === '/app/get/vo' || path === '/app/admin/get') data = state.app
    else if (path === '/app/deploy') {
      data = 'http://localhost:8080/blog/'
      state.app = {
        ...state.app,
        deployKey: 'blog',
        deployUrl: data,
        deployedTime: '2026-11-16T12:00:00',
      }
    } else if (path === rebuildPath) {
      state.preview = true
      state.hasGeneratedCode = true
      data = true
    } else if (path === downloadPath) {
      if (state.downloadFailure) {
        await route.fulfill({ headers, json: { code: 40400, message: state.downloadFailure } })
      } else {
        await route.fulfill({
          headers: { ...headers, 'content-disposition': `attachment; filename="${APP_ID}.zip"` },
          contentType: 'application/zip',
          body: sourceZip,
        })
      }
      return
    } else if (path === historyPath) {
      if (state.historyFailure) {
        await route.fulfill({ headers, json: { code: 50000, message: state.historyFailure } })
        return
      }
      const lastId = url.searchParams.get('lastId')
      const older = [...state.history].reverse().filter((item) => !lastId || item.id < lastId)
      const records = older.slice(0, 10)
      const hasMore = older.length > records.length
      data = {
        records,
        hasMore,
        nextCursor: hasMore ? records.at(-1).id : null,
        hasGeneratedCode: state.hasGeneratedCode,
        hasVueSource: state.hasVueSource,
      }
    } else if (path === adminHistoryPath) {
      const { appId, userId, messageType, pageNum, pageSize } = body
      const matching = [...state.history]
        .reverse()
        .filter(
          (item) =>
            (!appId || item.appId === appId) &&
            (!userId || item.userId === userId) &&
            (!messageType || item.messageType === messageType),
        )
      const offset = (pageNum - 1) * pageSize
      data = {
        records: matching.slice(offset, offset + pageSize),
        totalRow: String(matching.length),
      }
    } else if (path === '/app/chat/gen/stop') {
      data = await page.evaluate(() => globalThis.__stopGeneration?.() ?? false)
    } else if (path.includes('/list/')) {
      if (state.failure) {
        await route.fulfill({ headers, json: { code: 50000, message: state.failure } })
        return
      }
      const pageNum = body.pageNum || 1
      const pageSize = body.pageSize || 6
      const matching = !body.appName || state.app.appName.includes(body.appName)
      const count = matching ? state.myCount : 0
      data = {
        records: matching
          ? Array.from(
              { length: Math.min(pageSize, Math.max(0, count - (pageNum - 1) * pageSize)) },
              (_, index) => ({
                ...state.app,
                id:
                  index === 0
                    ? APP_ID
                    : `${APP_ID.slice(0, -2)}${String(index + (pageNum - 1) * pageSize + 10).padStart(2, '0')}`,
              }),
            )
          : [],
        totalRow: String(count),
        pageNumber: String(pageNum),
        pageSize: String(pageSize),
      }
    } else {
      if (path === '/app/update' || path === '/app/admin/update') Object.assign(state.app, body)
      if (path === '/app/delete' || path === '/app/admin/delete') state.myCount = 0
      data = true
    }
    await route.fulfill({ headers, json: { code: 0, data } })
  })
  return state
}

async function mockStream(page, mode = 'success', firstChunk = '正在创建你的个人博客…\n') {
  await page.exposeBinding('__markWebsiteSaved', () => {
    stateByPage.get(page).hasGeneratedCode = true
  })
  await page.exposeBinding('__markVueSourceSaved', () => {
    const state = stateByPage.get(page)
    state.hasVueSource = true
    state.history = completedHistory(`AI 回复失败：${vueBuildError}`)
  })
  await page.addInitScript(
    ({ mode, firstChunk, vueBuildError }) => {
      globalThis.__sseMode = mode
      globalThis.__sseCalls = []
      const originalFetch = globalThis.fetch
      globalThis.fetch = async (input, init) => {
        const url = String(input)
        if (!/\/app\/chat\/gen\/(code|stream)\?/.test(url)) return originalFetch(input, init)
        globalThis.__sseCalls.push(url)
        const scenario = globalThis.__sseMode
        let timer
        let aborted = false
        const stream = new ReadableStream({
          start(controller) {
            const encoder = new TextEncoder()
            controller.enqueue(
              encoder.encode(
                'event: started\ndata: {"generationId":"d27719cb-40e2-4bf8-8413-8222b1b55b01"}\n\n',
              ),
            )
            controller.enqueue(encoder.encode(`data: ${JSON.stringify({ d: firstChunk })}\n\n`))
            globalThis.__stopGeneration = () => {
              if (aborted) return false
              clearTimeout(timer)
              controller.enqueue(
                encoder.encode('event: error\ndata: {"code":50002,"message":"生成已中断"}\n\n'),
              )
              controller.close()
              return true
            }
            init.signal.addEventListener('abort', () => {
              aborted = true
              clearTimeout(timer)
              controller.error(new DOMException('Aborted', 'AbortError'))
            })
            const finish = async () => {
              if (aborted) return
              if (scenario === 'error')
                controller.enqueue(
                  encoder.encode('event: error\ndata: {"code":50000,"message":"文件保存失败"}\n\n'),
                )
              else if (scenario === 'vue-build-error') {
                await globalThis.__markVueSourceSaved()
                if (aborted) return
                const payload = JSON.stringify({ code: 50000, message: vueBuildError })
                controller.enqueue(encoder.encode(`event: error\ndata: ${payload}\n\n`))
              } else if (scenario === 'unauthenticated')
                controller.enqueue(
                  encoder.encode('event: error\ndata: {"code":40100,"message":"登录已失效"}\n\n'),
                )
              else if (scenario === 'chat')
                controller.enqueue(encoder.encode('event: done\ndata: {}\n\n'))
              else if (scenario === 'success' || scenario === 'manual') {
                await globalThis.__markWebsiteSaved()
                if (aborted) return
                controller.enqueue(
                  encoder.encode('data: {"d":"网站代码已生成。"}\n\nevent: done\ndata: {}\n\n'),
                )
              }
              controller.close()
            }
            if (scenario === 'manual') globalThis.__finishGeneration = finish
            else timer = setTimeout(finish, scenario === 'slow' ? 15000 : 700)
          },
          cancel() {
            clearTimeout(timer)
          },
        })
        return new Response(stream, {
          headers: { 'content-type': 'text/event-stream;charset=UTF-8' },
        })
      }
    },
    { mode, firstChunk, vueBuildError },
  )
}

test('个人资料支持上传头像并立即更新导航栏', async ({ page }) => {
  const state = await mockApi(page)
  await page.route(avatarUrl, (route) => route.fulfill({ contentType: 'image/png', body: avatarPng }))
  await page.goto('/')
  const menu = page.getByRole('button', { name: '用户菜单' })
  await menu.click()
  await page.getByRole('link', { name: '个人资料' }).click()
  await expect(page).toHaveURL(/\/user\/profile$/)
  await expect(page.getByLabel('账号')).toHaveValue('member')
  await expect(page.getByLabel('账号')).not.toBeEditable()

  const avatar = page.getByLabel('头像图片')
  await avatar.setInputFiles({ name: 'image.svg', mimeType: 'image/svg+xml', buffer: Buffer.from('<svg/>') })
  await expect(page.getByText('请选择 JPG 或 PNG 图片')).toBeVisible()
  expect(state.requests.filter(({ path }) => path === profilePath)).toHaveLength(0)
  await avatar.setInputFiles({ name: 'avatar.png', mimeType: 'image/png', buffer: avatarPng })
  await expect(page.locator('.avatar-section img')).toHaveAttribute('src', /^blob:/)
  await page.getByLabel('昵称').fill('新昵称')
  await page.getByLabel('个人简介').fill('新的自我介绍')
  await page.getByRole('button', { name: '保存修改' }).click()

  await expect(menu).toContainText('新昵称')
  await expect(menu.getByRole('img', { name: '新昵称的头像' })).toHaveAttribute('src', avatarUrl)
  const [update] = state.requests.filter(({ path }) => path === profilePath)
  expect(update.body).toContain('name="avatar"; filename="avatar.png"')
  expect(update.body).toContain('name="userName"')
  expect(update.body).toContain('name="userProfile"')
  expect(update.body).not.toContain('name="id"')
  await page.reload()
  await expect(page.getByLabel('昵称')).toHaveValue('新昵称')
  await expect(page.getByLabel('个人简介')).toHaveValue('新的自我介绍')
})

test('游客访问个人资料时跳转登录', async ({ page }) => {
  await mockApi(page, { role: 'guest' })
  await page.goto('/user/profile')
  await expect(page).toHaveURL(/\/user\/login\?redirect=\/user\/profile/)
})

test('游客可以浏览首页，创建时跳转登录并保留提示词', async ({ page }) => {
  const state = await mockApi(page, { role: 'guest' })
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('一句话呈所想')
  await expect(page.getByRole('link', { name: '应用管理', exact: true })).toHaveCount(0)
  await page.getByRole('textbox', { name: '描述你想创建的应用' }).fill('帮我创建个人博客')
  await page.getByRole('button', { name: '创建应用', exact: true }).click()
  await expect(page).toHaveURL(/\/user\/login/)
  expect(state.requests.filter((item) => item.path.includes('/list/'))).toHaveLength(0)
  expect(await page.evaluate(() => sessionStorage.getItem('app:create-draft'))).toBe(
    '帮我创建个人博客',
  )
})

test('我的应用和精选应用悬浮时均提供查看对话，未部署不显示查看作品', async ({ page }) => {
  await mockApi(page)
  for (const name of ['我的应用', '精选应用']) {
    await page.goto('/')
    const card = page.getByRole('region', { name, exact: true }).locator('.app-card').first()
    await card.locator('.cover-preview').hover()
    await expect(card.locator('.cover-actions')).toHaveCSS('opacity', '1')
    await expect(card.getByRole('link', { name: '查看对话', exact: true })).toBeVisible()
    await expect(card.getByRole('link', { name: '查看作品', exact: true })).toHaveCount(0)
    await expect(card.getByRole('button', { name: '查看作品', exact: true })).toHaveCount(0)
    await card.getByRole('link', { name: '查看对话', exact: true }).click()
    await expect(page).toHaveURL(`/app/chat/${APP_ID}`)
  }
})

test('两个列表的查看作品均在新标签页打开部署地址，保留当前页面', async ({ page }) => {
  const deployedUrl = 'http://127.0.0.1:8081/published-blog/'
  await mockApi(page, { app: { deployKey: 'published-blog', deployUrl: deployedUrl } })
  await page
    .context()
    .route(deployedUrl, (route) =>
      route.fulfill({ contentType: 'text/html; charset=UTF-8', body: '<h1>已部署的作品</h1>' }),
    )
  for (const name of ['我的应用', '精选应用']) {
    await page.goto('/')
    const card = page.getByRole('region', { name, exact: true }).locator('.app-card').first()
    await card.locator('.cover-preview').hover()
    const workLink = card.getByRole('link', { name: '查看作品', exact: true })
    await expect(card.getByRole('link', { name: '查看对话', exact: true })).toBeVisible()
    await expect(workLink).toHaveAttribute('href', deployedUrl)
    await expect(workLink).toHaveAttribute('target', '_blank')
    await expect(workLink).toHaveAttribute('rel', 'noopener noreferrer')
    const [popup] = await Promise.all([page.waitForEvent('popup'), workLink.click()])
    await expect(popup).toHaveURL(deployedUrl)
    await expect(popup.getByRole('heading', { name: '已部署的作品' })).toBeVisible()
    await expect(page).toHaveURL('/')
    await popup.close()
  }
})

test('创建、自动流式生成、完成后预览、部署、刷新不重复生成', async ({ page }) => {
  const state = await mockApi(page)
  await mockStream(page, 'manual')
  await page.goto('/')
  await page.getByRole('textbox', { name: '描述你想创建的应用' }).fill('帮我创建一个个人博客')
  await page.getByRole('button', { name: '创建应用', exact: true }).click()
  await expect(page).toHaveURL(`/app/chat/${APP_ID}`)
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeDisabled()
  await expect(page.getByRole('button', { name: '下载代码' })).toBeDisabled()
  await page.evaluate(() => globalThis.__finishGeneration())
  await expect(page.locator('iframe')).toHaveAttribute(
    'src',
    new RegExp(`:8082/multi_file_${APP_ID}/`),
  )
  await expect(
    page.frameLocator('iframe').getByRole('heading', { name: '我的个人博客' }),
  ).toBeVisible()
  const calls = await page.evaluate(() => globalThis.__sseCalls)
  expect(calls).toHaveLength(1)
  expect(new URL(calls[0]).searchParams.has('message')).toBe(false)
  await expect(page.locator('.chat-message.user')).toContainText(app.initPrompt)
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '下载代码' }).click()
  expect((await download).suggestedFilename()).toBe(`${APP_ID}.zip`)
  expect(state.requests.some(({ path }) => path === downloadPath)).toBe(true)
  expect(state.requests.find((item) => item.path === '/app/add').body).toEqual({
    initPrompt: app.initPrompt,
  })
  await page.getByRole('button', { name: '部署应用', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('你的应用，已经上线')
  await expect(page.getByRole('textbox', { name: '部署访问地址' })).toHaveValue(
    'http://localhost:8080/blog/',
  )
  expect(state.requests.find((item) => item.path === '/app/deploy').body.appId).toBe(APP_ID)
  state.history = completedHistory()
  await page.reload()
  await expect(page.locator('iframe')).toBeVisible()
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
  await expect(page.locator('.message-content').last()).toContainText('网站代码已生成')
})

test('Vue 工程预览读取 dist，已有产物时可部署', async ({ page }) => {
  await mockApi(page, { app: { codeGenType: 'vue_project' }, history: completedHistory() })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toHaveAttribute(
    'src',
    new RegExp(`:8082/vue_project_${APP_ID}/dist/index\\.html`),
  )
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeEnabled()
})

test('Vue 构建失败后从已保存的源码重建，刷新页面也不重新生成', async ({ page }) => {
  const state = await mockApi(page, { app: { codeGenType: 'vue_project' }, preview: false })
  await mockStream(page, 'vue-build-error')
  await page.goto(`/app/chat/${APP_ID}`)
  const alert = page.locator('.generation-error')
  const rebuild = alert.getByRole('button', { name: '重新构建' })
  await expect(alert).toContainText(vueBuildError)
  await expect(rebuild).toBeEnabled()
  await expect(page.locator('iframe')).toHaveCount(0)
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(1)

  await page.reload()
  await expect(rebuild).toBeEnabled()
  await rebuild.click()
  await expect(alert).toHaveCount(0)
  await expect(page.locator('iframe')).toHaveAttribute('src', /\/dist\/index\.html\?v=/)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeEnabled()
  const rebuildRequests = state.requests.filter(({ path }) => path === rebuildPath)
  expect(rebuildRequests.map(({ url }) => url.searchParams.get('appId'))).toEqual([APP_ID])
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
})

for (const [mode, text] of [
  ['error', '文件保存失败'],
  ['eof', '生成连接意外中断'],
]) {
  test(`生成异常 ${mode} 不显示预览，允许重新生成`, async ({ page }) => {
    await mockApi(page)
    await mockStream(page, mode)
    await page.goto(`/app/chat/${APP_ID}`)
    await expect(page.locator('.generation-error')).toContainText(text)
    await expect(page.locator('iframe')).toHaveCount(0)
    await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeDisabled()
    await page.evaluate(() => {
      globalThis.__sseMode = 'success'
    })
    await page
      .locator('.generation-error')
      .getByRole('button', { name: /重\s*试/ })
      .click()
    await expect(page.locator('iframe')).toBeVisible()
  })
}

test('点击停止会取消服务端生成且不显示未完成文件', async ({ page }) => {
  const state = await mockApi(page)
  await mockStream(page, 'slow')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await page.getByRole('button', { name: '停止', exact: true }).click()
  await expect(page.locator('.generation-error')).toContainText('已停止生成')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('textbox', { name: '输入消息' })).toBeEnabled()
  expect(state.requests.filter((item) => item.path === '/app/chat/gen/stop')).toHaveLength(1)
})

test('离开对话页后重新打开可接回生成，且只发起一轮', async ({ page }) => {
  const state = await mockApi(page)
  await mockStream(page, 'slow')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  state.history = [historyRecord(1, 'user', app.initPrompt)]

  await page.getByRole('link', { name: '返回首页' }).click()
  await expect(page).toHaveURL('/')
  await page.evaluate(() => { globalThis.__sseMode = 'success' })
  await page.goBack()

  await expect(page.locator('.chat-message.user')).toHaveCount(1)
  await expect(page.locator('.chat-message.assistant')).toContainText('网站代码已生成')
  await expect(page.locator('iframe')).toBeVisible()
  const calls = await page.evaluate(() => globalThis.__sseCalls.map((url) => new URL(url).pathname))
  expect(calls).toEqual(['/api/app/chat/gen/code', '/api/app/chat/gen/stream'])
  expect(state.requests.filter((item) => item.path === '/app/chat/gen/stop')).toHaveLength(0)
})

test('生成在重新连接前已结束时，从历史恢复结果', async ({ page }) => {
  const state = await mockApi(page, { history: [historyRecord(1, 'user', app.initPrompt)] })
  await page.route('**/api/app/chat/gen/stream?*', async (route) => {
    state.history = completedHistory('后台已完成')
    await route.fulfill({
      headers: {
        'Access-Control-Allow-Origin': 'http://127.0.0.1:5174',
        'Access-Control-Allow-Credentials': 'true',
        'Content-Type': 'text/event-stream; charset=UTF-8',
      },
      body: 'event: idle\ndata: {}\n\n',
    })
  })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.chat-message.user')).toHaveCount(1)
  await expect(page.locator('.chat-message.assistant')).toContainText('后台已完成')
  await expect(page.locator('iframe')).toBeVisible()
  expect(state.requests.filter((item) => item.path === historyPath)).toHaveLength(2)
})

test('生成后预览资源不可用时仍可部署，资源恢复后可重试预览', async ({ page }) => {
  const state = await mockApi(page, { preview: false })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.preview-error')).toContainText('网站代码已生成，预览暂不可用')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeEnabled()
  state.preview = true
  await page.getByRole('button', { name: '刷新预览' }).click()
  await expect(
    page.frameLocator('iframe').getByRole('heading', { name: '我的个人博客' }),
  ).toBeVisible()
})

test('后续对话发送新要求并在完成前隐藏预览', async ({ page }) => {
  await mockApi(page, { history: completedHistory() })
  await mockStream(page, 'manual')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await page.getByRole('textbox', { name: '输入消息' }).fill('将背景改为蓝色，并保留文章列表')
  await page.getByRole('button', { name: '发送消息' }).click()
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await expect(page.locator('iframe')).toHaveCount(0)
  await page.evaluate(() => globalThis.__finishGeneration())
  await expect(page.locator('iframe')).toBeVisible()
  const calls = await page.evaluate(() => globalThis.__sseCalls)
  expect(new URL(calls[0]).searchParams.get('message')).toBe('将背景改为蓝色，并保留文章列表')
})

test('可视化编辑高亮预览元素，允许移除，并随消息提交选中目标', async ({ page }) => {
  await mockApi(page, {
    history: [
      ...completedHistory(),
      historyRecord(
        3,
        'user',
        '修改成旧标题\n\n【可视化编辑目标】\nHTML 标签：h1\nCSS 选择器：html > body > h1\n元素文本：我的个人博客',
      ),
      historyRecord(4, 'ai', '标题已更新'),
    ],
    editablePreview: true,
  })
  await mockStream(page, 'manual')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.chat-message.user').last().locator('.message-content')).toHaveText(
    '修改成旧标题',
  )
  const frame = page.frameLocator('iframe')
  const heading = frame.getByRole('heading', { name: '我的个人博客' })
  const link = frame.getByRole('link', { name: '查看文章' })
  const editButton = page.locator('.preview-title').getByRole('button', { name: '可视化编辑' })
  const selection = page.getByRole('alert').filter({ hasText: '已选中元素' })
  await expect(editButton).toBeEnabled()
  await expect(
    page.locator('.chat-composer').getByRole('button', { name: '可视化编辑' }),
  ).toHaveCount(0)
  await heading.hover()
  await expect(heading).not.toHaveAttribute('data-byu-editor-hover')
  await editButton.click()
  await expect(editButton).toHaveAttribute('aria-pressed', 'true')
  await link.hover()
  await expect(link).toHaveCSS('outline-color', 'rgb(138, 185, 154)')
  await link.click()
  await expect(selection).toContainText('#articles')
  await expect(selection).toContainText('查看文章')
  await heading.hover()
  await expect(link).toHaveCSS('outline-color', 'rgb(49, 82, 62)')
  expect(await link.evaluate(() => location.hash)).toBe('')
  await selection.locator('button').click()
  await expect(selection).toHaveCount(0)
  await expect(link).not.toHaveAttribute('data-byu-editor-selected')

  await heading.click()
  await expect(selection).toContainText('html > body > h1')
  const input = page.getByRole('textbox', { name: '输入消息' })
  await input.fill('将标题改成红色')
  await input.press('Enter')
  await expect(page.locator('.chat-message.user').last().locator('.message-content')).toHaveText(
    '将标题改成红色',
  )
  await expect(selection).toHaveCount(0)
  await expect(page.locator('iframe')).toHaveCount(0)
  const calls = await page.evaluate(() => globalThis.__sseCalls)
  const prompt = new URL(calls[0]).searchParams.get('message')
  expect(prompt).toBe(
    '将标题改成红色\n\n【可视化编辑目标】\nHTML 标签：h1\nCSS 选择器：html > body > h1\n元素文本：我的个人博客',
  )
  await page.evaluate(() => globalThis.__finishGeneration())
  await expect(editButton).toBeEnabled()
  await expect(editButton).toHaveAttribute('aria-pressed', 'false')
  await link.click()
  await expect.poll(() => link.evaluate(() => location.hash)).toBe('#list')
})

test('普通对话完成后保留聊天页和已有网站预览', async ({ page }) => {
  const question = '你刚刚做了什么'
  const answer = '我刚创建了一个个人博客。'
  const state = await mockApi(page, { history: completedHistory() })
  await mockStream(page, 'chat', answer)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await page.getByRole('textbox', { name: '输入消息' }).fill(question)
  await page.getByRole('button', { name: '发送消息' }).click()
  const lastReply = page.locator('.chat-message.assistant').last()
  await expect(lastReply).toContainText(answer)
  await expect(lastReply).toContainText('回复完成')
  await expect(page.locator('iframe')).toBeVisible()
  await expect(page.getByRole('textbox', { name: '输入消息' })).toBeVisible()
  state.history.push(historyRecord(3, 'user', question), historyRecord(4, 'ai', answer))
  await page.reload()
  await expect(lastReply).toContainText('回复完成')
  await expect(page.locator('iframe')).toBeVisible()
})

test('首轮只有文字回复时正常完成，部署仍等待网站文件', async ({ page }) => {
  await mockApi(page, { preview: false })
  await mockStream(page, 'chat', '你好，有什么可以帮你？')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.chat-message.assistant').last()).toContainText('回复完成')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeDisabled()
})

test('首次加载最新十条，点击加载更多后按时间顺序保留已有消息', async ({ page }) => {
  const history = Array.from({ length: 12 }, (_, index) =>
    historyRecord(index + 1, index % 2 ? 'ai' : 'user', `第 ${index + 1} 条消息`),
  )
  const state = await mockApi(page, { history })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  const messages = page.locator('.chat-message .message-content')
  await expect(messages).toHaveText(history.slice(2).map((item) => item.message))
  await expect(page.locator('.chat-message.user')).toHaveCount(5)
  await expect(page.locator('.chat-message.assistant')).toHaveCount(5)
  await expect(page.locator('iframe')).toBeVisible()
  const historyRequests = () => state.requests.filter((item) => item.path === historyPath)
  expect(historyRequests()).toHaveLength(1)
  expect(historyRequests()[0].url.searchParams.has('lastId')).toBe(false)
  const more = page.getByRole('button', { name: '加载更多' })
  await more.click()
  await expect(messages).toHaveText(history.map((item) => item.message))
  await expect(more).toHaveCount(0)
  expect(historyRequests()).toHaveLength(2)
  expect(historyRequests()[1].url.searchParams.get('lastId')).toBe(history[2].id)
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
})

test('历史查询失败时不会自动生成，重试后展示已保存的失败消息', async ({ page }) => {
  const state = await mockApi(page, {
    history: [historyRecord(1, 'user', app.initPrompt), historyRecord(2, 'error', '生成已中断')],
    historyFailure: '历史服务暂不可用',
  })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.getByText('历史服务暂不可用')).toBeVisible()
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
  state.historyFailure = ''
  await page.getByRole('button', { name: /重\s*试/ }).click()
  await expect(page.locator('.chat-message.assistant')).toContainText('生成已中断')
  await expect(page.locator('.chat-message.assistant .message-meta')).toContainText('生成失败')
  await expect(page.locator('iframe')).toBeVisible()
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
})

test('SSE 登录失效复用全局权限处理', async ({ page }) => {
  await mockApi(page)
  await mockStream(page, 'unauthenticated')
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page).toHaveURL(/\/user\/login\?redirect=/)
})

test('个人和精选列表独立搜索分页，每页最多 20 条', async ({ page }) => {
  const state = await mockApi(page, { myCount: 25 })
  await page.goto('/')
  const mine = page.getByRole('region', { name: '我的应用', exact: true })
  const featured = page.getByRole('region', { name: '精选应用', exact: true })
  await expect(mine.locator('.app-card')).toHaveCount(6)
  await mine.locator('.ant-pagination-item-2').click()
  await expect
    .poll(
      () =>
        state.requests.filter((item) => item.path === '/app/my/list/page/vo').at(-1).body.pageNum,
    )
    .toBe(2)
  await mine.getByRole('textbox').fill('博客')
  await mine.getByRole('textbox').press('Enter')
  await expect
    .poll(
      () =>
        state.requests.filter((item) => item.path === '/app/my/list/page/vo').at(-1).body.appName,
    )
    .toBe('博客')
  expect(
    state.requests.filter((item) => item.path === '/app/my/list/page/vo').at(-1).body.pageNum,
  ).toBe(1)
  expect(
    state.requests.filter((item) => item.path === '/app/good/list/page/vo').at(-1).body.appName,
  ).toBeUndefined()
  await expect(featured.locator('.app-card')).toHaveCount(6)
  expect(
    state.requests
      .filter((item) => item.path.includes('/list/'))
      .every((item) => item.body.pageSize <= 20),
  ).toBe(true)
})

test('删除自己的应用调用用户接口并刷新列表', async ({ page }) => {
  const state = await mockApi(page)
  await page.goto('/')
  const mine = page.getByRole('region', { name: '我的应用', exact: true })
  await expect(mine.locator('.app-card')).toHaveCount(1)
  await mine.getByRole('button', { name: '删除', exact: true }).click()
  await page
    .getByRole('tooltip')
    .getByRole('button', { name: /删\s*除/ })
    .click()
  await expect(mine.locator('.app-card')).toHaveCount(0)
  expect(state.requests.find((item) => item.path === '/app/delete').body.id).toBe(APP_ID)
})

test('普通用户只能修改自己的名称，不能进入管理页', async ({ page }) => {
  const state = await mockApi(page)
  await page.goto(`/app/edit/${APP_ID}`)
  await page.getByRole('textbox', { name: '应用名称' }).fill('更新后的博客')
  await expect(page.getByRole('textbox', { name: '应用封面地址' })).toHaveCount(0)
  await page.getByRole('button', { name: '保存修改' }).click()
  await expect.poll(() => state.requests.some((item) => item.path === '/app/update')).toBe(true)
  expect(state.requests.find((item) => item.path === '/app/update').body).toEqual({
    id: APP_ID,
    appName: '更新后的博客',
  })
  await page.goto('/admin/appManage')
  await expect(page).toHaveURL('/403')
  await page.goto('/admin/chatHistoryManage')
  await expect(page).toHaveURL('/403')
  expect(state.requests.some((item) => item.path === adminHistoryPath)).toBe(false)
})

test('下载失败时显示后端消息并允许重试', async ({ page }) => {
  const state = await mockApi(page, {
    history: completedHistory(),
    downloadFailure: '应用代码不存在，请先生成代码',
  })
  await page.goto(`/app/chat/${APP_ID}`)
  const button = page.getByRole('button', { name: '下载代码' })
  const downloads = []
  page.on('download', (download) => downloads.push(download))
  await button.click()
  await expect(page.getByText('应用代码不存在，请先生成代码')).toBeVisible()
  await expect(button).toBeEnabled()
  expect(downloads).toHaveLength(0)
  expect(state.requests.filter(({ path }) => path === downloadPath)).toHaveLength(1)
})

test('他人的应用仅可查看，无法编辑、对话或部署', async ({ page }) => {
  const state = await mockApi(page, { app: { userId: OTHER_ID } })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await expect(page.getByRole('textbox', { name: '输入消息' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '下载代码' })).toHaveCount(0)
  expect(state.requests.some((item) => item.path === historyPath)).toBe(false)
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
  await page.goto(`/app/edit/${APP_ID}`)
  await expect(page).toHaveURL('/403')
  expect(state.requests.some((item) => item.path === '/app/update')).toBe(false)
})

test('管理员查询完整字段、不限制每页数量、精选、详情、新窗口编辑及删除', async ({ page }) => {
  const state = await mockApi(page, { role: 'admin' })
  await page.goto('/admin/appManage')
  await expect(page.getByRole('link', { name: '应用管理', exact: true })).toBeVisible()
  const edit = page.getByRole('link', { name: '编辑 ↗' })
  await expect(edit).toHaveAttribute('target', '_blank')
  await expect(edit).toHaveAttribute('href', `/app/edit/${APP_ID}`)
  await page.getByRole('button', { name: '更多筛选' }).click()
  await page.getByRole('textbox', { name: '应用 ID' }).fill(APP_ID)
  await page.getByRole('textbox', { name: '初始提示词' }).fill('博客')
  await page.getByRole('spinbutton', { name: '每页数量' }).fill('200')
  await page.getByRole('button', { name: /搜\s*索/, exact: true }).click()
  await expect
    .poll(
      () =>
        state.requests.filter((item) => item.path === '/app/admin/list/page').at(-1).body.pageSize,
    )
    .toBe(200)
  expect(
    state.requests.filter((item) => item.path === '/app/admin/list/page').at(-1).body,
  ).toMatchObject({ id: APP_ID, initPrompt: '博客' })
  await page.getByRole('button', { name: /精\s*选/, exact: true }).click()
  await expect
    .poll(() => state.requests.some((item) => item.path === '/app/admin/update'))
    .toBe(true)
  expect(state.requests.find((item) => item.path === '/app/admin/update').body).toEqual({
    id: APP_ID,
    priority: 99,
  })
  await page.getByRole('button', { name: /详\s*情/, exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText(APP_ID)
  expect(state.requests.some((item) => item.path === '/app/admin/get')).toBe(true)
  await page.getByRole('dialog').getByRole('button', { name: 'Close', exact: true }).click()
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await page
    .getByRole('tooltip')
    .getByRole('button', { name: /删\s*除/ })
    .click()
  await expect
    .poll(() => state.requests.some((item) => item.path === '/app/admin/delete'))
    .toBe(true)
})

test('管理员从菜单进入对话管理，分页、筛选并查看完整消息', async ({ page }) => {
  const history = Array.from({ length: 12 }, (_, index) =>
    historyRecord(index + 1, index % 2 ? 'ai' : 'user', `对话消息 ${index + 1}`),
  )
  const state = await mockApi(page, { role: 'admin', history })
  await page.goto('/')
  await page.getByRole('link', { name: '对话管理', exact: true }).click()
  await expect(page).toHaveURL('/admin/chatHistoryManage')
  await expect(page.getByRole('heading', { name: '对话管理' })).toBeVisible()
  const detailsButtons = page.getByRole('button', { name: '详情', exact: true })
  await expect(detailsButtons).toHaveCount(10)
  await page.locator('.ant-pagination-item-2').click()
  await expect(detailsButtons).toHaveCount(2)
  const latestQuery = () =>
    state.requests.filter((item) => item.path === adminHistoryPath).at(-1).body
  expect(latestQuery()).toEqual({ pageNum: 2, pageSize: 10 })
  await page.getByRole('textbox', { name: '应用 ID' }).fill(APP_ID)
  await page.getByRole('textbox', { name: '用户 ID' }).fill(user.id)
  await page.getByRole('combobox', { name: '消息类型' }).click()
  await page.locator('.ant-select-dropdown').getByText('AI', { exact: true }).click()
  await page.getByRole('button', { name: /搜\s*索/, exact: true }).click()
  await expect(detailsButtons).toHaveCount(6)
  expect(latestQuery()).toEqual({
    appId: APP_ID,
    userId: user.id,
    messageType: 'ai',
    pageNum: 1,
    pageSize: 10,
  })
  await detailsButtons.first().click()
  const details = page.getByRole('dialog', { name: '对话详情' })
  await expect(details).toContainText(history.at(-1).id)
  await expect(details).toContainText(history.at(-1).message)
  await details.getByRole('button', { name: 'Close', exact: true }).click()
  await page.getByRole('button', { name: /重\s*置/, exact: true }).click()
  await expect(detailsButtons).toHaveCount(10)
  expect(latestQuery()).toEqual({ pageNum: 1, pageSize: 10 })
})

test('管理员可更新他人应用名称、封面和优先级', async ({ page }) => {
  const state = await mockApi(page, { role: 'admin', app: { userId: OTHER_ID } })
  await page.goto(`/app/edit/${APP_ID}`)
  await page.getByRole('textbox', { name: '应用名称' }).fill('精选博客')
  await page.getByRole('textbox', { name: '应用封面地址' }).fill('https://example.com/cover.png')
  await page.getByRole('spinbutton', { name: '优先级' }).fill('99')
  await page.getByRole('button', { name: '保存修改' }).click()
  await expect
    .poll(() => state.requests.some((item) => item.path === '/app/admin/update'))
    .toBe(true)
  expect(state.requests.find((item) => item.path === '/app/admin/update').body).toEqual({
    id: APP_ID,
    appName: '精选博客',
    cover: 'https://example.com/cover.png',
    priority: 99,
  })
})

test('管理员可以清除封面并取消精选', async ({ page }) => {
  const state = await mockApi(page, {
    role: 'admin',
    app: { cover: 'https://example.com/old.png', priority: 99 },
  })
  await page.goto(`/app/edit/${APP_ID}`)
  await page.getByRole('textbox', { name: '应用封面地址' }).fill('')
  await page.getByRole('spinbutton', { name: '优先级' }).fill('0')
  await page.getByRole('button', { name: '保存修改' }).click()
  await expect
    .poll(() => state.requests.some((item) => item.path === '/app/admin/update'))
    .toBe(true)
  expect(state.requests.find((item) => item.path === '/app/admin/update').body).toMatchObject({
    cover: '',
    priority: 0,
  })
})

test('列表请求失败可重试，恢复后正常显示', async ({ page }) => {
  const state = await mockApi(page, { failure: '列表服务暂不可用' })
  await page.goto('/')
  const mine = page.getByRole('region', { name: '我的应用', exact: true })
  await expect(mine.getByRole('alert')).toContainText('列表服务暂不可用')
  state.failure = ''
  await mine.getByRole('button', { name: /重\s*试/ }).click()
  await expect(mine.locator('.app-card')).toHaveCount(1)
})

test('手机尺寸首页无横向溢出，对话页可切换网页预览', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await mockApi(page, { history: completedHistory(), editablePreview: true })
  await page.goto('/')
  await expect(page.locator('.app-card').first()).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
  await page.screenshot({ path: 'test-results/home-mobile.png', fullPage: true })
  await page.goto(`/app/chat/${APP_ID}`)
  const titleRow = page.locator('.app-title-row')
  await expect(titleRow.getByRole('heading', { name: app.appName, exact: true })).toBeVisible()
  await expect(titleRow.getByText('多文件网站', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '详情', exact: true }).click()
  const details = page.getByRole('dialog', { name: '应用详情' })
  await expect(details.getByRole('row').filter({ hasText: '生成类型' })).toContainText('多文件网站')
  await details.getByRole('button', { name: 'Close', exact: true }).click()
  await expect(page.getByRole('button', { name: '对话', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '网页预览', exact: true }).click()
  await expect(page.locator('iframe')).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
  await page.screenshot({ path: 'test-results/chat-mobile.png', fullPage: true })
  await page.setViewportSize({ width: 320, height: 844 })
  const toolbar = page.locator('.preview-toolbar')
  const editButton = toolbar.getByRole('button', { name: '可视化编辑' })
  await expect(editButton).toBeVisible()
  expect(await toolbar.evaluate((element) => element.scrollWidth <= element.clientWidth)).toBe(true)
  await editButton.click()
  await page.frameLocator('iframe').getByRole('link', { name: '查看文章' }).click()
  await expect(page.getByRole('alert').filter({ hasText: '已选中元素' })).toContainText('#articles')
  await expect(page.getByRole('textbox', { name: '输入消息' })).toBeVisible()
})

test('桌面首页与工作台布局可正常渲染', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  await mockApi(page, { myCount: 3, history: completedHistory() })
  await page.goto('/')
  await expect(page.locator('.app-card')).toHaveCount(6)
  await page.screenshot({ path: 'test-results/home-desktop.png', fullPage: true })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await page.screenshot({ path: 'test-results/chat-desktop.png', fullPage: true })
})

async function mockClipboard(page) {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: {
        writeText: async (text) => {
          globalThis.__copiedCode = text
        },
      },
    })
  })
}

test('AI 回复默认列出文件，眼睛弹窗按语言高亮并准确复制源码', async ({ page }) => {
  const html = '  <h1 class="title">你好，世界</h1>\n'
  const content = `下面是网站的三个文件：\n\`\`\`html\n${html}\`\`\`\n\`\`\`css\n.title { color: red; }\n\`\`\`\n\`\`\`javascript\nconst title = "你好";\nconsole.log(title);\n\`\`\``
  await mockApi(page, { history: completedHistory(content) })
  await mockClipboard(page)
  await page.goto(`/app/chat/${APP_ID}`)
  const files = page.getByRole('list', { name: '文件列表' })
  await expect(files.getByRole('listitem')).toHaveCount(3)
  await expect(files.getByText('index.html', { exact: true })).toBeVisible()
  await expect(files.getByText('style.css', { exact: true })).toBeVisible()
  await expect(files.getByText('script.js', { exact: true })).toBeVisible()
  await expect(page.locator('.code-block')).toHaveCount(0)
  const indexButton = files.getByRole('button', { name: '查看 index.html 代码' })
  await indexButton.click()
  const viewer = page.getByRole('dialog', { name: '代码 · index.html' })
  await expect(viewer).toBeVisible()
  const htmlBlock = page.getByRole('region', { name: 'HTML 代码块', exact: true })
  await expect(page.locator('.code-block')).toHaveCount(1)
  await expect(htmlBlock.locator('code')).toHaveText(html)
  await expect(htmlBlock.locator('.hljs-name').first()).toHaveText('h1')
  await expect(htmlBlock.locator('.hljs-attr')).toHaveText('class')
  const tokenColor = await htmlBlock
    .locator('.hljs-attr')
    .evaluate((element) => getComputedStyle(element).color)
  const codeColor = await htmlBlock
    .locator('code')
    .evaluate((element) => getComputedStyle(element).color)
  expect(tokenColor).not.toBe(codeColor)
  await htmlBlock.getByRole('button', { name: '复制 HTML 代码', exact: true }).click()
  expect(await page.evaluate(() => globalThis.__copiedCode)).toBe(html)
  await expect(
    htmlBlock.getByRole('button', { name: '已复制 HTML 代码', exact: true }),
  ).toBeVisible()
  await page.screenshot({ path: 'test-results/code-highlighting.png', fullPage: true })
  await page.keyboard.press('Escape')
  await expect(viewer).toBeHidden()
  await expect(indexButton).toBeFocused()
  await files.getByRole('button', { name: '查看 style.css 代码' }).click()
  await expect(page.locator('.hljs-selector-class')).toHaveText('.title')
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toBeHidden()
  await files.getByRole('button', { name: '查看 script.js 代码' }).click()
  await expect(page.locator('.hljs-keyword')).toContainText('const')
  await page.reload()
  await expect(page.locator('.code-block')).toHaveCount(0)
  await indexButton.click()
  await expect(htmlBlock.locator('.hljs-name').first()).toHaveText('h1')
})

test('流式生成时文件可查看，停止后保留已经收到的代码', async ({ page }) => {
  await mockApi(page)
  const code = '<h1 class="title">流式生成中的页面</h1>\n  <main'
  await mockStream(page, 'slow', `\`\`\`html\n${code}`)
  await page.goto(`/app/chat/${APP_ID}`)
  const file = page.getByRole('list', { name: '文件列表' }).getByRole('listitem')
  await expect(file).toContainText('生成中')
  await expect(page.locator('.code-block')).toHaveCount(0)
  const view = file.getByRole('button', { name: '查看 index.html 代码' })
  await view.click()
  const block = page.getByRole('region', { name: 'HTML 代码块', exact: true })
  await expect(block.locator('code')).toHaveText(code)
  await expect(block.locator('.hljs-name').first()).toHaveText('h1')
  await expect(block.locator('.streaming-label')).toHaveText('生成中')
  await expect(page.locator('iframe')).toHaveCount(0)
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toBeHidden()
  await page.getByRole('button', { name: '停止', exact: true }).click()
  await expect(file).toContainText('未完成')
  await view.click()
  await expect(block.locator('.streaming-label')).toHaveCount(0)
  await expect(block.locator('code')).toHaveText(code)
})

test('HTML 和未知语言源码仅作为文本显示，长行在手机上不撑破布局', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const code =
    '<img id="injected-code" src="x" onerror="globalThis.__unsafe = true">\n' +
    'const longLine = "' +
    'x'.repeat(500) +
    '";\n'
  await mockApi(page, {
    history: completedHistory(
      `<img id="injected-text" src="x" onerror="globalThis.__unsafe = true">\n\`\`\`unknown-language\n${code}\`\`\``,
    ),
  })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('.code-block')).toHaveCount(0)
  await page.getByRole('button', { name: '查看代码片段' }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await expect(page.locator('.code-block code')).toHaveText(code)
  await expect(page.locator('#injected-code, #injected-text')).toHaveCount(0)
  expect(await page.evaluate(() => globalThis.__unsafe)).toBeUndefined()
  expect(
    await page
      .locator('.code-block pre')
      .evaluate((element) => element.scrollWidth > element.clientWidth),
  ).toBe(true)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
  await page.screenshot({ path: 'test-results/code-highlighting-mobile.png', fullPage: true })
})

test('Vue 回复显示工具和文件，眼睛弹窗展示同一文件的修改前后', async ({ page }) => {
  const content = [
    '已更新首页标题。',
    '[工具调用] 读取目录 项目根目录',
    '[工具调用] 读取文件 src/App.vue',
    '[工具调用] 写入文件 src/styles/base.css\n```css\nbody { margin: 0; }\n```',
    '[工具调用] 修改文件 src/App.vue\n\n替换前\n```vue\n<h1>旧标题</h1>\n```\n\n替换后\n```vue\n<h1>新标题</h1>\n```',
    '[工具调用] 删除文件 src/Unused.vue',
  ].join('\n\n')
  await mockApi(page, { history: completedHistory(content), app: { codeGenType: 'vue_project' } })
  await page.goto(`/app/chat/${APP_ID}`)

  const tools = page.getByRole('list', { name: '使用工具' })
  await expect(tools.getByRole('listitem')).toHaveText([
    '读取目录',
    '读取文件',
    '写入文件',
    '修改文件',
    '删除文件',
  ])
  const files = page.getByRole('list', { name: '文件列表' })
  await expect(files.getByRole('listitem')).toHaveCount(3)
  const removed = files.getByRole('listitem').filter({ hasText: 'src/Unused.vue' })
  await expect(removed).toContainText('已删除')
  await expect(removed.getByRole('button')).toHaveCount(0)
  await expect(page.getByText('旧标题', { exact: true })).toHaveCount(0)
  await expect(page.locator('.code-block')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/assistant-file-list.png', fullPage: true })
  await files.getByRole('button', { name: '查看 src/App.vue 代码' }).click()
  const viewer = page.getByRole('dialog', { name: '代码 · src/App.vue' })
  await expect(viewer.getByText('替换前', { exact: true })).toBeVisible()
  await expect(viewer.getByText('替换后', { exact: true })).toBeVisible()
  await expect(viewer.locator('.code-block code')).toHaveText([
    '<h1>旧标题</h1>',
    '<h1>新标题</h1>',
  ])
})
