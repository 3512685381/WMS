from decimal import Decimal
from uuid import uuid4

from sqlalchemy import text

from app.agent.tools import alert_tools, inventory_tools, order_tools
from app.agent.tools.common import ToolContext
from app.agent.tools.drafts import InboundDraft, create_inbound_draft


def context(db, admin):
    return ToolContext(db, admin, "11111111-1111-1111-1111-111111111111", 1, "op-tools")


def test_inventory_paging_uses_offset(db, admin):
    ctx = context(db, admin)
    first = inventory_tools.query_realtime_inventory(ctx, inventory_tools.InventoryQuery(limit=2))
    second = inventory_tools.query_realtime_inventory(ctx, inventory_tools.InventoryQuery(limit=2, offset=2))
    assert first["next_offset"] == 2
    assert first["truncated"] is True
    keys = lambda page: {(row["location_id"], row["product_id"], row["batch_no"]) for row in page["rows"]}
    assert keys(first).isdisjoint(keys(second))
    assert second["offset"] == 2


def test_low_stock_missing_records_are_opt_in(db, admin):
    ctx = context(db, admin)
    default = alert_tools.query_low_stock_alerts(ctx, alert_tools.LowStockArgs(limit=50))
    widened = alert_tools.query_low_stock_alerts(
        ctx, alert_tools.LowStockArgs(limit=50, include_missing=True),
    )
    assert len(widened["rows"]) > len(default["rows"])
    assert any(row["no_stock_record"] == 1 for row in widened["rows"])


def test_expiring_scope_separates_expired(db, admin):
    ctx = context(db, admin)
    expiring = alert_tools.query_expiring_alerts(ctx, alert_tools.ExpiringArgs(days=30))
    expired = alert_tools.query_expiring_alerts(ctx, alert_tools.ExpiringArgs(scope="expired"))
    both = alert_tools.query_expiring_alerts(ctx, alert_tools.ExpiringArgs(days=30, scope="all"))

    assert all(row["expiry_state"] == "expiring" for row in expiring["rows"])
    assert all(row["expiry_state"] == "expired" for row in expired["rows"])
    assert len(both["rows"]) == len(expiring["rows"]) + len(expired["rows"])


def test_replenishment_considers_pending_inbound(db, admin):
    ctx = context(db, admin)
    sku = "REPLENISH-" + uuid4().hex[:12]
    product_id = db.execute(text("""
        INSERT INTO wms_product (sku_code, name, unit, batch_managed, min_stock, max_stock)
        VALUES (:sku, '补货测试商品', '件', 0, 10, 20)
        """), {"sku": sku}).lastrowid
    db.execute(text("""
        INSERT INTO wms_inventory (warehouse_id, location_id, product_id, batch_no, quantity)
        VALUES (1, 102, :product_id, 'NO_BATCH', 2)
        """), {"product_id": product_id})
    order_id = db.execute(text("""
        INSERT INTO wms_inbound_order (order_no, warehouse_id, supplier_id, status, created_by)
        VALUES ('RK209912310001', 1, 1, 1, 1)
        """)).lastrowid
    db.execute(text("""
        INSERT INTO wms_inbound_item (order_id, warehouse_id, product_id, location_id, batch_no, quantity)
        VALUES (:order_id, 1, :product_id, 102, 'NO_BATCH', 30)
        """), {"order_id": order_id, "product_id": product_id})
    with_pending = alert_tools.suggest_replenishment(ctx, alert_tools.ReplenishArgs(keyword=sku, limit=50))
    without_pending = alert_tools.suggest_replenishment(
        ctx, alert_tools.ReplenishArgs(keyword=sku, limit=50, consider_pending_inbound=False),
    )

    pending_products = {(row["warehouse_id"], row["product_id"]) for row in with_pending["rows"]}
    all_products = {(row["warehouse_id"], row["product_id"]) for row in without_pending["rows"]}
    assert pending_products < all_products, "待入库量应把已有在途补货的商品移出建议列表"
    assert without_pending["rows"][0]["suggested_quantity"] == Decimal("18")
    assert all(row["pending_inbound_quantity"] >= 0 for row in with_pending["rows"])


def test_replenishment_suggestion_never_negative(db, admin):
    ctx = context(db, admin)
    result = alert_tools.suggest_replenishment(
        ctx, alert_tools.ReplenishArgs(limit=50, consider_pending_inbound=False),
    )
    for row in result["rows"]:
        assert row["suggested_quantity"] >= 0
        assert row["shortage"] > 0


def test_order_query_paging(db, admin):
    ctx = context(db, admin)
    first = order_tools.query_orders(ctx, order_tools.OrderQuery(limit=2))
    second = order_tools.query_orders(ctx, order_tools.OrderQuery(limit=2, offset=2))
    assert len(first["rows"]) == 2
    assert first["next_offset"] == 2
    assert {(row["order_type"], row["order_id"]) for row in first["rows"]}.isdisjoint(
        {(row["order_type"], row["order_id"]) for row in second["rows"]}
    )


def test_order_detail_includes_items(db, admin, turn):
    session, run = turn
    ctx = ToolContext(db, admin, session.id, run.id, run.operation_id)
    draft = create_inbound_draft(ctx, InboundDraft(warehouse_id=1, supplier_id=1, items=[
        {"product_id": 1, "location_id": 102, "batch_no": "B001", "quantity": "30"},
    ]))
    result = order_tools.query_orders(ctx, order_tools.OrderQuery(order_no=draft["order_no"]))
    order = result["rows"][0]
    assert order["source"] == "AI_AGENT"
    assert order["items"][0]["sku_code"] == "CHG-20W"
    assert Decimal(order["items"][0]["quantity"]) == Decimal("30.000")
