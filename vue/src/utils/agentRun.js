/** 以已持久化运行恢复消息，草稿状态和步骤均使用服务端最新快照。 */
export function applyRunSnapshot(message, run) {
  if (!message?.run_id || !run?.run_id || String(message.run_id) !== String(run.run_id)) return false
  message.content = run.content
  message.steps = run.steps || []
  message.drafts = run.drafts || []
  message.run_status = run.status
  message.expert_count = run.expert_count
  message.tool_call_count = run.tool_call_count
  message.total_duration_ms = run.total_duration_ms
  return true
}
