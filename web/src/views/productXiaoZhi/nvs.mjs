import md5 from 'js-md5'

export const sector = 4096
const active = 0xfffffffe
const full = 0xfffffffc
const encoder = new TextEncoder()
const decoder = new TextDecoder('utf-8', { fatal: true })

export class DeviceError extends Error {}

function check(ok, reason = 'NVS 数据损坏或格式不受支持，已停止写入') {
  if (!ok) throw new DeviceError(reason)
}

const view = (bytes) => new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
const erased = (bytes) => bytes.every((byte) => byte === 255)
export const equal = (a, b) => a.length === b.length && a.every((byte, i) => byte === b[i])

function name(bytes) {
  const end = bytes.indexOf(0)
  check(end > 0)
  return decoder.decode(bytes.subarray(0, end))
}

// ESP-IDF uses little-endian CRC32 with initial value 0xffffffff (before preconditioning).
export function crc32(bytes) {
  let crc = 0
  for (const byte of bytes) {
    crc ^= byte
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0)
  }
  return ~crc >>> 0
}

export function findNvs(table, flashSize) {
  const invalid = '无法确认 Flash 分区表或 NVS 位置'
  check(table.length === sector, invalid)
  const ranges = []
  let nvs
  for (let pos = 0; pos < 0xc00; pos += 32) {
    const row = table.subarray(pos, pos + 32)
    const fields = view(row)
    if (fields.getUint16(0, true) === 0xebeb) {
      check(equal(md5.array(table.subarray(0, pos)), row.subarray(16)), '分区表校验失败')
      check(nvs && nvs.size >= 3 * sector && nvs.size <= 1024 * 1024, invalid)
      return nvs
    }
    check(fields.getUint16(0, true) === 0x50aa, invalid)
    const offset = fields.getUint32(4, true)
    const size = fields.getUint32(8, true)
    check(
      offset >= 0x9000 &&
        size &&
        !(offset % sector) &&
        !(size % sector) &&
        offset + size <= flashSize &&
        ranges.every((r) => offset >= r.end || offset + size <= r.start),
      invalid
    )
    ranges.push({ start: offset, end: offset + size })
    check(!(row[2] === 1 && row[3] === 4), '检测到 NVS 密钥分区，无法安全写入')
    if (name(row.subarray(12, 28)) === 'nvs') {
      check(!nvs && row[2] === 1 && row[3] === 2, invalid)
      check(fields.getUint32(28, true) === 0, '不支持加密或只读 NVS 分区')
      nvs = { offset, size }
    }
  }
  throw new DeviceError(invalid)
}

function entryCrc(entry) {
  return crc32([...entry.subarray(0, 4), ...entry.subarray(8, 32)])
}

const state = (page, i) => (page[32 + (i >> 2)] >> ((i % 4) * 2)) & 3

function mark(page, start, count, bits) {
  for (let i = start; i < start + count; i++) {
    page[32 + (i >> 2)] &= ~(bits << ((i % 4) * 2))
  }
}

function scan(bytes) {
  check(bytes.length >= sector * 3 && bytes.length % sector === 0)
  const pages = [],
    free = [],
    entries = [],
    spaces = new Map()
  for (let offset = 0; offset < bytes.length; offset += sector) {
    const page = bytes.subarray(offset, offset + sector)
    if (erased(page)) {
      free.push(offset)
      continue
    }
    const header = view(page)
    const status = header.getUint32(0, true)
    const seq = header.getUint32(4, true)
    check(
      (status === active || status === full) &&
        [254, 255].includes(page[8]) &&
        header.getUint32(28, true) === crc32(page.subarray(4, 28))
    )
    check(!pages.some((p) => p.seq === seq))
    let i = 0
    while (i < 126 && state(page, i) !== 3) {
      if (state(page, i) === 0) {
        i++
        continue
      }
      check(state(page, i) === 2)
      const start = 64 + i * 32
      const entry = page.subarray(start, start + 32)
      const fields = view(entry)
      const [ns, type, span] = entry
      check(span && i + span <= 126 && fields.getUint32(4, true) === entryCrc(entry))
      const key = name(entry.subarray(8, 24))
      let value
      if ([0x21, 0x41, 0x42].includes(type)) {
        const length = fields.getUint16(24, true)
        check(span === 1 + Math.ceil(length / 32))
        for (let j = 1; j < span; j++) check(state(page, i + j) === 2)
        const data = page.subarray(start + 32, start + 32 + length)
        check(fields.getUint32(28, true) === crc32(data))
        if (type === 0x21) {
          check(data[length - 1] === 0)
          if (key === 'ota_url') value = decoder.decode(data.subarray(0, -1))
        }
      } else {
        check(span === 1 && [1, 2, 4, 8, 17, 18, 20, 24, 0x48].includes(type))
      }
      if (ns === 0) {
        check(
          type === 1 &&
            entry[24] > 0 &&
            entry[24] < 255 &&
            !spaces.has(key) &&
            ![...spaces.values()].includes(entry[24])
        )
        spaces.set(key, entry[24])
      }
      entries.push({ ns, key, type, value, offset, i, span })
      i += span
    }
    for (let j = i; j < 126; j++) check(state(page, j) === 3)
    check(erased(page.subarray(64 + i * 32)))
    pages.push({ offset, status, seq, i })
  }
  pages.sort((a, b) => a.seq - b.seq)
  const latest = pages[pages.length - 1]
  check(latest && free.length && pages.slice(0, -1).every((p) => p.status === full))
  const ids = new Set(spaces.values())
  check(entries.every((e) => !e.ns || ids.has(e.ns)))
  const wifi = spaces.get('wifi')
  const matches = entries.filter((e) => e.ns === wifi && e.key === 'ota_url')
  check(matches.length <= 1 && (!matches.length || matches[0].type === 0x21))
  return { wifi, ids, old: matches[0], latest, free }
}

export function encodeUrl(url) {
  check(
    /^https?:\/\/\S+$/i.test(url) && [...url].every((c) => c.charCodeAt(0) > 31),
    'OTA 地址格式错误'
  )
  const data = encoder.encode(url + '\0')
  check(data.length <= 256, 'OTA 地址超过固件允许的 255 字节')
  return data
}

// Append in unused slots only. Never compact unknown entries or consume the last spare page.
export function updateOta(original, url) {
  const data = encodeUrl(url)
  const { wifi, ids, old, latest, free } = scan(original)
  const bytes = new Uint8Array(original)
  if (old?.value === url) return { bytes, offsets: [] }
  let id = wifi || 1
  if (!wifi) while (ids.has(id)) id++
  const span = 1 + Math.ceil(data.length / 32)
  const offsets = new Set()
  let { offset, i } = latest
  if (latest.status === full || i + span + (wifi ? 0 : 1) > 126) {
    check(free.length >= 2 && latest.seq < 0xfffffffe, 'NVS 剩余空间不足，未写入')
    if (latest.status === active) {
      view(bytes).setUint32(offset, full, true)
      offsets.add(offset)
    }
    offset = free[0]
    i = 0
    const header = bytes.subarray(offset, offset + 32)
    view(header).setUint32(0, active, true)
    view(header).setUint32(4, latest.seq + 1, true)
    header[8] = original[latest.offset + 8]
    view(header).setUint32(28, crc32(header.subarray(4, 28)), true)
  }
  const page = bytes.subarray(offset, offset + sector)
  function append(ns, type, key, count) {
    const start = 64 + 32 * i
    const entry = page.subarray(start, start + count * 32)
    entry.set([ns, type, count, 255])
    entry.fill(0, 8, 24)
    entry.set(encoder.encode(key), 8)
    if (ns === 0) entry[24] = id
    else {
      view(entry).setUint16(24, data.length, true)
      view(entry).setUint32(28, crc32(data), true)
      entry.set(data, 32)
    }
    view(entry).setUint32(4, entryCrc(entry), true)
    mark(page, i, count, 1)
    i += count
  }
  if (!wifi) {
    check(id < 255, 'NVS 命名空间已满')
    append(0, 1, 'wifi', 1)
  }
  append(id, 0x21, 'ota_url', span)
  if (old) {
    mark(bytes.subarray(old.offset, old.offset + sector), old.i, old.span, 3)
    offsets.add(old.offset)
  }
  check(scan(bytes).old?.value === url)
  // Verify the appended value on flash before retiring an older page.
  offsets.delete(offset)
  return { bytes, offsets: [offset, ...offsets] }
}
