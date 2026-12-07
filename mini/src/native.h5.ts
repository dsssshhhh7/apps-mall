import { Capacitor, registerPlugin } from '@capacitor/core'
import { App } from '@capacitor/app'
import { Geolocation } from '@capacitor/geolocation'
import Taro from '@tarojs/taro'

export const isAndroidApp = () => Capacitor.getPlatform() === 'android'
const maps = registerPlugin<{
  open(s: { name: string; latitude: number; longitude: number }): Promise<{ opened: boolean }>
}>('StoreMap')
export async function openMap(s: { name: string; latitude: number; longitude: number }) {
  return (await maps.open(s)).opened
}
export async function locationForStores() {
  if (!isAndroidApp()) return Taro.getLocation({ type: 'gcj02' })
  const p = await Geolocation.getCurrentPosition({ timeout: 10000, enableHighAccuracy: false })
  return { latitude: p.coords.latitude, longitude: p.coords.longitude }
}
export async function hardwareBack() {
  if (!isAndroidApp()) return () => {}
  const handle = await App.addListener('backButton', async () => {
    if (Taro.getCurrentPages().length > 1) await Taro.navigateBack()
    else await App.minimizeApp()
  })
  return () => {
    void handle.remove()
  }
}
