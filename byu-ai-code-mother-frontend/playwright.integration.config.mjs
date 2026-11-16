import { defineConfig, devices } from '@playwright/test'

// 显式运行的真实后端联调，不拦截接口，会创建测试应用并调用配置的 AI 模型。
export default defineConfig({
  testDir: './tests/integration',
  workers: 1,
  timeout: 300000,
  use: {
    baseURL: 'http://127.0.0.1:5173',
    actionTimeout: 15000,
    navigationTimeout: 30000,
    ...devices['Desktop Chrome'],
    viewport: { width: 1440, height: 1000 },
    launchOptions: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH
      ? { executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH }
      : {},
  },
  webServer: {
    command: 'npm run dev -- --host 127.0.0.1 --port 5173 --strictPort',
    url: 'http://127.0.0.1:5173',
    reuseExistingServer: true,
  },
})
