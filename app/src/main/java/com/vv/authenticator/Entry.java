package com.vv.authenticator;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * 一条验证器记录。
 */
public class Entry {

    public String id;
    public String name;
    public String issuer;
    public String secret;
    public int digits;
    public int period;
    public String algorithm;

    public Entry() {
        this.id = UUID.randomUUID().toString();
        this.name = "";
        this.issuer = "";
        this.secret = "";
        this.digits = 6;
        this.period = 30;
        this.algorithm = "SHA1";
    }

    public static Entry fromJson(JSONObject o) {
        Entry e = new Entry();
        e.id = o.optString("id", UUID.randomUUID().toString());
        e.name = o.optString("name", "");
        e.issuer = o.optString("issuer", "");
        e.secret = o.optString("secret", "");
        e.digits = o.optInt("digits", 6);
        e.period = o.optInt("period", 30);
        e.algorithm = o.optString("algorithm", "SHA1");
        if (e.digits < 6 || e.digits > 8) {
            e.digits = 6;
        }
        if (e.period < 5) {
            e.period = 30;
        }
        return e;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("issuer", issuer);
        o.put("secret", secret);
        o.put("digits", digits);
        o.put("period", period);
        o.put("algorithm", algorithm);
        return o;
    }

    public String title() {
        return (name == null || name.trim().isEmpty()) ? "未命名" : name.trim();
    }
}
