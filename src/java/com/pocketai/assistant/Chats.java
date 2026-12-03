package com.pocketai.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

/** Chat history saved on the phone: chats.json = [{id,title,time,msgs:[{role,content,action?}]}]. */
public class Chats {
    private static JSONArray cache;

    private static synchronized JSONArray all() {
        if (cache == null) cache = App.readArray("chats.json");
        return cache;
    }
    private static synchronized void save() { App.writeArray("chats.json", all()); }

    public static synchronized JSONArray summaries() {
        JSONArray out = new JSONArray(), a = all();
        for (int i = 0; i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            out.put(App.obj("id", c.optString("id"), "title", c.optString("title"), "time", c.optLong("time"),
                    "count", c.optJSONArray("msgs") == null ? 0 : c.optJSONArray("msgs").length()));
        }
        return out;
    }

    private static JSONObject find(String id) {
        JSONArray a = all();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i);
        return null;
    }

    public static synchronized JSONObject get(String id, boolean create) {
        JSONObject c = find(id);
        if (c == null && create) {
            c = App.obj("id", id, "title", id.equals("voice") ? "🎙 Voice" : "New chat", "time", System.currentTimeMillis(), "msgs", new JSONArray());
            all().put(c);
        }
        return c;
    }

    public static synchronized JSONArray messages(String id) {
        JSONObject c = find(id);
        return c == null ? new JSONArray() : c.optJSONArray("msgs");
    }

    public static synchronized void add(String id, String role, String content, JSONObject action) { add(id, role, content, action, null); }

    public static synchronized void add(String id, String role, String content, JSONObject action, JSONObject extra) {
        JSONObject c = get(id, true);
        try {
            JSONObject m = App.obj("role", role, "content", content, "time", System.currentTimeMillis());
            if (action != null) { m.put("action", true); m.put("act", action); }
            if (extra != null) { java.util.Iterator<String> it = extra.keys(); while (it.hasNext()) { String k = it.next(); m.put(k, extra.opt(k)); } }
            c.getJSONArray("msgs").put(m);
            c.put("time", System.currentTimeMillis());
            if (role.equals("user") && "New chat".equals(c.optString("title")))
                c.put("title", content.length() > 32 ? content.substring(0, 32) + "…" : content);
            JSONArray msgs = c.getJSONArray("msgs");
            if (msgs.length() > 400) { JSONArray n = new JSONArray(); for (int i = msgs.length() - 300; i < msgs.length(); i++) n.put(msgs.get(i)); c.put("msgs", n); }
        } catch (Exception ignored) {}
        save();
    }

    public static synchronized void delete(String id) {
        JSONArray a = all(), n = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!id.equals(a.optJSONObject(i).optString("id"))) n.put(a.opt(i));
        cache = n; save();
    }

    public static synchronized void clearAll() { cache = new JSONArray(); save(); }
}
