import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Input, Text, View } from '@tarojs/components'
import {
  base,
  configureService,
  clearSession,
  info,
  request,
  tab,
  tip,
  useAction,
  usePageData,
  rememberSession,
  type Session,
} from '../../api'
export default function Account() {
  const route = Taro.useRouter().params
  const finishLogin = () =>
    route.after === 'back' && Taro.getCurrentPages().length > 1 ? Taro.navigateBack() : tab('mine')
  const [settings, showSettings] = useState(route.settings === 'service'),
    [address, setAddress] = useState(base)
  const [mode, setMode] = useState<'login' | 'register'>('login'),
    [login, setLogin] = useState(''),
    [password, setPassword] = useState('')
  const [session, setSession] = useState<Session | undefined>(
    () => Taro.getStorageSync('qiao.session') || undefined,
  )
  const { data, error, refresh } = usePageData(async () => {
    const current = Taro.getStorageSync<Session>('qiao.session')
    setSession(current || undefined)
    const cfg = await info()
    const bound = current
      ? await request<{ login: string }>('/me/account', 'GET', undefined, current.token)
      : undefined
    return { bound: bound?.login || '', local: cfg.local }
  })
  const action = useAction()
  const creating = !!session || mode === 'register'
  const [visible, showPassword] = useState(false)
  async function submit() {
    if (!login.trim() || !password) {
      tip('请填写账号和密码')
      return
    }
    if (creating && (!/^[a-zA-Z0-9_]{4,48}$/.test(login) || password.length < 8 || password.length > 64)) {
      tip('账号用 4–48 位字母、数字或下划线，密码为 8–64 位')
      return
    }
    const body = { login: login.trim(), password }
    if (session) {
      await request('/me/account', 'POST', body, session.token)
      setPassword('')
      await refresh()
      tip('已绑定，可在另一台设备登录')
      return
    }
    const s = await request<Session>('/auth/' + (mode === 'register' ? 'register' : 'account'), 'POST', body)
    rememberSession(s)
    finishLogin()
  }
  return (
    <View className="pad accountPage">
      <View className="block">
        <View className="heading">
          {session ? session.user.name : mode === 'register' ? '注册会员' : '会员登录'}
        </View>
        <Text className="small">
          {session
            ? data?.bound
              ? '已绑定账号：' + data.bound
              : '为当前会员绑定账号，即可在另一端查看同一份订单和积分。'
            : '小程序和安卓应用共用会员账号。'}
        </Text>
        {(!session || !data?.bound) && (
          <View className="gap">
            <Text className="fieldCaption">会员账号</Text>
            <Input
              className="field"
              placeholder="输入会员账号"
              maxlength={48}
              value={login}
              onInput={(e) => setLogin(e.detail.value)}
            />
            <Text className="fieldCaption">密码</Text>
            <View className="field passwordField">
              <Input
                className="grow"
                placeholder={creating ? '密码（至少 8 位）' : '输入密码'}
                password={!visible}
                maxlength={64}
                value={password}
                onInput={(e) => setPassword(e.detail.value)}
                confirmType="done"
                onConfirm={() => action.run(submit)}
              />
              <Text className="textAction" onClick={() => showPassword(!visible)}>
                {visible ? '隐藏' : '显示'}
              </Text>
            </View>
            <Button className="primary" disabled={action.busy} onClick={() => action.run(submit)}>
              {session ? '绑定跨端账号' : mode === 'login' ? '登录' : '注册并登录'}
            </Button>
          </View>
        )}
        {!session && (
          <Button className="ghost gap" onClick={() => setMode(mode === 'register' ? 'login' : 'register')}>
            {mode === 'login' ? '注册新会员' : '已有账号，去登录'}
          </Button>
        )}
        {!session && data?.local && (
          <Button
            className="ghost gap"
            disabled={action.busy}
            onClick={() =>
              action.run(async () => {
                rememberSession(await request<Session>('/auth/local-member', 'POST', {}))
                finishLogin()
              })
            }
          >
            本地试用会员
          </Button>
        )}
        {session && (
          <Button
            className="ghost gap"
            disabled={action.busy}
            onClick={() =>
              action.run(async () => {
                await request('/auth/logout', 'POST', {}, session.token)
                clearSession()
                setSession(undefined)
                setPassword('')
                await refresh()
              })
            }
          >
            退出账号
          </Button>
        )}
        {error && <Text className="small">{error}</Text>}
      </View>
      {process.env.TARO_ENV === 'h5' && (
        <View className="block">
          <Button className="ghost" onClick={() => showSettings(!settings)}>
            商城服务地址
          </Button>
          {settings && (
            <>
              <Input
                className="field"
                value={address}
                placeholder="https://"
                onInput={(e) => setAddress(e.detail.value)}
              />
              <Button className="primary" onClick={() => configureService(address)}>
                连接商城
              </Button>
            </>
          )}
        </View>
      )}
    </View>
  )
}
