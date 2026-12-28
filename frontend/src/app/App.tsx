import { Navigate, Route, Routes, useParams } from 'react-router-dom'
import { Layout } from '../components/Layout'
import { RequireAuth } from '../components/RequireAuth'
import { CardsPage } from '../pages/CardsPage'
import { CompletePage } from '../pages/CompletePage'
import { GamesPage } from '../pages/GamesPage'
import { HomePage } from '../pages/HomePage'
import { LoginPage } from '../pages/LoginPage'
import { MyReservationsPage } from '../pages/MyReservationsPage'
import { NotificationsPage } from '../pages/NotificationsPage'
import { PaymentPage } from '../pages/PaymentPage'
import { ReservationDetailPage } from '../pages/ReservationDetailPage'
import { SeatsPage } from '../pages/SeatsPage'
import { SignupPage } from '../pages/SignupPage'

function GameSeatsRedirect() {
  const { gameId } = useParams()
  return <Navigate to={`/games/${gameId}/seats`} replace />
}

export function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route path="/" element={<HomePage />} />
        <Route path="/games" element={<GamesPage />} />
        <Route path="/games/:gameId" element={<GameSeatsRedirect />} />
        <Route path="/games/:gameId/seats" element={<SeatsPage />} />
        <Route path="/login" element={<LoginPage />} />
        <Route path="/signup" element={<SignupPage />} />
        <Route
          path="/cards"
          element={
            <RequireAuth>
              <CardsPage />
            </RequireAuth>
          }
        />
        <Route
          path="/reservations/:reservationId/payment"
          element={
            <RequireAuth>
              <PaymentPage />
            </RequireAuth>
          }
        />
        <Route
          path="/reservations/:reservationId/complete"
          element={
            <RequireAuth>
              <CompletePage />
            </RequireAuth>
          }
        />
        <Route
          path="/my/reservations"
          element={
            <RequireAuth>
              <MyReservationsPage />
            </RequireAuth>
          }
        />
        <Route
          path="/my/reservations/:reservationId"
          element={
            <RequireAuth>
              <ReservationDetailPage />
            </RequireAuth>
          }
        />
        <Route
          path="/notifications"
          element={
            <RequireAuth>
              <NotificationsPage />
            </RequireAuth>
          }
        />
      </Route>
    </Routes>
  )
}
