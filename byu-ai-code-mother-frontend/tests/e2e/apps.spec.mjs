import { test, expect } from '@playwright/test'

const APP_ID = '1980000000000000001'
const OTHER_ID = '1980000000000000002'
const user = { id: '1000000000000000001', userName: '创作者', userRole: 'user' }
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

async function mockApi(page, options = {}) {
  const state = {
    requests: [],
    role: options.role || 'user',
    app: { ...app, ...options.app },
    myCount: options.myCount || 1,
    preview: options.preview ?? true,
    failure: options.failure || '',
  }
  await page.route(/^http:\/\/(localhost|127\.0\.0\.1):8082\//, async (route) => {
    await route.fulfill({
      status: state.preview ? 200 : 404,
      headers: { 'access-control-allow-origin': '*', 'cache-control': 'no-store' },
      contentType: 'text/html; charset=UTF-8',
      body: state.preview
        ? '<!DOCTYPE html><html lang="zh"><body style="font-family: sans-serif; padding: 36px; background: #f5faf7"><h1>我的个人博客</h1><p>分享技术、生活和思考</p></body></html>'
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
    const body = request.postDataJSON() || {}
    state.requests.push({ path, body, url })
    let data
    if (path === '/user/get/login') {
      if (state.role === 'guest') {
        await route.fulfill({ headers, json: { code: 40100, message: '请先登录' } })
        return
      }
      data = { ...user, userRole: state.role }
    } else if (path === '/app/add') data = APP_ID
    else if (path === '/app/get/vo' || path === '/app/admin/get') data = state.app
    else if (path === '/app/deploy')
      data = {
        appId: APP_ID,
        deployKey: 'blog',
        deployUrl: 'http://localhost:8080/blog/',
        deployedTime: '2026-11-16T12:00:00',
      }
    else if (path.includes('/list/')) {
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
  await page.addInitScript(
    ({ mode, firstChunk }) => {
      globalThis.__sseMode = mode
      globalThis.__sseCalls = []
      const originalFetch = globalThis.fetch
      globalThis.fetch = async (input, init) => {
        const url = String(input)
        if (!url.includes('/app/chat/gen/code')) return originalFetch(input, init)
        globalThis.__sseCalls.push(url)
        const scenario = globalThis.__sseMode
        let timer
        let aborted = false
        const stream = new ReadableStream({
          start(controller) {
            const encoder = new TextEncoder()
            controller.enqueue(encoder.encode(`data: ${JSON.stringify({ d: firstChunk })}\n\n`))
            init.signal.addEventListener('abort', () => {
              aborted = true
              clearTimeout(timer)
              controller.error(new DOMException('Aborted', 'AbortError'))
            })
            timer = setTimeout(
              () => {
                if (aborted) return
                if (scenario === 'error')
                  controller.enqueue(
                    encoder.encode(
                      'event: error\ndata: {"code":50000,"message":"文件保存失败"}\n\n',
                    ),
                  )
                else if (scenario === 'unauthenticated')
                  controller.enqueue(
                    encoder.encode('event: error\ndata: {"code":40100,"message":"登录已失效"}\n\n'),
                  )
                else if (scenario === 'success')
                  controller.enqueue(
                    encoder.encode('data: {"d":"网站代码已生成。"}\n\nevent: done\ndata: {}\n\n'),
                  )
                controller.close()
              },
              scenario === 'slow' ? 15000 : 700,
            )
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
    { mode, firstChunk },
  )
}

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
  await mockStream(page)
  await page.goto('/')
  await page.getByRole('textbox', { name: '描述你想创建的应用' }).fill('帮我创建一个个人博客')
  await page.getByRole('button', { name: '创建应用', exact: true }).click()
  await expect(page).toHaveURL(`/app/chat/${APP_ID}`)
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toBeDisabled()
  await expect(page.locator('iframe')).toHaveAttribute(
    'src',
    new RegExp(`:8082/multi_file_${APP_ID}/`),
  )
  await expect(
    page.frameLocator('iframe').getByRole('heading', { name: '我的个人博客' }),
  ).toBeVisible()
  const calls = await page.evaluate(() => globalThis.__sseCalls)
  expect(calls).toHaveLength(1)
  expect(new URL(calls[0]).searchParams.get('message')).toBe(app.initPrompt)
  expect(state.requests.find((item) => item.path === '/app/add').body).toEqual({
    initPrompt: app.initPrompt,
  })
  await page.getByRole('button', { name: '部署应用', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('你的应用，已经上线')
  await expect(page.getByRole('textbox', { name: '部署访问地址' })).toHaveValue(
    'http://localhost:8080/blog/',
  )
  expect(state.requests.find((item) => item.path === '/app/deploy').body.appId).toBe(APP_ID)
  await page.reload()
  await expect(page.locator('iframe')).toBeVisible()
  expect(await page.evaluate(() => globalThis.__sseCalls)).toHaveLength(0)
  await expect(page.locator('.message-content').last()).toContainText('网站代码已生成')
})

for (const [mode, text] of [
  ['error', '文件保存失败'],
  ['eof', '生成连接意外中断'],
]) {
  test(`生成异常 ${mode} 不显示预览，允许重新生成`, async ({ page }) => {
    await mockApi(page)
    await mockStream(page, mode)
    await page.goto(`/app/chat/${APP_ID}?generate=1`)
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

test('停止生成会中止连接且不显示未完成文件', async ({ page }) => {
  await mockApi(page)
  await mockStream(page, 'slow')
  await page.goto(`/app/chat/${APP_ID}?generate=1`)
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await page.getByRole('button', { name: '停止', exact: true }).click()
  await expect(page.locator('.generation-error')).toContainText('已停止生成')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.getByRole('textbox', { name: '输入消息' })).toBeEnabled()
})

test('生成后预览资源不可用时仍可部署，资源恢复后可重试预览', async ({ page }) => {
  const state = await mockApi(page, { preview: false })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}?generate=1`)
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
  await mockApi(page)
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await page.getByRole('textbox', { name: '输入消息' }).fill('将背景改为蓝色，并保留文章列表')
  await page.getByRole('button', { name: '发送消息' }).click()
  await expect(page.locator('.message-content').last()).toContainText('正在创建')
  await expect(page.locator('iframe')).toHaveCount(0)
  await expect(page.locator('iframe')).toBeVisible()
  const calls = await page.evaluate(() => globalThis.__sseCalls)
  expect(new URL(calls[0]).searchParams.get('message')).toBe('将背景改为蓝色，并保留文章列表')
})

test('SSE 登录失效复用全局权限处理', async ({ page }) => {
  await mockApi(page)
  await mockStream(page, 'unauthenticated')
  await page.goto(`/app/chat/${APP_ID}?generate=1`)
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
})

test('他人的应用仅可查看，无法编辑、对话或部署', async ({ page }) => {
  const state = await mockApi(page, { app: { userId: OTHER_ID } })
  await mockStream(page)
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await expect(page.getByRole('textbox', { name: '输入消息' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '部署应用', exact: true })).toHaveCount(0)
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
  await mockApi(page)
  await page.goto('/')
  await expect(page.locator('.app-card').first()).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
  await page.screenshot({ path: 'test-results/home-mobile.png', fullPage: true })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.getByRole('button', { name: '对话', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '网页预览', exact: true }).click()
  await expect(page.locator('iframe')).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
  await page.screenshot({ path: 'test-results/chat-mobile.png', fullPage: true })
})

test('桌面首页与工作台布局可正常渲染', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 })
  await mockApi(page, { myCount: 3 })
  await page.goto('/')
  await expect(page.locator('.app-card')).toHaveCount(6)
  await page.screenshot({ path: 'test-results/home-desktop.png', fullPage: true })
  await page.goto(`/app/chat/${APP_ID}`)
  await expect(page.locator('iframe')).toBeVisible()
  await page.screenshot({ path: 'test-results/chat-desktop.png', fullPage: true })
})

async function seedReply(page, content) {
  await page.addInitScript(
    ({ content, userId, appId }) => {
      sessionStorage.setItem(
        `app:chat:${userId}:${appId}`,
        JSON.stringify([{ id: 'code-example', role: 'assistant', content, status: 'complete' }]),
      )
      Object.defineProperty(navigator, 'clipboard', {
        configurable: true,
        value: {
          writeText: async (text) => {
            globalThis.__copiedCode = text
          },
        },
      })
    },
    { content, userId: user.id, appId: APP_ID },
  )
}

test('AI 代码块按语言高亮并准确复制源码，刷新后仍高亮', async ({ page }) => {
  await mockApi(page)
  const html = '  <h1 class="title">你好，世界</h1>\n'
  const content = `下面是网站的三个文件：\n\`\`\`html\n${html}\`\`\`\n\`\`\`css\n.title { color: red; }\n\`\`\`\n\`\`\`javascript\nconst title = "你好";\nconsole.log(title);\n\`\`\``
  await seedReply(page, content)
  await page.goto(`/app/chat/${APP_ID}`)
  const htmlBlock = page.getByRole('region', { name: 'HTML 代码块', exact: true })
  await expect(page.locator('.code-block')).toHaveCount(3)
  await expect(htmlBlock.locator('code')).toHaveText(html)
  await expect(htmlBlock.locator('.hljs-name').first()).toHaveText('h1')
  await expect(htmlBlock.locator('.hljs-attr')).toHaveText('class')
  await expect(page.locator('.hljs-selector-class')).toHaveText('.title')
  await expect(page.locator('.hljs-keyword')).toContainText('const')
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
  await page.reload()
  await expect(htmlBlock.locator('.hljs-name').first()).toHaveText('h1')
})

test('流式未闭合的代码块立即高亮，停止后保留完整内容', async ({ page }) => {
  await mockApi(page)
  const code = '<h1 class="title">流式生成中的页面</h1>\n  <main'
  await mockStream(page, 'slow', `\`\`\`html\n${code}`)
  await page.goto(`/app/chat/${APP_ID}?generate=1`)
  const block = page.getByRole('region', { name: 'HTML 代码块', exact: true })
  await expect(block.locator('code')).toHaveText(code)
  await expect(block.locator('.hljs-name').first()).toHaveText('h1')
  await expect(block.locator('.streaming-label')).toHaveText('生成中')
  await expect(page.locator('iframe')).toHaveCount(0)
  await page.getByRole('button', { name: '停止', exact: true }).click()
  await expect(block.locator('.streaming-label')).toHaveCount(0)
  await expect(block.locator('code')).toHaveText(code)
})

test('HTML 和未知语言源码仅作为文本显示，长行在手机上不撑破布局', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await mockApi(page)
  const code =
    '<img id="injected-code" src="x" onerror="globalThis.__unsafe = true">\n' +
    'const longLine = "' +
    'x'.repeat(500) +
    '";\n'
  await seedReply(
    page,
    `<img id="injected-text" src="x" onerror="globalThis.__unsafe = true">\n\`\`\`unknown-language\n${code}\`\`\``,
  )
  await page.goto(`/app/chat/${APP_ID}`)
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
