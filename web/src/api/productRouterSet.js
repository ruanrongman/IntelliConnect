import request from '@/utils/request'

export const getProductRouterSetPage = (params) =>
  request({
    url: '/api/v2/productRouterSet/page',
    method: 'get',
    params,
  })

export const getProductRouterSet = () =>
  request({
    url: '/api/v2/productRouterSet',
    method: 'get',
  })

export const postProductRouterSet = (data) =>
  request({
    url: '/api/v2/productRouterSet',
    method: 'post',
    params: { createOnly: true },
    data,
  })

export const updateProductRouterSet = (id, data) =>
  request({
    url: '/api/v2/productRouterSet',
    method: 'put',
    params: { id },
    data,
  })

export const deleteProductRouterSet = (params) =>
  request({
    url: '/api/v2/productRouterSet',
    method: 'delete',
    params,
  })
