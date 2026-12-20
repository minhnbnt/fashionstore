import { mkdir, writeFile, stat } from 'node:fs/promises'
import path from 'node:path'
import { normalizeShop, normalizeUrl, safeId, hashString, toUnaccentedSlug } from '../normalizer.mjs'
import { classifyApparelTitle } from '../classify.mjs'

/**
 * UNIQLO extractor – chế độ "dữ liệu thật" (API công khai uniqlo.com/vn):
 *  - Biến thể lấy từ l2s: đúng từng cặp màu–size đang bán, giá và tồn kho thật của từng biến thể.
 *  - Mỗi màu gắn đúng ảnh của màu đó (images.main[mã màu]).
 *  - Chất liệu (composition), hướng dẫn giặt, xuất xứ, mô tả, chi tiết thiết kế: lấy nguyên văn từ trang chi tiết.
 *  - Danh mục & giới tính lấy từ breadcrumbs / topCategories; bỏ đồ trẻ em, sơ sinh, phụ kiện, đồ lót, tất, đồ bộ.
 *  - Không lấy được chi tiết / tồn kho thì BỎ QUA sản phẩm, không tạo dữ liệu giả.
 */

// ---------------------------------------------------------------------------
// Queries (chỉ quần, áo, áo khoác, váy/đầm)
// ---------------------------------------------------------------------------

export const UNIQLO_QUERIES = [
  { query: 'ao thun', categorySlug: 'ao' },
  { query: 'ao so mi', categorySlug: 'ao' },
  { query: 'ao polo', categorySlug: 'ao' },
  { query: 'ao len', categorySlug: 'ao' },
  { query: 'ao ni', categorySlug: 'ao' },
  { query: 'ao hoodie', categorySlug: 'ao' },
  { query: 'ao kieu', categorySlug: 'ao' },
  { query: 'ao khoac', categorySlug: 'ao-khoac' },
  { query: 'ao parka', categorySlug: 'ao-khoac' },
  { query: 'cardigan', categorySlug: 'ao-khoac' },
  { query: 'blazer', categorySlug: 'ao-khoac' },
  { query: 'quan', categorySlug: 'quan' },
  { query: 'quan jeans', categorySlug: 'quan' },
  { query: 'quan short', categorySlug: 'quan' },
  { query: 'quan dai', categorySlug: 'quan' },
  { query: 'chan vay', categorySlug: 'vay-dam' },
  { query: 'vay', categorySlug: 'vay-dam' },
  { query: 'dam', categorySlug: 'vay-dam' },
  // lượt cuối: quét toàn bộ catalog để không sót mã nào từ khóa tìm kiếm không trả về
  { query: '', categorySlug: null },
]

// 50 gian hàng UNIQLO dùng để phân bổ sản phẩm (giữ như bản cũ)
export const UNIQLO_SHOPS = [
  { shopKey: 'UNIQLO-VN001', name: 'Uniqlo AIRism - Hà Nội', address: 'Quận Cầu Giấy, Hà Nội', rating: 4.8, ratingCount: 1340 },
  { shopKey: 'UNIQLO-VN002', name: 'Uniqlo AIRism - Hồ Chí Minh', address: 'Quận 1, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 980 },
  { shopKey: 'UNIQLO-VN003', name: 'Uniqlo AIRism - Thanh Xuân', address: 'Quận Thanh Xuân, Hà Nội', rating: 4.8, ratingCount: 760 },
  { shopKey: 'UNIQLO-VN004', name: 'Uniqlo AIRism - Phú Nhuận', address: 'Quận Phú Nhuận, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 820 },
  { shopKey: 'UNIQLO-VN005', name: 'Uniqlo AIRism - Đống Đa', address: 'Quận Đống Đa, Hà Nội', rating: 4.9, ratingCount: 1100 },
  { shopKey: 'UNIQLO-VN006', name: 'Uniqlo HEATTECH - Quận 3', address: 'Quận 3, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 670 },
  { shopKey: 'UNIQLO-VN007', name: 'Uniqlo HEATTECH - Hải Châu', address: 'Quận Hải Châu, Đà Nẵng', rating: 4.7, ratingCount: 530 },
  { shopKey: 'UNIQLO-VN008', name: 'Uniqlo HEATTECH - Bình Thạnh', address: 'Quận Bình Thạnh, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 890 },
  { shopKey: 'UNIQLO-VN009', name: 'Uniqlo HEATTECH - Hoàn Kiếm', address: 'Quận Hoàn Kiếm, Hà Nội', rating: 4.9, ratingCount: 1250 },
  { shopKey: 'UNIQLO-VN010', name: 'Uniqlo HEATTECH - Tân Bình', address: 'Quận Tân Bình, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 740 },
  { shopKey: 'UNIQLO-VN011', name: 'Uniqlo LifeWear - Cầu Giấy', address: 'Quận Cầu Giấy, Hà Nội', rating: 4.8, ratingCount: 920 },
  { shopKey: 'UNIQLO-VN012', name: 'Uniqlo LifeWear - Quận 1', address: 'Quận 1, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1480 },
  { shopKey: 'UNIQLO-VN013', name: 'Uniqlo LifeWear - Thanh Xuân', address: 'Quận Thanh Xuân, Hà Nội', rating: 4.7, ratingCount: 610 },
  { shopKey: 'UNIQLO-VN014', name: 'Uniqlo LifeWear - Phú Nhuận', address: 'Quận Phú Nhuận, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 770 },
  { shopKey: 'UNIQLO-VN015', name: 'Uniqlo LifeWear - Đống Đa', address: 'Quận Đống Đa, Hà Nội', rating: 4.7, ratingCount: 550 },
  { shopKey: 'UNIQLO-VN016', name: 'Uniqlo Linen - Quận 3', address: 'Quận 3, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 680 },
  { shopKey: 'UNIQLO-VN017', name: 'Uniqlo Linen - Hải Châu', address: 'Quận Hải Châu, Đà Nẵng', rating: 4.7, ratingCount: 490 },
  { shopKey: 'UNIQLO-VN018', name: 'Uniqlo Linen - Bình Thạnh', address: 'Quận Bình Thạnh, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1030 },
  { shopKey: 'UNIQLO-VN019', name: 'Uniqlo Linen - Hoàn Kiếm', address: 'Quận Hoàn Kiếm, Hà Nội', rating: 4.8, ratingCount: 860 },
  { shopKey: 'UNIQLO-VN020', name: 'Uniqlo Linen - Tân Bình', address: 'Quận Tân Bình, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 720 },
  { shopKey: 'UNIQLO-VN021', name: 'Uniqlo Denim - Cầu Giấy', address: 'Quận Cầu Giấy, Hà Nội', rating: 4.9, ratingCount: 1120 },
  { shopKey: 'UNIQLO-VN022', name: 'Uniqlo Denim - Quận 1', address: 'Quận 1, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 950 },
  { shopKey: 'UNIQLO-VN023', name: 'Uniqlo Denim - Thanh Xuân', address: 'Quận Thanh Xuân, Hà Nội', rating: 4.7, ratingCount: 630 },
  { shopKey: 'UNIQLO-VN024', name: 'Uniqlo Denim - Phú Nhuận', address: 'Quận Phú Nhuận, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 810 },
  { shopKey: 'UNIQLO-VN025', name: 'Uniqlo Denim - Đống Đa', address: 'Quận Đống Đa, Hà Nội', rating: 4.7, ratingCount: 570 },
  { shopKey: 'UNIQLO-VN026', name: 'Uniqlo Flannel - Quận 3', address: 'Quận 3, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 700 },
  { shopKey: 'UNIQLO-VN027', name: 'Uniqlo Flannel - Hải Châu', address: 'Quận Hải Châu, Đà Nẵng', rating: 4.7, ratingCount: 460 },
  { shopKey: 'UNIQLO-VN028', name: 'Uniqlo Flannel - Bình Thạnh', address: 'Quận Bình Thạnh, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1050 },
  { shopKey: 'UNIQLO-VN029', name: 'Uniqlo Flannel - Hoàn Kiếm', address: 'Quận Hoàn Kiếm, Hà Nội', rating: 4.8, ratingCount: 880 },
  { shopKey: 'UNIQLO-VN030', name: 'Uniqlo Flannel - Tân Bình', address: 'Quận Tân Bình, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 730 },
  { shopKey: 'UNIQLO-VN031', name: 'Uniqlo BLOCKTECH - Cầu Giấy', address: 'Quận Cầu Giấy, Hà Nội', rating: 4.8, ratingCount: 940 },
  { shopKey: 'UNIQLO-VN032', name: 'Uniqlo BLOCKTECH - Quận 1', address: 'Quận 1, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1300 },
  { shopKey: 'UNIQLO-VN033', name: 'Uniqlo BLOCKTECH - Thanh Xuân', address: 'Quận Thanh Xuân, Hà Nội', rating: 4.7, ratingCount: 590 },
  { shopKey: 'UNIQLO-VN034', name: 'Uniqlo BLOCKTECH - Phú Nhuận', address: 'Quận Phú Nhuận, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 790 },
  { shopKey: 'UNIQLO-VN035', name: 'Uniqlo BLOCKTECH - Đống Đa', address: 'Quận Đống Đa, Hà Nội', rating: 4.7, ratingCount: 540 },
  { shopKey: 'UNIQLO-VN036', name: 'Uniqlo Men Basic - Quận 3', address: 'Quận 3, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 710 },
  { shopKey: 'UNIQLO-VN037', name: 'Uniqlo Men Basic - Hải Châu', address: 'Quận Hải Châu, Đà Nẵng', rating: 4.7, ratingCount: 480 },
  { shopKey: 'UNIQLO-VN038', name: 'Uniqlo Men Basic - Bình Thạnh', address: 'Quận Bình Thạnh, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1070 },
  { shopKey: 'UNIQLO-VN039', name: 'Uniqlo Men Basic - Hoàn Kiếm', address: 'Quận Hoàn Kiếm, Hà Nội', rating: 4.8, ratingCount: 870 },
  { shopKey: 'UNIQLO-VN040', name: 'Uniqlo Men Basic - Tân Bình', address: 'Quận Tân Bình, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 750 },
  { shopKey: 'UNIQLO-VN041', name: 'Uniqlo Women Basic - Cầu Giấy', address: 'Quận Cầu Giấy, Hà Nội', rating: 4.9, ratingCount: 1180 },
  { shopKey: 'UNIQLO-VN042', name: 'Uniqlo Women Basic - Quận 1', address: 'Quận 1, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 1010 },
  { shopKey: 'UNIQLO-VN043', name: 'Uniqlo Women Basic - Thanh Xuân', address: 'Quận Thanh Xuân, Hà Nội', rating: 4.7, ratingCount: 640 },
  { shopKey: 'UNIQLO-VN044', name: 'Uniqlo Women Basic - Phú Nhuận', address: 'Quận Phú Nhuận, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 830 },
  { shopKey: 'UNIQLO-VN045', name: 'Uniqlo Women Basic - Đống Đa', address: 'Quận Đống Đa, Hà Nội', rating: 4.7, ratingCount: 560 },
  { shopKey: 'UNIQLO-VN046', name: 'Uniqlo Accessories - Quận 3', address: 'Quận 3, TP. Hồ Chí Minh', rating: 4.8, ratingCount: 690 },
  { shopKey: 'UNIQLO-VN047', name: 'Uniqlo Accessories - Hải Châu', address: 'Quận Hải Châu, Đà Nẵng', rating: 4.7, ratingCount: 470 },
  { shopKey: 'UNIQLO-VN048', name: 'Uniqlo Accessories - Bình Thạnh', address: 'Quận Bình Thạnh, TP. Hồ Chí Minh', rating: 4.9, ratingCount: 1090 },
  { shopKey: 'UNIQLO-VN049', name: 'Uniqlo Accessories - Hoàn Kiếm', address: 'Quận Hoàn Kiếm, Hà Nội', rating: 4.8, ratingCount: 850 },
  { shopKey: 'UNIQLO-VN050', name: 'Uniqlo Accessories - Tân Bình', address: 'Quận Tân Bình, TP. Hồ Chí Minh', rating: 4.7, ratingCount: 760 },
]

// ---------------------------------------------------------------------------
// Fetch helpers
// ---------------------------------------------------------------------------

const API = 'https://www.uniqlo.com/vn/api/commerce/v5/vi'
const UNIQLO_HEADERS = {
  'x-fr-clientid': 'uq.vn.web-spa',
  accept: 'application/json',
  'user-agent': 'Mozilla/5.0 (compatible; FashionStoreCatalogImporter/1.0)',
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

async function fetchUniqloJson(url, retries = 2) {
  for (let attempt = 0; attempt <= retries; attempt++) {
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 25_000)
    try {
      const response = await fetch(url, { headers: UNIQLO_HEADERS, signal: controller.signal })
      if (response.ok) {
        return await response.json()
      }
    } catch {
      // thử lại
    } finally {
      clearTimeout(timer)
    }
    await sleep(1000 * (attempt + 1))
  }
  return null
}

async function fileExistsWithContent(filePath) {
  try {
    const s = await stat(filePath)
    return s.size > 0
  } catch {
    return false
  }
}

function extensionFromContentType(contentType) {
  const lower = String(contentType ?? '').toLowerCase()
  if (lower.includes('webp')) return '.webp'
  if (lower.includes('png')) return '.png'
  if (lower.includes('avif')) return '.avif'
  return '.jpg'
}

// ---------------------------------------------------------------------------
// Tên màu tiếng Việt (giữ mã màu UNIQLO trong colorCode / colorNameEn)
// ---------------------------------------------------------------------------

const COLOR_WORDS = {
  'OFF WHITE': 'Trắng Ngà', WHITE: 'Trắng', BLACK: 'Đen', GRAY: 'Xám', GREY: 'Xám', CHARCOAL: 'Xám Than',
  NAVY: 'Xanh Navy', BLUE: 'Xanh Dương', GREEN: 'Xanh Lá', OLIVE: 'Xanh Ô Liu', KHAKI: 'Kaki',
  BEIGE: 'Be', NATURAL: 'Màu Tự Nhiên', CREAM: 'Kem', BROWN: 'Nâu', CAMEL: 'Nâu Lạc Đà', MOCHA: 'Nâu Mocha',
  PINK: 'Hồng', RED: 'Đỏ', WINE: 'Đỏ Rượu Vang', BURGUNDY: 'Đỏ Burgundy', ORANGE: 'Cam', YELLOW: 'Vàng',
  PURPLE: 'Tím', LAVENDER: 'Tím Oải Hương', MUSTARD: 'Vàng Mù Tạt', SILVER: 'Bạc', GOLD: 'Vàng Ánh Kim',
}
const COLOR_MODS = { DARK: 'Đậm', LIGHT: 'Nhạt', PALE: 'Nhạt', DEEP: 'Đậm' }

export function uniqloColorNameVi(rawName) {
  const name = String(rawName ?? '').trim().toUpperCase()
  if (!name) return null
  if (COLOR_WORDS[name]) return COLOR_WORDS[name]
  const words = name.split(/\s+/)
  const mod = COLOR_MODS[words[0]]
  const rest = words.slice(mod ? 1 : 0).join(' ')
  if (COLOR_WORDS[rest]) {
    return mod ? `${COLOR_WORDS[rest]} ${mod}` : COLOR_WORDS[rest]
  }
  // không dịch được trọn vẹn -> giữ tên gốc (vd "MULTI COLOR", họa tiết UT…)
  return rawName.trim().toLowerCase().replace(/(^|\s)\p{L}/gu, (m) => m.toUpperCase())
}

const COUNTRY_VI = {
  VN: 'Việt Nam', CN: 'Trung Quốc', KH: 'Campuchia', BD: 'Bangladesh', ID: 'Indonesia', IN: 'Ấn Độ', MM: 'Myanmar',
  TH: 'Thái Lan', LK: 'Sri Lanka', TR: 'Thổ Nhĩ Kỳ', PH: 'Philippines', JP: 'Nhật Bản', IT: 'Ý', MY: 'Malaysia',
  PK: 'Pakistan', LA: 'Lào', KR: 'Hàn Quốc', TW: 'Đài Loan', PT: 'Bồ Đào Nha', EG: 'Ai Cập',
}

function htmlToText(raw) {
  return String(raw ?? '')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/(p|div|li)>/gi, '\n')
    .replace(/<li[^>]*>/gi, '- ')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/[ \t]+/g, ' ')
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
    .join('\n')
}

const asList = (text) =>
  text
    .split('\n')
    .map((l) => '- ' + l.replace(/^[-•]\s*/, ''))
    .join('\n')

function genderOf(detail, item) {
  const top = Array.isArray(detail?.topCategories) ? detail.topCategories : []
  const crumb = detail?.breadcrumbs?.gender?.name ?? ''
  const cat = String(item?.genderCategory ?? '').toUpperCase()
  if (/kids|baby/i.test(crumb) || top.some((t) => /kids|baby/i.test(t)) || /KIDS|BABY/.test(cat)) {
    if (!top.some((t) => /^(men|women)$/i.test(t))) return 'KIDS'
  }
  const men = top.includes('men') || crumb === 'men' || cat === 'MEN'
  const women = top.includes('women') || crumb === 'women' || cat === 'WOMEN'
  if ((men && women) || cat === 'UNISEX') return 'Unisex'
  if (men) return 'Nam'
  if (women) return 'Nữ'
  return null
}

function buildShopFromPoolEntry(entry) {
  const sourceShopId = String(entry.shopKey ?? 'VN001').replace(/^UNIQLO-/i, '')
  return normalizeShop({
    source: 'UNIQLO',
    sourceShopId,
    name: entry.name ?? 'UNIQLO Vietnam',
    logoUrl: null,
    isOfficial: true,
    address: entry.address ?? null,
    rating: entry.rating ?? null,
    ratingCount: entry.ratingCount ?? null,
  })
}

// ---------------------------------------------------------------------------
// Dựng 1 sản phẩm từ dữ liệu thật: item (danh sách) + detail + l2s (tồn kho/giá)
// ---------------------------------------------------------------------------

export function buildUniqloProduct(item, detail, l2data, shopPool) {
  const d = detail ?? {}
  const name = String(d.name ?? item.name ?? '').replace(/\s+/g, ' ').trim()
  const gender = genderOf(d, item)
  const categorySlug = classifyApparelTitle(name)
  if (!name || !categorySlug || gender === 'KIDS') {
    return null
  }

  const colors = Array.isArray(d.colors) && d.colors.length ? d.colors : item.colors ?? []
  const sizes = Array.isArray(d.sizes) && d.sizes.length ? d.sizes : item.sizes ?? []
  const plds = Array.isArray(d.plds) ? d.plds : item.plds ?? []
  const images = d.images ?? item.images ?? {}
  const colorByCode = new Map(colors.map((c) => [c.displayCode, c]))
  const sizeByCode = new Map(sizes.map((s) => [s.displayCode, s]))
  const pldByCode = new Map(plds.map((p) => [p.displayCode, p]))

  // tên màu hiển thị (tránh trùng trong cùng sản phẩm)
  const colorLabel = new Map()
  const used = new Set()
  for (const c of colors) {
    let label = uniqloColorNameVi(c.name) ?? c.displayCode
    if (used.has(label)) label = `${label} ${c.displayCode}`
    used.add(label)
    colorLabel.set(c.displayCode, label)
  }

  const l2s = Array.isArray(l2data?.l2s) ? l2data.l2s : []
  const stocks = l2data?.stocks ?? {}
  const prices = l2data?.prices ?? {}
  const sourceId = safeId(item.l1Id)
  const variants = []
  const seen = new Set()
  for (const l2 of l2s) {
    if (l2.sales === false) continue
    const cCode = l2.color?.displayCode
    const sCode = l2.size?.displayCode
    const pCode = l2.pld?.displayCode
    const color = colorLabel.get(cCode)
    const sizeName = sizeByCode.get(sCode)?.name
    if (!color || !sizeName) continue
    const pld = pldByCode.get(pCode)
    const size = pld && pld.display?.showFlag && pld.name && pld.name !== '-' ? `${sizeName} - ${pld.name}` : sizeName
    const key = `${color}__${size}`
    if (seen.has(key)) continue
    seen.add(key)
    const pr = prices[l2.l2Id] ?? item.prices ?? {}
    const base = Number(pr.base?.value ?? 0)
    const promo = Number(pr.promo?.value ?? 0)
    const price = promo > 0 && promo < base ? promo : base
    if (!(price > 0)) continue
    variants.push({
      sku: `UNIQLO-${sourceId}-${cCode}-${safeId(sCode)}${pCode && pCode !== '000' ? '-' + safeId(pCode) : ''}`,
      color,
      size,
      price,
      compareAtPrice: promo > 0 && promo < base ? base : null,
      stockQuantity: Math.max(0, Number(stocks[l2.l2Id]?.quantity ?? 0)),
      defaultVariant: false,
      imageUrl: normalizeUrl(images.main?.[cCode]?.image ?? null),
      imageFile: null,
      colorCode: cCode,
      colorNameEn: colorByCode.get(cCode)?.name ?? null,
    })
  }
  if (variants.length === 0) {
    return null
  }
  // sắp xếp theo thứ tự màu rồi size như trên website
  const cOrder = new Map(colors.map((c, i) => [c.displayCode, i]))
  const sOrder = new Map(sizes.map((s, i) => [s.name, i]))
  variants.sort((a, b) => (cOrder.get(a.colorCode) - cOrder.get(b.colorCode)) || ((sOrder.get(a.size.split(' - ')[0]) ?? 99) - (sOrder.get(b.size.split(' - ')[0]) ?? 99)))
  const repCode = d.representative?.color?.displayCode ?? item.representativeColorDisplayCode
  const defaultIdx = [
    variants.findIndex((v) => v.colorCode === repCode && v.stockQuantity > 0),
    variants.findIndex((v) => v.stockQuantity > 0),
    0,
  ].find((i) => i >= 0)
  variants[defaultIdx].defaultVariant = true

  // ảnh gallery: ảnh màu đại diện, ảnh các màu khác, rồi ảnh phụ
  const gallery = []
  const push = (u) => {
    const n = normalizeUrl(u)
    if (n && !gallery.includes(n)) gallery.push(n)
  }
  push(images.main?.[repCode]?.image)
  for (const v of variants) push(v.imageUrl)
  for (const s of Array.isArray(images.sub) ? images.sub : []) push(s?.image)

  // ảnh trải phẳng (không người mẫu) cho tính năng thử đồ
  const flatLayUrls = (Array.isArray(images.sub) ? images.sub : [])
    .filter((s) => s?.image && (!s.model || s.model.length === 0) && /_sub1[47]_/.test(s.image))
    .map((s) => normalizeUrl(s.image))
    .filter(Boolean)

  const material = htmlToText(d.composition).replace(/\n/g, '; ') || null
  const care = htmlToText(d.washingInformation).replace(/\n/g, '; ') || null
  const origin =
    (Array.isArray(d.countriesOfOrigin) ? d.countriesOfOrigin : [])
      .map((c) => COUNTRY_VI[c.code] ?? c.code)
      .filter(Boolean)
      .join(', ') || null
  const sizeInfo = htmlToText(d.sizeInformation)
  const desc = []
  const longDesc = htmlToText(d.longDescription || d.shortDescription)
  const design = htmlToText(d.designDetail)
  const extra = htmlToText(d.freeInformation)
  const crumbs = d.breadcrumbs ?? {}
  const catPath = [crumbs.gender?.locale, crumbs.class?.locale, crumbs.category?.locale].filter(Boolean)
  desc.push('**THÔNG TIN SẢN PHẨM**', '')
  desc.push(`- Mã sản phẩm: ${item.l1Id}`)
  if (gender) desc.push(`- Giới tính: ${gender}`)
  if (catPath.length) desc.push(`- Danh mục: ${catPath.join(' > ')}`)
  if (material) desc.push(`- Chất liệu: ${material}`)
  if (origin) desc.push(`- Xuất xứ: ${origin}`)
  desc.push(`- Màu sắc: ${[...new Set(variants.map((v) => v.color))].join(', ')}`)
  desc.push(`- Kích cỡ: ${[...new Set(variants.map((v) => v.size))].join(', ')}`)
  if (longDesc) desc.push('', '**MÔ TẢ**', '', asList(longDesc))
  if (design) desc.push('', '**CHI TIẾT THIẾT KẾ**', '', asList(design))
  if (sizeInfo) desc.push('', '**THÔNG TIN KÍCH CỠ**', '', asList(sizeInfo))
  if (care) desc.push('', '**HƯỚNG DẪN BẢO QUẢN**', '', `- ${care}`)
  if (extra) desc.push('', '**LƯU Ý**', '', asList(extra))

  const minVariant = variants.reduce((m, v) => (v.price < m.price ? v : m), variants[0])
  const shopEntry = shopPool[hashString(item.l1Id) % shopPool.length]
  const shop = buildShopFromPoolEntry(shopEntry)

  const product = {
    source: 'UNIQLO',
    sourceId,
    shopKey: shop.shopKey,
    name,
    slug: `${toUnaccentedSlug(name).slice(0, 140)}-${sourceId}`.replace(/-+/g, '-'),
    categorySlug,
    price: minVariant.price,
    originalPrice: minVariant.compareAtPrice ?? minVariant.price,
    description: desc.join('\n').slice(0, 20000),
    material,
    origin,
    careInstructions: care,
    sizeGuide: sizeInfo ? sizeInfo.replace(/\n/g, ' | ') : null,
    sizeChartUrl: normalizeUrl(d.sizeChartUrl ?? null),
    weightGrams: null,
    lengthCm: null,
    widthCm: null,
    heightCm: null,
    tryOnEnabled: true,
    gender,
    uniqloCategory: catPath.join(' > ') || null,
    ratingStar: Number(d.rating?.average ?? item.rating?.average ?? 0) || null,
    ratingCount: Number(d.rating?.count ?? item.rating?.count ?? 0) || null,
    imageUrls: gallery.slice(0, 9),
    imageFile: null,
    imageFiles: [],
    garmentImageFiles: [],
    garmentImageUrls: flatLayUrls,
    variants,
    sourceUrl: `https://www.uniqlo.com/vn/vi/products/${item.l1Id}.html`,
    scrapedAt: new Date().toISOString(),
  }
  return { shop, product }
}

// ---------------------------------------------------------------------------
// Ảnh trải phẳng cho thử đồ
// ---------------------------------------------------------------------------

async function downloadGarmentImages(product, urls, outputDir, downloadFn) {
  if (!product.tryOnEnabled || !Array.isArray(urls) || urls.length === 0) {
    return []
  }
  const folderDir = path.join(outputDir, 'images', 'uniqlo')
  await mkdir(folderDir, { recursive: true })
  const baseId = safeId(product.sourceId)
  const localPaths = []
  for (let i = 0; i < urls.length; i++) {
    const url = urls[i]
    if (!url || !url.startsWith('http')) continue
    let cached = null
    for (const ext of ['.jpg', '.webp', '.png']) {
      const rel = `images/uniqlo/${baseId}-garment-${i + 1}${ext}`
      if (await fileExistsWithContent(path.join(outputDir, rel))) {
        cached = rel
        break
      }
    }
    if (cached) {
      localPaths.push(cached)
      continue
    }
    if (!downloadFn) continue
    try {
      const downloaded = await downloadFn(url)
      if (downloaded && downloaded.body && downloaded.body.length > 40) {
        const rel = `images/uniqlo/${baseId}-garment-${i + 1}${extensionFromContentType(downloaded.contentType)}`
        await writeFile(path.join(outputDir, rel), downloaded.body)
        localPaths.push(rel)
      }
    } catch {
      // ảnh trải phẳng là tùy chọn
    }
  }
  return localPaths
}

// ---------------------------------------------------------------------------
// Main
// ---------------------------------------------------------------------------

export async function scrapeUniqlo(options, storage, quotaTracker) {
  const { downloadFn } = options
  const outputDir = storage.outputDir
  const seenProductIds = new Set()
  const stats = { saved: 0, skippedType: 0, skippedData: 0 }

  for (const queryDef of UNIQLO_QUERIES) {
    if (quotaTracker.isComplete()) break
    let offset = 0
    while (!quotaTracker.isComplete()) {
      const data = await fetchUniqloJson(`${API}/products?limit=36&offset=${offset}` + (queryDef.query ? `&q=${encodeURIComponent(queryDef.query)}` : ''))
      const items = data?.result?.items
      if (!Array.isArray(items) || items.length === 0) break

      for (const item of items) {
        if (quotaTracker.isComplete()) break
        if (!item?.l1Id || !item.productId) continue
        if (seenProductIds.has(item.productId)) continue
        seenProductIds.add(item.productId)
        if (storage.hasCompleteProduct('UNIQLO', safeId(item.l1Id))) continue
        if (!classifyApparelTitle(item.name) || /KIDS|BABY/i.test(String(item.genderCategory ?? ''))) {
          stats.skippedType++
          continue
        }

        const pg = item.priceGroup ?? '00'
        const [detailRes, l2Res] = await Promise.all([
          fetchUniqloJson(`${API}/products/${item.productId}/price-groups/${pg}/details?includeModelSize=false&httpFailure=true`),
          fetchUniqloJson(`${API}/products/${item.productId}/price-groups/${pg}/l2s?withPrices=true&withStocks=true&httpFailure=true`),
        ])
        if (!detailRes?.result || !l2Res?.result) {
          stats.skippedData++
          console.warn(`[uniqlo] bỏ qua (không lấy được chi tiết/tồn kho): ${item.name} (${item.l1Id})`)
          continue
        }
        const built = buildUniqloProduct(item, detailRes.result, l2Res.result, UNIQLO_SHOPS)
        if (!built) {
          stats.skippedType++
          continue
        }
        const { shop, product } = built
        if (!quotaTracker.canAcceptCandidate({ source: 'UNIQLO', sourceId: product.sourceId, shopKey: shop.shopKey }, true)) {
          continue
        }

        await storage.ensureShopImages(shop, downloadFn)
        await storage.saveShop(shop, false)
        const flatLayUrls = product.garmentImageUrls ?? []
        await storage.ensureProductImages(product, downloadFn)
        await storage.ensureVariantImages(product, downloadFn)
        const garments = await downloadGarmentImages(product, flatLayUrls, outputDir, downloadFn)
        product.garmentImageFiles = garments.length > 0 ? garments : [product.imageFiles[0]]
        await storage.saveProduct(product, false)
        quotaTracker.recordProduct(product, shop)
        stats.saved++
        console.log(`[uniqlo] [${quotaTracker.getProductCount()}/${quotaTracker.limit}] (${product.categorySlug}, ${product.gender ?? '?'}) ${product.name} – ${product.variants.length} phân loại`)
        await sleep(250)
      }

      await storage.flushShops()
      await storage.flushProducts()
      if (items.length < 36) break
      offset += 36
    }
  }
  console.log(`[uniqlo] xong: lưu ${stats.saved}, bỏ qua (không phải quần/áo/váy người lớn) ${stats.skippedType}, bỏ qua (thiếu dữ liệu) ${stats.skippedData}`)
}
