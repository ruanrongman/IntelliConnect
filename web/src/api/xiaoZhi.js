import request from '@/utils/request'

const importUrl = '/api/v2/xiaozhi/otaManage/import'

export const getXiaoZhiImportTemplate = () =>
  request({ url: `${importUrl}/template`, responseType: 'blob' })

export function importXiaoZhiDevices(file) {
  const data = new FormData()
  data.append('file', file)
  return request({ url: importUrl, method: 'post', data })
}

export const getXiaoZhiConfig = () =>
  request({ url: '/api/v2/xiaozhi/otaManage/config', method: 'get' })

export const getXiaoZhiManager = (data) =>
  request({
    url: '/api/v2/xiaozhi/otaManage',
    method: 'get',
  })
export const getXiaoZhiManagerPage = (params) =>
  request({
    url: '/api/v2/xiaozhi/otaManage/page',
    method: 'get',
    params,
  })
export const getXiaoZhiManagerStats = () =>
  request({
    url: '/api/v2/xiaozhi/otaManage/stats',
    method: 'get',
  })
  export const postXiaoZhiManager = (data) =>
    request({
      url: '/api/v2/xiaozhi/otaManage',
      method: 'post',
    data
    })
  export const putXiaoZhiManager = (params) =>
        request({
            url: '/api/v2/xiaozhi/otaManage',
            method: 'put',
    params
        })
    export const deleteXiaoZhiManager = (params) =>
      request({
        url: '/api/v2/xiaozhi/otaManage',
        method: 'delete',
    params
      })
