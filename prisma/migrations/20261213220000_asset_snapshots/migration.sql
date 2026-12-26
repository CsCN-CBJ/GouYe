-- CreateTable
CREATE TABLE "asset_accounts" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "user_id" INTEGER NOT NULL,
    "name" TEXT NOT NULL,
    "institution" TEXT,
    "platform" TEXT,
    "type" TEXT NOT NULL,
    "currency" TEXT NOT NULL DEFAULT 'CNY',
    "start" TEXT NOT NULL,
    "end" TEXT,
    CONSTRAINT "asset_accounts_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users" ("user_id") ON DELETE CASCADE ON UPDATE CASCADE
);

-- CreateTable
CREATE TABLE "asset_categories" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "user_id" INTEGER NOT NULL,
    "name" TEXT NOT NULL,
    "color" TEXT NOT NULL,
    "sort" INTEGER NOT NULL,
    "active" BOOLEAN NOT NULL DEFAULT true,
    CONSTRAINT "asset_categories_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users" ("user_id") ON DELETE CASCADE ON UPDATE CASCADE
);

-- CreateTable
CREATE TABLE "asset_snapshots" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "account_id" INTEGER NOT NULL,
    "date" TEXT NOT NULL,
    "as_of" DATETIME,
    "total" DECIMAL,
    "liability" DECIMAL,
    "holding_profit" DECIMAL,
    "total_profit" DECIMAL,
    "note" TEXT,
    "updated_at" DATETIME NOT NULL,
    CONSTRAINT "asset_snapshots_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "asset_accounts" ("id") ON DELETE CASCADE ON UPDATE CASCADE
);

-- CreateTable
CREATE TABLE "asset_allocations" (
    "snapshot_id" INTEGER NOT NULL,
    "category_id" INTEGER NOT NULL,
    "amount" DECIMAL NOT NULL,
    "holding_profit" DECIMAL,
    "total_profit" DECIMAL,

    PRIMARY KEY ("snapshot_id", "category_id"),
    CONSTRAINT "asset_allocations_snapshot_id_fkey" FOREIGN KEY ("snapshot_id") REFERENCES "asset_snapshots" ("id") ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT "asset_allocations_category_id_fkey" FOREIGN KEY ("category_id") REFERENCES "asset_categories" ("id") ON DELETE RESTRICT ON UPDATE CASCADE
);

-- CreateIndex
CREATE UNIQUE INDEX "asset_accounts_user_id_name_key" ON "asset_accounts"("user_id", "name");

-- CreateIndex
CREATE UNIQUE INDEX "asset_categories_user_id_name_key" ON "asset_categories"("user_id", "name");

-- CreateIndex
CREATE UNIQUE INDEX "asset_snapshots_account_id_date_key" ON "asset_snapshots"("account_id", "date");

