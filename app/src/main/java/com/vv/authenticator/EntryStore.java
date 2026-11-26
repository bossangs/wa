package com.vv.authenticator;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 用 SharedPreferences 保存验证器列表（JSON 数组）。
 */
public class EntryStore {

    private static final String PREFS = "authenticator";
    private static final String KEY_ENTRIES = "entries";

    private final SharedPreferences prefs;

    public EntryStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Entry> load() {
        List<Entry> list = new ArrayList<>();
        String raw = prefs.getString(KEY_ENTRIES, "[]");
        if (raw == null || raw.trim().isEmpty()) {
            return list;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) {
                    Entry e = Entry.fromJson(o);
                    if (e.secret != null && !e.secret.isEmpty()) {
                        list.add(e);
                    }
                }
            }
        } catch (JSONException ignored) {
            // 数据损坏时返回空列表
        }
        return list;
    }

    public boolean save(List<Entry> list) {
        JSONArray array = new JSONArray();
        try {
            for (Entry e : list) {
                array.put(e.toJson());
            }
        } catch (JSONException e) {
            return false;
        }
        return prefs.edit().putString(KEY_ENTRIES, array.toString()).commit();
    }

    public boolean delete(String id) {
        List<Entry> list = load();
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) {
                list.remove(i);
                removed = true;
            }
        }
        return removed && save(list);
    }

    public boolean containsSecret(String secret) {
        if (secret == null) {
            return false;
        }
        for (Entry e : load()) {
            if (secret.equalsIgnoreCase(e.secret)) {
                return true;
            }
        }
        return false;
    }
}
