package com.gouye.app;

import com.gouye.app.AppNavigation.Page;

public final class AppNavigationTest {
    private static void expect(Page expected, Page actual) {
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        AppNavigation nav = new AppNavigation();
        expect(Page.TIME, nav.back(Page.SETTINGS));
        if (Page.SETTINGS.isTab() || Page.LOGS.isTab()) throw new AssertionError("Nested settings");
        for (Page tab : new Page[]{Page.TIME, Page.CHECKINS, Page.ASSETS}) {
            if (!tab.isTab()) throw new AssertionError("Missing settings on " + tab);
            nav.enter(tab, Page.SETTINGS);
            expect(tab, nav.back(Page.SETTINGS));
            nav.enter(Page.SETTINGS, Page.LOGS);
            expect(Page.SETTINGS, nav.back(Page.LOGS));
            nav.enter(Page.LOGS, Page.SETTINGS);
            expect(tab, nav.back(Page.SETTINGS));
            AppNavigation restored = new AppNavigation();
            restored.restore(nav.origin.name());
            expect(tab, restored.back(Page.SETTINGS));
            expect(tab, nav.back(tab));
            expect(tab, restored.start(tab.name(), false));
            expect(Page.SETTINGS, restored.start(tab.name(), true));
            expect(tab, restored.back(Page.SETTINGS));
        }
        for (String invalid : new String[]{"SETTINGS", "LOGS", "UNKNOWN", null}) {
            expect(Page.TIME, nav.start(invalid, false));
        }
        System.out.println("AppNavigationTest passed");
    }
}
