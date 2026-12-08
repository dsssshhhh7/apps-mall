import { Capacitor, registerPlugin } from '@capacitor/core'
import { App } from '@capacitor/app'
import { gcj02towgs84, wgs84togcj02 } from 'coordtransform'
import Taro from '@tarojs/taro'

export const isAndroidApp = () => Capacitor.getPlatform() === 'android'
type Coordinates = { latitude: number; longitude: number }
const maps = registerPlugin<{
  open(destination: Coordinates & { name: string; wgsLatitude: number; wgsLongitude: number }): Promise<{
    status: 'opened' | 'cancelled' | 'none' | 'unavailable'
  }>
}>('StoreMap')
const locations = registerPlugin<{ locate(): Promise<Coordinates> }>('DeviceLocation')

export async function openMap({ name, latitude, longitude }: Coordinates & { name: string }) {
  const [wgsLongitude, wgsLatitude] = gcj02towgs84(longitude, latitude)
  return (await maps.open({ name, latitude, longitude, wgsLatitude, wgsLongitude })).status
}
export async function locationForStores(){
  if(!isAndroidApp())return Taro.getLocation({type:'gcj02'})
  const p=await locations.locate()
  const [longitude,latitude]=wgs84togcj02(p.longitude,p.latitude)
  return {latitude,longitude}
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
