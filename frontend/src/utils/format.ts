export function formatWon(amount: number | null | undefined): string {
  if (amount == null) {
    return '-'
  }
  return `${amount.toLocaleString('ko-KR')}원`
}

export function teamInitials(name: string): string {
  const trimmed = name.trim()
  if (!trimmed) {
    return '?'
  }
  return trimmed.slice(0, 2)
}
