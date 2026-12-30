package com.gouye.app.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.gouye.app.usage.RunLog;
import com.gouye.app.usage.UsageStore;
import com.gouye.app.usage.UsageStore.TimelineDay;
import com.gouye.app.usage.UsageStore.ScreenEvent;
import com.gouye.app.usage.UsageStore.Window;
import java.time.LocalDate;
import com.gouye.app.usage.UsageTimeline.Session;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/** Authenticated requests from the Android app to GouYe. */
public final class GouyeSync {
    private static final String KEY_ALIAS = "gouye-user-session-v1";
    private static final Object LOCK = new Object();
    private static final DateTimeFormatter TIME = DateTimeFormatter
            .ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSXXX", Locale.ROOT).withZone(UsageStore.REPORT_ZONE);

    private final Context context;
    private final SharedPreferences account;
    private final SharedPreferences progress;

    public GouyeSync(Context context) {
        this.context = context.getApplicationContext();
        account = this.context.getSharedPreferences("gouye_account", Context.MODE_PRIVATE);
        progress = this.context.getSharedPreferences("gouye_sync_progress", Context.MODE_PRIVATE);
    }

    public boolean isSignedIn() {
        return account.contains("token") && account.getInt("user_id", 0) > 0;
    }

    public String server() {
        return account.getString("server", "");
    }

    public String serverForSignIn() {
        String savedServer = server();
        if (!savedServer.isEmpty()) return savedServer;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("sync-server.txt"), StandardCharsets.UTF_8))) {
            String configuredServer = reader.readLine();
            return configuredServer == null ? "" : configuredServer.trim();
        } catch (IOException missing) {
            return "";
        }
    }

    public String username() {
        return account.getString("username", "");
    }

    public String logScope() {
        int user = account.getInt("user_id", 0);
        return user <= 0 ? "" : channelKey(server(), user);
    }

    public long lastSync() {
        int user = account.getInt("user_id", 0);
        return user == 0 ? 0 : progress.getLong("last/" + channelKey(server(), user), 0);
    }

    public void signIn(String address, String username, String password) throws IOException {
        synchronized (LOCK) {
            String base = serverBase(address);
            if (username.trim().isEmpty() || password.isEmpty()) throw new IOException("请填写 GouYe 账号和密码");
            try {
                JSONObject login = new JSONObject().put("username", username.trim()).put("password", password);
                JSONObject data = request(base + "/api/users/login", "POST", login, null);
                JSONObject user = data.getJSONObject("user");
                int userId = user.getInt("user_id");
                String token = data.getString("token");
                if (userId <= 0 || token.isEmpty()) throw new IOException("GouYe 登录响应缺少账号信息");
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key(true));
                byte[] savedToken = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
                if (!base.equals(server()) || userId != account.getInt("user_id", 0)) forgetUsageSync();
                boolean saved = account.edit()
                        .putString("server", base)
                        .remove("explicit_logout")
                        .putString("username", user.getString("username"))
                        .putInt("user_id", userId)
                        .putString("token", Base64.encodeToString(savedToken, Base64.NO_WRAP))
                        .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                        .commit();
                if (!saved) throw new IOException("无法保存 GouYe 的登录状态");
            } catch (JSONException | GeneralSecurityException error) {
                throw new IOException("GouYe 登录状态保存失败", error);
            }
        }
    }

    public void signOut() throws IOException {
        synchronized (LOCK) {
            try { disableUsageSync(); }
            finally {
                account.edit().putBoolean("explicit_logout", true).remove("token").remove("iv").commit();
            }
        }
    }

    public boolean canUseCachedReminders() {
        return !account.getBoolean("explicit_logout", false) && !logScope().isEmpty();
    }

    public boolean autoSyncEnabled() {
        return account.getBoolean("usage_auto", account.contains("morning_token"));
    }

    public boolean canRetryUsageSync() {
        return autoSyncEnabled() && (account.contains("usage_token") || isSignedIn());
    }

    public String usageSyncStatus() {
        return progress.getString("usage_status", "");
    }

    public void setUsageSyncStatus(String value) {
        progress.edit().putString("usage_status", value).apply();
    }

    public void enableUsageSync() throws IOException {
        synchronized (LOCK) {
            if (!account.contains("usage_token")) registerUsageDevice();
            save(account.edit().putBoolean("usage_auto", true));
            RunLog.observe(context);
        }
    }

    private String deviceId() throws IOException {
        String device = progress.getString("device", null);
        if (device == null) {
            device = UUID.randomUUID().toString();
            save(progress.edit().putString("device", device));
        }
        return device;
    }

    private void registerUsageDevice() throws IOException {
        if (!isSignedIn()) throw new IOException("请重新登录 GouYe，以继续自动同步");
        try {
            JSONObject payload = new JSONObject().put("device", deviceId());
            String token = request(server() + "/api/app-usage/sync-device", "POST", payload, readToken()).getString("token");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            save(account.edit().putString("usage_token", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .putString("usage_iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .remove("morning_token").remove("morning_iv").putBoolean("usage_auto", true));
        } catch (RemoteError error) {
            if (error.status == 401) clearSession();
            throw error;
        } catch (JSONException | GeneralSecurityException error) {
            throw new IOException("无法保存时间记录同步凭证", error);
        }
    }

    private void clearUsageToken() {
        account.edit().remove("usage_token").remove("usage_iv").commit();
    }

    private void forgetUsageSync() {
        clearUsageToken();
        account.edit().remove("morning_token").remove("morning_iv").remove("usage_auto").commit();
        setUsageSyncStatus("");
    }

    public void disableUsageSync() throws IOException {
        synchronized (LOCK) {
            save(account.edit().putBoolean("usage_auto", false));
            RunLog.observe(context);
            try {
                if (account.contains("usage_token")) {
                    request(server() + "/api/app-usage/sync-revoke", "POST", new JSONObject(), usageToken());
                }
            } catch (RemoteError error) {
                if (error.status != 401) throw error;
            } finally {
                clearUsageToken();
                account.edit().remove("morning_token").remove("morning_iv").commit();
                setUsageSyncStatus("");
            }
        }
    }

    private String usageToken() throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128,
                    Base64.decode(account.getString("usage_iv", ""), Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(account.getString("usage_token", ""),
                    Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            clearUsageToken();
            throw new IOException("请重新同步时间记录", error);
        }
    }

    public void autoSync(UsageStore store, String trigger) throws IOException {
        synchronized (LOCK) {
            if (autoSyncEnabled()) syncWithLog(store, trigger);
        }
    }

    public JSONArray readAssets() throws IOException {
        return readRecords(false);
    }

    public JSONArray readCheckins() throws IOException {
        return readRecords(true);
    }

    // Personal records always use the signed-in account, never the background upload token.
    private JSONArray readRecords(boolean checkins) throws IOException {
        String base, token;
        synchronized (LOCK) {
            if (!isSignedIn()) throw new IOException("请登录 GouYe");
            base = server();
            token = readToken();
        }
        try {
            if (checkins) {
                Object entries = exchange(base + "/api/checkins", "GET", null, null, token);
                if (!(entries instanceof JSONArray)) throw new IOException("打卡记录格式有误");
                return (JSONArray) entries;
            }
            Object config = exchange(base + "/api/assets/config", "GET", null, null, token);
            Object history = exchange(base + "/api/assets/history?details=1&compare=1", "GET", null, null, token);
            if (!(config instanceof JSONObject) || !(history instanceof JSONArray))
                throw new IOException("资产记录格式有误");
            return new JSONArray().put(config).put(history);
        } catch (RemoteError error) {
            if (error.status == 401) {
                synchronized (LOCK) {
                    if (isSignedIn() && base.equals(server()) && token.equals(readToken())) clearSession();
                }
            }
            throw error;
        }
    }

    // Never grant reminder access to the write-only usage credential.
    public Object reminders(String scope, JSONObject feedback) throws IOException {
        String base, token;
        synchronized (LOCK) {
            if (!isSignedIn() || !scope.equals(logScope())) throw new IOException("请登录原账号");
            base = server() + "/api/reminders";
            token = readToken();
        }
        try {
            if (feedback == null) return exchange(base, "GET", null, null, token);
            return request(base + "/feedback", "POST", feedback, token);
        } catch (RemoteError e) {
            if (e.status == 401) {
                synchronized (LOCK) {
                    if (scope.equals(logScope()) && isSignedIn() && token.equals(readToken())) clearSession();
                }
            }
            throw e;
        }
    }

    public void uploadScreenshot(byte[] image, long sharedAt, String scope) throws IOException {
        synchronized (LOCK) {
            if (!logScope().equals(scope)) throw new IOException("请切回分享时的账号");
            if (!isSignedIn()) throw new IOException("请先登录 GouYe");
            try {
                JSONObject receipt = request(server() + "/api/screen-records/" + sharedAt, "POST", image,
                        "application/octet-stream", readToken());
                if (receipt.optString("path").isEmpty()) throw new IOException("GouYe 未确认归档结果");
            } catch (RemoteError error) {
                switch (error.status) {
                    case 401:
                        clearSession();
                        throw error;
                    case 403: throw new IOException("此账号没有截图归档权限", error);
                    case 413: throw new IOException("图片超过 8 MB", error);
                    case 415: throw new IOException("请分享 PNG、JPEG 或 WebP 图片", error);
                    case 503: throw new IOException("服务器尚未启用截图归档", error);
                    default: throw error;
                }
            }
        }
    }

    public String uploadTimeline(UsageStore store) throws IOException {
        synchronized (LOCK) { return syncWithLog(store, "手动"); }
    }

    private String failure(Exception error) {
        if (error instanceof RemoteError) {
            int status = ((RemoteError) error).status;
            return status == 401 ? "授权失效" : "服务器返回 " + status;
        }
        if (error instanceof java.net.SocketTimeoutException) return "连接超时";
        if (error instanceof javax.net.ssl.SSLException) return "安全连接失败";
        if (error instanceof java.net.UnknownHostException || error instanceof java.net.SocketException) return "网络连接失败";
        if (!UsageStore.hasAccess(context)) return "未授权使用情况访问";
        if (!isSignedIn() && !account.contains("usage_token")) return "需要重新登录";
        return error instanceof IOException ? "请求或确认失败" : "本地处理异常";
    }

    private String syncWithLog(UsageStore store, String trigger) throws IOException {
        long start = android.os.SystemClock.elapsedRealtime();
        boolean scheduled = "晨间".equals(trigger) || "午间".equals(trigger);
        RunLog.add(context, scheduled ? "background" : "sync", trigger + "同步开始");
        try {
            int days = sendDays(store, trigger, start);
            String result = days > 0 ? "已同步 " + days + " 天的时间记录" : "没有新的时间记录";
            if (days == 0) RunLog.add(context, "sync", trigger + " · " + result + " · "
                    + (android.os.SystemClock.elapsedRealtime() - start) + " 毫秒");
            return result;
        } catch (IOException | RuntimeException error) {
            RunLog.add(context, "error", trigger + "同步失败 · " + failure(error) + " · "
                    + (android.os.SystemClock.elapsedRealtime() - start) + " 毫秒");
            throw error;
        } finally {
            // An unavailable diagnostic endpoint must not turn a successful timeline upload into a retry.
            if (autoSyncEnabled() && account.contains("usage_token")) flushLogs();
        }
    }

    private void flushLogs() {
        try {
            String scope = logScope();
            if (scope.isEmpty()) return;
            for (int n = 0; n < 5; n++) {
                JSONArray batch = RunLog.pending(context, scope);
                if (batch.length() == 0) return;
                JSONObject result = request(server() + "/api/app-usage/devices/" + deviceId() + "/logs",
                        "POST", new JSONObject().put("entries", batch), usageToken());
                if (result.optInt("accepted", -1) != batch.length()
                        || !batch.getJSONObject(batch.length()-1).getString("id").equals(result.optString("last"))) {
                    throw new IOException("日志确认不匹配");
                }
                RunLog.acknowledge(context, scope, batch);
                if (batch.length() < 100) return;
            }
        } catch (Exception error) {
            RunLog.add(context, "error", "日志待补传 · " + failure(error));
        }
    }

    private int sendDays(UsageStore store, String trigger, long start) throws IOException {
        if (!UsageStore.hasAccess(context)) throw new IOException("请先开启使用情况访问权限");
        // A manual sync while automatic sync is off uses the existing account login.
        boolean automatic = autoSyncEnabled();
        if (automatic && !account.contains("usage_token")) registerUsageDevice();
        if (!automatic && !isSignedIn()) throw new IOException("请先登录 GouYe");
        String token = automatic ? usageToken() : readToken();
        String base = server();
        String channel = channelKey(base, account.getInt("user_id", 0));
        String device = deviceId();
        LocalDate today = LocalDate.now(UsageStore.REPORT_ZONE);
        LocalDate yesterday = today.minusDays(1);
        String cursorKey = "usage_pending/" + channel;
        String pending = progress.getString(cursorKey, null);
        if (pending == null) {
            pending = yesterday.toString();
            save(progress.edit().putString(cursorKey, pending));
        }
        LocalDate cursor = LocalDate.parse(pending);
        LocalDate from = cursor.isBefore(yesterday) ? cursor : yesterday;
        store.importRecentEvents();
        int done = 0;
        for (TimelineDay day : store.readTimelineDays(from, today)) {
            PendingDay next = prepareDay(day, channel);
            if (next != null) {
                try {
                    JSONObject result = request(base + "/api/app-usage/devices/" + device + "/days/" + day.date,
                            "PUT", next.payload, token);
                    String status = result.optString("status");
                    if ("stale".equals(status)) throw new IOException(day.date + " 的远程版本较新");
                    if ((!status.equals("applied") && !status.equals("duplicate"))
                            || !day.date.toString().equals(result.optString("date"))
                            || next.revision != result.optInt("revision")) {
                        throw new IOException("GouYe 返回的同步确认不匹配");
                    }
                    save(progress.edit().putString(next.key + "/ack", next.digest)
                            .putLong("last/" + channel, System.currentTimeMillis()));
                    RunLog.add(context, "upload", trigger + "已上传 " + day.date + " · " + day.sessions.size()
                            + " 段使用记录 · " + day.events.size() + " 条屏幕事件 · "
                            + (android.os.SystemClock.elapsedRealtime() - start) + " 毫秒");
                    done++;
                } catch (RemoteError error) {
                    if (error.status == 401) {
                        if (automatic) clearUsageToken();
                        else clearSession();
                    }
                    throw error;
                }
            }
            if (day.date.isBefore(today)) {
                save(progress.edit().putString(cursorKey, day.date.plusDays(1).toString()));
            }
        }
        if (lastSync() > 0) setUsageSyncStatus("");
        return done;
    }

    private PendingDay prepareDay(TimelineDay day, String channel) throws IOException {
        Map<String, String> appNames = new HashMap<>();
        try {
            JSONArray sessions = new JSONArray();
            for (Session session : day.sessions) {
                sessions.put(new JSONObject().put("package_name", session.app)
                        .put("app_name", appNames.computeIfAbsent(session.app, this::appName))
                        .put("started_at", formatTime(session.start)).put("ended_at", formatTime(session.end)));
            }
            JSONArray events = new JSONArray();
            for (ScreenEvent event : day.events) {
                events.put(new JSONObject().put("at", formatTime(event.at)).put("type", event.type));
            }
            JSONArray coverage = new JSONArray();
            for (Window window : day.coverage) {
                coverage.put(new JSONObject().put("start", formatTime(window.start)).put("end", formatTime(window.end)));
            }
            JSONObject payload = new JSONObject().put("sessions", sessions).put("timeline",
                    new JSONObject().put("through", formatTime(day.through)).put("events", events).put("coverage", coverage));
            String digest = hash(payload.toString());
            String key = channel + "/" + day.date;
            String previous = progress.getString(key + "/candidate", "");
            int revision = progress.getInt(key + "/revision", 0);
            if (!digest.equals(previous)) {
                revision++;
                save(progress.edit().putString(key + "/candidate", digest)
                        .putInt(key + "/revision", revision).remove(key + "/ack"));
            }
            if (digest.equals(progress.getString(key + "/ack", ""))) return null;
            return new PendingDay(key, day.date.toString(), digest, revision, payload.put("revision", revision));
        } catch (JSONException error) {
            throw new IOException("无法组装 " + day.date + " 的同步记录", error);
        }
    }

    private static String formatTime(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis));
    }

    private String appName(String packageName) {
        PackageManager packages = context.getPackageManager();
        try {
            ApplicationInfo app = packages.getApplicationInfo(packageName, 0);
            CharSequence label = packages.getApplicationLabel(app);
            if (label != null && label.length() > 0) return label.toString();
        } catch (PackageManager.NameNotFoundException | android.content.res.Resources.NotFoundException missing) {
            // Historical records can refer to a package that is no longer installed.
        }
        return packageName;
    }

    private void clearSession() {
        account.edit().remove("token").remove("iv").commit();
    }

    private String readToken() throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv = Base64.decode(account.getString("iv", ""), Base64.NO_WRAP);
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            byte[] encrypted = Base64.decode(account.getString("token", ""), Base64.NO_WRAP);
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            clearSession();
            throw new IOException("请重新登录 GouYe", error);
        }
    }

    private static SecretKey key(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("登录密钥不存在");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static String serverBase(String candidate) throws IOException {
        try {
            URI url = new URI(candidate.trim()).normalize();
            if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || url.getRawUserInfo() != null
                    || url.getRawQuery() != null || url.getRawFragment() != null) {
                throw new IOException("请填写 GouYe 的 HTTPS 地址");
            }
            return url.toASCIIString().replaceAll("/+$", "");
        } catch (URISyntaxException invalid) {
            throw new IOException("GouYe 地址格式无效", invalid);
        }
    }

    private static JSONObject request(String url, String method, JSONObject payload, String token) throws IOException {
        return request(url, method, payload.toString().getBytes(StandardCharsets.UTF_8),
                "application/json; charset=utf-8", token);
    }

    private static JSONObject request(String url, String method, byte[] body, String contentType, String token)
            throws IOException {
        Object data = exchange(url, method, body, contentType, token);
        if (!(data instanceof JSONObject)) throw new IOException("GouYe 返回格式有误");
        return (JSONObject) data;
    }

    private static Object exchange(String url, String method, byte[] body, String contentType, String token)
            throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(25_000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                connection.setRequestProperty("Content-Type", contentType);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int status = connection.getResponseCode();
            if (status == 401) {
                throw new RemoteError(status, token == null ? "登录失败，请核对账号或密码" : "登录已过期，请重新登录 GouYe");
            }
            if (status != 200 && status != 201) {
                if (status == 409) throw new RemoteError(status, "同一同步版本的数据冲突");
                throw new RemoteError(status, "GouYe 返回 HTTP " + status);
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream text = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    if (text.size() + count > (body == null ? 8 * 1024 * 1024 : 65536)) throw new IOException("GouYe 返回内容过大");
                    text.write(chunk, 0, count);
                }
                JSONObject result = new JSONObject(new String(text.toByteArray(), StandardCharsets.UTF_8));
                if (result.getInt("code") != 0) throw new IOException("GouYe 未确认本次请求");
                return result.get("data");
            } catch (JSONException invalid) {
                throw new IOException("GouYe 返回格式有误", invalid);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void save(SharedPreferences.Editor changes) throws IOException {
        if (!changes.commit()) throw new IOException("无法保存本次上传进度");
    }

    private static String channelKey(String base, int userId) {
        return hash(base + "/" + userId);
    }

    private static String hash(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                text.append(Character.forDigit((b & 255) >>> 4, 16));
                text.append(Character.forDigit(b & 15, 16));
            }
            return text.toString();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }

    private static final class PendingDay {
        final String key;
        final String date;
        final String digest;
        final int revision;
        final JSONObject payload;

        PendingDay(String key, String date, String digest, int revision, JSONObject payload) {
            this.key = key;
            this.date = date;
            this.digest = digest;
            this.revision = revision;
            this.payload = payload;
        }
    }

    private static final class RemoteError extends IOException {
        final int status;

        RemoteError(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
