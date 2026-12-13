package com.gouye.app.usage;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.util.Log;

import com.gouye.app.sync.GouyeSync;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Only fixed labels and counters go here. Never pass payloads or exception messages. */
public final class RunLog {
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT)
            .withZone(UsageStore.REPORT_ZONE);
    private static final long WEEK = TimeUnit.DAYS.toMillis(7);

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE run_log(id TEXT PRIMARY KEY, stamp INTEGER NOT NULL, version TEXT NOT NULL,"
                + "kind TEXT NOT NULL, detail TEXT NOT NULL, scope TEXT NOT NULL, sent INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX run_stamp ON run_log(stamp)");
    }

    public static String time(long when) {
        return when <= 0 ? "暂无记录" : CLOCK.format(Instant.ofEpochMilli(when));
    }

    private static String version(Context c) {
        try {
            String name = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            if (name != null && name.matches("[0-9.]{1,24}")) return name;
        } catch (Exception ignored) { }
        return "0";
    }

    private static void prune(SQLiteDatabase db) {
        db.delete("run_log", "stamp < ?", new String[]{String.valueOf(System.currentTimeMillis() - WEEK)});
    }

    public static void add(Context context, String kind, String detail) {
        Context c = context.getApplicationContext();
        long at = System.currentTimeMillis();
        String scope = new GouyeSync(c).logScope();
        WRITER.execute(() -> {
            synchronized (UsageStore.IMPORT_LOCK) {
                try (UsageStore.Database helper = new UsageStore.Database(c)) {
                    SQLiteDatabase db = helper.getWritableDatabase();
                    prune(db);
                    db.execSQL("INSERT INTO run_log(id,stamp,version,kind,detail,scope) VALUES(?,?,?,?,?,?)",
                            new Object[]{UUID.randomUUID().toString(),at,version(c),kind,detail,scope});
                } catch (RuntimeException ignored) {
                    Log.w("Gouye", "运行日志未保存");
                }
            }
        });
    }

    public static synchronized void observe(Context context) {
        SharedPreferences p = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE);
        String version = version(context);
        boolean granted = UsageStore.hasAccess(context);
        boolean enabled = new GouyeSync(context).autoSyncEnabled();
        if (!version.equals(p.getString("version", ""))) {
            add(context, "version", "首次检测到版本 " + version);
        }
        if (!p.contains("access") || granted != p.getBoolean("access", false)) {
            add(context, "access", "检测到使用情况权限" + (granted ? "已开启" : "已关闭"));
        }
        if (!p.contains("sync") || enabled != p.getBoolean("sync", false)) {
            add(context, "switch", "自动同步" + (enabled ? "已开启" : "已关闭"));
        }
        p.edit().putBoolean("access", granted).putBoolean("sync", enabled).putString("version", version).apply();
    }

    // Reads wait for earlier events. Never wait while holding IMPORT_LOCK.
    private static <T> T read(Context c, CallableWithDb<T> work) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("请在后台读取日志");
        Callable<T> task = () -> {
            synchronized (UsageStore.IMPORT_LOCK) {
                try (UsageStore.Database helper = new UsageStore.Database(c)) {
                    SQLiteDatabase db = helper.getWritableDatabase();
                    prune(db);
                    return work.read(db);
                }
            }
        };
        return WRITER.submit(task).get(10, TimeUnit.SECONDS);
    }

    private interface CallableWithDb<T> { T read(SQLiteDatabase db) throws Exception; }

    public static JSONArray pending(Context c, String scope) throws Exception {
        return read(c, db -> {
            JSONArray rows = new JSONArray();
            try (Cursor r = db.rawQuery("SELECT id,stamp,version,kind,detail FROM run_log "
                    + "WHERE sent=0 AND scope=? ORDER BY rowid LIMIT 100", new String[]{scope})) {
                while (r.moveToNext()) rows.put(new JSONObject().put("id",r.getString(0))
                        .put("at",r.getLong(1)).put("version",r.getString(2))
                        .put("kind",r.getString(3)).put("detail",r.getString(4)));
            }
            return rows;
        });
    }

    public static void acknowledge(Context c, String scope, JSONArray batch) throws Exception {
        read(c, db -> {
            db.beginTransaction();
            try {
                for (int i=0; i<batch.length(); i++) db.execSQL("UPDATE run_log SET sent=1 WHERE id=? AND scope=?",
                        new Object[]{batch.getJSONObject(i).getString("id"),scope});
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            return true;
        });
    }

    public static final class Snapshot {
        public long background, collected, pending;
        public String lines;
    }

    public static Snapshot snapshot(Context c, boolean export) throws Exception {
        String scope = new GouyeSync(c).logScope();
        return read(c, db -> {
            Snapshot result = new Snapshot();
            StringBuilder lines = new StringBuilder();
            try (Cursor r = db.rawQuery("SELECT stamp,version,kind,detail,sent,scope FROM run_log ORDER BY rowid DESC", null)) {
                while (r.moveToNext()) {
                    long at = r.getLong(0);
                    String kind = r.getString(2);
                    if (result.background == 0 && kind.equals("background")) result.background = at;
                    if (result.collected == 0 && kind.equals("collect")) result.collected = at;
                    if (r.getInt(4)==0 && scope.equals(r.getString(5)) && !scope.isEmpty()) result.pending++;
                    if (!export && r.getPosition() >= 200) continue;
                    lines.append(time(at)).append("   v").append(r.getString(1))
                            .append(export ? "  " : "\n").append(r.getString(3)).append(export ? "\n" : "\n\n");
                }
            }
            result.lines = lines.toString();
            return result;
        });
    }
}
