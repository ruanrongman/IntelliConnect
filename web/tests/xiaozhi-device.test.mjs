import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { configure, identify } from '../src/views/productXiaoZhi/deviceFlash.mjs'
import { findNvs, updateOta, sector, crc32 } from '../src/views/productXiaoZhi/nvs.mjs'

// esp-idf-nvs-partition-gen v0.4.0 V2: wifi/ssid=lab, wifi/ota_url=http://old/, other/count=1234.
// Only the non-erased prefix is stored. The remaining bytes are 0xff.
function sample() {
  const bytes = new Uint8Array(4 * sector).fill(255)
  bytes.set(
    Buffer.from(
      '/v///wAAAAD+/////////////////////////4Qturmq6v///////////////////////////////////////wABAf9ZETEnd2lmaQAAAAAAAAAAAAAAAAH/////////ASEC/3lRRaxzc2lkAAAAAAAAAAAAAAAABAD//3Yf0ZBsYWIA/////////////////////////////////////wEhAv8xYLddb3RhX3VybAAAAAAAAAAAAAwA///aYAl8aHR0cDovL29sZC8A//////////////////////////8AAQH/7YeJZ290aGVyAAAAAAAAAAAAAAAC/////////wIEAf/bqjxoY291bnQAAAAAAAAAAAAAANIEAAD/////',
      'base64'
    )
  )
  return bytes
}

const url = 'https://example.net/proxy/xiaozhi/ota/'
const partition = { offset: 0xb000, size: sector * 4 }
function table(flags = 0) {
  const bytes = Buffer.alloc(sector, 255)
  bytes.writeUInt16LE(0x50aa)
  bytes.set([1, 2], 2)
  bytes.writeUInt32LE(partition.offset, 4)
  bytes.writeUInt32LE(partition.size, 8)
  bytes.write('nvs\0', 12)
  bytes.writeUInt32LE(flags, 28)
  bytes.writeUInt16LE(0xebeb, 32)
  bytes.set(createHash('md5').update(bytes.subarray(0, 32)).digest(), 48)
  return bytes
}

test('recognizes relocated NVS and rejects encryption, bad table and impossible capacity', async () => {
  const loader = {
    main: async () => 'ESP32-S3',
    chip: { CHIP_NAME: 'ESP32-S3' },
    IS_STUB: true,
    getSecurityInfo: async () => ({ flashCryptCnt: 0 }),
    detectFlashSize: async () => '4MB',
    flashSizeBytes: () => 4194304,
    readFlash: async (address) => {
      assert.equal(address, 0x8000)
      return table()
    },
  }
  assert.deepEqual(await identify(loader, () => {}), partition)
  loader.getSecurityInfo = async () => ({ flashCryptCnt: 1 })
  await assert.rejects(
    identify(loader, () => {}),
    /加密/
  )
  assert.throws(() => findNvs(table(1), 4194304), /加密/)
  const bad = table()
  bad[4] ^= 1
  assert.throws(() => findNvs(bad, 4194304))
  assert.throws(() => findNvs(table(), 0xc000))
})

test('adds namespace and string on a formatted empty page', () => {
  const bytes = sample()
  bytes.fill(255, 32)
  const changed = updateOta(bytes, url)
  assert.deepEqual(changed.offsets, [0])
  assert.deepEqual(updateOta(changed.bytes, url).offsets, [])
  assert.equal(new TextDecoder().decode(changed.bytes.slice(72, 76)), 'wifi')
})

test('replaces a shorter or longer string and preserves unrelated entries', () => {
  const bytes = sample()
  assert.deepEqual(updateOta(bytes, 'http://old/').offsets, [])
  const changed = updateOta(bytes, url)
  assert.deepEqual(changed.offsets, [0])
  assert.deepEqual(changed.bytes.slice(64, 288), bytes.slice(64, 288))
  assert.equal(changed.bytes[32] & 0x3f, bytes[32] & 0x3f)
  assert.equal(changed.bytes[33] & 0x3c, bytes[33] & 0x3c)
  assert.equal(changed.bytes[32] >> 6, 0)
  assert.equal(changed.bytes[33] & 3, 0)
  const shorter = updateOta(changed.bytes, 'http://a/')
  assert.deepEqual(updateOta(shorter.bytes, 'http://a/').offsets, [])
  assert.deepEqual(bytes, sample())
})

test('rotates full pages but never consumes the last spare', () => {
  let bytes = sample()
  bytes[0] = 252
  const next = updateOta(bytes, url)
  assert.deepEqual(next.offsets, [sector, 0])
  assert.equal(next.bytes[sector], 254)
  assert.equal(next.bytes[sector + 4], 1)
  assert.equal(
    new DataView(next.bytes.buffer).getUint32(sector + 28, true),
    crc32(next.bytes.slice(sector + 4, sector + 28))
  )
  bytes = next.bytes.slice(0, 3 * sector)
  bytes[sector] = 252
  assert.throws(() => updateOta(bytes, 'http://b/'), /空间不足/)
})

test('rejects bad header, entry, data, bitmap, unformatted flash and invalid URLs', () => {
  for (const pos of [4, 68, 128, 32]) {
    const bytes = sample()
    bytes[pos] ^= 1
    assert.throws(() => updateOta(bytes, url))
  }
  assert.throws(() => updateOta(sample().fill(255), url))
  assert.throws(() => updateOta(sample(), 'ws://example.org'))
  assert.throws(() => updateOta(sample(), 'https://' + 'a'.repeat(248)), /255/)
})

function fakeFlash() {
  const bytes = sample()
  return {
    bytes,
    writes: [],
    async readFlash() {
      return bytes.slice()
    },
    async writeFlash({ fileArray, eraseAll }) {
      assert.equal(eraseAll, false)
      const [{ address, data }] = fileArray
      assert.equal(data.length, sector)
      this.writes.push(address)
      bytes.set(data, address - partition.offset)
    },
  }
}
const run = (loader) =>
  configure(
    loader,
    partition,
    url,
    () => {},
    () => {}
  )

test('only writes modified sector and skips repeated request', async () => {
  const loader = fakeFlash()
  await run(loader)
  await run(loader)
  assert.deepEqual(loader.writes, [partition.offset])
  assert.deepEqual(loader.bytes, updateOta(sample(), url).bytes)
})

test('restores original on corrupt readback and reports disconnected rollback', async () => {
  const loader = fakeFlash()
  let reads = 0
  loader.readFlash = async () =>
    ++reads === 2 ? new Uint8Array(partition.size) : loader.bytes.slice()
  await assert.rejects(run(loader), /已恢复/)
  assert.deepEqual(loader.bytes, sample())
  loader.writeFlash = async () => {
    throw new Error('disconnected')
  }
  await assert.rejects(run(loader), /未能确认恢复/)
})
