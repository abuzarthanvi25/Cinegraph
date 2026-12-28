import { BrowserRouter, Routes, Route } from 'react-router-dom'
import { AuthProvider } from './context/AuthContext'
import Layout from './components/Layout'
import Guard from './components/Guard'
import PendingPage from './components/PendingPage'
import HomePage from './pages/HomePage'
import { ADMIN_ROLES, ANALYST_ROLES } from './constants'

// Route skeleton: future migration steps replace placeholders with their actual pages.
export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <Routes>
          <Route element={<Layout />}>
            <Route path="/" element={<HomePage />} />
            <Route path="/movies/:id" element={<PendingPage title="Movie details" />} />
            <Route path="/people" element={<PendingPage title="People" />} />
            <Route path="/people/:id" element={<PendingPage title="Person details" />} />
            <Route path="/login" element={<PendingPage title="Log in" />} />
            <Route path="/register" element={<PendingPage title="Create account" />} />
            <Route path="/for-you" element={<Guard><PendingPage title="For you" /></Guard>} />
            <Route path="/account" element={<Guard><PendingPage title="My account" /></Guard>} />
            <Route path="/insights" element={<Guard roles={ANALYST_ROLES}><PendingPage title="Insights" /></Guard>} />
            <Route path="/talent" element={<Guard roles={ANALYST_ROLES}><PendingPage title="Talent" /></Guard>} />
            <Route path="/admin" element={<Guard roles={ADMIN_ROLES}><PendingPage title="Administration" /></Guard>} />
            <Route path="/admin/movies/:id" element={<Guard roles={ADMIN_ROLES}><PendingPage title="Edit movie" /></Guard>} />
            <Route path="/admin/operations" element={<Guard roles={ADMIN_ROLES}><PendingPage title="Operations" /></Guard>} />
            <Route path="*" element={<PendingPage title="Page not found" unavailable />} />
          </Route>
        </Routes>
      </AuthProvider>
    </BrowserRouter>
  )
}
