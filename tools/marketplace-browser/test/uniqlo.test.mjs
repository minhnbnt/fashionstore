import test from 'node:test'
import assert from 'node:assert/strict'

import { buildUniqloProduct, uniqloColorNameVi, UNIQLO_SHOPS } from '../lib/extractors/uniqlo.mjs'

const item = {
  l1Id: '487277',
  productId: 'E487277-000',
  name: 'Áo Thun Mini | Kẻ Sọc',
  genderCategory: 'WOMEN',
  prices: { base: { value: 293000 } },
}
const detail = {
  name: 'Áo Thun Mini | Kẻ Sọc',
  topCategories: ['women'],
  breadcrumbs: { gender: { name: 'women', locale: 'NỮ' }, class: { locale: 'ÁO THUN' }, category: { locale: 'Áo Thun' } },
  colors: [
    { displayCode: '10', name: 'PINK' },
    { displayCode: '38', name: 'DARK BROWN' },
  ],
  sizes: [
    { displayCode: '003', name: 'S' },
    { displayCode: '004', name: 'M' },
  ],
  plds: [{ displayCode: '000', name: '-', display: { showFlag: false } }],
  images: {
    main: {
      10: { image: 'https://img/vngoods_10_487277.jpg' },
      38: { image: 'https://img/vngoods_38_487277.jpg' },
    },
    sub: [
      { image: 'https://img/goods_487277_sub14_3x4.jpg', model: [] },
      { image: 'https://img/goods_487277_sub3_3x4.jpg', model: [{ modelGender: 'Women' }] },
    ],
  },
  representative: { color: { displayCode: '38' } },
  composition: '96% Bông, 4% Elastan',
  washingInformation: 'Giặt máy nước lạnh',
  countriesOfOrigin: [{ code: 'KH' }],
  longDescription: '- Áo thun ngắn tay ôm sát.',
  designDetail: '- Dáng: Ôm<br>- Túi: Không túi',
  rating: { average: 4.9, count: 613 },
}
const l2data = {
  l2s: [
    { l2Id: 'a', color: { displayCode: '10' }, size: { displayCode: '003' }, pld: { displayCode: '000' }, sales: true },
    { l2Id: 'b', color: { displayCode: '10' }, size: { displayCode: '004' }, pld: { displayCode: '000' }, sales: true },
    { l2Id: 'c', color: { displayCode: '38' }, size: { displayCode: '004' }, pld: { displayCode: '000' }, sales: true },
    { l2Id: 'd', color: { displayCode: '38' }, size: { displayCode: '003' }, pld: { displayCode: '000' }, sales: false },
  ],
  stocks: { a: { quantity: 7 }, b: { quantity: 0 }, c: { quantity: 12 } },
  prices: { a: { base: { value: 293000 } }, b: { base: { value: 293000 } }, c: { base: { value: 293000 }, promo: { value: 244000 } } },
}

test('buildUniqloProduct uses only real variants, per-color images, stock, price and details', () => {
  const { product } = buildUniqloProduct(item, detail, l2data, UNIQLO_SHOPS)
  assert.equal(product.categorySlug, 'ao')
  assert.equal(product.gender, 'Nữ')
  assert.deepEqual(product.variants.map((v) => [v.color, v.size, v.stockQuantity, v.price, v.compareAtPrice]), [
    ['Hồng', 'S', 7, 293000, null],
    ['Hồng', 'M', 0, 293000, null],
    ['Nâu Đậm', 'M', 12, 244000, 293000],
  ])
  assert.equal(product.variants[2].imageUrl, 'https://img/vngoods_38_487277.jpg')
  assert.equal(product.variants[2].defaultVariant, true) // màu đại diện, còn hàng
  assert.equal(product.price, 244000)
  assert.equal(product.originalPrice, 293000)
  assert.equal(product.material, '96% Bông, 4% Elastan')
  assert.equal(product.origin, 'Campuchia')
  assert.equal(product.imageUrls[0], 'https://img/vngoods_38_487277.jpg')
  assert.deepEqual(product.garmentImageUrls, ['https://img/goods_487277_sub14_3x4.jpg'])
  assert.ok(product.description.includes('- Túi: Không túi'))
})

test('buildUniqloProduct skips kids items and non-apparel', () => {
  const kids = { ...detail, topCategories: ['kids'], breadcrumbs: { gender: { name: 'kids' } } }
  assert.equal(buildUniqloProduct(item, kids, l2data, UNIQLO_SHOPS), null)
  const socks = { ...detail, name: 'HEATTECH Tất Giữ Nhiệt' }
  assert.equal(buildUniqloProduct({ ...item, name: socks.name }, socks, l2data, UNIQLO_SHOPS), null)
})

test('uniqloColorNameVi translates UNIQLO color names', () => {
  assert.equal(uniqloColorNameVi('OFF WHITE'), 'Trắng Ngà')
  assert.equal(uniqloColorNameVi('DARK GRAY'), 'Xám Đậm')
  assert.equal(uniqloColorNameVi('LIGHT BLUE'), 'Xanh Dương Nhạt')
  assert.equal(uniqloColorNameVi('MULTI COLOR'), 'Multi Color')
})
