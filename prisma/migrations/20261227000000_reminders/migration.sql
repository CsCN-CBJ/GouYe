-- CreateTable
CREATE TABLE "reminders" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "user_id" INTEGER NOT NULL,
    "title" TEXT NOT NULL,
    "type" TEXT NOT NULL,
    "template_id" INTEGER,
    "interval_days" INTEGER,
    "start_date" DATETIME,
    "due_date" DATETIME,
    "quantity" INTEGER,
    "daily_consumption" INTEGER NOT NULL DEFAULT 1,
    "threshold" INTEGER NOT NULL DEFAULT 3,
    "ordered" BOOLEAN NOT NULL DEFAULT false,
    "advance_days" INTEGER NOT NULL DEFAULT 0,
    "remind_time" TEXT NOT NULL DEFAULT '23:00',
    "enabled" BOOLEAN NOT NULL DEFAULT false,
    "updated_at" DATETIME NOT NULL,
    CONSTRAINT "reminders_user_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users" ("user_id") ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT "reminders_template_id_fkey" FOREIGN KEY ("template_id") REFERENCES "checkin_templates" ("id") ON DELETE RESTRICT ON UPDATE CASCADE
);

-- CreateTable
CREATE TABLE "reminder_feedback" (
    "id" TEXT NOT NULL PRIMARY KEY,
    "reminder_id" INTEGER NOT NULL,
    "occurred_at" DATETIME NOT NULL,
    "processed_at" DATETIME,
    "checkin_id" INTEGER,
    CONSTRAINT "reminder_feedback_reminder_id_fkey" FOREIGN KEY ("reminder_id") REFERENCES "reminders" ("id") ON DELETE CASCADE ON UPDATE CASCADE
);

-- CreateIndex
CREATE UNIQUE INDEX "reminders_user_id_title_key" ON "reminders"("user_id", "title");

-- CreateIndex
CREATE INDEX "reminder_feedback_reminder_id_processed_at_occurred_at_idx" ON "reminder_feedback"("reminder_id", "processed_at", "occurred_at");
