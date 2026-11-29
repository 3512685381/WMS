import assert from 'node:assert/strict'
import test from 'node:test'
import { orderDetailLocation, parseOrderId } from '../src/utils/orderNavigation.js'
import { applyRunSnapshot } from '../src/utils/agentRun.js'

const pages = [
  { component: 'admin/order/Inbound', path: '/admin/orders/inbound' },
  { component: 'admin/order/Outbound', path: '/admin/orders/outbound' },
]

test('AI receipt opens the authorized order directly even outside the current list page', () => {
  assert.deepEqual(orderDetailLocation({ order_type: 'outbound', order_id: 246 }, pages), {
    path: '/admin/orders/outbound', query: { orderId: '246' },
  })
  assert.deepEqual(orderDetailLocation({ order_type: 'inbound', order_id: '12' }, pages), {
    path: '/admin/orders/inbound', query: { orderId: '12' },
  })
})

test('receipts cannot invent routes or link to order pages unavailable to the user', () => {
  assert.equal(orderDetailLocation({ order_type: 'outbound', order_id: 12 }, []), null)
  assert.equal(orderDetailLocation({ order_type: 'inbound', order_id: 12 }, [pages[1]]), null)
  assert.equal(orderDetailLocation({ order_type: 'javascript:alert(1)', order_id: 12 }, pages), null)
})

test('query IDs retain Java long precision and reject malformed or repeated query parameters', () => {
  assert.equal(parseOrderId('9223372036854775807'), '9223372036854775807')
  for (const id of ['9223372036854775808', '-1', '0', '1e3', '1/submit', ['1', '2'], null, 2 ** 54]) {
    assert.equal(parseOrderId(id), null)
  }
})

test('reloading a run restores saved steps and an approved draft card', () => {
  const message = { run_id: 11, content: '本地旧文本', steps: [], drafts: [{ status: 0 }], run_status: 'error' }
  const run = {
    run_id: 11, content: '已保存的回复', status: 'success', expert_count: 1, tool_call_count: 2,
    total_duration_ms: 3210, steps: [{ event_type: 'tool_end' }], drafts: [{ order_id: 246, status: 2 }],
  }
  assert.equal(applyRunSnapshot(message, run), true)
  assert.equal(message.run_status, 'success')
  assert.equal(message.content, run.content)
  assert.deepEqual(message.steps, run.steps)
  assert.equal(message.drafts[0].status, 2)
  assert.equal(message.tool_call_count, 2)
})

test('an unrelated or missing run cannot overwrite a message', () => {
  const message = { run_id: 11, content: '保留' }
  assert.equal(applyRunSnapshot(message, { run_id: 12, content: '覆盖' }), false)
  assert.deepEqual(message, { run_id: 11, content: '保留' })
  assert.equal(applyRunSnapshot({}, {}), false)
})
