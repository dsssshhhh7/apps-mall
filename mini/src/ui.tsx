import {Button,Image,Text,View} from '@tarojs/components'
import type {PropsWithChildren} from 'react'
import {go,media} from './api'
import {itemPrice,delivery,type Item} from './types'

export function Icon({name,small=false}:{name:string;small?:boolean}){
 return <Image className={small?'miniIcon miniIconSm':'miniIcon'} src={'/assets/system/'+name+'.png'} mode="aspectFit"/>
}
export function Notice({error,retry}:{error?:string;retry?:()=>void}){
 if(!error)return <View className="notice" aria-live="polite"><Text>正在加载…</Text></View>
 const login=error.includes('登录'),network=/网络|连接|超时|request|fetch|Failed/i.test(error)
 return <View className="notice"><Text className="noticeTitle">{login?'登录后查看':network?'暂时无法连接商城':error}</Text>{network&&<Text className="small">检查网络后可以重新加载。</Text>}
 {login?<Button className="primary gap" onClick={()=>go('account',{after:'back'})}>账号登录</Button>:retry&&<Button className="ghost gap" onClick={retry}>重新加载</Button>}
 {network&&process.env.TARO_ENV==='h5'&&<Button className="plainButton" onClick={()=>go('account',{settings:'service'})}>设置服务地址</Button>}</View>
}
export function Empty({children}:PropsWithChildren){return <View className="notice emptyState">{children}</View>}
export function Tiles({items,storeId=''}:{items:Item[];storeId?:string}){
 if(!items.length)return <Empty>暂无符合条件的商品</Empty>
 return <View className="grid">{items.map(i=><View className="tile" key={i.id} onClick={()=>go('item',{id:i.id,storeId})}>
 <Image className="tilepic" src={media(i.image)} mode="aspectFill" lazyLoad/>
 <View className="tilebody"><Text className="itemname">{i.name}</Text><Text className="small">{i.kind==='GIFT'?delivery[i.method]:i.spec}</Text><Text className={i.kind==='GIFT'?'points':i.priceFen?'price':'displayPrice'}>{itemPrice(i)}</Text></View></View>)}</View>
}
export function Row({title,end,onClick,icon}:{title:string;end?:string;onClick?:()=>void;icon?:string}){
 return <View className={'line'+(onClick?' tappable':'')} onClick={onClick}><View className="rowLabel">{icon&&<Icon name={icon} small/>}<Text>{title}</Text></View><View className="rowEnd"><Text>{end}</Text>{onClick&&<Icon name="ChevronRight" small/>}</View></View>
}
