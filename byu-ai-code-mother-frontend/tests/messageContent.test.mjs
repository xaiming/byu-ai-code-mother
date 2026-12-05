import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/utils/messageContent.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { parseMessageContent, summarizeMessageContent } = await import(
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
      {
        type: 'code',
        content: '.title { color: red; }\n',
        language: 'css',
        closed: true,
        fileName: 'style.css',
      },
      { type: 'code', content: 'plain\n', language: '', closed: true },
    ],
  )
})

test('原生模式按保存路径列出文件，保留正文和原始源码', () => {
  const code = '  <h1>你好</h1>\r\n'
  const reply = summarizeMessageContent(
    `已完成页面。\r\n**index.html**\r\n\`\`\`html\r\n${code}\`\`\`\r\n\`\`\`css styles.css\nbody {}\n\`\`\`\n\`\`\`js\nconsole.log(1);\n\`\`\``,
    'multi_file',
  )
  assert.equal(reply.text, '已完成页面。')
  assert.deepEqual(
    reply.files.map((file) => file.name),
    ['index.html', 'style.css', 'script.js'],
  )
  assert.equal(reply.files[0].sections[0].code.content, code)
  assert.deepEqual(reply.tools, [])
  const rawHtml = '<!DOCTYPE html>\n<html><body>完整页面</body></html>'
  assert.equal(summarizeMessageContent(rawHtml, 'html').files[0].sections[0].code.content, rawHtml)
})

test('Vue 工具归入文件操作，读取与失败调用不冒充生成文件', () => {
  const reply = summarizeMessageContent(
    [
      '开始调整。',
      '[选择工具] 读取目录',
      '[工具调用] 读取目录 项目根目录',
      '[工具调用] 读取文件 src/App.vue',
      '[工具调用] 写入文件 src/App.vue',
      '```vue\n<template>初始</template>\n```',
      '[工具调用] 修改文件 src/App.vue',
      '替换前：\n```vue\n初始\n```',
      '替换后\n```vue\n更新\n```',
      '[工具调用] 删除文件 src/Unused.vue',
      '[工具调用] 写入文件 src/failed.js\n工具执行失败：文件不可写',
      '[选择工具] 读取文件',
    ].join('\n\n'),
    'vue_project',
    true,
  )
  assert.equal(reply.text, '开始调整。')
  assert.deepEqual(reply.tools, ['读取目录', '读取文件', '写入文件', '修改文件', '删除文件'])
  assert.equal(reply.pendingTool, '读取文件')
  assert.deepEqual(
    reply.files.map(({ name, action }) => [name, action]),
    [
      ['src/App.vue', 'modify'],
      ['src/Unused.vue', 'delete'],
    ],
  )
  assert.deepEqual(
    reply.files[0].sections.map(({ label }) => label),
    [undefined, '替换前', '替换后'],
  )
  assert.deepEqual(reply.failures, ['写入文件 src/failed.js · 工具执行失败：文件不可写'])
})
test('正文中的行内反引号和 HTML 文本不被当作代码围栏', () => {
  const text = '请使用 `index.html`，示例：<script>alert("仅显示文本")</script>\n'
  assert.deepEqual(parseMessageContent(text), [{ type: 'text', content: text }])
})

test('Vue 退出工具只出现在工具列表，保留执行结束提示', () => {
  const reply = summarizeMessageContent(
    '[选择工具] 退出工具调用\n\n[工具调用] 退出工具调用\n[执行结束]\n\n修改已完成。',
    'vue_project',
  )
  assert.deepEqual(reply.tools, ['退出工具调用'])
  assert.deepEqual(reply.files, [])
  assert.match(reply.text, /\[执行结束\][\s\S]*修改已完成。/)
})
