import { clearAccessToken, readAccessToken } from '../auth/storage'
import type { ErrorResponse } from '../types/api'
import { messageForCode } from '../utils/messages'

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly path: string
  readonly network: boolean

  constructor(status: number, code: string, message: string, path: string, network = false) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.path = path
    this.network = network
  }
}

type UnauthorizedHandler = () => void

let unauthorizedHandler: UnauthorizedHandler | null = null

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler
}

interface RequestOptions {
  method?: string
  body?: unknown
  auth?: boolean
  headers?: Record<string, string>
}

async function parseError(response: Response): Promise<ApiError> {
  let payload: Partial<ErrorResponse> = {}
  try {
    payload = (await response.json()) as Partial<ErrorResponse>
  } catch {
    payload = {}
  }
  const code = payload.code ?? (response.status === 401 ? 'UNAUTHORIZED' : 'INTERNAL_ERROR')
  const message = messageForCode(code, payload.message)
  return new ApiError(response.status, code, message, payload.path ?? response.url)
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...options.headers,
  }
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }
  if (options.auth !== false) {
    const token = readAccessToken()
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
  }

  let response: Response
  try {
    response = await fetch(path, {
      method: options.method ?? 'GET',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    })
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', '서버에 연결하지 못했습니다. 네트워크와 백엔드 실행 상태를 확인해 주세요.', path, true)
  }

  if (response.status === 204) {
    return undefined as T
  }

  if (!response.ok) {
    const error = await parseError(response)
    if (response.status === 401 && options.auth !== false && error.code !== 'INVALID_CREDENTIALS') {
      clearAccessToken()
      unauthorizedHandler?.()
    }
    throw error
  }

  if (response.status === 201 || response.headers.get('content-type')?.includes('application/json')) {
    return (await response.json()) as T
  }

  const text = await response.text()
  return (text ? JSON.parse(text) : undefined) as T
}
