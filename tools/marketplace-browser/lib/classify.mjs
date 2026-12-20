/**
 * Phân loại sản phẩm thời trang từ TIÊU ĐỀ thật.
 * Chỉ nhận: 'ao' | 'ao-khoac' | 'quan' | 'vay-dam'. Trả về null cho phụ kiện, đồ lót, tất, đồ bộ/set, đồ ngủ…
 */
// Loại ở BẤT KỲ đâu trong tên: đồ lót, đồ bơi, đồ bộ/set, đồ ngủ, đồ liền thân, quần tất
export const SKIP_TITLE_RE =
  /quần lót|quần chíp|quần sịp|boxer|trunks|áo lót|áo ngực|\bbra\b|bralette|đồ lót|nội y|bikini|đồ bơi|áo bơi|bộ đồ|đồ bộ|\bset\b|\bsét\b|bộ quần|bộ áo|bộ vest|bộ mặc nhà|combo|pijama|pyjama|đồ ngủ|váy ngủ|jumpsuit|đồ liền|yếm bầu|bodysuit|tất quần|quần tất/i

// Phụ kiện: chỉ xét phần tên đứng TRƯỚC chữ áo/quần/váy/đầm
// (để giữ "Áo Parka Bỏ Túi", "Quần Túi Hộp", "Áo Có Mũ", "Áo Thun Giữ Nhiệt Cổ Cao")
export const SKIP_HEAD_RE =
  /túi|ví\b|balo|ba lô|mũ|nón|thắt lưng|dây nịt|khăn|kính|\bvớ\b|\btất\b|giày|dép|găng tay|(^|\s)ô(\s|$)|giữ nhiệt cổ/i
const GARMENT_RE = /(^|\s)(áo|quần|chân váy|váy|đầm)(\s|$)/

const RULES = [
  ['ao-khoac', /áo khoác|khoác|blazer|bomber|cardigan|jacket|măng tô|áo phao|áo parka|parka|áo gile|áo gi lê|áo gi-lê|gi-lê|áo vest|áo dạ|blouson|áo choàng/],
  ['quan', /quần/],
  ['vay-dam', /chân váy|váy|đầm/],
  ['ao', /áo|t-shirt|tshirt|polo|croptop|hoodie|sweater|baby tee/],
]

export function classifyApparelTitle(title) {
  const t = String(title ?? '').toLowerCase()
  if (!t.trim() || SKIP_TITLE_RE.test(t)) {
    return null
  }
  const g = t.match(GARMENT_RE)
  const head = g ? t.slice(0, g.index) : t
  if (SKIP_HEAD_RE.test(head)) {
    return null
  }
  const hits = RULES.map(([slug, re]) => {
    const m = t.match(re)
    return m ? { slug, at: m.index } : null
  })
    .filter(Boolean)
    .sort((a, b) => a.at - b.at)
  if (hits.length === 0) {
    return null
  }
  if (/quần váy/.test(t) && hits[0].slug === 'quan') {
    return 'quan'
  }
  const first = hits[0]
  if (first.slug === 'ao') {
    const khoac = hits.find((h) => h.slug === 'ao-khoac')
    if (khoac && khoac.at - first.at <= 6) {
      return 'ao-khoac'
    }
  }
  return first.slug
}
