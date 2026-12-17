import { Modal } from 'ant-design-vue'

export function confirmDeletion(target, onConfirm) {
  let shouldContinue = false

  Modal.confirm({
    title: '确认删除',
    content: `将删除${target}，是否继续？`,
    okText: '继续',
    cancelText: '取消',
    autoFocusButton: 'cancel',
    onOk() {
      shouldContinue = true
    },
    afterClose() {
      if (!shouldContinue) return
      Modal.confirm({
        title: '再次确认删除',
        content: `删除${target}后无法恢复。`,
        okText: '确认删除',
        okType: 'danger',
        cancelText: '取消',
        autoFocusButton: 'cancel',
        onOk: onConfirm,
      })
    },
  })
}
