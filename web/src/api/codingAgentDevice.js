import request from '@/utils/request'

export const getCodingAgentDevice = (params) =>
  request({
    url: '/api/v2/codingAgentDevice',
    method: 'get',
    params,
  })

export const getCodingAgentDeviceOptions = async () => {
  const pageSize = 50
  const options = new Map()
  let pageNum = 1
  let totalPages
  do {
    const { data: result } = await getCodingAgentDevice({ pageNum, pageSize })
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '加载代理设备失败')
    }
    const { data } = result
    for (const device of data.content) {
      options.set(device.id, {
        value: device.id,
        label: `${device.id} / ${device.agentType} / ${device.pairCode}`,
      })
    }
    totalPages = (data.page ?? data).totalPages
    pageNum += 1
  } while (pageNum <= totalPages)
  return Array.from(options.values())
}

export const postCodingAgentDevice = (data) =>
  request({
    url: '/api/v2/codingAgentDevice',
    method: 'post',
    data,
  })

export const putCodingAgentDevice = (data) =>
  request({
    url: '/api/v2/codingAgentDevice',
    method: 'put',
    data,
  })

export const deleteCodingAgentDevice = (params) =>
  request({
    url: '/api/v2/codingAgentDevice',
    method: 'delete',
    params,
  })
