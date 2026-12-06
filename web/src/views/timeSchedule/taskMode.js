export const taskModeOptions = [
  { value: 'remind', label: '仅提醒' },
  { value: 'execute', label: '执行命令' },
  { value: 'todo', label: '待办' },
]

export function scheduleMode(item) {
  return item.taskMode || (item.exec === true || item.exec === 'true' ? 'execute' : 'remind')
}

export function scheduleModeLabel(mode) {
  return taskModeOptions.find((option) => option.value === mode)?.label ?? mode
}
