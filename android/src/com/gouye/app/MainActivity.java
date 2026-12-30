package com.gouye.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.gouye.app.AppNavigation.Page;
import com.gouye.app.update.AppUpdater;
import com.gouye.app.sync.GouyeSync;
import com.gouye.app.usage.UsageBackupJob;
import com.gouye.app.usage.MorningUploadJob;
import com.gouye.app.usage.UsageStatistics;
import com.gouye.app.usage.UsageStatistics.Period;
import com.gouye.app.usage.UsageStore;
import com.gouye.app.usage.RunLog;
import com.gouye.app.usage.UsageTimeline;
import com.gouye.app.usage.UsageTimeline.Hour;
import com.gouye.app.usage.UsageTimeline.Session;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    static final String EXTRA_OPEN_SETTINGS = "com.gouye.app.OPEN_SETTINGS";

    private static final int PAPER = 0xfff6f8f3;
    private static final int WHITE = Color.WHITE;
    private static final int GREEN = 0xff205b49;
    private static final int INK = 0xff214438;
    private static final int MUTED = 0xff60766a;
    private static final int TINT = 0xffe8f1ea;
    private static final int LINE = 0xffdce5dd;
    private static final int NO_BAR = -1;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日");
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ExecutorService usageWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService syncWorker = Executors.newSingleThreadExecutor();
    private final LruCache<String, AppIdentity> applications = new LruCache<>(120);
    private final Set<String> desktopPackages = new HashSet<>();
    private UsageStore store;
    private AppUpdater updater;
    private GouyeSync gouyeSync;
    private final AppNavigation nav = new AppNavigation();
    private Page page = Page.TIME;
    private LocalDate statisticsDate;
    private Period statisticsPeriod = Period.DAY;
    private boolean todayTimeline;
    private boolean allowed;
    private boolean scheduled;
    private int pendingRead;

    private FrameLayout content;
    private LinearLayout navigation;
    private Button timeTab, checkinTab, assetTab;
    private CheckinPage checkins;
    private AssetPage assets;
    private TextView title;
    private Button topAction;
    private ImageButton settingsButton;
    private Button back;

    private TextView status;
    private TextView total;
    private TextView empty;
    private Button refresh;
    private Button byApp;
    private Button byTime;
    private ListView recordList;
    private TextView logSummary, logEntries;
    private Button accessButton;
    private TextView accessLabel, backfillStatus;
    private LocalDate displayedDate;
    private Period displayedPeriod;
    private boolean displayedTimeline;
    private Button datePicker, nextPeriod, grantAccess;
    private RecordAdapter adapter;
    private HourAdapter hourAdapter;
    private UsageStore.Day shownDay;
    private TextView comparison;
    private TextView chartSelection;
    private TextView rankingHeading;
    private UsageChart usageChart;

    private boolean checking;
    private boolean downloadReady;
    private String updateMessage = "";
    private TextView updateStatus;
    private Button checkUpdate;
    private Button installUpdate;
    private Button syncNow;
    private Button syncAccount;
    private Button autoSyncButton;
    private TextView syncStatus;
    private boolean syncBusy;
    private String syncMessage = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new UsageStore(this);
        updater = new AppUpdater(this);
        gouyeSync = new GouyeSync(this);
        if (state != null) {
            page = Page.valueOf(state.getString("page", "TIME"));
            nav.restore(state.getString("settingsOrigin", "TIME"));
            String date = state.getString("statisticsDate");
            if (date != null) statisticsDate = LocalDate.parse(date);
            statisticsPeriod = Period.valueOf(state.getString("statisticsPeriod", Period.DAY.name()));
            todayTimeline = state.getBoolean("todayTimeline");
            updateMessage = state.getString("updateMessage", "");
        } else {
            SharedPreferences prefs = getPreferences(MODE_PRIVATE);
            page = nav.start(prefs.getString("lastTab", Page.TIME.name()),
                    getIntent().getBooleanExtra(EXTRA_OPEN_SETTINGS, false));
            statisticsPeriod = Period.valueOf(prefs.getString("statisticsPeriod", Period.DAY.name()));
            todayTimeline = prefs.getBoolean("todayTimeline", false);
        }
        checkins = new CheckinPage(this, state, () -> showPage(false), this::openSyncAccount);
        assets = new AssetPage(this, state, () -> showPage(false), this::openSyncAccount);
        if (state==null) openReminder(getIntent());
        buildShell();
        if (state == null && android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("asked_share_notifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_share_notifications", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 131);
        }
    }

    private void openReminder(Intent intent) {
        if (!"com.gouye.app.REMINDERS".equals(intent.getAction())) return;
        if (page == Page.ASSETS) assets.clear(false);
        if (content != null && page != Page.CHECKINS) content.removeAllViews();
        page = Page.CHECKINS;
        checkins.openCalendar();
        getPreferences(MODE_PRIVATE).edit().putString("lastTab",page.name()).apply();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openReminder(intent);
    }

    private void refreshReminders() {
        ReminderService.configure(this);
        if (page != Page.CHECKINS && gouyeSync.isSignedIn())
            syncWorker.execute(() -> ReminderService.sync(getApplicationContext()));
    }

    @Override protected void onResume() {
        super.onResume();
        RunLog.observe(this);
        RunLog.add(this, "open", "应用进入前台");
        desktopPackages.clear();
        desktopPackages.add("com.miui.home");
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo launcher : getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)) {
            if (launcher.activityInfo != null) desktopPackages.add(launcher.activityInfo.packageName);
        }
        configureBackfill();
        MorningUploadJob.configure(this, true);
        refreshReminders();
        showPage(page != Page.SETTINGS);
        if (!checking) {
            updateWorker.execute(() -> {
                boolean ready = updater.hasDownloadedUpdate();
                runOnUiThread(() -> {
                    if (isDestroyed() || checking) return;
                    downloadReady = ready;
                    updateControls();
                });
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        checkins.save(state);
        assets.save(state);
        state.putString("page", page.name());
        state.putString("settingsOrigin", nav.origin.name());
        state.putString("statisticsDate", statisticsDate == null ? null : statisticsDate.toString());
        state.putString("statisticsPeriod", statisticsPeriod.name());
        state.putBoolean("todayTimeline", todayTimeline);
        state.putString("updateMessage", updateMessage);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        usageWorker.shutdown();
        updateWorker.shutdown();
        syncWorker.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (page == Page.ASSETS && assets.back()) return;
        if (page.isTab()) super.onBackPressed();
        else navigate(nav.back(page));
    }

    private void buildShell() {
        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        LinearLayout toolbar = row();
        toolbar.setPadding(dp(20), dp(12), dp(16), dp(10));
        back = button("‹", this::onBackPressed);
        back.setTextSize(26);
        back.setContentDescription("返回时间页");
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));
        LinearLayout heading = column();
        heading.addView(label("狗爷", 12, MUTED, false));
        title = label("时间", 24, INK, true);
        title.setAccessibilityHeading(true);
        addGap(heading, title, 2);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        topAction = button("", () -> {
            if (page == Page.CHECKINS) showPage(false);
            else if (page == Page.ASSETS) assets.openAccounts();
        });
        topAction.setSingleLine();
        topAction.setPadding(dp(8), 0, dp(8), 0);
        toolbar.addView(topAction);
        settingsButton = new ImageButton(this);
        settingsButton.setScaleType(ImageView.ScaleType.CENTER);
        settingsButton.setImageDrawable(new SettingsIcon(dp(22)));
        settingsButton.setOnClickListener(v -> navigate(Page.SETTINGS));
        settingsButton.setContentDescription("设置");
        settingsButton.setTooltipText("设置");
        settingsButton.setPadding(0, 0, 0, 0);
        settingsButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2217463c),
                null, shape(WHITE, 24)));
        toolbar.addView(settingsButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(toolbar);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        navigation = row();
        navigation.setBackgroundColor(WHITE);
        navigation.setPadding(dp(16),dp(6),dp(16),dp(7));
        timeTab = button("时间", () -> { if (page != Page.TIME) navigate(Page.TIME); });
        checkinTab = button("打卡", () -> { if (page != Page.CHECKINS) navigate(Page.CHECKINS); });
        assetTab = button("资产", () -> {
            if (page == Page.ASSETS) assets.home();
            else navigate(Page.ASSETS);
        });
        timeTab.setCompoundDrawablesWithIntrinsicBounds(new TabIcon(TabIcon.CLOCK,dp(19)),null,null,null);
        checkinTab.setCompoundDrawablesWithIntrinsicBounds(new TabIcon(TabIcon.CHECK,dp(19)),null,null,null);
        assetTab.setCompoundDrawablesWithIntrinsicBounds(new TabIcon(TabIcon.TREND,dp(19)),null,null,null);
        for (Button tab : new Button[]{timeTab,checkinTab,assetTab}) {
            tab.setCompoundDrawablePadding(dp(6));
            tab.setSingleLine();
            tab.setAutoSizeTextTypeUniformWithConfiguration(11,18,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
            tab.setGravity(Gravity.CENTER);
            tab.setTypeface(null, Typeface.BOLD);
            navigation.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        root.addView(navigation);
        setContentView(root);
    }

    private void navigate(Page target) {
        nav.enter(page, target);
        if (target.isTab()) getPreferences(MODE_PRIVATE).edit().putString("lastTab", target.name()).apply();
        if (page == Page.ASSETS && target != page) assets.clear(target == Page.SETTINGS);
        if (page == Page.CHECKINS && target != page) checkins.clear();
        if (page != target) content.removeAllViews();
        page = target;
        showPage(false);
    }

    private void showPage(boolean importEvents) {
        int request = ++pendingRead;
        // Only navigation replaces the page. Refresh the attached content in place.
        boolean mounted = content.getChildCount() > 0;
        boolean isAssets = page == Page.ASSETS;
        int tabs = page.isTab() ? View.VISIBLE : View.GONE;
        navigation.setVisibility(tabs);
        settingsButton.setVisibility(tabs);
        if (!isAssets) topAction.setVisibility(View.GONE);
        selectStyle(timeTab, page == Page.TIME);
        selectStyle(checkinTab, page == Page.CHECKINS);
        selectStyle(assetTab, isAssets);
        for (Button tab : new Button[]{timeTab,checkinTab,assetTab}) {
            int inset = Math.max(dp(6), (getResources().getDisplayMetrics().widthPixels - dp(32))/6 - dp(37));
            tab.setPadding(inset,0,inset,0);
        }
        if (isAssets || page == Page.CHECKINS) {
            if (importEvents && allowed) usageWorker.execute(() -> {
                try { store.importRecentEvents(); } catch (RuntimeException ignored) { }
            });
            if (page == Page.CHECKINS) {
                title.setTextSize(24);
                title.setText(page.label);
                back.setVisibility(View.GONE);
                topAction.setVisibility(View.VISIBLE);
                topAction.setText("刷新");
                checkins.show(content, gouyeSync, syncWorker, () -> !isDestroyed() && pendingRead == request);
                return;
            }
            assets.show(content, title, back, topAction, gouyeSync, syncWorker, () -> !isDestroyed() && pendingRead == request);
            return;
        }
        title.setTextSize(24);
        back.setContentDescription(page == Page.LOGS ? "返回设置" : "返回" + nav.origin.label + "页");
        back.setVisibility(page != Page.TIME ? View.VISIBLE : View.GONE);
        title.setText(page.label);
        if (page == Page.LOGS) {
            if (!mounted) showLogs();
            refreshLogs(request);
            return;
        }
        if (page == Page.SETTINGS) {
            if (!mounted) showSettings();
            accessLabel.setText(allowed ? "使用情况访问已开启" : "使用情况访问未开启");
            accessButton.setText(allowed ? "管理权限" : "去授权");
            backfillStatus.setText(backfillLabel());
            updateControls();
            updateSyncControls();
            return;
        }
        LocalDate today = LocalDate.now(UsageStore.REPORT_ZONE);
        LocalDate date = statisticsDate == null || statisticsDate.isAfter(today) ? today : statisticsDate;
        Period period = statisticsPeriod;
        boolean timeline = timelineSelected();
        boolean rebuild = !mounted || period != displayedPeriod || timeline != displayedTimeline;
        if (rebuild) { buildRecords(); updateDate(date); }
        grantAccess.setVisibility(allowed ? View.GONE : View.VISIBLE);
        refresh.setEnabled(false);
        boolean readUsage = importEvents && allowed;
        usageWorker.execute(() -> {
            try {
                if (readUsage) store.importRecentEvents();
                UsageStatistics result = store.readStatistics(period, date);
                UsageStore.Day day = timeline ? store.readDay(date) : null;
                runOnUiThread(() -> {
                    if (isDestroyed() || pendingRead != request) return;
                    // Take the current offset after the read so scrolling during a refresh wins.
                    int first = recordList.getFirstVisiblePosition();
                    View row = recordList.getChildAt(0);
                    int offset = row == null ? 0 : row.getTop();
                    updateDate(date);
                    renderStatistics(result);
                    shownDay = day;
                    if (day != null) renderTimeline(day);
                    if (row != null) recordList.setSelectionFromTop(Math.min(first, recordList.getCount()-1), offset);
                });
            } catch (RuntimeException error) {
                runOnUiThread(() -> {
                    if (isDestroyed() || pendingRead != request) return;
                    if (recordList.getCount() > 1) {
                        Toast.makeText(this, "刷新失败，已保留原记录", Toast.LENGTH_SHORT).show();
                    } else {
                        empty.setText("读取记录失败，请刷新重试");
                        empty.setVisibility(View.VISIBLE);
                    }
                    refresh.setText("重试");
                    refresh.setEnabled(true);
                });
            }
        });
    }

    private void buildRecords() {
        int headerOffset = recordList != null && recordList.getParent() == content
                && recordList.getFirstVisiblePosition() == 0 && recordList.getChildCount() > 0
                ? recordList.getChildAt(0).getTop() : 0;
        displayedPeriod = statisticsPeriod;
        displayedTimeline = timelineSelected();
        shownDay = null;
        content.removeAllViews();
        recordList = new ListView(this);
        recordList.setDivider(null);
        recordList.setClipToPadding(false);
        recordList.setPadding(dp(20), 0, dp(20), dp(24));
        recordList.setSelector(new RippleDrawable(ColorStateList.valueOf(0x17205b49), null, shape(WHITE, 12)));
        LinearLayout header = column();
        header.addView(buildStatisticsPanel());

        LinearLayout saved = row();
        status = label("正在读取手机记录…", 12, MUTED, false);
        status.setPadding(0, dp(4), dp(8), dp(4));
        saved.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        refresh = button("刷新", () -> showPage(true));
        refresh.setTextSize(13);
        refresh.setEnabled(false);
        saved.addView(refresh);
        header.addView(saved);
        grantAccess = button("开启使用情况访问权限", this::openUsagePermission);
        selectStyle(grantAccess, true);
        addGap(header, grantAccess, 4);

        if (statisticsPeriod == Period.DAY) {
            LinearLayout choices = row();
            byApp = button("应用排行", () -> changeView(false));
            byTime = button("时间线", () -> changeView(true));
            choices.addView(byApp, new LinearLayout.LayoutParams(0, dp(44), 1));
            choices.addView(byTime, new LinearLayout.LayoutParams(0, dp(44), 1));
            addGap(header, choices, 4);
            syncViewButtons();
        }
        rankingHeading = label(statisticsPeriod.days + " 天应用排行", 15, INK, true);
        rankingHeading.setAccessibilityHeading(true);
        rankingHeading.setPadding(0, dp(12), 0, dp(8));
        rankingHeading.setVisibility(statisticsPeriod == Period.DAY ? View.GONE : View.VISIBLE);
        header.addView(rankingHeading);
        empty = label("正在读取记录…", 14, MUTED, false);
        empty.setPadding(0, dp(12), 0, dp(12));
        header.addView(empty);
        recordList.addHeaderView(header, null, false);
        adapter = new RecordAdapter();
        hourAdapter = new HourAdapter();
        recordList.setAdapter(timelineSelected() ? hourAdapter : adapter);
        recordList.setOnItemClickListener((parent, view, position, id) -> {
            Object value = parent.getItemAtPosition(position);
            if (value instanceof Hour && shownDay != null) showHour((Hour) value, shownDay.date);
        });
        content.addView(recordList, new FrameLayout.LayoutParams(-1, -1));
        if (headerOffset != 0) recordList.setSelectionFromTop(0, headerOffset);
    }

    private void updateDate(LocalDate date) {
        displayedDate = date;
        datePicker.setText(periodLabel(statisticsPeriod, date) + "  ⌄");
        nextPeriod.setEnabled(date.isBefore(LocalDate.now(UsageStore.REPORT_ZONE)));
        nextPeriod.setAlpha(nextPeriod.isEnabled() ? 1f : 0.38f);
    }

    private View buildStatisticsPanel() {
        LinearLayout panel = column();
        LinearLayout periods = row();
        periods.setPadding(dp(4), dp(4), dp(4), dp(4));
        periods.setBackground(shape(TINT, 14));
        for (Period item : Period.values()) {
            Button option = button(item.label, () -> {
                if (statisticsPeriod == item) return;
                statisticsPeriod = item;
                getPreferences(MODE_PRIVATE).edit().putString("statisticsPeriod", item.name()).apply();
                showPage(false);
            });
            option.setSelected(item == statisticsPeriod);
            option.setTextColor(item == statisticsPeriod ? INK : MUTED);
            option.setBackground(new RippleDrawable(ColorStateList.valueOf(0x17205b49),
                    shape(item == statisticsPeriod ? WHITE : Color.TRANSPARENT, 10), shape(WHITE, 10)));
            periods.addView(option, new LinearLayout.LayoutParams(0, dp(44), 1));
        }
        panel.addView(periods);
        LinearLayout dates = row();
        Button previous = button("‹", () -> openStatistics(statisticsPeriod.shift(displayedDate, -1)));
        previous.setContentDescription("上一个统计时段");
        previous.setTextSize(22);
        nextPeriod = button("›", () -> openStatistics(statisticsPeriod.shift(displayedDate, 1)));
        nextPeriod.setContentDescription("下一个统计时段");
        nextPeriod.setTextSize(22);
        dates.addView(previous, new LinearLayout.LayoutParams(dp(44), dp(48)));
        datePicker = button("", () -> pickDate(displayedDate, this::openStatistics));
        datePicker.setTextSize(14);
        dates.addView(datePicker, new LinearLayout.LayoutParams(0, dp(48), 1));
        dates.addView(nextPeriod, new LinearLayout.LayoutParams(dp(44), dp(48)));
        addGap(panel, dates, 4);

        LinearLayout card = column();
        card.setPadding(dp(16), dp(14), dp(16), dp(12));
        card.setBackground(shape(WHITE, 20));
        TextView summaryHeading = label(statisticsPeriod == Period.DAY ? "已记录使用时长" : "日均使用时长", 13, MUTED, false);
        card.addView(summaryHeading);
        total = label("—", 28, INK, true);
        addGap(card, total, 2);
        comparison = label("", 12, MUTED, false);
        comparison.setVisibility(View.GONE);
        addGap(card, comparison, 4);
        usageChart = new UsageChart(this, GREEN, MUTED, LINE);
        LinearLayout.LayoutParams chartSize = new LinearLayout.LayoutParams(-1, dp(124));
        chartSize.topMargin = dp(6);
        card.addView(usageChart, chartSize);
        chartSelection = label("每小时使用时长", 12, MUTED, false);
        addGap(card, chartSelection, 4);
        panel.addView(card);
        return panel;
    }

    private static String periodLabel(Period period, LocalDate date) {
        if (period == Period.DAY) return date.equals(LocalDate.now(UsageStore.REPORT_ZONE))
                ? "今天 · " + DATE.format(date) : FULL_DATE.format(date);
        if (date.equals(LocalDate.now(UsageStore.REPORT_ZONE))) return "近 " + period.days + " 天";
        return DATE.format(period.start(date)) + "–" + DATE.format(date);
    }

    private void openStatistics(LocalDate date) {
        LocalDate today = LocalDate.now(UsageStore.REPORT_ZONE);
        statisticsDate = date.isBefore(today) ? date : null;
        showPage(false);
    }

    private void renderStatistics(UsageStatistics data) {
        empty.setVisibility(View.GONE);
        status.setText(savedLabel(data.importedThrough));
        refresh.setText("刷新");
        refresh.setEnabled(allowed);
        boolean hasRecords = data.recordedBuckets > 0;
        boolean daily = data.period == Period.DAY;
        long displayed = daily ? data.total : data.dailyAverage;
        String amount = displayed == 0 ? "0分" : duration(displayed);
        total.setText(!hasRecords ? "—" : amount);
        String compared = "";
        if (data.difference != null) {
            String earlier = daily ? "较昨日同期" : "较上周期日均";
            if (data.difference == 0) compared = earlier + "持平";
            else compared = earlier + (data.difference > 0 ? "增加" : "减少") + duration(Math.abs(data.difference));
        } else if (!daily && hasRecords && data.recordedBuckets < data.period.days) {
            compared = "按 " + data.recordedBuckets + " 天记录计算";
        }
        comparison.setText(compared);
        comparison.setVisibility(compared.isEmpty() ? View.GONE : View.VISIBLE);
        chartSelection.setText(!hasRecords ? "该时段暂无使用记录"
                : daily ? "每小时使用时长" : "每日使用时长 · 横线为日均");
        usageChart.show(data, index -> {
            String time = data.period == Period.DAY
                    ? clockRange(data.startDate.atStartOfDay(UsageStore.REPORT_ZONE).toInstant().toEpochMilli()
                            + index * UsageStatistics.HOUR,
                            data.startDate.atStartOfDay(UsageStore.REPORT_ZONE).toInstant().toEpochMilli()
                            + (index + 1) * UsageStatistics.HOUR, data.startDate, CLOCK)
                    : DATE.format(data.startDate.plusDays(index));
            String value = !data.recorded[index] ? "暂无记录"
                    : data.buckets[index] == 0 ? "0分" : duration(data.buckets[index]);
            chartSelection.setText(time + " · " + value);
            chartSelection.setVisibility(View.VISIBLE);
        });

        List<Map.Entry<String, Long>> apps = new ArrayList<>(data.apps.entrySet());
        apps.sort((a, b) -> {
            int rank = Long.compare(b.getValue(), a.getValue());
            return rank == 0 ? a.getKey().compareTo(b.getKey()) : rank;
        });
        List<RecordRow> rows = new ArrayList<>(apps.size());
        long max = apps.isEmpty() ? 1 : apps.get(0).getValue();
        for (Map.Entry<String, Long> app : apps) {
            int bar = (int) (app.getValue() * 1000 / max);
            rows.add(new RecordRow(appIdentity(app.getKey()).label, "", duration(app.getValue()),
                    bar, app.getKey()));
        }
        empty.setText("该时段暂无使用记录");
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        rankingHeading.setVisibility(daily || rows.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.replace(rows);
    }

    private void renderTimeline(UsageStore.Day day) {
        long from = day.date.atStartOfDay(UsageStore.REPORT_ZONE).toInstant().toEpochMilli();
        long end = day.date.plusDays(1).atStartOfDay(UsageStore.REPORT_ZONE).toInstant().toEpochMilli();
        List<Hour> hours = day.sessions.isEmpty() ? Collections.emptyList()
                : UsageTimeline.hourlySummary(day.sessions, from, end,
                        Math.min(day.importedThrough, System.currentTimeMillis()), desktopPackages);
        hourAdapter.replace(day.date, hours);
    }

    private void showHour(Hour hour, LocalDate date) {
        if (hour.sessions.isEmpty()) return;
        List<RecordRow> details = new ArrayList<>();
        List<RecordRow> main = new ArrayList<>();
        for (Session session : UsageTimeline.joinedForDisplay(hour.sessions)) {
            RecordRow row = new RecordRow(appIdentity(session.app).label,
                    clockRange(session.start, session.end, date, SECONDS), duration(session.duration()),
                    NO_BAR, session.app);
            details.add(row);
            if (session.duration() >= UsageTimeline.SHORT_SESSION_MILLIS) main.add(row);
        }
        LinearLayout body = column();
        body.setPadding(dp(20), 0, dp(20), 0);
        Switch all = new Switch(this);
        all.setText("显示所有片段");
        all.setTextColor(INK);
        all.setMinHeight(dp(44));
        body.addView(all);
        TextView emptyDetails = label("该时段都是短记录", 14, MUTED, false);
        emptyDetails.setVisibility(View.GONE);
        body.addView(emptyDetails);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setNestedScrollingEnabled(true);
        RecordAdapter rows = new RecordAdapter();
        list.setAdapter(rows);
        int height = Math.min(400, Math.max(120, getResources().getConfiguration().screenHeightDp - 225));
        body.addView(list, new LinearLayout.LayoutParams(-1, dp(height)));
        all.setVisibility(main.size() == details.size() ? View.GONE : View.VISIBLE);
        all.setChecked(main.isEmpty());
        rows.replace(all.isChecked() ? details : main);
        all.setOnCheckedChangeListener((view, checked) -> {
            rows.replace(checked ? details : main);
            emptyDetails.setVisibility(!checked && main.isEmpty() ? View.VISIBLE : View.GONE);
        });
        new AlertDialog.Builder(this)
                .setTitle(clockRange(hour.start, hour.end, date, CLOCK))
                .setView(body).setPositiveButton("关闭", null).show();
    }

    private void changeView(boolean timeline) {
        if (todayTimeline == timeline) return;
        todayTimeline = timeline;
        getPreferences(MODE_PRIVATE).edit().putBoolean("todayTimeline", timeline).apply();
        showPage(false);
    }

    private boolean timelineSelected() {
        return statisticsPeriod == Period.DAY && todayTimeline;
    }

    private void syncViewButtons() {
        selectStyle(byApp, !timelineSelected());
        selectStyle(byTime, timelineSelected());
    }

    private void pickDate(LocalDate initial, Consumer<LocalDate> action) {
        LocalDate today = LocalDate.now(UsageStore.REPORT_ZONE);
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) ->
                action.accept(LocalDate.of(year, month + 1, day)),
                initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        picker.getDatePicker().setMaxDate(today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        picker.show();
    }

    private void showSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = column();
        body.setPadding(dp(20), dp(4), dp(20), dp(24));
        scroll.addView(body);

        LinearLayout capture = settingsCard("手机采集");
        accessLabel = label("", 15, MUTED, false);
        accessButton = button("", this::openUsagePermission);
        backfillStatus = label("", 14, MUTED, false);
        LinearLayout permission = row();
        permission.addView(accessLabel, new LinearLayout.LayoutParams(0, -2, 1));
        permission.addView(accessButton);
        capture.addView(permission);
        addGap(capture, backfillStatus, 4);
        addGap(capture, button("运行日志", () -> navigate(Page.LOGS)), 6);
        addGap(body, capture, 4);

        LinearLayout sync = settingsCard("远程上传");
        syncStatus = label("", 14, MUTED, false);
        addGap(sync, syncStatus, 8);
        LinearLayout syncActions = getResources().getConfiguration().fontScale > 1.3f ? column() : row();
        syncNow = button("立即同步", this::uploadToGouye);
        selectStyle(syncNow, true);
        syncAccount = button("登录 GouYe", this::openSyncAccount);
        syncActions.addView(syncNow, new LinearLayout.LayoutParams(
                syncActions.getOrientation() == LinearLayout.VERTICAL ? -1 : 0, -2, 1));
        syncActions.addView(syncAccount, new LinearLayout.LayoutParams(
                syncActions.getOrientation() == LinearLayout.VERTICAL ? -1 : 0, -2, 1));
        addGap(sync, syncActions, 8);
        autoSyncButton = button("", this::changeAutoSync);
        addGap(sync, autoSyncButton, 4);
        addGap(sync, label("开启后随时间记录上传近 7 天运行日志。", 13, MUTED, false), 4);
        addGap(sync, label("分享图片到狗爷后自动上传。允许通知后，上传失败可点通知重试。", 13, MUTED, false), 8);
        addGap(body, sync, 16);

        LinearLayout releases = settingsCard("应用更新");
        addGap(releases, label("当前版本 " + updater.versionName(), 15, MUTED, false), 8);
        LinearLayout buttons = row();
        checkUpdate = button("检查更新", this::checkForUpdate);
        selectStyle(checkUpdate, true);
        installUpdate = button("安装新版", this::openUpdateInstaller);
        buttons.addView(checkUpdate, new LinearLayout.LayoutParams(0, dp(48), 1));
        buttons.addView(installUpdate, new LinearLayout.LayoutParams(0, dp(48), 1));
        addGap(releases, buttons, 10);
        updateStatus = label("", 14, MUTED, false);
        addGap(releases, updateStatus, 6);
        addGap(body, releases, 16);
        content.addView(scroll);
    }

    private static final int EXPORT_LOG = 126;

    private void showLogs() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = column();
        body.setPadding(dp(20), dp(4), dp(20), dp(24));
        scroll.addView(body);
        LinearLayout status = settingsCard("本机状态  ·  " + updater.versionName());
        TextView summary = label("正在读取…", 14, MUTED, false);
        summary.setLineSpacing(dp(5), 1);
        addGap(status, summary, 10);
        LinearLayout actions = row();
        Button export = button("导出日志", () -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,
                            "狗爷运行日志-" + LocalDate.now(UsageStore.REPORT_ZONE) + ".txt");
            try { startActivityForResult(intent, EXPORT_LOG); }
            catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "没有可用的文件管理器", Toast.LENGTH_SHORT).show();
            }
        });
        selectStyle(export, true);
        actions.addView(export, new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(button("刷新", () -> showPage(false)), new LinearLayout.LayoutParams(0, -2, 1));
        addGap(status, actions, 12);
        addGap(body, status, 4);
        LinearLayout recent = settingsCard("最近 7 天");
        addGap(recent, label("北京时间 · 显示最近 200 条，导出包含全部", 13, MUTED, false), 4);
        TextView entries = label("", 14, INK, false);
        entries.setLineSpacing(dp(2), 1);
        entries.setTextIsSelectable(true);
        addGap(recent, entries, 14);
        addGap(body, recent, 16);
        content.addView(scroll);
        logSummary = summary;
        logEntries = entries;
    }

    private void refreshLogs(int request) {
        usageWorker.execute(() -> {
            try {
                RunLog.Snapshot log = RunLog.snapshot(this, false);
                String report = "使用情况权限    " + (UsageStore.hasAccess(this) ? "已开启" : "已关闭")
                        + "\n自动同步            " + (gouyeSync.autoSyncEnabled() ? "已开启" : "已关闭")
                        + "\n最近后台执行    " + RunLog.time(log.background)
                        + "\n最近采集完成    " + RunLog.time(log.collected)
                        + "\n最近上传成功    " + RunLog.time(gouyeSync.lastSync())
                        + "\n定时同步最早    " + MorningUploadJob.nextTask(this)
                        + "\n待上传日志        " + log.pending + " 条";
                runOnUiThread(() -> {
                    if (isDestroyed() || request != pendingRead) return;
                    logSummary.setText(report);
                    logEntries.setText(log.lines.isEmpty() ? "暂无记录" : log.lines.trim());
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != pendingRead) return;
                    if (logEntries.length() == 0) logSummary.setText("读取失败，请刷新重试");
                    else Toast.makeText(this, "刷新失败，已保留原日志", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != EXPORT_LOG || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        usageWorker.execute(() -> {
            boolean ok = false;
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException();
                String text = "狗爷运行日志 · 最近 7 天 · 北京时间\n" + RunLog.snapshot(this, true).lines;
                out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ok = true;
            } catch (Exception e) { ok = false; }
            String message = ok ? "日志已导出" : "导出失败，请重试";
            runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
        });
    }

    private void openSyncAccount() {
        if (syncBusy) return;
        LinearLayout fields = column();
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText server = syncField("HTTPS 地址", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(gouyeSync.serverForSignIn());
        EditText account = syncField("GouYe 用户名", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        account.setText(gouyeSync.username());
        EditText password = syncField("GouYe 密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fields.addView(server);
        fields.addView(account);
        fields.addView(password);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("登录 GouYe").setView(fields)
                .setNegativeButton("取消", null).setPositiveButton("登录", (ignored, action) -> {
                    String enteredServer = server.getText().toString();
                    String enteredAccount = account.getText().toString();
                    String enteredPassword = password.getText().toString();
                    password.getText().clear();
                    syncBusy = true;
                    syncMessage = "正在登录…";
                    updateSyncControls();
                    syncWorker.execute(() -> {
                        try {
                            gouyeSync.signIn(enteredServer, enteredAccount, enteredPassword);
                            finishSync("已连接，可立即同步时间记录");
                        } catch (IOException | RuntimeException error) {
                            finishSync(syncFailure(error));
                        }
                    });
                });
        if (gouyeSync.isSignedIn()) {
            dialog.setNeutralButton("退出登录", (ignored, action) -> {
                syncBusy = true;
                syncWorker.execute(() -> {
                    try { gouyeSync.signOut(); finishSync("已退出登录"); }
                    catch (IOException error) { finishSync("已退出登录，服务器撤销同步凭证未确认"); }
                });
            });
        }
        dialog.show();
    }

    private EditText syncField(String hint, int inputType) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setSingleLine();
        return field;
    }

    private void uploadToGouye() {
        if (syncBusy) return;
        syncBusy = true;
        syncMessage = "正在整理并上传记录…";
        updateSyncControls();
        syncWorker.execute(() -> {
            try {
                finishSync(gouyeSync.uploadTimeline(store));
            } catch (IOException | RuntimeException error) {
                finishSync(syncFailure(error));
            }
        });
    }

    private String syncFailure(Exception error) {
        if (error instanceof javax.net.ssl.SSLException) return "无法建立安全连接，请核对 HTTPS 地址及证书";
        if (error instanceof IOException && error.getMessage() != null) return error.getMessage();
        return "同步失败，请重试";
    }

    private void changeAutoSync() {
        if (syncBusy) return;
        boolean enable = !gouyeSync.autoSyncEnabled();
        syncBusy = true;
        updateSyncControls();
        syncWorker.execute(() -> {
            try {
                if (enable) gouyeSync.enableUsageSync();
                else gouyeSync.disableUsageSync();
            } catch (IOException error) {
                RunLog.add(this, "error", enable ? "开启自动同步失败" : "撤销同步授权未确认");
                gouyeSync.setUsageSyncStatus(enable ? syncFailure(error) : "手机已停止同步，服务器撤销未确认");
            }
            finishSync("");
        });
    }

    private void finishSync(String message) {
        RunLog.observe(this);
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            syncBusy = false;
            syncMessage = message;
            MorningUploadJob.configure(this, "设置变更");
            refreshReminders();
            updateSyncControls();
            if (page == Page.ASSETS || page == Page.CHECKINS) {
                if (!gouyeSync.isSignedIn()) Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
                showPage(false);
            }
        });
    }

    private void updateSyncControls() {
        if (page != Page.SETTINGS || syncStatus == null) return;
        boolean connected = gouyeSync.isSignedIn();
        String status = connected ? "已登录 " + gouyeSync.username() : "登录 GouYe 后可同步";
        long last = gouyeSync.lastSync();
        if (last > 0) {
            java.time.ZonedDateTime time = Instant.ofEpochMilli(last).atZone(UsageStore.REPORT_ZONE);
            status += "\n上次上传成功 " + DATE.format(time) + " " + CLOCK.format(time);
        }
        boolean enabled = gouyeSync.autoSyncEnabled();
        status += enabled ? "\n时间记录自动同步已开启" : "\n时间记录自动同步已关闭";
        String state = gouyeSync.usageSyncStatus();
        if (!state.isEmpty()) status += "\n" + state;
        if (!syncMessage.isEmpty()) status += "\n" + syncMessage;
        syncStatus.setText(status);
        syncNow.setVisibility((connected || enabled) ? View.VISIBLE : View.GONE);
        syncNow.setEnabled(!syncBusy && allowed);
        syncAccount.setText(connected ? "管理登录" : "登录 GouYe");
        syncAccount.setEnabled(!syncBusy);
        autoSyncButton.setText(enabled ? "关闭自动同步" : "开启自动同步");
        autoSyncButton.setEnabled(!syncBusy && (enabled || (connected && allowed)));
    }

    private void configureBackfill() {
        allowed = UsageStore.hasAccess(this);
        scheduled = UsageBackupJob.configure(this);
    }

    private String backfillLabel() {
        if (!allowed) return "授权后自动在后台保存";
        if (scheduled) return "约每两小时由系统择机保存";
        return "后台任务暂不可用，打开狗爷时仍会保存";
    }

    private void openUsagePermission() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (RuntimeException error) {
            Toast.makeText(this, "请在安卓设置中开启「使用情况访问权限」", Toast.LENGTH_LONG).show();
        }
    }

    private void checkForUpdate() {
        if (checking) return;
        checking = true;
        updateMessage = "正在检查更新…";
        updateControls();
        updateWorker.execute(() -> {
            String result;
            try {
                String name = updater.checkForUpdate();
                result = name == null ? "当前已是最新版本" : "已下载 " + name + "，可安装新版";
            } catch (IOException error) {
                result = error.getMessage() == null ? "检查更新失败，请重试" : error.getMessage();
            } catch (RuntimeException error) {
                result = "检查更新失败，请重试";
            }
            boolean ready = updater.hasDownloadedUpdate();
            String message = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                checking = false;
                updateMessage = message;
                downloadReady = ready;
                updateControls();
            });
        });
    }

    private void updateControls() {
        if (page != Page.SETTINGS || updateStatus == null) return;
        updateStatus.setText(updateMessage);
        updateStatus.setVisibility(updateMessage.isEmpty() ? View.GONE : View.VISIBLE);
        checkUpdate.setEnabled(!checking);
        checkUpdate.setAlpha(checking ? 0.5f : 1f);
        installUpdate.setVisibility(downloadReady ? View.VISIBLE : View.GONE);
        installUpdate.setEnabled(!checking);
    }

    private void openUpdateInstaller() {
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                updateMessage = "授权后返回，点「安装新版」继续";
                updateControls();
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            startActivity(updater.installIntent());
        } catch (IOException | RuntimeException error) {
            updateMessage = "无法打开安装界面，请再检查一次更新";
            updateControls();
        }
    }

    private AppIdentity appIdentity(String packageName) {
        AppIdentity saved = applications.get(packageName);
        if (saved != null) return saved;
        String name = packageName;
        Drawable.ConstantState icon = null;
        try {
            PackageManager packages = getPackageManager();
            ApplicationInfo app = packages.getApplicationInfo(packageName, 0);
            CharSequence label = packages.getApplicationLabel(app);
            if (!TextUtils.isEmpty(label)) name = label.toString();
            icon = packages.getApplicationIcon(app).getConstantState();
        } catch (PackageManager.NameNotFoundException | android.content.res.Resources.NotFoundException missing) {
            // Older records can refer to an app that is no longer installed.
        }
        AppIdentity identity = new AppIdentity(name, icon);
        applications.put(packageName, identity);
        return identity;
    }

    private static String savedLabel(long millis) {
        if (millis <= 0) return "暂无保存记录";
        java.time.ZonedDateTime moment = Instant.ofEpochMilli(millis).atZone(UsageStore.REPORT_ZONE);
        String when = CLOCK.format(moment);
        if (!moment.toLocalDate().equals(LocalDate.now(UsageStore.REPORT_ZONE))) when = DATE.format(moment) + " " + when;
        return "手机记录保存于 " + when;
    }

    private static String clockRange(long start, long end, LocalDate date, DateTimeFormatter clock) {
        java.time.ZonedDateTime from = Instant.ofEpochMilli(start).atZone(UsageStore.REPORT_ZONE);
        java.time.ZonedDateTime to = Instant.ofEpochMilli(end).atZone(UsageStore.REPORT_ZONE);
        return clock.format(from) + "–" + (to.toLocalDate().isAfter(date)
                ? (clock == SECONDS ? "24:00:00" : "24:00") : clock.format(to));
    }

    private static String duration(long millis) {
        long seconds = millis / 1000;
        if (seconds == 0) return "<1秒";
        if (seconds < 60) return seconds + "秒";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + "分" + (seconds % 60 == 0 ? "" : seconds % 60 + "秒");
        return minutes / 60 + "小时" + minutes % 60 + "分";
    }

    private static String summaryDuration(long millis) {
        return duration(millis + 500);
    }

    private LinearLayout settingsCard(String heading) {
        LinearLayout card = column();
        card.setBackground(shape(WHITE, 18));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(label(heading, 16, INK, true));
        return card;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private void addGap(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(view, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView value = new TextView(this);
        value.setText(text);
        value.setTextSize(size);
        value.setTextColor(color);
        value.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) value.setTypeface(null, Typeface.BOLD);
        return value;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private Button button(String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setStateListAnimator(null);
        selectStyle(button, false);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void selectStyle(Button button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? INK : MUTED);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2217463c),
                shape(selected ? TINT : Color.TRANSPARENT, 12), shape(WHITE, 12)));
    }

    private static final class AppIdentity {
        final String label;
        final Drawable.ConstantState icon;

        AppIdentity(String label, Drawable.ConstantState icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    private static final class RecordRow {
        final String label;
        final String subtitle;
        final String value;
        final int bar;
        final String app;

        RecordRow(String label, String subtitle, String value, int bar, String app) {
            this.label = label;
            this.subtitle = subtitle;
            this.value = value;
            this.bar = bar;
            this.app = app;
        }
    }

    private final class RecordAdapter extends BaseAdapter {
        private List<RecordRow> records = Collections.emptyList();

        void replace(List<RecordRow> rows) {
            records = rows;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return records.size(); }
        @Override public RecordRow getItem(int index) { return records.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int index) { return false; }

        @Override public View getView(int index, View previous, ViewGroup parent) {
            RecordCell cell = previous == null ? new RecordCell() : (RecordCell) previous;
            cell.bind(getItem(index));
            return cell;
        }
    }

    private final class HourAdapter extends BaseAdapter {
        private LocalDate date;
        private List<Hour> hours = Collections.emptyList();

        void replace(LocalDate date, List<Hour> rows) {
            this.date = date;
            hours = rows;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return hours.size(); }
        @Override public Hour getItem(int index) { return hours.get(index); }
        @Override public long getItemId(int index) { return getItem(index).start; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int index) { return getItem(index).total > 0; }

        @Override public View getView(int index, View previous, ViewGroup parent) {
            HourCell cell = previous == null ? new HourCell() : (HourCell) previous;
            cell.bind(date, getItem(index));
            return cell;
        }
    }

    private final class HourCell extends LinearLayout {
        private final LinearLayout card;
        private final LinearLayout apps;
        private final TextView time;
        private final TextView total;
        private final TextView other;
        private final TextView hourLabel;

        HourCell() {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.TOP);
            setPadding(0, dp(4), 0, dp(8));
            hourLabel = label("", 12, MUTED, false);
            hourLabel.setPadding(0, dp(13), 0, 0);
            addView(hourLabel, new LinearLayout.LayoutParams(dp(43), -2));
            card = column();
            card.setPadding(dp(14), dp(11), dp(14), dp(11));
            addView(card, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout header = row();
            time = label("", 13, INK, false);
            time.setAccessibilityHeading(true);
            header.addView(time, new LinearLayout.LayoutParams(0, -2, 1));
            total = label("", 13, GREEN, false);
            total.setPadding(dp(8), 0, 0, 0);
            header.addView(total);
            card.addView(header);
            apps = column();
            card.addView(apps);
            other = label("", 14, MUTED, false);
            addGap(card, other, 7);
        }

        void bind(LocalDate date, Hour hour) {
            boolean recorded = hour.total > 0;
            hourLabel.setText(CLOCK.format(Instant.ofEpochMilli(hour.start).atZone(UsageStore.REPORT_ZONE)));
            card.setBackground(shape(recorded ? WHITE : Color.TRANSPARENT, 14));
            time.setText(clockRange(hour.start, hour.end, date,
                    hour.end - hour.start < 60_000 ? SECONDS : CLOCK));
            time.setTextColor(recorded ? INK : MUTED);
            total.setTextColor(recorded ? GREEN : MUTED);
            total.setText(recorded ? summaryDuration(hour.total) : "无使用记录");
            apps.removeAllViews();
            other.setVisibility(hour.other > 0 ? VISIBLE : GONE);
            if (hour.other > 0) other.setText("其他 " + summaryDuration(hour.other));

            int columns = getResources().getConfiguration().screenWidthDp < 420
                    || getResources().getConfiguration().fontScale > 1.3f ? 1 : 2;
            ArrayList<Map.Entry<String, Long>> visible = new ArrayList<>(hour.mainApps.entrySet());
            for (int i = 0; i < visible.size(); i += columns) {
                LinearLayout line = row();
                for (int j = 0; j < columns; j++) {
                    int index = i + j;
                    if (index < visible.size()) {
                        Map.Entry<String, Long> usage = visible.get(index);
                        line.addView(hourApp(usage.getKey(), usage.getValue()),
                                new LinearLayout.LayoutParams(0, -2, 1));
                    } else {
                        line.addView(new View(MainActivity.this), new LinearLayout.LayoutParams(0, 0, 1));
                    }
                }
                addGap(apps, line, i == 0 ? 9 : 5);
            }
        }

        private View hourApp(String packageName, long millis) {
            AppIdentity app = appIdentity(packageName);
            LinearLayout cell = row();
            cell.setPadding(0, 0, dp(6), 0);
            AppIcon icon = new AppIcon();
            icon.bind(app);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(25), dp(25));
            size.rightMargin = dp(7);
            cell.addView(icon, size);
            LinearLayout text = column();
            TextView name = label(app.label, 14, INK, false);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(name);
            text.addView(label(summaryDuration(millis), 13, MUTED, false));
            cell.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            return cell;
        }
    }

    private final class AppIcon extends FrameLayout {
        private final ImageView icon;
        private final TextView initial;

        AppIcon() {
            super(MainActivity.this);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            icon = new ImageView(MainActivity.this);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new FrameLayout.LayoutParams(-1, -1));
            initial = label("", 14, GREEN, true);
            initial.setGravity(Gravity.CENTER);
            initial.setIncludeFontPadding(false);
            initial.setMaxLines(1);
            initial.setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            initial.setBackground(shape(TINT, 9));
            addView(initial, new FrameLayout.LayoutParams(-1, -1));
        }

        void bind(AppIdentity app) {
            boolean hasIcon = app.icon != null;
            icon.setImageDrawable(hasIcon ? app.icon.newDrawable(getResources()) : null);
            icon.setVisibility(hasIcon ? VISIBLE : GONE);
            initial.setVisibility(hasIcon ? GONE : VISIBLE);
            if (!hasIcon) initial.setText(app.label.substring(0, app.label.offsetByCodePoints(0, 1)));
        }
    }

    private final class RecordCell extends LinearLayout {
        private final TextView name;
        private final TextView subtitle;
        private final TextView trailing;
        private final AppIcon iconSlot;
        private final ProgressBar progress;

        RecordCell() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setMinimumHeight(dp(48));
            setPadding(0, dp(5), 0, dp(5));
            LinearLayout line = row();
            iconSlot = new AppIcon();
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(30), dp(30));
            iconSize.rightMargin = dp(10);
            line.addView(iconSlot, iconSize);
            LinearLayout leading = column();
            name = label("", 15, INK, false);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            leading.addView(name);
            subtitle = label("", 13, MUTED, false);
            leading.addView(subtitle);
            line.addView(leading, new LinearLayout.LayoutParams(0, -2, 1));
            trailing = label("", 13, MUTED, false);
            trailing.setPadding(dp(12), 0, 0, 0);
            line.addView(trailing);
            addView(line);
            progress = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            progress.setProgressTintList(ColorStateList.valueOf(0xff7d9f8c));
            progress.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
            progress.setMax(1000);
            LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(3));
            bar.topMargin = dp(7);
            bar.leftMargin = dp(40);
            addView(progress, bar);
        }

        void bind(RecordRow item) {
            name.setText(item.label);
            subtitle.setText(item.subtitle);
            subtitle.setVisibility(item.subtitle.isEmpty() ? GONE : VISIBLE);
            iconSlot.setVisibility(item.app == null ? GONE : VISIBLE);
            if (item.app != null) iconSlot.bind(appIdentity(item.app));
            trailing.setText(item.value);
            progress.setVisibility(item.bar == NO_BAR ? GONE : VISIBLE);
            if (item.bar != NO_BAR) progress.setProgress(item.bar);
        }
    }
}
