import type { PublicGame } from '../types/api'

export function matchesGameQuery(game: PublicGame, query: string): boolean {
  const needle = query.trim().toLowerCase()
  if (!needle) {
    return true
  }
  return [game.homeTeamName, game.awayTeamName, game.stadiumName, game.stadiumCity]
    .join(' ')
    .toLowerCase()
    .includes(needle)
}
