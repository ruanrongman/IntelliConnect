import request from '@/utils/request'

export async function platform(path, method = 'get', data, params) {
  const response = await request({ url: '/api/v2/open/' + path, method, data, params })
  if (!response.data.success)
    throw new Error(response.data.errorMsg || response.data.message || '操作失败')
  return response.data.data
}
