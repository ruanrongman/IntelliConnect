export default [
  {
    path: '/product',
    name: 'Product',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'productPage',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'KeyOutlined',
    },
    redirect: { path: '/product' },
    children: [
      {
        path: '/product',
        name: 'subProduct',
        component: () => import('@/views/product/index.vue'),
        meta: {
          title: 'productAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productModel',
        name: 'productModel',
        component: () => import('@/views/productModelCenter/index.vue'),
        meta: {
          title: 'productModelAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productDataAdd',
        name: 'productDataAdd',
        component: () => import('@/views/productData/index.vue'),
        meta: {
          title: 'productDataAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
      {
        path: '/productFunctionAdd',
        name: 'productFunctionAdd',
        component: () => import('@/views/productFunction/index.vue'),
        meta: {
          title: 'productFunctionAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
      {
        path: '/productDeviceAdd',
        name: 'productDeviceAdd',
        component: () => import('@/views/productDevice/index.vue'),
        meta: {
          title: 'productDeviceAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
      {
        path: '/productEventAdd',
        name: 'productEventAdd',
        component: () => import('@/views/productEvent/index.vue'),
        meta: {
          title: 'productEventAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
      {
        path: '/productEventDataAdd',
        name: 'productEventDataAdd',
        component: () => import('@/views/productEventData/index.vue'),
        meta: {
          title: 'productEventDataAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
      {
        path: '/alarmEventAdd',
        name: 'alarmEventAdd',
        component: () => import('@/views/alarmEvent/index.vue'),
        meta: {
          title: 'alarmEventAdd',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
          isHidden: true,
        },
      },
    ],
  },
  {
    path: '/deviceIntegration',
    name: 'DeviceIntegration',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'deviceIntegration',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'ApiOutlined',
    },
    redirect: { path: '/productXiaoZhi' },
    children: [
      {
        path: '/productXiaoZhi',
        name: 'productXiaoZhi',
        component: () => import('@/views/productXiaoZhi/index.vue'),
        meta: {
          title: 'productXiaoZhi',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/rodak',
        name: 'Rodak',
        component: () => import('@/views/rodak/index.vue'),
        meta: {
          title: 'rodakDeviceBinding',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
  {
    path: '/ota',
    name: 'Ota',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'ota',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'CloudUploadOutlined',
    },
    redirect: { path: '/productOta' },
    children: [
      {
        path: '/productOta',
        name: 'productOta',
        component: () => import('@/views/productOta/index.vue'),
        meta: {
          title: 'productOta',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productOtaPassiveXiaoZhi',
        name: 'productOtaPassiveXiaoZhi',
        component: () => import('@/views/productOtaPassiveXiaoZhi/index.vue'),
        meta: {
          title: 'productOtaPassiveXiaoZhi',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productOtaPassive',
        name: 'productOtaPassive',
        component: () => import('@/views/productOtaPassive/index.vue'),
        meta: {
          title: 'productOtaPassive',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
  {
    path: '/agentManagement',
    name: 'AgentManagement',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'agentManagement',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'RobotOutlined',
    },
    redirect: { path: '/aiChat' },
    children: [
      {
        path: '/aiChat',
        name: 'aiChat',
        component: () => import('@/views/aiChat/index.vue'),
        meta: {
          title: 'aiChat',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/workspace',
        name: 'workspace',
        component: () => import('@/views/workspace/index.vue'),
        meta: {
          title: 'workspace',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productRole',
        name: 'productRole',
        component: () => import('@/views/productRole/index.vue'),
        meta: {
          title: 'productRole',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/agentLongMemory',
        name: 'agentLongMemory',
        component: () => import('@/views/agentLongMemory/index.vue'),
        meta: {
          title: 'agentLongMemory',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/agentMemory',
        name: 'agentMemory',
        component: () => import('@/views/productAgentMemory/index.vue'),
        meta: {
          title: 'agentMemory',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productRouterSet',
        name: 'productRouterSet',
        component: () => import('@/views/productRouterSet/index.vue'),
        meta: {
          title: 'productRouterSet',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
  {
    path: '/knowledgeAndTools',
    name: 'KnowledgeAndTools',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'knowledgeAndTools',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'BookOutlined',
    },
    redirect: { path: '/productKnowledge' },
    children: [
      {
        path: '/productKnowledge',
        name: 'productKnowledge',
        component: () => import('@/views/productKnowledge/index.vue'),
        meta: {
          title: 'productKnowledge',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/knowledgeGraphic',
        name: 'knowledgeGraphic',
        component: () => import('@/views/knowledgeGraphic/index.vue'),
        meta: {
          title: 'knowledgeGraphic',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productMcp',
        name: 'productMcp',
        component: () => import('@/views/productMcp/index.vue'),
        meta: {
          title: 'productMcp',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
  {
    path: '/productSkills',
    name: 'productSkills',
    component: () => import('@/views/productSkills/index.vue'),
    meta: {
      title: 'productSkills',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'ThunderboltOutlined',
    },
  },
  {
    path: '/timeSchedule',
    name: 'timeSchedule',
    component: () => import('@/views/timeSchedule/index.vue'),
    meta: {
      title: 'timeSchedule',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'ScheduleOutlined',
    },
  },
  {
    path: '/modelAndVoice',
    name: 'ModelAndVoice',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'modelAndVoice',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'SoundOutlined',
    },
    redirect: { path: '/llmProviderInformation' },
    children: [
      {
        path: '/llmProviderInformation',
        name: 'llmProviderInformation',
        component: () => import('@/views/llmProviderInformation/index.vue'),
        meta: {
          title: 'llmProviderInformation',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productLlmModel',
        name: 'productLlmModel',
        component: () => import('@/views/productLlmModel/index.vue'),
        meta: {
          title: 'productLlmModel',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/productAsr',
        name: 'productAsr',
        component: () => import('@/views/productAsr/index.vue'),
        meta: {
          title: 'productAsr',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
  {
    path: '/codingAgent',
    name: 'CodingAgent',
    component: () => import('@/layout/defaultRouter.vue'),
    meta: {
      title: 'codingAgent',
      auth: ['[ROLE_admin]', '[ROLE_guest]'],
      icon: 'CodeOutlined',
    },
    redirect: { path: '/codingAgentDevice' },
    children: [
      {
        path: '/codingAgentDevice',
        name: 'codingAgentDevice',
        component: () => import('@/views/codingAgentDevice/index.vue'),
        meta: {
          title: 'codingAgentDevice',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
      {
        path: '/codingAgentSession',
        name: 'codingAgentSession',
        component: () => import('@/views/codingAgentSession/index.vue'),
        meta: {
          title: 'codingAgentSession',
          auth: ['[ROLE_admin]', '[ROLE_guest]'],
        },
      },
    ],
  },
]
