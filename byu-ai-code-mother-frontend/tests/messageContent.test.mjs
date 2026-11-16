import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/utils/messageContent.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { parseMessageContent } = await import(
  `data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`
)

test('多语言代码与说明分段，保留代码首尾空白及 CRLF', () => {
  const html = '  <h1 class="title">你好</h1>\r\n\r\n'
  const parts = parseMessageContent(
    `页面代码：\r\n\n\`\`\`html\r\n${html}\`\`\`\r\n样式：\n\`\`\`css\nbody { color: red; }\n\`\`\`\n`,
  )
  assert.deepEqual(parts, [
    { type: 'text', content: '页面代码：\r\n\n' },
    { type: 'code', content: html, language: 'html', closed: true },
    { type: 'text', content: '样式：\n' },
    { type: 'code', content: 'body { color: red; }\n', language: 'css', closed: true },
  ])
})
test('流式回复未闭合围栏时仍识别代码，不丢弃最后一行', () => {
  assert.deepEqual(parseMessageContent('```javascript\nconst title = "正在生成";\n  docu'), [
    {
      type: 'code',
      content: 'const title = "正在生成";\n  docu',
      language: 'javascript',
      closed: false,
    },
  ])
})
test('四重围栏内的三重围栏和字符串中的反引号保持为源码', () => {
  const code = 'const fence = "```";\n```\n'
  assert.deepEqual(parseMessageContent(`\`\`\`\`js\n${code}\`\`\`\`\n完成`), [
    { type: 'code', content: code, language: 'js', closed: true },
    { type: 'text', content: '完成' },
  ])
})
test('支持波浪线围栏、空语言和语言后附带的文件名', () => {
  assert.deepEqual(
    parseMessageContent('~~~css style.css\n.title { color: red; }\n~~~~\n```\nplain\n```'),
    [
      { type: 'code', content: '.title { color: red; }\n', language: 'css', closed: true },
      { type: 'code', content: 'plain\n', language: '', closed: true },
    ],
  )
})
test('正文中的行内反引号和 HTML 文本不被当作代码围栏', () => {
  const text = '请使用 `index.html`，示例：<script>alert("仅显示文本")</script>\n'
  assert.deepEqual(parseMessageContent(text), [{ type: 'text', content: text }])
})
