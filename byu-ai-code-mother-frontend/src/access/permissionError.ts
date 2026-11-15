export type PermissionKind = 'unauthenticated' | 'forbidden'

export class PermissionError extends Error {
  handled = false

  constructor(
    public readonly kind: PermissionKind,
    message: string,
  ) {
    super(message)
    this.name = 'PermissionError'
  }
}

export function permissionKind(status?: number, code?: number): PermissionKind | undefined {
  if (status === 401 || code === 40100) return 'unauthenticated'
  if (status === 403 || code === 40101 || code === 40300) return 'forbidden'
}
