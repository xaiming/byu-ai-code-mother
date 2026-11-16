import 'vue-router'
import type { Access } from '@/access/accessEnum'

declare module 'vue-router' {
  interface RouteMeta {
    access?: Access
    workspace?: boolean
  }
}
