import { Suspense, lazy } from 'react'
import { BrowserRouter, Routes, Route } from 'react-router-dom'
import { AuthProvider } from './context/AuthContext'
import Layout from './components/Layout'
import Guard from './components/Guard'
import PendingPage from './components/PendingPage'
import CataloguePage from './pages/CataloguePage'
import ForYouPage from './pages/ForYouPage'
import MoviePage from './pages/MoviePage'
import PeoplePage from './pages/PeoplePage'
import AuthPage from './pages/AuthPage'
import AccountPage from './pages/AccountPage'
import { ADMIN_ROLES, ANALYST_ROLES } from './constants'

// Lazy-load analyst pages so Recharts and analytics panels stay out of the main bundle.
const InsightsPage = lazy(() => import('./pages/InsightsPage'))
const TalentPage = lazy(() => import('./pages/TalentPage'))

// Lazy-load admin console pages so admin forms and operations stay out of the main bundle.
const AdminMoviesPage = lazy(() => import('./pages/AdminMoviesPage'))
const AdminMovieFormPage = lazy(() => import('./pages/AdminMovieFormPage'))
const AdminOperationsPage = lazy(() => import('./pages/AdminOperationsPage'))

const ROUTE_FALLBACK = <p className="notice" role="status">Loading page…</p>

// Route skeleton: future migration steps replace placeholders with their actual pages.
export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <Routes>
          <Route element={<Layout />}>
            <Route path="/" element={<CataloguePage />} />
            <Route path="/movies/:id" element={<MoviePage />} />
            <Route path="/people" element={<PeoplePage />} />
            <Route path="/people/:id" element={<PeoplePage />} />
            <Route path="/login" element={<AuthPage key="login" />} />
            <Route path="/register" element={<AuthPage key="register" register />} />
            <Route path="/for-you" element={<Guard><ForYouPage /></Guard>} />
            <Route path="/account" element={<Guard><AccountPage /></Guard>} />
            <Route path="/insights" element={(
              <Guard roles={ANALYST_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><InsightsPage /></Suspense>
              </Guard>
            )} />
            <Route path="/talent" element={(
              <Guard roles={ANALYST_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><TalentPage /></Suspense>
              </Guard>
            )} />
            <Route path="/admin" element={(
              <Guard roles={ADMIN_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><AdminMoviesPage /></Suspense>
              </Guard>
            )} />
            <Route path="/admin/movies/new" element={(
              <Guard roles={ADMIN_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><AdminMovieFormPage /></Suspense>
              </Guard>
            )} />
            <Route path="/admin/movies/:id" element={(
              <Guard roles={ADMIN_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><AdminMovieFormPage /></Suspense>
              </Guard>
            )} />
            <Route path="/admin/operations" element={(
              <Guard roles={ADMIN_ROLES}>
                <Suspense fallback={ROUTE_FALLBACK}><AdminOperationsPage /></Suspense>
              </Guard>
            )} />
            <Route path="*" element={<PendingPage title="Page not found" unavailable />} />
          </Route>
        </Routes>
      </AuthProvider>
    </BrowserRouter>
  )
}
