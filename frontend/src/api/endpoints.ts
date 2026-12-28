import { apiRequest } from './client'
import type {
  CancellationResponse,
  CardResponse,
  GameSeat,
  HoldResponse,
  LoginRequest,
  MeResponse,
  NotificationPage,
  PaymentRequest,
  PaymentResponse,
  PublicGame,
  RegisterCardRequest,
  ReservationQuery,
  SignupRequest,
  SignupResponse,
  TokenResponse,
} from '../types/api'

export function signup(body: SignupRequest) {
  return apiRequest<SignupResponse>('/api/v1/auth/signup', { method: 'POST', body, auth: false })
}

export function login(body: LoginRequest) {
  return apiRequest<TokenResponse>('/api/v1/auth/login', { method: 'POST', body, auth: false })
}

export function fetchMe() {
  return apiRequest<MeResponse>('/api/v1/auth/me')
}

export function fetchGames() {
  return apiRequest<PublicGame[]>('/api/v1/games', { auth: false })
}

export function fetchGame(gameId: number) {
  return apiRequest<PublicGame>(`/api/v1/games/${gameId}`, { auth: false })
}

export function fetchSeats(gameId: number, sectionId: number) {
  return apiRequest<GameSeat[]>(`/api/v1/games/${gameId}/seats?sectionId=${sectionId}`, { auth: false })
}

export function holdSeat(gameId: number, seatId: number) {
  return apiRequest<HoldResponse>(`/api/v1/games/${gameId}/seats/${seatId}/holds`, { method: 'POST' })
}

export function fetchReservations() {
  return apiRequest<ReservationQuery[]>('/api/v1/reservations')
}

export function fetchReservation(reservationId: number) {
  return apiRequest<ReservationQuery>(`/api/v1/reservations/${reservationId}`)
}

export function fetchCards() {
  return apiRequest<CardResponse[]>('/api/v1/cards')
}

export function registerCard(body: RegisterCardRequest) {
  return apiRequest<CardResponse>('/api/v1/cards', { method: 'POST', body })
}

export function payReservation(reservationId: number, body: PaymentRequest, idempotencyKey: string) {
  return apiRequest<PaymentResponse>(`/api/v1/reservations/${reservationId}/payments`, {
    method: 'POST',
    body,
    headers: { 'Idempotency-Key': idempotencyKey },
  })
}

export function cancelReservation(reservationId: number, idempotencyKey: string) {
  return apiRequest<CancellationResponse>(`/api/v1/reservations/${reservationId}/cancellations`, {
    method: 'POST',
    headers: { 'Idempotency-Key': idempotencyKey },
  })
}

export function fetchNotifications(page: number, size = 10) {
  return apiRequest<NotificationPage>(`/api/v1/notifications?page=${page}&size=${size}`)
}
