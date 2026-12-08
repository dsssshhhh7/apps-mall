import Taro from '@tarojs/taro'
import {Button,Image,Text,View} from '@tarojs/components'
import {mapStore,media,request,usePageData} from '../../api'
import {NavigationHost} from '../../NavigationHost'
import {Empty,Icon,Notice,Tiles} from '../../ui'
import type {Store,Item} from '../../types'
export default function StorePage(){
 const id=Taro.useRouter().params.id||'',{data,error,refresh}=usePageData(()=>request<{store:Store;items:Item[]}>('/stores/'+id))
 if(!data||error)return <Notice error={error} retry={refresh}/>
 const s=data.store
 return <View className="pad storePage"><NavigationHost store={s}/><Image className="storeCover" src={media(s.image)} mode="aspectFill"/><View className="storeInfo"><Text className="small">{s.city}</Text><Text className="pageTitle">{s.name}</Text>
 <View className="infoLine"><Icon name="Clock3" small/><Text>{s.hours||'营业时间待更新'}</Text></View><View className="infoLine"><Icon name="MapPin" small/><Text className="grow">{s.address}</Text><View aria-label="复制门店地址" onClick={()=>Taro.setClipboardData({data:s.address})}><Icon name="Copy" small/></View></View>
 <Button className="primary gap" onClick={()=>mapStore(s)}>导航到店</Button></View><View className="between section"><Text>本店可兑换</Text><Text className="small">{data.items.length} 项</Text></View>{data.items.length?<Tiles items={data.items} storeId={s.id}/>:<Empty>这家门店暂未上架兑换项目</Empty>}</View>
}
