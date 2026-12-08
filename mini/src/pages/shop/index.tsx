import {useState} from 'react'
import Taro from '@tarojs/taro'
import {Button,Input,Text,View} from '@tarojs/components'
import {cart,go,request,usePageData} from '../../api'
import {Empty,Icon,Notice,Tiles} from '../../ui'
import type {Item} from '../../types'
export default function Shop(){
 const [q,setQ]=useState(''),[filter,choose]=useState(0),[n,count]=useState(0)
 Taro.useDidShow(()=>count(cart().reduce((a,l)=>a+l.quantity,0)))
 const {data,error,refresh}=usePageData(()=>request<Item[]>('/items?kind=SALE&grouped=true'))
 const items=(data||[]).filter(i=>(i.name+i.spec).includes(q.trim())&&(filter===0||(filter===1?i.priceFen>0&&i.stock>0:i.priceFen===0)))
 return <View className="pad shopPage"><View className="pageMast"><Text className="pageTitle">自营商品</Text><Button className="iconAction" onClick={()=>go('cart')}><Icon name="ShoppingBag"/><Text>购物车{n?' · '+n:''}</Text></Button></View>
 <View className="inputSearch"><Icon name="Search" small/><Input className="search" placeholder="搜索商品或规格" value={q} onInput={e=>setQ(e.detail.value)}/>{q&&<Text className="clearInput" onClick={()=>setQ('')}>清除</Text>}</View>
 <View className="filterBar"><View className="chips">{['全部','可购买','展示中'].map((t,i)=><Text key={t} className={'chip '+(filter===i?'on':'')} onClick={()=>choose(i)}>{t}</Text>)}</View>{data&&<Text className="small">{items.length} 款</Text>}</View>
 {!data||error?<Notice error={error} retry={refresh}/>:items.length?<Tiles items={items}/>:<Empty>没有找到匹配的商品<Button className="plainButton" onClick={()=>{setQ('');choose(0)}}>查看全部商品</Button></Empty>}</View>
}
