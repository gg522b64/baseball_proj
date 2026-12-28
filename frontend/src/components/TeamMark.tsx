import { teamInitials } from '../utils/format'

export function TeamMark({ name, tone }: { name: string; tone: 'home' | 'away' }) {
  return (
    <div className={`team-mark ${tone}`} aria-hidden="true">
      {teamInitials(name)}
    </div>
  )
}
