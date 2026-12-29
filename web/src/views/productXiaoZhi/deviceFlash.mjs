import { DeviceError, equal, findNvs, sector, updateOta } from './nvs.mjs'

export const hex = (n) => '0x' + n.toString(16).toUpperCase()

export async function identify(loader, log) {
  const chip = await loader.main()
  log('已连接 ' + chip)
  if (!loader.IS_STUB || loader.secureDownloadMode || !loader.chip.CHIP_NAME.startsWith('ESP32')) {
    throw new DeviceError('仅支持可进入普通下载模式的 ESP32 系列芯片')
  }
  // Classic ESP32 has no GET_SECURITY_INFO. FLASH_CRYPT_CNT is EFUSE_BLK0_RDATA0[26:20].
  const count =
    loader.chip.CHIP_NAME === 'ESP32'
      ? ((await loader.chip.readEfuse(loader, 0)) >>> 20) & 0x7f
      : (await loader.getSecurityInfo()).flashCryptCnt
  if (count !== 0) throw new DeviceError('检测到 Flash 加密配置，已停止写入')
  const size = await loader.detectFlashSize()
  if (!size) throw new DeviceError('无法识别 Flash 容量')
  log('正在读取分区表 · Flash ' + size)
  const partition = findNvs(await loader.readFlash(0x8000, sector), loader.flashSizeBytes(size))
  log('已定位 NVS · ' + hex(partition.offset) + ' · ' + partition.size / 1024 + ' KiB')
  return partition
}

async function writeSector(loader, address, data) {
  await loader.writeFlash({
    fileArray: [{ address, data }],
    flashSize: 'keep',
    flashMode: 'keep',
    flashFreq: 'keep',
    compress: true,
    eraseAll: false,
  })
}

export async function configure(loader, { offset, size }, url, log, progress) {
  log('正在读取并校验原始 NVS')
  const original = await loader.readFlash(offset, size)
  if (original.length !== size) throw new DeviceError('NVS 读取不完整')
  const { bytes, offsets } = updateOta(original, url)
  if (!offsets.length) {
    log('OTA 地址已一致，无需写入')
    return
  }
  log('已更新 wifi/ota_url，共需写入 ' + offsets.length + ' 个扇区')
  const attempted = []
  try {
    for (const pos of offsets) {
      progress(attempted.length, offsets.length)
      log('写入扇区 ' + hex(offset + pos))
      attempted.push(pos)
      await writeSector(loader, offset + pos, bytes.slice(pos, pos + sector))
    }
    progress(offsets.length, offsets.length)
    log('正在回读并比对整个 NVS 分区')
    if (!equal(await loader.readFlash(offset, size), bytes)) throw new DeviceError('回读不一致')
    log('校验通过，OTA 地址与其他配置均符合预期')
  } catch {
    log('写入或回读失败，正在恢复原始扇区')
    try {
      for (const pos of attempted.reverse()) {
        await writeSector(loader, offset + pos, original.slice(pos, pos + sector))
      }
      if (!equal(await loader.readFlash(offset, size), original)) throw new Error()
    } catch {
      throw new DeviceError('写入失败，未能确认恢复。请检查连接及设备设置，切勿继续盲写')
    }
    throw new DeviceError('写入失败，已恢复并校验原始配置')
  } finally {
    original.fill(0)
    bytes.fill(0)
  }
}
