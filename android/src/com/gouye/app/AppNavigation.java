package com.gouye.app;

final class AppNavigation {
    enum Page {
        TIME("时间"), CHECKINS("打卡"), ASSETS("资产"), SETTINGS("设置"), LOGS("运行日志");
        final String label;
        Page(String label) { this.label=label; }
        boolean isTab() { return this==TIME || this==CHECKINS || this==ASSETS; }
    }

    Page origin=Page.TIME;

    void enter(Page from, Page to) {
        if (to==Page.SETTINGS && from.isTab()) origin=from;
    }

    void restore(String name) {
        origin=Page.TIME;
        for (Page tab:Page.values()) {
            if (tab.isTab() && tab.name().equals(name)) origin=tab;
        }
    }

    Page start(String savedTab, boolean openSettings) {
        restore(savedTab);
        return openSettings ? Page.SETTINGS : origin;
    }

    Page back(Page page) {
        if (page==Page.LOGS) return Page.SETTINGS;
        return page==Page.SETTINGS ? origin : page;
    }
}
