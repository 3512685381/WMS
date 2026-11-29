const orderComponents = { inbound: 'admin/order/Inbound', outbound: 'admin/order/Outbound' }

export function parseOrderId(value) {
  if (typeof value === 'number') {
    if (!Number.isSafeInteger(value)) return null
    value = String(value)
  }
  if (typeof value !== 'string' || !/^[1-9]\d{0,18}$/.test(value)) return null
  return BigInt(value) <= 9223372036854775807n ? value : null
}

/** 草稿只跳转到当前账号已获授权的单据页面。 */
export function orderDetailLocation(draft, pages) {
  const component = orderComponents[draft?.order_type]
  const id = parseOrderId(draft?.order_id)
  if (!component || !id) return null
  const page = pages.find((entry) => entry.component === component)
  return page ? { path: page.path, query: { orderId: id } } : null
}
