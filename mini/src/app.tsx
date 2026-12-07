import { useEffect, type PropsWithChildren } from 'react'
import './app.scss'
export default function App({ children }: PropsWithChildren) {
  useEffect(() => {
    if (process.env.TARO_ENV !== 'h5') return
    let disposed = false,
      remove: (() => void) | undefined
    import('./native.h5').then(async (native) => {
      const stop = await native.hardwareBack()
      if (disposed) stop()
      else remove = stop
    })
    return () => {
      disposed = true
      remove?.()
    }
  }, [])
  return children
}
