ALTER TABLE asset_snapshots ADD COLUMN positions_complete BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE asset_snapshots ADD COLUMN trades_from TEXT;
ALTER TABLE asset_snapshots ADD COLUMN trades_to TEXT;
ALTER TABLE asset_snapshots ADD COLUMN trade_count INTEGER;
CREATE TABLE "new_asset_allocations" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "item_key" TEXT NOT NULL,
    "product_name" TEXT,
    "product_code" TEXT,
    "quantity" DECIMAL,
    "closed_on" TEXT,
    "realized_profit" DECIMAL,
    "event_key" TEXT,
    "snapshot_id" INTEGER NOT NULL,
    "category_id" INTEGER NOT NULL,
    "amount" DECIMAL NOT NULL,
    "holding_profit" DECIMAL,
    "total_profit" DECIMAL,
    CONSTRAINT "asset_allocations_snapshot_id_fkey" FOREIGN KEY ("snapshot_id") REFERENCES "asset_snapshots" ("id") ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT "asset_allocations_category_id_fkey" FOREIGN KEY ("category_id") REFERENCES "asset_categories" ("id") ON DELETE RESTRICT ON UPDATE CASCADE
);
INSERT INTO new_asset_allocations (item_key, snapshot_id, category_id, amount, holding_profit, total_profit)
SELECT 'c:' || c.name, a.snapshot_id, a.category_id, a.amount, a.holding_profit, a.total_profit
FROM asset_allocations a LEFT JOIN asset_categories c ON a.category_id=c.id;
DROP TABLE "asset_allocations";
ALTER TABLE "new_asset_allocations" RENAME TO "asset_allocations";
CREATE UNIQUE INDEX "asset_allocations_snapshot_id_item_key_key" ON "asset_allocations"("snapshot_id", "item_key");
