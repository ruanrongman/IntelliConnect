export const asrOptions = [
  { value: 'dashscope', label: 'DashScope (阿里云)' },
  { value: 'dashscope-short', label: '百炼短录音识别（扩展语种）' },
  { value: 'funasr', label: 'FunASR' }
]

export const getAsrHint = (asrName) =>
  asrName === 'dashscope-short'
    ? '短录音识别要等整句话录完才开始，回复可能较慢。若目标语种支持流式识别，建议优先选择 DashScope (阿里云)。'
    : undefined
