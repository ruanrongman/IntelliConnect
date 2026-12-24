import request from '@/utils/request'

export const queryKnowledgeGraphic = (params) => request({
  url: "/api/v2/kg/graphic",
  method: "get",
  params
})

export const queryKnowledgeGraphicReference = (params) => request({
  url: "/api/v2/kg/graphic/query",
  method: "get",
  params
})

export const uploadKnowledgeGraphicFile = (files, params, options = {}) => {
  const formData = new FormData()
  const uploadFiles = Array.isArray(files) ? files : [files]
  uploadFiles.forEach((file) => {
    formData.append('file', file)
  })
  return request({
    url: '/api/v2/kg/graphic/file',
    method: 'post',
    params,
    cancelToken: options.cancelToken,
    onUploadProgress: options.onUploadProgress,
    data: formData
  })
}

export const getKnowledgeGraphicFileProgress = (params) => request({
  url: '/api/v2/kg/graphic/file/progress',
  method: 'get',
  timeout: 10000,
  params
})

export const cancelKnowledgeGraphicFile = (params) => request({
  url: '/api/v2/kg/graphic/file/cancel',
  method: 'post',
  timeout: 8000,
  params
})

export const importKnowledgeGraphic = (file, params) => {
  const data = new FormData()
  data.append('file', file)
  return request({
    url: '/api/v2/kg/graphic/import',
    method: 'post',
    params,
    data
  })
}

export const downloadKnowledgeGraphicDataset = (params) => request({
  url: '/api/v2/kg/graphic/export',
  method: 'get',
  params,
  responseType: 'blob'
})

export const clearKnowledgeGraphic = (params) => request({
  url: '/api/v2/kg/graphic',
  method: 'delete',
  params
})

export const addKnowledgeGraphicNode = (data) => request({
  url: "/api/v2/kg/node",
  method: "post",
  data
})

export const deleteKnowledgeGraphicNode = (data) => request({
  url: "/api/v2/kg/node",
  method: "delete",
  data
})

export const updateKnowledgeGraphicNode = (data) => request({
  url: "/api/v2/kg/node",
  method: "put",
  data
})

export const getProductNodes = (params) => request({
  url: "/api/v2/kg/nodes",
  method: "get",
  params
})

export const getNodeByName = (params) => request({
  url: "/api/v2/kg/node",
  method: "get",
  params
})

export const getNodeInfo = (params) => request({
  url: "/api/v2/kg/node",
  method: "get",
  params
})

export const getNodeAttributes = (params) => request({
  url: "/api/v2/kg/attr",
  method: "get",
  params
})

export const addNodeAttribute = (data) => request({
  url: "/api/v2/kg/attr",
  method: "post",
  data
})

export const deleteNodeAttribute = (data) => request({
  url: "/api/v2/kg/attr",
  method: "delete",
  data
})

export const addRelation = (data) => request({
  url: "/api/v2/kg/relation",
  method: "post",
  data
})

export const deleteRelation = (data) => request({
  url: "/api/v2/kg/relation",
  method: "delete",
  data
})

export const updateRelation = (data) => request({
  url: "/api/v2/kg/relation",
  method: "put",
  data
})

export const getRelationByNodes = (params) => request({
  url: "/api/v2/kg/relationByNodes",
  method: "get",
  params
})

export const enableKnowledgeGraphic = (params) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...params,
      name: 'knowledge_graph.toggle',
      type: 'boolean',
      value: 'true',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph toggle',
    },
  })

export const disabledKnowledgeGraphic = (params) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...params,
      name: 'knowledge_graph.toggle',
      type: 'boolean',
      value: 'false',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph toggle',
    },
  })

export const getKnowledgeGraphicState = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.toggle',
    method: 'get',
    params
  })

export const addKnowledgeGraphicToggleConfig = (data) => request({
  url: '/api/v2/user/config',
  method: 'post',
  data: {
    ...data,
    name: 'knowledge_graph.toggle',
    type: "boolean",
    value: "false",
    defaultValue: "false",
    required: true,
    des: "Knowledge graph toggle"
  },
})

export const getKnowledgeGraphicForgetState = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.forget.toggle',
    method: 'get',
    params
  })

export const addKnowledgeGraphicForgetToggleConfig = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'post',
    data: {
      ...data,
      name: 'knowledge_graph.forget.toggle',
      type: 'boolean',
      value: 'false',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph forget toggle',
    },
  })

export const knowledgeGraphicForgetToggle = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...data,
      name: 'knowledge_graph.forget.toggle',
      type: 'boolean',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph forget toggle',
    },
  })

export const getKnowledgeGraphicForgetEpoch = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.forget.epoch',
    method: 'get',
    params
  })

export const updateKnowledgeGraphicForgetEpoch = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...data,
      name: 'knowledge_graph.forget.epoch',
      type: 'integer',
      defaultValue: '10',
      required: false,
      des: 'Knowledge graph forget epoch',
    },
  })

export const getKnowledgeGraphicNodeLimit = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.node.limit',
    method: 'get',
    params
  })

export const updateKnowledgeGraphicNodeLimit = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...data,
      name: 'knowledge_graph.node.limit',
      type: 'integer',
      defaultValue: '100',
      min: '0',
      max: '600',
      required: false,
      des: 'Knowledge graph expected node limit',
    },
  })

export const getKnowledgeGraphicNodeHardLimit = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.node.hard_limit',
    method: 'get',
    params
  })

export const updateKnowledgeGraphicNodeHardLimit = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...data,
      name: 'knowledge_graph.node.hard_limit',
      type: 'integer',
      defaultValue: '300',
      min: '0',
      max: '600',
      required: false,
      des: 'Knowledge graph hard node limit',
    },
  })

export const getKnowledgeGraphicPromptState = (params) =>
  request({
    url: '/api/v2/user/config/knowledge_graph.prompt',
    method: 'get',
    params
  })

export const addKnowledgeGraphicPromptToggleConfig = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'post',
    data: {
      ...data,
      name: 'knowledge_graph.prompt',
      type: 'boolean',
      value: 'false',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph prompt toggle',
    },
  })

export const knowledgeGraphicPromptToggle = (data) =>
  request({
    url: '/api/v2/user/config',
    method: 'put',
    data: {
      ...data,
      name: 'knowledge_graph.prompt',
      type: 'boolean',
      defaultValue: 'false',
      required: true,
      des: 'Knowledge graph prompt toggle',
    },
  })

export const getProductKnowledgeGraphicPrompt = (params) =>
  request({
    url: '/api/v2/productKnowledgeGraphicPrompt',
    method: 'get',
    params
  })

export const addProductKnowledgeGraphicPrompt = (data) =>
  request({
    url: '/api/v2/productKnowledgeGraphicPrompt',
    method: 'post',
    data
  })

export const updateProductKnowledgeGraphicPrompt = (data) =>
  request({
    url: '/api/v2/productKnowledgeGraphicPrompt',
    method: 'put',
    data
  })

export const deleteProductKnowledgeGraphicPrompt = (params) =>
  request({
    url: '/api/v2/productKnowledgeGraphicPrompt',
    method: 'delete',
    params
  })
