import { defineConfig } from '@tarojs/cli'

export default defineConfig({
  projectName: 'qiao-mall',
  date: '2026-12-07',
  designWidth: 750,
  deviceRatio: { 750: 1, 375: 2 },
  sourceRoot: 'src',
  outputRoot: 'dist/weapp',
  framework: 'react',
  compiler: 'webpack5',
  cache: { enable: false },
  defineConstants: {
    API_BASE: JSON.stringify(process.env.MALL_API_BASE || 'http://127.0.0.1:18326'),
  },
  mini: {},
})
