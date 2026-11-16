// 禁用存储或存储已满时，页面仍然可以正常创建和生成应用。
export function readSession(key: string) {
  try {
    return sessionStorage.getItem(key)
  } catch {
    return null
  }
}

export function writeSession(key: string, value: string | null) {
  try {
    if (value === null) sessionStorage.removeItem(key)
    else sessionStorage.setItem(key, value)
  } catch {
    // 会话记录仅用于当前标签页的体验，不作为后端应用状态的依据。
  }
}
