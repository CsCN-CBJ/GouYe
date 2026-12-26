package com.gouye.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Read-only view of confirmed snapshots. Monetary calculations never use chart coordinates. */
final class AssetBook {
    static final String OTHER = "未分类";
    final Map<String,Integer> colors = new LinkedHashMap<>();
    final Map<String,List<Day>> history = new LinkedHashMap<>();

    static BigDecimal number(JSONObject row, String key) throws JSONException {
        return row.isNull(key) ? null : new BigDecimal(row.getString(key));
    }

    static String money(BigDecimal n) {
        return n == null ? "—" : String.format(Locale.US, "%,.2f", n);
    }

    static String signed(BigDecimal n) {
        return n != null && n.signum() > 0 ? "+" + money(n) : money(n);
    }

    static String percent(BigDecimal n, BigDecimal total) {
        if (n == null || total == null || total.signum() == 0) return "—";
        return n.movePointRight(2).divide(total, 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+"%";
    }

    static class Values {
        BigDecimal amount, holding, cumulative;
        BigDecimal profit(boolean lifetime) { return lifetime ? cumulative : holding; }
        void read(JSONObject row, String field) throws JSONException {
            amount = number(row,field);
            holding = number(row,"holding_profit");
            cumulative = number(row,"total_profit");
        }
    }

    static final class Category extends Values {
        int count, holdingKnown, cumulativeKnown;
        Category(JSONObject group) throws JSONException {
            amount = number(group,"amount");
            JSONObject h = group.getJSONObject("holding_profit"), t = group.getJSONObject("total_profit");
            holding = number(h,"known_sum");
            cumulative = number(t,"known_sum");
            count = group.getInt("count");
            holdingKnown = h.getInt("known");
            cumulativeKnown = t.getInt("known");
        }
        Category(BigDecimal remaining) { amount = remaining; }
        boolean partial(boolean lifetime) {
            return (lifetime ? cumulativeKnown : holdingKnown) < count;
        }
    }

    static final class Account extends Values {
        final String name, note;
        final int id;
        final BigDecimal liability;
        final Map<String,Values> parts = new LinkedHashMap<>();
        Account(JSONObject row) throws JSONException {
            name = row.getString("name");
            id = row.getInt("account_id");
            note = row.isNull("note") ? "" : row.getString("note");
            liability = number(row,"liability");
            read(row,"total");
            JSONArray allocations = row.getJSONArray("allocations");
            for (int i=0; i<allocations.length(); i++) {
                JSONObject a = allocations.getJSONObject(i);
                Values v = new Values();
                v.read(a,"amount");
                parts.put(a.getString("category"),v);
            }
            // Match GouYe: prefer the category total, otherwise aggregate open positions once.
            JSONArray products = row.optJSONArray("positions");
            Map<String,Values> byProduct = new LinkedHashMap<>();
            for (int i=0; products != null && i<products.length(); i++) {
                JSONObject p = products.getJSONObject(i);
                String key = p.getString("category");
                if (!p.isNull("closed_on") || parts.containsKey(key)) continue;
                Values v = new Values();
                v.read(p,"amount");
                Values prior = byProduct.put(key,v);
                if (prior != null) {
                    v.amount = prior.amount.add(v.amount);
                    v.holding = addIfKnown(prior.holding,v.holding);
                    v.cumulative = addIfKnown(prior.cumulative,v.cumulative);
                }
            }
            parts.putAll(byProduct);
            if (amount != null) {
                BigDecimal rest = amount;
                for (Values v : parts.values()) rest = rest.subtract(v.amount);
                if (rest.signum()>0) {
                    Values part = new Values();
                    part.amount = rest;
                    parts.put(OTHER,part);
                }
            }
        }
        private BigDecimal addIfKnown(BigDecimal a, BigDecimal b) {
            return a == null || b == null ? null : a.add(b);
        }
    }

    static final class Day {
        final LocalDate date;
        final String currency;
        final boolean complete;
        final BigDecimal amount, debt, net, change;
        final LocalDate baseline;
        final int interval;
        final List<String> missing = new ArrayList<>();
        final Map<Integer,Account> accounts = new LinkedHashMap<>();
        final Map<String,Category> groups = new LinkedHashMap<>();

        Day(LocalDate date, JSONObject s) throws JSONException {
            this.date = date;
            currency = s.getString("currency");
            complete = s.getBoolean("complete") && !s.isNull("total");
            amount = number(s,complete ? "total" : "known_assets");
            debt = number(s,"known_liability");
            net = number(s,"net_after_known_debt");
            JSONObject prior = complete ? s.optJSONObject("comparison") : null;
            baseline = prior == null ? null : LocalDate.parse(prior.getString("date"));
            interval = prior == null ? 0 : prior.getInt("days");
            change = prior == null ? null : number(prior,"change");
            JSONArray absent = s.getJSONArray("missing");
            for (int j=0; j<absent.length(); j++) missing.add(absent.getString(j));
            JSONArray rows = s.getJSONArray("groups");
            for (int j=0; j<rows.length(); j++) {
                JSONObject row = rows.getJSONObject(j);
                groups.put(row.getString("category"),new Category(row));
            }
            BigDecimal rest = number(s,"unclassified");
            if (rest != null && rest.signum()>0) groups.put(OTHER,new Category(rest));
        }

        BigDecimal value(Integer account) {
            if (account == null) return complete ? amount : null;
            Account a = accounts.get(account);
            return a == null ? null : a.amount;
        }
        String unit() { return "CNY".equals(currency) ? "元" : currency; }
    }

    AssetBook(JSONArray response) throws JSONException {
        JSONObject config = response.getJSONObject(0);
        JSONArray categories = config.getJSONArray("categories");
        JSONArray accounts = config.getJSONArray("accounts");
        Map<Integer,String> currencies = new LinkedHashMap<>();
        for (int i=0; i<accounts.length(); i++) {
            JSONObject a = accounts.getJSONObject(i);
            currencies.put(a.getInt("account_id"),a.getString("currency"));
        }
        // Config arrives in server-defined display order, including retired categories.
        for (int i=0; i<categories.length(); i++) {
            JSONObject c = categories.getJSONObject(i);
            colors.put(c.getString("name"),android.graphics.Color.parseColor(c.getString("color")));
        }
        JSONArray days = response.getJSONArray(1);
        for (int i=0; i<days.length(); i++) {
            JSONObject r = days.getJSONObject(i);
            LocalDate date = LocalDate.parse(r.getString("date"));
            JSONArray summaries = r.getJSONArray("summary"), records = r.getJSONArray("accounts");
            for (int j=0; j<summaries.length(); j++) {
                Day day = new Day(date,summaries.getJSONObject(j));
                for (int k=0; k<records.length(); k++) {
                    JSONObject a = records.getJSONObject(k);
                    int id = a.getInt("account_id");
                    if (!currencies.containsKey(id)) throw new JSONException("账户配置已更新");
                    if (day.currency.equals(currencies.get(id))) day.accounts.put(id,new Account(a));
                }
                if (day.accounts.isEmpty()) continue;
                for (String key : day.groups.keySet()) colors.putIfAbsent(key,0xffa2afa9);
                history.computeIfAbsent(day.currency,x -> new ArrayList<>()).add(day);
            }
        }
    }

    List<Day> range(String currency, int months, LocalDate today) {
        List<Day> days = new ArrayList<>();
        for (Day d : history.get(currency)) {
            if (months == 0 || !d.date.isBefore(today.minusMonths(months))) days.add(d);
        }
        return days;
    }
}
