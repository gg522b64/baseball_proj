import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { GamesPage } from './GamesPage'

describe('GamesPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('shows empty state when API returns no games', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        headers: new Headers({ 'content-type': 'application/json' }),
        json: async () => [],
      }),
    )

    render(
      <MemoryRouter>
        <GamesPage />
      </MemoryRouter>,
    )

    expect(await screen.findByText('등록된 경기가 없습니다')).toBeInTheDocument()
  })
})
