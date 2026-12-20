import { mkdir, writeFile } from 'node:fs/promises'
import path from 'node:path'
import {
  normalizeShop,
  normalizeUrl,
  safeId,
  toUnaccentedSlug,
  extractSizeAndHintFromText,
} from '../normalizer.mjs'
import { classifyApparelTitle } from '../classify.mjs'

/**
 * Shopee extractor – chế độ "dữ liệu thật":
 *  - Giữ nguyên tên màu / size / giá / tồn kho của từng phân loại (model) như trên Shopee.
 *  - Ảnh phân loại (tier_variations[màu].images) được gắn đúng vào từng biến thể.
 *  - Chất liệu, xuất xứ, thương hiệu… lấy từ "Chi tiết sản phẩm"; không có thì để trống (không bịa).
 *  - Không lấy được trang chi tiết (bị chặn / chưa đăng nhập) thì BỎ QUA sản phẩm, không tạo dữ liệu giả.
 *  - Chỉ nhận quần, áo, áo khoác, váy/đầm; bỏ phụ kiện, đồ lót, đồ bộ/set, đồ ngủ…
 */

export const SHOPEE_QUERIES = [
  { categorySlug: 'ao', keyword: 'áo thun nam nữ form rộng' },
  { categorySlug: 'ao', keyword: 'áo thun nữ baby tee' },
  { categorySlug: 'ao', keyword: 'áo polo nam' },
  { categorySlug: 'ao', keyword: 'áo sơ mi nam dài tay' },
  { categorySlug: 'ao', keyword: 'áo sơ mi nữ công sở' },
  { categorySlug: 'ao', keyword: 'áo kiểu nữ' },
  { categorySlug: 'ao', keyword: 'áo croptop nữ' },
  { categorySlug: 'ao', keyword: 'áo len nữ' },
  { categorySlug: 'ao', keyword: 'áo nỉ sweater unisex' },
  { categorySlug: 'ao', keyword: 'áo hoodie unisex' },
  { categorySlug: 'ao-khoac', keyword: 'áo khoác dù nam nữ' },
  { categorySlug: 'ao-khoac', keyword: 'áo khoác jean' },
  { categorySlug: 'ao-khoac', keyword: 'áo blazer nữ' },
  { categorySlug: 'ao-khoac', keyword: 'áo khoác cardigan len' },
  { categorySlug: 'ao-khoac', keyword: 'áo khoác bomber' },
  { categorySlug: 'ao-khoac', keyword: 'áo phao nữ' },
  { categorySlug: 'quan', keyword: 'quần jean nam ống suông' },
  { categorySlug: 'quan', keyword: 'quần jean nữ ống rộng' },
  { categorySlug: 'quan', keyword: 'quần tây nam công sở' },
  { categorySlug: 'quan', keyword: 'quần ống rộng nữ' },
  { categorySlug: 'quan', keyword: 'quần short nam' },
  { categorySlug: 'quan', keyword: 'quần short nữ' },
  { categorySlug: 'quan', keyword: 'quần jogger nỉ' },
  { categorySlug: 'quan', keyword: 'quần kaki nam' },
  { categorySlug: 'vay-dam', keyword: 'chân váy chữ a' },
  { categorySlug: 'vay-dam', keyword: 'chân váy xếp ly dài' },
  { categorySlug: 'vay-dam', keyword: 'đầm suông nữ' },
  { categorySlug: 'vay-dam', keyword: 'váy đầm dự tiệc' },
  { categorySlug: 'vay-dam', keyword: 'đầm maxi đi biển' },
  { categorySlug: 'vay-dam', keyword: 'váy babydoll' },
]

export function shopeeImageUrl(hashOrUrl) {
  if (!hashOrUrl || typeof hashOrUrl !== 'string') {
    return null
  }
  const trimmed = hashOrUrl.trim()
  if (trimmed === '') {
    return null
  }
  if (trimmed.startsWith('http://') || trimmed.startsWith('https://') || trimmed.startsWith('//')) {
    return normalizeUrl(trimmed)
  }
  return `https://down-vn.img.susercontent.com/file/${trimmed}`
}

export function toShopeeVnd(rawPrice) {
  const num = Number(rawPrice ?? 0)
  if (!Number.isFinite(num) || num <= 0) {
    return 0
  }
  if (num > 10_000_000) {
    return Math.round(num / 100_000)
  }
  return Math.round(num)
}

/** Giữ tên cũ để tương thích: dùng bộ phân loại chung. */
export function classifyShopeeTitle(title) {
  return classifyApparelTitle(title)
}

function cleanTitle(raw) {
  let name = String(raw ?? '')
    .replace(/^\s*(?:\[[^\]]*\]|【[^】]*】|\([^)]*(?:giảm|mã|hàng)[^)]*\))\s*/gi, '')
    .replace(/^\s*(?:\[[^\]]*\]|【[^】]*】)\s*/gi, '')
    .replace(/\s+/g, ' ')
    .trim()
  if (name.length > 300) {
    name = name.slice(0, 300).trim()
  }
  return name
}

function cleanOption(raw, max = 60) {
  let s = String(raw ?? '').replace(/\s+/g, ' ').trim()
  s = s.replace(/^màu\s*[:\-]?\s*/i, '')
  if (s.length > 0) {
    s = s[0].toUpperCase() + s.slice(1)
  }
  return s.slice(0, max)
}

function cleanDescription(raw) {
  return String(raw ?? '')
    .replace(/\r\n/g, '\n')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/\b(?:\+?84|0)\d{9,10}\b/g, '')
    .replace(/zalo[^\n]*/gi, '')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

/** Shopee mô tả là văn bản thuần: đổi xuống dòng đơn thành đoạn để Markdown không gộp dòng. */
function descriptionToMarkdown(text) {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter((line, i, arr) => line !== '' || (i > 0 && arr[i - 1] !== ''))
    .map((line) => (/^[-•*]\s*/.test(line) ? '- ' + line.replace(/^[-•*]\s*/, '') : line))
    .join('\n\n')
    .replace(/\n{3,}/g, '\n\n')
}

function readAttributes(data, item) {
  const out = []
  const lists = [item.attributes, data?.product_attributes?.attrs, data?.product_attributes?.attributes]
  for (const list of lists) {
    if (!Array.isArray(list)) {
      continue
    }
    for (const attr of list) {
      const name = String(attr?.name ?? attr?.display_name ?? '').trim()
      let value = attr?.value ?? attr?.display_value
      if (Array.isArray(attr?.values)) {
        value = attr.values.map((v) => v?.value ?? v?.display_name ?? v).join(', ')
      }
      value = String(value ?? '').trim()
      if (name && value && !out.some((a) => a.name === name)) {
        out.push({ name, value })
      }
    }
  }
  return out
}

function attrValue(attrs, re) {
  const found = attrs.find((a) => re.test(a.name))
  return found ? found.value : null
}

function pickTiers(tierVariations) {
  const tiers = Array.isArray(tierVariations) ? tierVariations : []
  const looksLikeSizes = (tier) => {
    const opts = Array.isArray(tier?.options) ? tier.options : []
    const n = opts.filter((o) => /^\s*(?:size\s*)?(?:xs|s|m|l|xl|xxl|xxxl|[2-5]xl|free\s*size|fs|\d{2})\b/i.test(String(o))).length
    return opts.length > 0 && n / opts.length >= 0.6
  }
  let color = tiers.findIndex((t) => /màu|color|colour|mẫu|họa tiết|hoạ tiết|kiểu/i.test(String(t?.name ?? '')))
  let size = tiers.findIndex((t) => /size|kích|cỡ|số đo|cân nặng|chiều cao/i.test(String(t?.name ?? '')))
  if (tiers.length === 2) {
    if (color < 0 && size >= 0) color = 1 - size
    if (size < 0 && color >= 0) size = 1 - color
    if (color < 0 && size < 0) {
      if (looksLikeSizes(tiers[0])) { size = 0; color = 1 } else { color = 0; size = 1 }
    }
  } else if (tiers.length === 1 && color < 0 && size < 0) {
    if (looksLikeSizes(tiers[0])) size = 0
    else color = 0
  }
  if (color === size) size = -1
  return { tiers, color, size }
}

export function parseShopeePdpPayload(pdpData, shopData, fallbackListing = {}) {
  const data = pdpData?.data ?? pdpData ?? {}
  const item = data?.item ?? pdpData?.item ?? data ?? {}
  const shopDetailed = shopData?.data ?? shopData ?? data?.shop_detailed ?? pdpData?.shop_detailed ?? {}

  const shopId = String(item.shopid ?? item.shop_id ?? shopDetailed.shopid ?? shopDetailed.shop_id ?? fallbackListing.shopSourceId ?? '')
  const itemId = String(item.itemid ?? item.item_id ?? fallbackListing.itemId ?? '')
  const sourceId = safeId(`${shopId}-${itemId}`)

  const shopName = String(shopDetailed.name ?? item.shop_name ?? fallbackListing.shopName ?? `Shopee ${shopId}`)
  const isOfficial = Boolean(shopDetailed.is_official_shop || item.is_official_shop || shopDetailed.show_official_shop_label)
  const shop = normalizeShop({
    source: 'SHOPEE',
    sourceShopId: shopId,
    name: shopName,
    description: shopDetailed.description ?? null,
    address: shopDetailed.shop_location ?? item.shop_location ?? fallbackListing.location ?? null,
    logoUrl: shopeeImageUrl(shopDetailed?.account?.portrait ?? shopDetailed?.portrait ?? null),
    bannerUrl: shopeeImageUrl(shopDetailed?.cover ?? null),
    isOfficial,
    rating: Number(shopDetailed.rating_star ?? 0),
    ratingCount: Number(shopDetailed.rating_good ?? shopDetailed.rating_count?.[0] ?? 0),
    followerCount: Number(shopDetailed.follower_count ?? 0),
  })

  // ---- ảnh gallery (ảnh thật của sản phẩm, theo đúng thứ tự Shopee)
  const galleryImages = []
  const rawImages = [
    ...(Array.isArray(item.images) ? item.images : []),
    ...(Array.isArray(data?.product_images?.images) ? data.product_images.images : []),
    ...(item.image ? [item.image] : []),
  ]
  for (const hash of rawImages) {
    const url = shopeeImageUrl(hash)
    if (url && !galleryImages.includes(url)) {
      galleryImages.push(url)
    }
  }
  if (galleryImages.length === 0 && fallbackListing.imageUrl) {
    galleryImages.push(fallbackListing.imageUrl)
  }

  // ---- biến thể: giữ nguyên tên màu / size gốc
  const { tiers, color: colorIdx, size: sizeIdx } = pickTiers(item.tier_variations)
  const colorTier = colorIdx >= 0 ? tiers[colorIdx] : null
  const sizeTier = sizeIdx >= 0 ? tiers[sizeIdx] : null
  const colorImages = Array.isArray(colorTier?.images) ? colorTier.images : []
  const sizeHints = []
  const variants = []
  const seen = new Set()
  const models = Array.isArray(item.models) ? item.models : []

  for (let i = 0; i < models.length; i++) {
    const model = models[i]
    const tierIndex = Array.isArray(model?.tier_index) ? model.tier_index : Array.isArray(model?.extinfo?.tier_index) ? model.extinfo.tier_index : []
    let color = 'Mặc định'
    let size = 'Freesize'
    let imageUrl = null
    if (colorTier && tierIndex.length > colorIdx) {
      color = cleanOption(colorTier.options?.[tierIndex[colorIdx]]) || 'Mặc định'
      imageUrl = shopeeImageUrl(colorImages[tierIndex[colorIdx]] ?? null)
    }
    if (sizeTier && tierIndex.length > sizeIdx) {
      const rawSize = String(sizeTier.options?.[tierIndex[sizeIdx]] ?? '')
      const parsed = extractSizeAndHintFromText(rawSize)
      size = parsed.size ?? (cleanOption(rawSize, 30) || 'Freesize')
      if (parsed.hint) {
        sizeHints.push(`Size ${size}: ${parsed.hint}`)
      }
    }
    if (!colorTier && !sizeTier && model?.name) {
      color = cleanOption(model.name) || 'Mặc định'
    }
    const key = `${color.toLowerCase()}__${size.toLowerCase()}`
    if (seen.has(key)) {
      continue
    }
    seen.add(key)
    const price = toShopeeVnd(model?.price ?? item.price_min ?? item.price)
    const before = toShopeeVnd(model?.price_before_discount ?? 0)
    const rawStock = model?.stock ?? model?.normal_stock
    const variant = {
      sku: `SHOPEE-${sourceId}-${safeId(model?.model_id ?? model?.modelid ?? i)}`,
      color,
      size,
      price,
      compareAtPrice: before > price ? before : null,
      defaultVariant: false,
      imageUrl,
      imageFile: null,
    }
    if (Number.isFinite(Number(rawStock)) && rawStock !== null) {
      variant.stockQuantity = Math.max(0, Math.round(Number(rawStock)))
    }
    variants.push(variant)
  }

  const basePrice = toShopeeVnd(item.price_min ?? item.price ?? fallbackListing.price ?? 0)
  const baseBefore = toShopeeVnd(item.price_min_before_discount ?? item.price_before_discount ?? fallbackListing.originalPrice ?? 0)
  if (variants.length === 0) {
    variants.push({
      sku: `SHOPEE-${sourceId}-0`,
      color: 'Mặc định',
      size: 'Freesize',
      price: basePrice,
      compareAtPrice: baseBefore > basePrice ? baseBefore : null,
      defaultVariant: false,
      imageUrl: null,
      imageFile: null,
      ...(Number.isFinite(Number(item.stock)) ? { stockQuantity: Number(item.stock) } : {}),
    })
  }
  const defaultIdx = Math.max(0, variants.findIndex((v) => v.stockQuantity === undefined || v.stockQuantity > 0))
  variants[defaultIdx].defaultVariant = true

  // ---- thông số thật ("Chi tiết sản phẩm")
  const attrs = readAttributes(data, item)
  const brand = item.brand ?? attrValue(attrs, /thương hiệu|brand/i)
  const material = attrValue(attrs, /chất liệu|material/i)
  const origin = attrValue(attrs, /xuất xứ|nơi sản xuất|origin/i)
  const categories = (data?.product_attributes?.categories ?? item.categories ?? [])
    .map((c) => c?.display_name)
    .filter(Boolean)

  const rawDescription = cleanDescription(item.description ?? data?.product_description ?? '')
  const detailLines = [
    ...(categories.length ? [`- Danh mục: ${categories.join(' > ')}`] : []),
    ...(brand && !attrs.some((a) => /thương hiệu|brand/i.test(a.name)) ? [`- Thương hiệu: ${brand}`] : []),
    ...attrs.map((a) => `- ${a.name}: ${a.value}`),
  ]
  const descParts = []
  if (detailLines.length) {
    descParts.push('**CHI TIẾT SẢN PHẨM**', '', ...detailLines, '')
  }
  if (rawDescription) {
    descParts.push('**MÔ TẢ SẢN PHẨM**', '', descriptionToMarkdown(rawDescription))
  }

  const name = cleanTitle(item.title ?? item.name ?? fallbackListing.name)
  const prices = variants.map((v) => v.price).filter((p) => p > 0)
  const minPrice = prices.length ? Math.min(...prices) : basePrice
  const cheapest = variants.find((v) => v.price === minPrice) ?? variants[0]
  const review = data?.product_review ?? {}

  const product = {
    source: 'SHOPEE',
    sourceId,
    shopKey: shop.shopKey,
    name,
    slug: `${toUnaccentedSlug(name).slice(0, 140)}-${safeId(itemId)}`.replace(/-+/g, '-'),
    categorySlug: classifyShopeeTitle(name) ?? fallbackListing.categorySlug ?? 'ao',
    price: minPrice,
    originalPrice: cheapest.compareAtPrice ?? (baseBefore > minPrice ? baseBefore : minPrice),
    description: descParts.join('\n').slice(0, 20000).trim(),
    material: material ? material.slice(0, 120) : null,
    origin: origin ? origin.slice(0, 80) : null,
    careInstructions: null,
    sizeGuide: [...new Set(sizeHints)].join(' | ') || null,
    weightGrams: null,
    lengthCm: null,
    widthCm: null,
    heightCm: null,
    tryOnEnabled: true,
    imageUrls: galleryImages.slice(0, 9),
    imageFile: null,
    imageFiles: [],
    garmentImageFiles: [],
    variants,
    sourceUrl: normalizeUrl(fallbackListing.sourceUrl) ?? `https://shopee.vn/product/${shopId}/${itemId}`,
    brand: brand ?? null,
    attributes: attrs,
    shopeeCategories: categories,
    soldCount: Number(review.historical_sold ?? item.historical_sold ?? item.sold ?? 0) || null,
    ratingStar: Number(review.rating_star ?? item.item_rating?.rating_star ?? 0) || null,
    ratingCount: Number(review.total_rating_count ?? item.item_rating?.rating_count?.[0] ?? 0) || null,
    scrapedAt: new Date().toISOString(),
  }
  return { shop, product }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

const pdpItemId = (body) => String(body?.data?.item?.item_id ?? body?.data?.item?.itemid ?? body?.item?.itemid ?? body?.item?.item_id ?? '')

export async function scrapeShopee(context, options, storage) {
  const { quotaTracker, pause, downloadFn } = options
  const pagesPerQuery = Math.max(1, Number(options.pagesPerQuery ?? 2))
  const page = await context.newPage()

  let latestSearchPayload = null
  const pdpById = new Map()
  let latestShopPayload = null
  let lastPdpError = null
  let dumped = 0

  page.on('response', async (response) => {
    const url = response.url()
    try {
      if (url.includes('/api/v4/search/search_items')) {
        const body = await response.json()
        if (body && Array.isArray(body.items)) {
          latestSearchPayload = body
        }
      } else if (url.includes('/api/v4/pdp/get_pc') || url.includes('/api/v4/item/get')) {
        const body = await response.json()
        if (body && (body.data?.item || body.item)) {
          pdpById.set(pdpItemId(body), body)
          if (dumped < 3) {
            dumped++
            const dir = path.join(storage.outputDir, 'debug')
            await mkdir(dir, { recursive: true })
            await writeFile(path.join(dir, `pdp-${pdpItemId(body)}.json`), JSON.stringify(body, null, 2))
          }
        } else if (body) {
          lastPdpError = body.error ?? body.error_msg ?? 'không có dữ liệu'
        }
      } else if (url.includes('/api/v4/pdp/get_shop') || url.includes('/api/v4/shop/get_shop_detail')) {
        const body = await response.json()
        if (body && body.data) {
          latestShopPayload = body
        }
      }
    } catch {
      // bỏ qua phản hồi không phải JSON
    }
  })

  const isBlockedUrl = () => /login|verify|captcha|anti_bot|security/i.test(page.url())

  async function waitFor(check, ms) {
    const end = Date.now() + ms
    while (Date.now() < end) {
      if (check()) return true
      await sleep(400)
    }
    return check()
  }

  async function openSearch(keyword, pageIdx) {
    latestSearchPayload = null
    const url = `https://shopee.vn/search?keyword=${encodeURIComponent(keyword)}&page=${pageIdx}`
    await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60_000 })
    await waitFor(() => latestSearchPayload !== null, 12_000)
    return latestSearchPayload
  }

  /** Chờ người dùng tự đăng nhập / xác minh trong Chrome, rồi thử lại trang tìm kiếm. */
  async function waitForUser(label, keyword) {
    let lastProbe = 0
    await pause(page, label, async () => {
      if (latestSearchPayload) return true
      if (!isBlockedUrl() && Date.now() - lastProbe > 20_000) {
        lastProbe = Date.now()
        try {
          await openSearch(keyword, 0)
        } catch {
          // thử lại ở lần sau
        }
      }
      return latestSearchPayload !== null
    })
  }

  let stats = { saved: 0, skippedType: 0, skippedPdp: 0 }
  try {
    const firstKeyword = SHOPEE_QUERIES[0].keyword
    await page.goto(`https://shopee.vn/search?keyword=${encodeURIComponent(firstKeyword)}`, { waitUntil: 'domcontentloaded', timeout: 60_000 })
    await waitFor(() => latestSearchPayload !== null, 10_000)
    if (!latestSearchPayload) {
      await waitForUser('Shopee', firstKeyword)
    }

    let consecutivePdpFail = 0
    let userWaits = 0
    outer: for (const query of SHOPEE_QUERIES) {
      for (let pageIdx = 0; pageIdx < pagesPerQuery; pageIdx++) {
        if (quotaTracker.isComplete()) break outer

        const payload = await openSearch(query.keyword, pageIdx)
        if (!payload) {
          console.warn(`[shopee] không đọc được kết quả tìm kiếm "${query.keyword}" (trang ${pageIdx + 1}).`)
          if (isBlockedUrl() && userWaits < 3) {
            userWaits++
            await waitForUser(`Shopee (${query.keyword})`, query.keyword)
          }
          break
        }
        const rows = payload.items ?? []
        if (rows.length === 0) break

        const candidates = []
        for (const wrapper of rows) {
          const row = wrapper.item_basic ?? wrapper
          const itemId = row.itemid ?? row.item_id
          const shopId = row.shopid ?? row.shop_id
          if (!itemId || !shopId || !row.name) continue
          if (row.is_adult) continue
          const sourceId = safeId(`${shopId}-${itemId}`)
          if (storage.hasCompleteProduct('SHOPEE', sourceId)) continue
          if (!classifyShopeeTitle(row.name)) {
            stats.skippedType++
            continue
          }
          candidates.push({
            source: 'SHOPEE',
            sourceId,
            itemId: String(itemId),
            shopSourceId: String(shopId),
            shopKey: `SHOPEE-${shopId}`,
            shopName: row.shop_name ?? null,
            name: row.name,
            price: toShopeeVnd(row.price_min ?? row.price),
            originalPrice: toShopeeVnd(row.price_min_before_discount ?? row.price_before_discount),
            imageUrl: shopeeImageUrl(row.image),
            sourceUrl: `https://shopee.vn/product/${shopId}/${itemId}`,
            location: row.shop_location ?? null,
            categorySlug: query.categorySlug,
          })
        }

        for (const candidate of quotaTracker.prioritizeCandidates(candidates)) {
          if (quotaTracker.isComplete()) break outer
          if (!quotaTracker.canAcceptCandidate(candidate)) continue

          latestShopPayload = null
          lastPdpError = null
          try {
            await page.goto(candidate.sourceUrl, { waitUntil: 'domcontentloaded', timeout: 45_000 })
          } catch {
            // xử lý bên dưới
          }
          await waitFor(() => pdpById.has(candidate.itemId), 12_000)
          const pdp = pdpById.get(candidate.itemId)
          pdpById.clear()

          if (!pdp) {
            stats.skippedPdp++
            consecutivePdpFail++
            console.warn(`[shopee] bỏ qua (không đọc được trang chi tiết${lastPdpError ? ': ' + lastPdpError : ''}): ${candidate.name}`)
            if (consecutivePdpFail >= 4) {
              if (userWaits >= 3) {
                console.warn('[shopee] Shopee liên tục chặn trang chi tiết, dừng cào để tránh bị khóa tài khoản.')
                break outer
              }
              userWaits++
              latestSearchPayload = null
              await waitForUser('Shopee (có thể cần xác minh lại)', query.keyword)
              consecutivePdpFail = 0
            }
            continue
          }
          consecutivePdpFail = 0

          const { shop, product } = parseShopeePdpPayload(pdp, latestShopPayload, candidate)
          if (!classifyShopeeTitle(product.name) || product.imageUrls.length === 0) {
            stats.skippedType++
            continue
          }
          await storage.ensureShopImages(shop, downloadFn)
          await storage.saveShop(shop)
          await storage.ensureProductImages(product, downloadFn)
          await storage.ensureVariantImages(product, downloadFn)
          await storage.saveProduct(product)
          quotaTracker.recordProduct(product, shop)
          stats.saved++
          console.log(`[shopee] [${quotaTracker.getProductCount()}/${quotaTracker.limit}] [shops: ${quotaTracker.getShopCount()}] (${product.categorySlug}) ${product.name}`)

          // nghỉ giữa các trang để không gửi yêu cầu dồn dập
          await sleep(2500 + Math.random() * 2500)
        }
      }
    }
  } finally {
    console.log(`[shopee] xong: lưu ${stats.saved}, bỏ qua (không phải quần/áo/váy) ${stats.skippedType}, bỏ qua (không đọc được chi tiết) ${stats.skippedPdp}`)
    await page.close()
  }
}
