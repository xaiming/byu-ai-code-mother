import type { GenerateServiceProps } from '@umijs/openapi'

export default {
  requestLibPath: "import request from '@/request'",
  schemaPath: 'http://localhost:8123/api/v3/api-docs',
  serversPath: './src',
  hook: {
    // 后端 JsonConfig 将 Java Long 序列化为字符串，生成类型须保持一致。
    customType: (schema, namespace, originGetType) => {
      if (schema?.type === 'integer' && schema.format === 'int64') return 'string'
      return originGetType(schema, namespace)
    },
  },
} satisfies GenerateServiceProps
