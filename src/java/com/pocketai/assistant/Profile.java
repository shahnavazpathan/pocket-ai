package com.pocketai.assistant;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * "About me": facts the assistant learns about the user, grouped in sections (Personal, Computer, Family...).
 * Stored only on the phone in profile.json. The small model reads each personal-sounding message
 * after the reply is finished and adds or updates facts. Limited size so prompts stay fast.
 */
public class Profile {
    public static final int LIMIT = 2000; // characters
    private static final Pattern CUE = Pattern.compile(
            "(?i)\\b(i am|i'm|im|i was|my|mine|i have|i've|i got|i bought|i live|i work|i study|i like|i love|i hate|i prefer|i use|i support|i follow|i speak|i play|i watch|i own|i drive|i eat|" +
            "call me|remember|me (\\d+)|mera|meri|mere|mujhe|main)\\b");
    private static final List<String> QUEUE = new ArrayList<>();
    private static boolean running;

    public static synchronized JSONObject get() {
        try { String s = App.readText(App.file("profile.json")); return s == null ? new JSONObject() : new JSONObject(s); }
        catch (Exception e) { return new JSONObject(); }
    }

    public static synchronized void save(JSONObject p) {
        App.writeText(App.file("profile.json"), p.toString());
        App.emit("profile", status());
    }

    public static int used() { return promptText().length(); }

    public static JSONObject status() {
        int u = used();
        return App.obj("used", u, "limit", LIMIT, "full", u >= LIMIT, "near", u >= LIMIT * 0.8);
    }

    /** Compact text for the AI: "Computer: ram=16 GB; cpu=i7-12700". */
    public static String promptText() {
        JSONObject p = get();
        StringBuilder b = new StringBuilder();
        Iterator<String> cats = p.keys();
        while (cats.hasNext()) {
            String c = cats.next();
            JSONObject o = p.optJSONObject(c);
            if (o == null || o.length() == 0) continue;
            b.append("- ").append(c).append(": ");
            Iterator<String> ks = o.keys();
            boolean first = true;
            while (ks.hasNext()) { String k = ks.next(); if (!first) b.append("; "); b.append(k).append(" = ").append(o.optString(k)); first = false; }
            b.append("\n");
        }
        return b.toString().trim();
    }

    /** Queue a message for learning; runs when the models are idle so replies stay fast. */
    // not worth remembering: questions, requests, and passing states/plans
    private static final Pattern SKIP = Pattern.compile(
            "(?i)^\\s*(what|who|whom|whose|where|when|why|how|which|is|are|am|was|were|do|does|did|can|could|would|will|should|shall|may|kya|kaise|kab|kahan|kyun|tell|show|give|play|open|call|send|set|search|find|make|write|explain|translate|turn|stop|start|help|please)\\b" +
            "|\\?\\s*$" +
            "|\\b(i'?m|i am|im|i feel|i'm feeling|feeling) (so |very |really |a bit |little )?(hungry|thirsty|bored|tired|sleepy|sad|happy|angry|sick|busy|free|late|ready|back|here|home|outside|done|fine|ok|okay|good|bad|confused|going|coming|leaving|eating|watching|playing|working|studying|driving|walking|waiting|sorry|kidding|joking)\\b" +
            "|\\b(today|tonight|tomorrow|yesterday|right now|abhi|aaj|kal)\\b" +
            "|\\b(lagging|lags|lag|slow|broken|broke|died|dead|crashed|crashing|hanging|hangs|stuck|not working|stopped working|glitch\\w*|error|problem|issue|bug|bugs|heating|overheating)\\b" +
            "|\\bremind me\\b|\\bmy (question|answer|message|last|previous|request|mistake)\\b");
    private static final Pattern EXPLICIT = Pattern.compile("(?i)\\b(remember (that|this)|note that|don'?t forget that|yaad rakh)");

    /** Should this message go to the memory model at all? (cheap checks first, so random things aren't saved) */
    static boolean worthLearning(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (EXPLICIT.matcher(t).find()) return true;
        if (t.length() < 8 || t.length() > 400) return false;
        if (!CUE.matcher(t).find()) return false;
        return !SKIP.matcher(t).find();
    }

    public static void learnLater(String text) {
        if (!App.flag("learn", true) || !worthLearning(text)) { if (text != null) android.util.Log.i("PocketAI", "profile: skipped (not a lasting fact)"); return; }
        synchronized (QUEUE) { QUEUE.add(text); }
        App.MAIN.postDelayed(Profile::drain, 1500);
    }

    private static void drain() {
        String next;
        synchronized (QUEUE) {
            if (running || QUEUE.isEmpty()) return;
            // wait until the user's own reply is finished (and spoken), so learning never slows answers down
            boolean replying = Assistant.inFlight > 0 && System.currentTimeMillis() - Assistant.lastAsk < 180_000;
            if (replying || Llama.busy() || Llama.loading() || Llama.active() == null || Voice.muted || Speaker.isSpeaking()
                    || System.currentTimeMillis() - Assistant.lastDone < 1500) { App.MAIN.postDelayed(Profile::drain, 2000); return; }
            next = QUEUE.remove(0);
            running = true;
        }
        if (used() >= LIMIT) {
            App.emit("profile", status());
            synchronized (QUEUE) { running = false; QUEUE.clear(); }
            return;
        }
        List<String[]> msgs = new ArrayList<>();
        msgs.add(new String[]{"system",
                "You keep a memory of lasting facts about the user. Read the user's message and output ONLY JSON.\n" +
                "Format: {\"Section\":{\"key\":\"value\"}}. Sections are short Title Case words such as Personal, Work, Study, Family, " +
                "Computer, Phone, Likes, Dislikes, Health, Goals, Places, Languages. Keys are short lowercase words.\n" +
                "Save ONLY facts that will still be true next month and that the user clearly said about themself: name, age, city, job, studies, family, " +
                "devices, food/music/sport likes and dislikes, health conditions, languages, goals, preferences for how you answer. " +
                "NEVER save: questions, requests, today's plans, current mood or activity, opinions about a topic, things about the AI, or anything you have to guess. " +
                "Copy the user's own words for values. When unsure, output {}. " +
                "Facts about other people (family, friends) go in the Family or Friends section under that person, e.g. {\"Family\":{\"sister\":\"Priya, lives in Ahmedabad\"}} — never as the user's own facts. " +
                "To change a fact, reuse the same section and key. If there is nothing to remember, output {}.\n" +
                "Current memory:\n" + (promptText().isEmpty() ? "(empty)" : promptText())});
        msgs.add(new String[]{"user", "My computer has an Intel Core i7 12700 and 8 GB RAM."});
        msgs.add(new String[]{"assistant", "{\"Computer\":{\"cpu\":\"Intel Core i7-12700\",\"ram\":\"8 GB\"}}"});
        msgs.add(new String[]{"user", "I live in Surat and I work as a teacher"});
        msgs.add(new String[]{"assistant", "{\"Personal\":{\"city\":\"Surat\"},\"Work\":{\"job\":\"teacher\"}}"});
        msgs.add(new String[]{"user", "my brother Rohan lives in Pune and I love cricket"});
        msgs.add(new String[]{"assistant", "{\"Family\":{\"brother\":\"Rohan, lives in Pune\"},\"Likes\":{\"sport\":\"cricket\"}}"});
        msgs.add(new String[]{"user", "my favourite food is dhokla"});
        msgs.add(new String[]{"assistant", "{\"Likes\":{\"food\":\"dhokla\"}}"});
        msgs.add(new String[]{"user", "What is the capital of Japan?"});
        msgs.add(new String[]{"assistant", "{}"});
        msgs.add(new String[]{"user", "my phone is getting slow these days"});
        msgs.add(new String[]{"assistant", "{}"});
        msgs.add(new String[]{"user", "I think python is better than java"});
        msgs.add(new String[]{"assistant", "{}"});
        msgs.add(new String[]{"user", "I'm vegetarian and I prefer short answers"});
        msgs.add(new String[]{"assistant", "{\"Health\":{\"diet\":\"vegetarian\"},\"Preferences\":{\"answers\":\"short\"}}"});
        msgs.add(new String[]{"user", "my laptop battery is not charging"});
        msgs.add(new String[]{"assistant", "{}"});
        msgs.add(new String[]{"user", "I prefer replies in Hindi"});
        msgs.add(new String[]{"assistant", "{\"Preferences\":{\"reply language\":\"Hindi\"}}"});
        msgs.add(new String[]{"user", "I support Chennai Super Kings"});
        msgs.add(new String[]{"assistant", "{\"Likes\":{\"team\":\"Chennai Super Kings\"}}"});
        msgs.add(new String[]{"user", "I have an exam next week, my mind is blank"});
        msgs.add(new String[]{"assistant", "{}"});
        Llama.Slot slot = Llama.active();
        if (slot == null) { synchronized (QUEUE) { running = false; } return; }
        // "thinking" models (Qwen3, DeepSeek-R1...) would spend the whole budget thinking: ask them not to
        boolean thinker = slot.id.toLowerCase().matches(".*(qwen3|r1|think|reason).*");
        msgs.add(new String[]{"user", next + (thinker ? " /no_think" : "")});
        Llama.chat(slot, msgs, 400, 0f, new Llama.Stream() {
            @Override public void onText(String d) {}
            @Override public void onDone(String full, boolean ok) {
                android.util.Log.i("PocketAI", "profile model said: " + full.replaceAll("(?s)<think>.*?(</think>|$)", "").trim().replace('\n', ' '));
                try { merge(full, next); } catch (Exception e) { android.util.Log.w("PocketAI", "profile: bad JSON"); }
                synchronized (QUEUE) { running = false; }
                App.MAIN.postDelayed(Profile::drain, 500);
            }
        });
    }

    /** Every value must come from what the user actually said (stops the model inventing facts). */
    static boolean grounded(String value, String said) {
        String s = " " + said.toLowerCase().replaceAll("[^a-z0-9\u0900-\u0dff ]", " ") + " ";
        int words = 0, found = 0;
        for (String w : value.toLowerCase().replaceAll("[^a-z0-9\u0900-\u0dff ]", " ").split("\\s+")) {
            if (w.length() < 3 || w.matches("lives|live|in|the|and|with|has|have|from|works|work|is|at|of")) continue;
            words++;
            if (s.contains(w) || (w.length() > 4 && s.contains(w.substring(0, w.length() - 1)))) found++;
        }
        return words == 0 ? value.length() <= 3 && s.contains(" " + value.toLowerCase() + " ") : found * 2 >= words && found > 0;
    }
    private static final Pattern BAD_KEY = Pattern.compile("(?i)^(question|request|mood|feeling|activity|plan|today|task|query|message|topic|opinion|status|current.*|temp.*)$");

    static void merge(String reply) throws Exception { merge(reply, null); }

    /** Fixes the model's typos in names: a word that is almost one the user typed ("Karand" vs "Karan") becomes the user's word. */
    static String spellLikeUser(String value, String said) {
        String[] userWords = said.split("[^\\p{L}\\p{N}]+");
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = Pattern.compile("[\\p{L}\\p{N}]+").matcher(value);
        int last = 0;
        while (m.find()) {
            out.append(value, last, m.start());
            String w = m.group(), best = w;
            boolean exact = false;
            for (String u : userWords) if (u.equalsIgnoreCase(w)) { exact = true; break; }
            if (!exact && w.length() >= 4)
                for (String u : userWords) if (u.length() >= 3 && editDistance(u.toLowerCase(), w.toLowerCase()) == 1) { best = u; break; }
            out.append(best);
            last = m.end();
        }
        return out.append(value.substring(last)).toString();
    }

    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    static void merge(String reply, String said) throws Exception {
        reply = reply.replaceAll("(?s)<think>.*?(</think>|$)", "").replaceAll("```(json)?", "");
        int a = reply.indexOf('{'), b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) return;
        JSONObject add = new JSONObject(reply.substring(a, b + 1));
        if (add.length() == 0) return;
        JSONObject p = get();
        List<String> learned = new ArrayList<>();
        Iterator<String> cats = add.keys();
        while (cats.hasNext()) {
            String c = cats.next();
            JSONObject o = add.optJSONObject(c);
            String cat = title(c);
            if (o == null) { // flat answer like {"Age":"21"}: file it under Personal
                Object flat = add.opt(c);
                if (flat == null || flat instanceof org.json.JSONArray && ((org.json.JSONArray) flat).length() == 0) continue;
                String fv = flat instanceof org.json.JSONArray ? ((org.json.JSONArray) flat).join(", ").replace("\"", "") : String.valueOf(flat);
                o = new JSONObject().put(c.toLowerCase(), fv);
                cat = "Personal";
            }
            JSONObject cur = p.optJSONObject(cat);
            if (cur == null) { cur = new JSONObject(); p.put(cat, cur); }
            Iterator<String> ks = o.keys();
            while (ks.hasNext()) {
                String k = ks.next();
                String v = o.optString(k).trim();
                if (v.isEmpty() || v.equalsIgnoreCase("null") || v.equalsIgnoreCase("unknown") || v.length() > 120) continue;
                String key = k.toLowerCase().trim();
                if (BAD_KEY.matcher(key).find()) continue;
                if (said != null && !EXPLICIT.matcher(said).find() && !grounded(v, said)) { android.util.Log.i("PocketAI", "profile: dropped made-up " + key + "=" + v); continue; }
                if (said != null) v = spellLikeUser(v, said);
                if (!v.equals(cur.optString(key))) { cur.put(key, v); learned.add(cat + " › " + key + ": " + v); }
            }
            if (cur.length() == 0) p.remove(cat);
        }
        if (learned.isEmpty()) return;
        save(p);
        JSONObject st = status();
        st.put("learned", String.join("\n", learned));
        App.emit("profileLearned", st);
        android.util.Log.i("PocketAI", "profile learned: " + learned);
    }

    static String title(String s) {
        s = s.trim();
        if (s.isEmpty()) return "Other";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
