import type { CapacitorConfig } from '@capacitor/cli'

const config: CapacitorConfig = {
  appId: 'cn.qiaomall.app',
  appName: '旭恒鸿域商城',
  webDir: 'dist/app',
  server: { androidScheme: 'http' },
  plugins: { CapacitorHttp: { enabled: true } },
}
export default config
