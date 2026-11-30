import { appControllerDownloadAppCode } from '@/api/appController'
import { handlePermission } from '@/request'

export async function downloadAppCode(appId: string, signal: AbortSignal) {
  const { data, status, config } = await appControllerDownloadAppCode(
    { appId },
    { responseType: 'blob', validateStatus: () => true, signal },
  )

  if (
    status !== 200 ||
    !(data instanceof Blob) ||
    data.type.split(';', 1)[0] !== 'application/zip' ||
    !data.size
  ) {
    const error =
      data instanceof Blob
        ? await data
            .text()
            .then((text) => JSON.parse(text))
            .catch(() => undefined)
        : data
    handlePermission(status, error, config.url)
    throw new Error(error?.message || '未收到有效的代码压缩包，请稍后重试')
  }

  if (signal.aborted) return
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `${appId}.zip`
  document.body.append(link)
  try {
    link.click()
  } finally {
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}
