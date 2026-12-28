import { useEffect, useState } from 'react'

export function useLoad(loader, dependencies) {
  const [state, setState] = useState({ data: null, error: '', loading: true })
  const [version, setVersion] = useState(0)

  useEffect(() => {
    let active = true
    Promise.resolve().then(() => {
      if (!active) return
      setState({ data: null, error: '', loading: true })
      return loader()
    }).then(data => {
      if (active) setState({ data, error: '', loading: false })
    }).catch(error => {
      if (active) setState({ data: null, error: error.message, loading: false })
    })
    return () => { active = false }
    // Callers provide the explicit request parameters, not a new function on each render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...dependencies, version])

  return { ...state, reload: () => setVersion(value => value + 1) }
}
