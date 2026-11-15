// 只允许本站地址，避免 redirect 参数将用户带到外部网站。
export function safeRedirect(value: unknown): string {
  if (typeof value !== 'string') return '/'
  try {
    const url = new URL(value, window.location.origin)
    if (url.origin !== window.location.origin || /^\/user\/(login|register)\/?$/.test(url.pathname))
      return '/'
    return `${url.pathname}${url.search}${url.hash}`
  } catch {
    return '/'
  }
}
