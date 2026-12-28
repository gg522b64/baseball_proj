import type { PublicSectionPrice } from '../types/api'
import { formatWon } from '../utils/format'

const DEFAULT_CODES = ['S01', 'S02', 'S03', 'S04', 'S05', 'S06', 'S07', 'S08', 'S09', 'S10']

type StadiumMapProps = {
  sections: PublicSectionPrice[]
  selectedCode?: string | null
  highlightCode?: string | null
  onSelect?: (section: PublicSectionPrice) => void
}

function SectionButton({
  code,
  section,
  selected,
  highlight,
  onSelect,
}: {
  code: string
  section?: PublicSectionPrice
  selected: boolean
  highlight: boolean
  onSelect?: (section: PublicSectionPrice) => void
}) {
  const enabled = Boolean(section)
  return (
    <button
      type="button"
      className={`stadium-section${selected ? ' selected' : ''}${highlight ? ' highlight' : ''}`}
      disabled={!enabled || !onSelect}
      onClick={() => section && onSelect?.(section)}
    >
      <strong>{code}</strong>
      <small>{section ? formatWon(section.price) : '판매 안 함'}</small>
    </button>
  )
}

export function StadiumMap({ sections, selectedCode, highlightCode, onSelect }: StadiumMapProps) {
  const byCode = new Map(sections.map((section) => [section.sectionCode, section]))
  const extraCodes = sections
    .map((section) => section.sectionCode)
    .filter((code) => !DEFAULT_CODES.includes(code))
  const codes = [...DEFAULT_CODES, ...extraCodes]

  function render(code: string) {
    return (
      <SectionButton
        key={code}
        code={code}
        section={byCode.get(code)}
        selected={selectedCode === code}
        highlight={highlightCode === code}
        onSelect={onSelect}
      />
    )
  }

  return (
    <div className="stadium-map" aria-label="야구장 구역 배치도">
      <div className="stadium-row outfield">{codes.slice(0, 3).map(render)}</div>
      <div className="stadium-row middle">
        {render(codes[9] ?? 'S10')}
        <div className="stadium-field">그라운드</div>
        {render(codes[3] ?? 'S04')}
      </div>
      <div className="stadium-row middle">
        {render(codes[8] ?? 'S09')}
        <div className="stadium-field">내야</div>
        {render(codes[4] ?? 'S05')}
      </div>
      <div className="stadium-row infield">{codes.slice(5, 8).map(render)}</div>
      {codes.length > 10 ? <div className="stadium-row infield">{codes.slice(10).map(render)}</div> : null}
    </div>
  )
}
