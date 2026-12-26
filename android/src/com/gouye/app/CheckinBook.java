package com.gouye.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

final class CheckinBook {
    final SleepLog sleep = new SleepLog();
    final List<Entry> entries = new ArrayList<>();
    final Set<String> types = new TreeSet<>();

    CheckinBook(JSONArray records, ZoneId zone) throws JSONException {
        for (int i=0; i<records.length(); i++) {
            JSONObject raw = records.getJSONObject(i);
            JSONObject template = raw.optJSONObject("template");
            String name = template == null ? "" : template.optString("name","").trim();
            if (name.isEmpty()) name="其他";
            LocalDateTime at = LocalDateTime.ofInstant(Instant.parse(raw.getString("occurred_at")), zone);
            JSONObject payload = raw.optJSONObject("payload");
            if (payload == null) payload = new JSONObject();
            String note = payload.isNull("comment") ? "" : payload.optString("comment").trim();
            if (name.equals("睡觉") || name.equals("起床")) sleep.add(at, name.equals("睡觉"), note);
            types.add(name);
            JSONObject schema = template == null ? null : template.optJSONObject("fields_schema");
            entries.add(new Entry(at,name,payload,schema,note));
        }
        entries.sort((a,b) -> b.at.compareTo(a.at));
    }

    static final class Entry {
        final LocalDateTime at;
        final String name, summary, detail;

        Entry(LocalDateTime at, String name, JSONObject data, JSONObject schema, String note) {
            this.at = at;
            this.name = name;
            List<String> lines = new ArrayList<>();
            List<String> moves = new ArrayList<>();
            int groups = 0;
            JSONArray exercises = data.optJSONArray("exercises");
            if (exercises != null) for (int i=0; i<exercises.length(); i++) {
                JSONObject e = exercises.optJSONObject(i);
                if (e == null) continue;
                String move = e.optString("name","动作");
                moves.add(move);
                lines.add(move + "  " + e.optString("body_part",""));
                JSONArray sets = e.optJSONArray("sets");
                if (sets == null) continue;
                for (int j=0; j<sets.length(); j++) {
                    JSONObject set = sets.optJSONObject(j);
                    if (set == null) continue;
                    List<String> parts = new ArrayList<>();
                    if (!set.isNull("weight")) parts.add(set.optString("weight")+set.optString("weight_unit",""));
                    if (!set.isNull("reps")) parts.add(set.optString("reps")+"次");
                    if (!parts.isEmpty()) {
                        groups++;
                        lines.add("第"+(j+1)+"组  "+String.join(" × ",parts));
                    }
                }
            }
            JSONArray fields = schema == null ? null : schema.optJSONArray("fields");
            if (fields != null) for (int i=0; i<fields.length(); i++) {
                JSONObject field = fields.optJSONObject(i);
                if (field == null) continue;
                String key = field.optString("key");
                if (key.equals("comment") || key.equals("exercises") || data.isNull(key)) continue;
                Object value=data.opt(key);
                if (value instanceof JSONObject || value instanceof JSONArray) continue;
                String shown=data.optString(key,"").trim();
                if (shown.isEmpty()) continue;
                String unit=field.optString("unit","");
                double minutes=data.optDouble(key,Double.NaN);
                if ("min".equals(unit) && minutes>=0 && Double.isFinite(minutes)) {
                    long seconds=Math.round(minutes*60);
                    shown=(seconds>=60 ? seconds/60+"分" : "")+
                            (seconds%60!=0 || seconds==0 ? seconds%60+"秒" : "钟");
                } else shown+=unit;
                lines.add(field.optString("label",key)+"  "+shown);
            }
            if (!note.isEmpty()) lines.add(note);
            summary = !moves.isEmpty() ? String.join(" · ",moves)+(groups>0?"  ·  "+groups+"组":"")
                    : lines.isEmpty() ? "" : lines.get(0);
            detail = String.join("\n",lines);
        }
    }
}
