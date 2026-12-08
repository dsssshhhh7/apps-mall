import {useState} from 'react'
import Taro from '@tarojs/taro'
import {Button,Image,Input,Picker,Text,View} from '@tarojs/components'
import {go,mapStore,media,request,usePageData} from '../../api'
import {NavigationHost} from '../../NavigationHost'
import {Notice,Empty,Icon} from '../../ui'
import type {Store} from '../../types'
function distance(lat:number,lon:number,s:Store){const r=Math.PI/180,a=Math.sin((lat-s.latitude)*r/2)**2+Math.cos(lat*r)*Math.cos(s.latitude*r)*Math.sin((lon-s.longitude)*r/2)**2;return 12742*Math.asin(Math.min(1,Math.sqrt(a)))}
export default function Stores(){
 const {data,error,refresh}=usePageData(()=>request<Store[]>('/stores'))
 const [q,setQ]=useState(''),[city,setCity]=useState('全国'),[pos,setPos]=useState<{latitude:number;longitude:number}>(),[locating,wait]=useState(false),[problem,note]=useState('')
 if(!data||error)return <Notice error={error} retry={refresh}/>
 const cities=['全国',...new Set(data.map(s=>s.city))]
 const matches=data.filter(s=>(city==='全国'||s.city===city)&&(s.name+s.city+s.address).includes(q.trim())).map(s=>({s,km:pos?distance(pos.latitude,pos.longitude,s):undefined})).sort((a,b)=>(a.km??0)-(b.km??0))
 async function locate(){if(locating)return;wait(true);note('');try{const p=process.env.TARO_ENV==='h5'?await (await import('../../native.h5')).locationForStores():await Taro.getLocation({type:'gcj02'});setPos(p)}catch{note('暂未取得位置，可选择城市或输入地址查找门店。')}finally{wait(false)}}
 return <View className="pad storesPage"><NavigationHost store={data[0]}/><View className="pageMast"><Text className="pageTitle">社区门店</Text><Picker mode="selector" range={cities} value={Math.max(0,cities.indexOf(city))} onChange={e=>setCity(cities[Number(e.detail.value)])}><View className="cityPick"><Icon name="MapPin" small/><Text>{city} ▾</Text></View></Picker></View>
 <View className="inputSearch"><Icon name="Search" small/><Input className="search" placeholder="输入门店、城市或地址" value={q} onInput={e=>setQ(e.detail.value)}/>{q&&<Text className="clearInput" onClick={()=>setQ('')}>清除</Text>}</View>
 <View className="filterBar"><Text className="small">{matches.length} 家门店</Text><View className="textAction" onClick={locate}><Icon name="Navigation" small/><Text>{locating?'正在定位…':pos?'按距离排序':'使用定位'}</Text></View></View>{problem&&<View className="inlineNote">{problem}</View>}
 {matches.map(({s,km})=><View className="store locatorRow" key={s.id}><View className="storePreview" onClick={()=>go('store',{id:s.id})}><Image className="storeThumb" src={media(s.image)} mode="aspectFill"/><View className="grow"><Text className="storeName">{s.name}</Text><Text className="small">{s.city}{km!==undefined?' · '+(km<1?Math.round(km*1000)+' m':km.toFixed(1)+' km'):''}</Text><Text className="storeAddress">{s.address}</Text></View></View><View className="locatorFoot"><View className="textMeta"><Icon name="Clock3" small/><Text>{s.hours||'营业时间待更新'}</Text></View><Button className="routeButton" onClick={()=>mapStore(s)}><Icon name="Navigation" small/>导航到店</Button></View></View>)}
 {!matches.length&&<Empty>没有匹配的门店<Text className="textAction" onClick={()=>{setQ('');setCity('全国')}}>查看全部门店</Text></Empty>}</View>
}
