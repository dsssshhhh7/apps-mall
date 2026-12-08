import {Map} from '@tarojs/components'
import type {Store} from './types'

// WeChat's external-app handoff requires a map context owned by the current page.
export function NavigationHost({store}:{store?:Pick<Store,'latitude'|'longitude'>|null}){
 if(process.env.TARO_ENV!=='weapp'||!store)return null
 return <Map id="qiaoExternalNavigation" className="externalMapHost" longitude={store.longitude} latitude={store.latitude} showLocation={false} enableScroll={false} enableZoom={false} onError={()=>console.warn('微信地图组件未初始化，导航时将检查外部地图是否可用')}/>
}
