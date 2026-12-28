export type UserRole = 'USER' | 'ADMIN'

export type ReservationStatus =
  | 'HELD'
  | 'EXPIRED'
  | 'PAYMENT_FAILED'
  | 'CONFIRMED'
  | 'CANCELLED'

export type PaymentStatus = 'SUCCEEDED' | 'FAILED'
export type RefundStatus = 'REQUESTED' | 'COMPLETED'
export type CardBrand = 'VISA' | 'MASTERCARD'
export type GameSeatStatus = 'AVAILABLE' | 'HELD' | 'SOLD'

export interface ErrorResponse {
  timestamp: string
  code: string
  message: string
  path: string
}

export interface SignupRequest {
  email: string
  password: string
}

export interface SignupResponse {
  id: number
  email: string
  role: UserRole
  createdAt: string
}

export interface LoginRequest {
  email: string
  password: string
}

export interface TokenResponse {
  accessToken: string
  tokenType: string
  expiresIn: number
}

export interface MeResponse {
  id: number
  email: string
  role: UserRole
}

export interface PublicSectionPrice {
  sectionId: number
  sectionCode: string
  price: number
}

export interface PublicGame {
  id: number
  homeTeamId: number
  homeTeamName: string
  awayTeamId: number
  awayTeamName: string
  stadiumId: number
  stadiumName: string
  stadiumCity: string
  startsAt: string
  salesStartsAt: string
  sectionPrices: PublicSectionPrice[]
}

export interface GameSeat {
  seatId: number
  sectionCode: string
  rowLabel: string
  seatNumber: number
  onSale: boolean
  price: number | null
  gameSeatStatus: GameSeatStatus | null
  reservable: boolean
}

export interface HoldResponse {
  reservationId: number
  gameId: number
  seatId: number
  gameSeatId: number
  status: ReservationStatus
  priceSnapshot: number
  heldAt: string
  holdExpiresAt: string
}

export interface ReservationQuery {
  reservationId: number
  status: ReservationStatus
  gameId: number
  homeTeamId: number
  homeTeamName: string
  awayTeamId: number
  awayTeamName: string
  stadiumId: number
  stadiumName: string
  stadiumCity: string
  startsAt: string
  salesStartsAt: string
  seatId: number
  gameSeatId: number
  sectionCode: string
  sectionName: string
  rowLabel: string
  seatNumber: number
  gameSeatStatus: string
  priceSnapshot: number
  heldAt: string
  holdExpiresAt: string
  confirmedAt: string | null
  cancelledAt: string | null
  paymentId: number | null
  paymentStatus: PaymentStatus | null
  paymentFailureReason: string | null
  refundId: number | null
  refundStatus: RefundStatus | null
  refundRequestedAt: string | null
  refundCompletedAt: string | null
  cancellable: boolean
}

export interface RegisterCardRequest {
  alias: string
  cardNumber: string
  expiresOn: string
  brand: CardBrand
}

export interface CardResponse {
  id: number
  alias: string
  numberLast4: string
  expiresOn: string
  brand: CardBrand
  createdAt: string
}

export interface PaymentRequest {
  cardId: number
}

export interface PaymentResponse {
  paymentId: number
  reservationId: number
  cardId: number
  amount: number
  paymentStatus: PaymentStatus
  failureReason: string | null
  reservationStatus: ReservationStatus
  seatStatus: GameSeatStatus
  processedAt: string
}

export interface CancellationResponse {
  reservationId: number
  reservationStatus: ReservationStatus
  seatStatus: GameSeatStatus
  paymentId: number
  refundId: number
  refundStatus: RefundStatus
  cancelledAt: string
  refundRequestedAt: string
}

export interface NotificationItem {
  id: number
  eventId: string
  message: string
  createdAt: string
}

export interface NotificationPage {
  content: NotificationItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}
