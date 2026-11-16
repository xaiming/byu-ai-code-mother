import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/utils/sse.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { consumeSse } = await import(
  `data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`
)
const encoder = new TextEncoder()
function stream(chunks, cancel = () => {}) {
  return new ReadableStream({
    start(controller) {
      for (const chunk of chunks)
        controller.enqueue(typeof chunk === 'string' ? encoder.encode(chunk) : chunk)
      controller.close()
    },
    cancel,
  })
}
test('跨字节分片解析中文、换行、空格和引号，保持代码内容完整', async () => {
  const text = '  <h1>你好，世界</h1>\nconst title = "网站"\n'
  const bytes = encoder.encode(
    `data: ${JSON.stringify({ d: text })}\r\n\r\nevent: done\r\ndata: {}\r\n\r\n`,
  )
  const chunks = Array.from(bytes, (byte) => Uint8Array.of(byte))
  const events = []
  await consumeSse(stream(chunks), (event) => {
    events.push(event)
  })
  assert.equal(JSON.parse(events[0].data).d, text)
  assert.equal(events[1].event, 'done')
})
test('支持多行 data、注释心跳和 LF / CR / CRLF 行分隔符', async () => {
  const events = []
  await consumeSse(
    stream([': heartbeat\r\nid: 1\n', 'event: custom\rdata: first\r\ndata:  second\n\n']),
    (event) => {
      events.push(event)
    },
  )
  assert.deepEqual(events, [{ event: 'custom', data: 'first\n second' }])
})
test('每个事件重置事件名称，忽略 retry 和 id 字段', async () => {
  const events = []
  await consumeSse(stream(['retry: 5\nevent: error\ndata: {}\n\ndata: next\n\n']), (event) => {
    events.push(event)
  })
  assert.deepEqual(
    events.map((event) => event.event),
    ['error', 'message'],
  )
})
test('连接结束不派发未完成的事件', async () => {
  const events = []
  await consumeSse(stream(['data: partial\n\nevent: done\ndata: {}']), (event) => {
    events.push(event)
  })
  assert.deepEqual(events, [{ event: 'message', data: 'partial' }])
})
test('完成事件后停止读取，取消连接并释放 reader', async () => {
  let cancelled = false
  const events = []
  const source = new ReadableStream({
    start(controller) {
      controller.enqueue(encoder.encode('event: done\ndata: {}\n\ndata: unwanted\n\n'))
    },
    cancel() {
      cancelled = true
    },
  })
  await consumeSse(source, (event) => {
    events.push(event)
    return false
  })
  assert.equal(events.length, 1)
  assert.equal(cancelled, true)
  assert.equal(source.locked, false)
})
test('业务错误会向调用方传播并关闭连接', async () => {
  let cancelled = false
  const source = new ReadableStream({
    start(controller) {
      controller.enqueue(encoder.encode('event: error\ndata: {"message":"失败"}\n\n'))
    },
    cancel() {
      cancelled = true
    },
  })
  await assert.rejects(
    consumeSse(source, () => {
      throw new Error('生成失败')
    }),
    /生成失败/,
  )
  assert.equal(cancelled, true)
  assert.equal(source.locked, false)
})
