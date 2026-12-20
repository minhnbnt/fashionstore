/**
 * rewrite-shopee-style.mjs  (dữ liệu UNIQLO cào thật)
 *
 * Viết lại TÊN và MÔ TẢ theo phong cách tin đăng Shopee, chỉ dùng thông tin đã cào được:
 * loại đồ, giới tính, dòng sản phẩm, chất liệu, dáng, màu/size còn hàng, bảo quản, lưu ý của hãng.
 * Không đụng tới giá, tồn kho, chất liệu, xuất xứ, ảnh, SKU, slug, danh mục.
 *
 * Chạy (sau scrape.mjs):
 *   node rewrite-shopee-style.mjs [thư mục dữ liệu]
 *   npm run rewrite -- [thư mục dữ liệu]
 * Thư mục mặc định giống scrape.mjs: <repo>/data/marketplace-import
 *
 *  - Lần đầu sao lưu products.json -> products.raw.json (dữ liệu cào gốc), sau đó luôn đọc từ
 *    bản gốc nên chạy lại nhiều lần cho cùng kết quả.
 *  - Cào thêm vào cùng thư mục rồi chạy lại: sản phẩm mới (chưa có trong products.raw.json)
 *    được tự thêm vào bản gốc trước khi viết lại.
 */
import fs from 'fs'
import path from 'path'
import { fileURLToPath } from 'url'

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url))
const DIR = path.resolve(process.argv[2] ?? path.join(SCRIPT_DIR, '..', '..', 'data', 'marketplace-import'))
const OUT = path.join(DIR, 'products.json')
const RAW = path.join(DIR, 'products.raw.json')
if (!fs.existsSync(OUT)) {
  console.error(`Không thấy ${OUT}. Dùng: node rewrite-shopee-style.mjs <thư mục dữ liệu>`)
  process.exit(1)
}
if (!fs.existsSync(RAW)) fs.copyFileSync(OUT, RAW)
const raw = JSON.parse(fs.readFileSync(RAW, 'utf8'))
// sản phẩm cào thêm sau lần viết lại trước: scrape.mjs giữ nguyên sản phẩm cũ và chỉ thêm mã mới,
// nên mã nào chưa có trong bản gốc chính là dữ liệu cào gốc -> thêm vào bản gốc
{
  const known = new Set(raw.map((p) => `${p.source}-${p.sourceId}`))
  const added = JSON.parse(fs.readFileSync(OUT, 'utf8')).filter((p) => !known.has(`${p.source}-${p.sourceId}`))
  if (added.length) {
    raw.push(...added)
    fs.writeFileSync(RAW, JSON.stringify(raw, null, 2) + '\n', 'utf8')
    console.log(`Thêm ${added.length} sản phẩm mới cào vào products.raw.json`)
  }
}

const MAX_TITLE = 120
const clean = (s) => String(s || '').replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim()
const noDia = (s) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd').replace(/Đ/g, 'D')
const tc = (s) => s.replace(/(^|\s)(\p{Ll})/gu, (m, a, b) => a + b.toUpperCase())

// ---- tách mô tả gốc theo mục **TIÊU ĐỀ**
function sections(desc) {
  const out = {}
  let cur = null
  for (const line of desc.split('\n')) {
    const h = line.match(/^\*\*(.+?)\*\*$/)
    if (h) { cur = h[1]; out[cur] = []; continue }
    if (cur && /^- /.test(line)) out[cur].push(clean(line.slice(2)))
  }
  return out
}

// ---- chất liệu chính (lấy thành phần đầu tiên trong cấu tạo vải thật)
const FIBER = { 'Bông': 'Cotton', Cotton: 'Cotton', Polyeste: 'Polyester', Polyester: 'Polyester', Elastan: 'Spandex', Acrylic: 'Acrylic',
  Visco: 'Viscose', 'Len Casomia': 'Cashmere', Nylon: 'Nylon', Modal: 'Modal', Len: 'Len', Cupro: 'Cupro', Lanh: 'Linen', Lyocell: 'Lyocell' }
const FIBER_IN_NAME = { Cotton: /Cotton|Bông/i, Linen: /Linen|Lanh/i, Len: /Len|Wool/i, Cashmere: /Cashmere/i, Polyester: /Polyester/i, Nylon: /Nylon/i }
function mainFiber(material) {
  const s = material.replace(/^Sản phẩm được tạo nên[^;]*;\s*/, '')
  if (/Lông Vũ|Lông Tơ/.test(s)) return null // áo lông vũ: tên đã nói rõ
  const m = s.match(/(\d+)% ([^,;()\[\]/]+)/)
  if (!m) return null
  const fiber = FIBER[m[2].trim()]
  if (!fiber) return null
  return { pct: +m[1], fiber }
}

// ---- dáng (từ "Chi tiết thiết kế" của hãng)
const FIT = { 'Dáng suông': 'Form Suông', 'Dáng ôm sát': 'Form Ôm', 'Dáng ôm': 'Form Ôm', 'Dáng rộng thoải mái': 'Form Rộng',
  'Dáng thoải mái': 'Form Rộng Thoải Mái', 'Dáng thụng': 'Form Thụng' }

const TYPES = ['Quần Shorts Jeans', 'Áo Thun Giữ Nhiệt', 'Áo Thun', 'Áo Sơ Mi', 'Áo Polo', 'Áo Len', 'Áo Cardigan', 'Áo Nỉ', 'Áo Hoodie', 'Áo Khoác', 'Áo Parka',
  'Áo Gi-lê', 'Áo Gile', 'Áo Choàng', 'Áo Ba Lỗ', 'Áo Blouse', 'Áo Kiểu', 'Quần Jeans', 'Quần Shorts', 'Quần Jogger', 'Quần Leggings',
  'Quần Culottes', 'Quần Dài', 'Quần Easy', 'Quần Smart', 'Quần Nỉ', 'Quần Lửng', 'Quần Váy', 'Quần Bầu', 'Quần', 'Chân Váy', 'Đầm', 'Áo']
const GENDER_WORD = { Nam: 'Nam', 'Nữ': 'Nữ', Unisex: 'Nam Nữ' }

function splitName(name) {
  const m = name.match(/^(.*?)\s*((?:Áo|Quần|Chân Váy|Đầm)\b.*)$/u)
  const prefix = m ? m[1].trim() : ''
  const parts = (m ? m[2] : name).split('|').map(clean).filter(Boolean)
  return { prefix, body: parts[0], extras: parts.slice(1) }
}

function buildTitle(p, sec) {
  const name = clean(p.name).replace(/Dáng ôm/g, 'Dáng Ôm')
  const { prefix, body, extras } = splitName(name)
  let type = TYPES.find((t) => body === t || body.startsWith(t + ' ')) || body
  if (/^Quần (Smart|Easy)$/.test(type)) {
    // "Quần Smart Easy Pants", "Quần Easy Shorts", "Quần Smart Culottes": giữ nguyên cụm tên
    const m = body.slice(type.length).match(/^(\s+(?:Smart|Easy|Pants|Shorts|Culottes))+/)
    if (m) type += m[0]
  }
  let rest = body.slice(type.length).trim()
  const gender = /Bầu/.test(name) ? '' : GENDER_WORD[p.gender] || ''
  const line = prefix ? (/\bUT\b/.test(prefix) ? 'In Hình ' + prefix : prefix) : ''
  const fitLine = (sec['CHI TIẾT THIẾT KẾ'] || []).find((l) => /^(Dáng|Phom dáng):/.test(l))
  const fitVal = fitLine ? FIT[fitLine.split(':')[1].trim()] : null
  const fit = fitVal && !/Dáng|Form|Baggy|Barrel|Boxy|Relax|Ống/.test(name) ? fitVal : ''
  const mf = mainFiber(p.material)
  const mat = mf && !(FIBER_IN_NAME[mf.fiber] || /^$/).test(name) && !/HEATTECH|AIRism|DRY-EX/.test(prefix)
    ? (mf.pct === 100 ? `Chất ${mf.fiber} 100%` : mf.pct >= 50 ? `Chất ${mf.pct}% ${mf.fiber}` : '') : ''
  const pieces = (opt) => [type, gender, rest, opt.line ? line : '', ...extras, opt.mat ? mat : '', opt.fit ? fit : ''].filter(Boolean).join(' ')
  const tail = ' - UNIQLO'
  for (const opt of [{ line: 1, mat: 1, fit: 1 }, { line: 1, mat: 1 }, { line: 1 }, {}]) {
    const t = clean(pieces(opt)) + tail
    if (t.length <= MAX_TITLE) return t
  }
  return clean(pieces({})).slice(0, MAX_TITLE - tail.length) + tail
}

// ---- mô tả
const vnd = (n) => Number(n).toLocaleString('vi-VN') + 'đ'
function stockBlock(p) {
  const byColor = new Map()
  for (const v of p.variants) {
    if (!byColor.has(v.color)) byColor.set(v.color, { inS: [], outS: [] })
    ;(v.stockQuantity > 0 ? byColor.get(v.color).inS : byColor.get(v.color).outS).push(v.size)
  }
  const lines = []
  for (const [c, { inS, outS }] of byColor) {
    if (!inS.length) lines.push(`- ${c}: tạm hết hàng`)
    else lines.push(`- ${c}: ${inS.join(', ')}` + (outS.length ? ` _(hết ${outS.join(', ')})_` : ''))
  }
  return lines
}

function hashtags(p, title) {
  const type = TYPES.find((t) => title.startsWith(t)) || 'Thời Trang'
  const base = noDia(type).toLowerCase().replace(/[^a-z]/g, '')
  const g = { Nam: 'nam', 'Nữ': 'nu', Unisex: 'unisex' }[p.gender] || ''
  const tags = ['uniqlo', base, base + g]
  if (/HEATTECH/.test(p.name)) tags.push('heattech', 'aogiunhiet')
  if (/AIRism/.test(p.name)) tags.push('airism')
  if (/\bUT\b/.test(p.name)) tags.push('uniqlout', 'aothuninhinh')
  if (/Lông Vũ|Down/.test(p.name)) tags.push('aophaolongvu')
  if (/Chống Tia UV/.test(p.name)) tags.push('aochongnang')
  if (/Jeans|Denim/.test(p.name)) tags.push('denim')
  if (p.categorySlug === 'vay-dam') tags.push('vaydamnu')
  tags.push(p.gender === 'Nam' ? 'thoitrangnam' : p.gender === 'Nữ' ? 'thoitrangnu' : 'thoitrangunisex')
  return [...new Set(tags)].map((t) => '#' + t).join(' ')
}

function buildDescription(p, title, sec) {
  const out = []
  const push = (h, lines) => { if (lines.length) out.push(`**${h}**`, '', ...lines, '') }
  const { prefix } = splitName(clean(p.name))
  out.push(`**${title}**`, '')
  const rating = p.ratingStar && p.ratingCount ? [`- Đánh giá trên UNIQLO: ${p.ratingStar}/5 ⭐ (${p.ratingCount.toLocaleString('vi-VN')} lượt đánh giá)`] : []
  push('📌 THÔNG TIN SẢN PHẨM', [
    '- Thương hiệu: UNIQLO',
    `- Mã sản phẩm: ${p.sourceId}`,
    ...(prefix ? [`- Dòng sản phẩm: ${prefix}`] : []),
    `- Dành cho: ${p.gender === 'Unisex' ? 'Nam & Nữ (Unisex)' : p.gender}`,
    `- Chất liệu: ${p.material}`,
    `- Xuất xứ: ${p.origin}`,
    ...rating,
  ])
  // bỏ dòng bản quyền và các dòng tiêu đề ngắn (tên bộ sưu tập/nhân vật) lặp lại
  const features = [...new Set(sec['MÔ TẢ'] || [])].filter((l) => !/^©/.test(l) && (l.length > 40 || /[.!?…]$/.test(l)))
  const design = (sec['CHI TIẾT THIẾT KẾ'] || []).map((l) => l.replace(/^Desain pinggang:/, 'Thiết kế cạp:'))
  push('✨ ĐẶC ĐIỂM NỔI BẬT', [...features, ...design].map((l) => '- ✔️ ' + l))
  const sizes = [...new Set(p.variants.map((v) => v.size))]
  push('🎨 MÀU SẮC & SIZE CÒN HÀNG', [
    ...stockBlock(p),
    '',
    `- Size: ${sizes.join(', ')}`,
    ...(p.originalPrice > p.price ? [`- Giá đang giảm: ${vnd(p.price)} (giá gốc ${vnd(p.originalPrice)})`] : []),
  ])
  push('📏 HƯỚNG DẪN CHỌN SIZE', p.sizeChartUrl
    ? [`- Xem bảng số đo chi tiết của UNIQLO: ${p.sizeChartUrl}`, '- Shop chưa chắc size giúp bạn? Nhắn chiều cao, cân nặng để được tư vấn.']
    : ['- Nhắn shop chiều cao, cân nặng để được tư vấn size.'])
  const care = p.careInstructions.split(/;\s*/).map((s) => '- ' + clean(s))
  push('🧺 HƯỚNG DẪN BẢO QUẢN', care)
  push('⚠️ LƯU Ý', [...[...new Set(sec['LƯU Ý'] || [])].map((l) => '- ' + l.replace('hỗ trợ C4giảm', 'hỗ trợ giảm')),
    '- Màu sắc thực tế có thể chênh lệch nhẹ so với ảnh do ánh sáng và màn hình hiển thị.'])
  out.push(hashtags(p, title))
  return out.join('\n').replace(/\n{3,}/g, '\n\n').trim()
}

// ---- chạy
const result = raw.map((p) => {
  const sec = sections(p.description)
  return { p, sec, title: buildTitle(p, sec) }
})
// tên trùng: thêm mã sản phẩm để phân biệt
const seen = {}
for (const r of result) (seen[r.title] ||= []).push(r)
let dupFixed = 0
for (const group of Object.values(seen)) {
  if (group.length < 2) continue
  for (const r of group) {
    const code = ` Mã ${r.p.sourceId} - UNIQLO`
    let t = r.title.replace(/ - UNIQLO$/, '')
    while ((t + code).length > MAX_TITLE) t = t.replace(/\s+\S+$/, '')
    r.title = t + code
    dupFixed++
  }
}
const out = result.map(({ p, sec, title }) => ({ ...p, name: title, description: buildDescription(p, title, sec) }))
fs.writeFileSync(OUT, JSON.stringify(out, null, 2) + '\n', 'utf8')

const names = new Set(out.map((p) => p.name))
console.log(`Đã viết lại ${out.length} sản phẩm -> products.json (bản gốc: products.raw.json)`)
console.log(`Tên trùng đã thêm mã: ${dupFixed} · tên còn trùng: ${out.length - names.size} · tên dài nhất: ${Math.max(...out.map((p) => p.name.length))} ký tự · mô tả dài nhất: ${Math.max(...out.map((p) => p.description.length))} ký tự`)
