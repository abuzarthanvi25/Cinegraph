import { useEffect, useState } from 'react'
import { getHealth } from '../api/health'

export default function HomePage() {
  const [status, setStatus] = useState('checking...')

  useEffect(() => {
    getHealth()
      .then((d) => setStatus(d.status))
      .catch((e) => setStatus(e.message))
  }, [])

  return <h1>CineGraph backend: {status}</h1>
}
