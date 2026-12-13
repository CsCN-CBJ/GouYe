CREATE TABLE "app_run_logs" (
    "user_id" INTEGER NOT NULL,
    "device_id" TEXT NOT NULL,
    "event_id" TEXT NOT NULL,
    "occurred_at" DATETIME NOT NULL,
    "received_at" DATETIME NOT NULL,
    "version" TEXT NOT NULL,
    "kind" TEXT NOT NULL,
    "detail" TEXT NOT NULL,
    PRIMARY KEY ("user_id", "device_id", "event_id"),
    CONSTRAINT "app_run_logs_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users" ("user_id") ON DELETE CASCADE ON UPDATE CASCADE
);
CREATE INDEX "app_run_logs_occurred_at_idx" ON "app_run_logs"("occurred_at");
