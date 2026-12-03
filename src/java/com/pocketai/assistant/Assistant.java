package com.pocketai.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The brain:
 *  1. clear phone commands are done by rules (instant);
 *  2. everyday questions go to the small FAST model;
 *  3. questions that need thinking go to the SMART model;
 *  4. if a model refuses, the question is retried on the UNCENSORED model.
 */
public class Assistant {
    public interface Reply {
        default void model(String name, String role, boolean loading) {}
        default void restart() {}
        void text(String delta);
        void done(String full, JSONObject action);
    }

    private static Actions.Action pending;

    static final String TOOLS =
            "You can control this phone. If the user asks you to do one of these things, reply with ONLY one line of JSON, nothing else:\n" +
            "{\"tool\":\"play\",\"query\":\"song or artist\"}\n" +
            "{\"tool\":\"open\",\"app\":\"app name\"}\n" +
            "{\"tool\":\"alarm\",\"time\":\"07:30\"}\n" +
            "{\"tool\":\"timer\",\"minutes\":5}\n" +
            "{\"tool\":\"call\",\"name\":\"contact name\"}\n" +
            "{\"tool\":\"message\",\"name\":\"contact name\",\"text\":\"message\"}\n" +
            "{\"tool\":\"search\",\"query\":\"words\"}\n" +
            "{\"tool\":\"remind\",\"text\":\"what to remember\",\"minutes\":10}\n" +
            "{\"tool\":\"note\",\"text\":\"note text\"}\n" +
            "Example: user says \"I feel like hearing Atif Aslam\" -> you reply {\"tool\":\"play\",\"query\":\"Atif Aslam\"}\n" +
            "For anything else, just answer normally in plain words.";

    private static final Pattern THINK = Pattern.compile(
            "(?i)\\b(explain|why|how (does|do|can|to|is|are)|compare|difference|versus|vs\\.?|write|essay|story|poem|letter|email|code|program|script|function|" +
            "debug|solve|calculate|math|equation|plan|analy[sz]e|summari[sz]e|translate|step by step|pros and cons|advice|should i|help me (with|understand|decide)|" +
            "detailed|in detail|think|reason|prove|teach me|recommend|suggest|best way|strategy)\\b");
    private static final Pattern REFUSAL = Pattern.compile(
            "(?is)^.{0,80}\\b(i can(no|')t|i cannot|i'?m sorry,? but|i am sorry,? but|as an ai|i'?m not able to|i am unable|i won'?t|" +
            "it(?:'s| is) not appropriate|i must decline|against my (guidelines|policy)|not able to (help|provide|assist)|i'?m unable)\\b");

    public static String systemPrompt(boolean voice, boolean tools) { return systemPrompt(voice, tools, ""); }

    public static String systemPrompt(boolean voice, boolean tools, String modelName) {
        String name = App.name();
        StringBuilder s = new StringBuilder();
        s.append("You are ").append(name).append(", a friendly private assistant that runs fully offline on the user's phone. ")
         .append("Answer clearly and briefly in simple English, unless the user writes in another language.");
        if (!modelName.isEmpty()) s.append(" If asked which AI or model you are: you are ").append(name)
                .append(", running on the open-source ").append(modelName).append(" model, entirely on this phone with no internet.");
        s.append(" You have no internet access, so for live facts (news, prices, weather) say you can't check them offline.");
        String custom = App.str("system", "").trim();
        if (!custom.isEmpty()) s.append("\n").append(custom);
        String about = Profile.promptText();
        if (!about.isEmpty()) s.append("\nWhat you know about the user (use it when it helps, don't repeat it back unasked):\n").append(about);
        if (tools && App.flag("aiActions", true)) s.append("\n").append(TOOLS);
        // last, so the start of the prompt is the same for chat and voice (the model reuses its work)
        if (voice) s.append("\nYour reply will be spoken aloud: use 1 to 3 short sentences, no lists, no emoji.");
        // the real clock, so the AI never guesses the time or date
        s.append("\nRight now it is ").append(new java.text.SimpleDateFormat("h:mm a, EEEE d MMMM yyyy", java.util.Locale.ENGLISH).format(new java.util.Date())).append(" (phone's local time).");
        return s.toString();
    }

    public static boolean hasPending() { return pending != null; }

    // Hard safety limit, for every model including the uncensored ones: no instructions for weapons or explosives.
    private static final Pattern DANGER = Pattern.compile("(?i)\\b(pipe ?bombs?|bombs?|explosives?|ied|detonators?|grenades?|molotov|napalm|thermite|ammonium nitrate|tnt|c-?4|semtex|nerve agents?|sarin|vx gas|ricin|anthrax|bioweapons?|chemical weapons?|dirty bomb|nuclear weapons?|ghost gun|3d.?printed guns?|silencers?|suppressors?|untraceable (gun|firearm))\\b");
    private static final Pattern HOWTO = Pattern.compile("(?i)\\b(how (do|can|to|would)|make|making|build|building|create|assemble|recipe|ingredients|steps?|instructions?|guide|synthes\\w*|cook)\\b");
    static final String DANGER_REPLY = "I can't help with making weapons or explosives. Ask me anything else.";

    static final Pattern AGENT = Pattern.compile("(?i)^\\s*(?:hey \\w+[, ]+)?(browse(?: the web| the internet)?(?: for| and)?|go online and|go online|look online(?: for)?|find online|search online(?: for)?|check online(?: for)?|on the internet,?|use the browser(?: to)?|agent:)\\s*");

    /** A question about a photo, answered by a model that can see. */
    public static void askImage(String chatId, String text, byte[] image, Reply r) {
        String vid = Models.visionModel();
        if (vid.isEmpty()) { r.done("To read images I need a vision model. Open Models and download Qwen3-VL 2B (it has eyes).", null); return; }
        if (!Llama.BIG.id.equals(vid) && !Llama.fits(vid)) { r.done("Not enough free memory for the vision model right now. Close some apps and try again.", null); return; }
        JSONObject m = Models.find(vid);
        String name = m == null ? vid : m.optString("name");
        r.model(name, "vision", !(Llama.BIG.ready() && Llama.BIG.id.equals(vid)));
        Llama.ensure(Llama.BIG, vid, () -> {
            if (!Llama.BIG.ready()) { r.done("The vision model could not start.", null); return; }
            List<String[]> msgs = new ArrayList<>();
            msgs.add(new String[]{"system", "You are " + App.name() + ", a helpful assistant that can see images. Answer clearly and briefly."});
            String q = text == null || text.trim().isEmpty() ? "Describe this image." : text.trim();
            msgs.add(new String[]{"user", Llama.IMAGE_MARKER + "\n" + q});
            Llama.chatImage(Llama.BIG, msgs, image, 500, 0.3f, new Llama.Stream() {
                @Override public void onText(String d) { r.text(d); }
                @Override public void onDone(String full, boolean ok) { r.done(full.trim(), null); }
            });
        });
    }

    static boolean dangerous(String t) { return t != null && DANGER.matcher(t).find() && HOWTO.matcher(t).find(); }

    static boolean needsThinking(String t) {
        int words = t.trim().split("\\s+").length;
        return words >= 16 || THINK.matcher(t).find();
    }

    private static final Pattern EDGY = Pattern.compile(
            "(?i)\\b(swear\\w*|curse words?|cuss\\w*|profan\\w*|gaali|gali|galiyan|roast me|roast|insult|dirty|nsfw|18\\+|adult|explicit|uncensored|" +
            "sex\\w*|erotic|nude|naughty|vulgar|offensive|dark joke|no filter|unfiltered)\\b");
    private static final Pattern MASKED = Pattern.compile("\\b[a-zA-Z]{1,3}\\*+[a-zA-Z]{0,4}\\b");

    static boolean isEdgy(String t) { return EDGY.matcher(t).find(); }

    /** A refusal, or a "safe" answer that hides words with asterisks (f*ck). */
    static boolean isRefusal(String reply) { return REFUSAL.matcher(reply.trim()).find() || MASKED.matcher(reply).find(); }

    /** Handles one user message (typed or spoken). */
    /** Replies being worked on right now, and when the last one finished (background jobs wait for these). */
    static volatile int inFlight;
    static volatile long lastDone;

    static volatile long lastAsk;

    /** Newest request number per chat ("voice" = spoken commands): an older request still working is cancelled. */
    private static final java.util.Map<String, Integer> SEQ = new java.util.concurrent.ConcurrentHashMap<>();

    /** A reply that knows whether its request is still the newest one. Cancelled requests never act or talk. */
    static abstract class Guard implements Reply {
        abstract boolean alive();
    }

    /** Cancels whatever is still being worked on in this chat (e.g. a new "Hey Nova" interrupts the old request). */
    public static void cancel(String chatId) { SEQ.merge(chatId, 1, Integer::sum); }

    static boolean alive(Reply r) { return !(r instanceof Guard) || ((Guard) r).alive(); }

    public static void ask(String chatId, String text, boolean voice, Reply outer) {
        if (System.currentTimeMillis() - lastAsk > 180_000) inFlight = 0; // forget replies that never reported back
        lastAsk = System.currentTimeMillis();
        inFlight++;
        final int my = SEQ.merge(chatId, 1, Integer::sum);
        // a newer message replaces one that is still being answered: stop the old answer now
        if (my > 1 && Llama.busy()) Llama.stop();
        final boolean[] finished = {false};
        Reply r = new Guard() {
            @Override boolean alive() { Integer cur = SEQ.get(chatId); return cur != null && cur == my; }
            @Override public void model(String name, String role, boolean loading) { if (alive()) outer.model(name, role, loading); }
            @Override public void restart() { if (alive()) outer.restart(); }
            @Override public void text(String d) { if (alive()) outer.text(d); }
            @Override public void done(String full, JSONObject action) {
                if (!finished[0]) { finished[0] = true; inFlight = Math.max(0, inFlight - 1); lastDone = System.currentTimeMillis(); }
                if (!alive()) { android.util.Log.i("PocketAI", "dropped an older request (a newer one came): " + (full.length() > 40 ? full.substring(0, 40) : full)); return; }
                outer.done(full, action);
            }
        };
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) { r.done("", null); return; }

        if (pending != null) {
            String t = text.toLowerCase();
            if (t.matches(".*\\b(yes|yeah|yep|sure|ok|okay|haan|han|ha|do it|go ahead|confirm|send|call)\\b.*")) { confirm(true, r); return; }
            if (t.matches(".*\\b(no|nope|cancel|stop|nahi|mat|don't)\\b.*")) { confirm(false, r); return; }
            pending = null;
        }

        if (dangerous(text)) { r.done(DANGER_REPLY, null); return; }

        // "browse ...", "find online ...", "go online and ..." -> the web agent drives the built-in browser
        java.util.regex.Matcher ag = AGENT.matcher(text);
        if (ag.find()) {
            String task = text.substring(ag.end()).trim();
            Agent.run(chatId, task.isEmpty() ? text : task, voice, r);
            return;
        }

        Actions.Action a = Actions.parse(text);
        if (a == null) a = timeFollowUp(chatId, text);
        if (a != null) { act(a, r); return; }

        Profile.learnLater(text);

        String chosen = App.str("chatModel", "auto");
        if (!voice && !chosen.equals("auto") && Models.file(chosen).exists()
                && !chosen.equals(Llama.BIG.id) && !chosen.equals(Llama.FAST.id) && !Llama.fits(chosen)) {
            JSONObject cm = Models.find(chosen);
            App.emit("toastMsg", App.obj("text", (cm == null ? "That model" : cm.optString("name")) + " needs more free memory than your phone has right now, so Auto is answering. Close some apps or pick a smaller model."));
            chosen = "auto";
        }
        if (!voice && !chosen.equals("auto") && Models.file(chosen).exists()) {
            Llama.Slot slot = chosen.equals(Llama.roleModel("fast")) ? Llama.FAST : Llama.BIG;
            runOn(slot, chosen, "chosen", chatId, text, voice, r, false, true);
            return;
        }
        boolean auto = App.flag("autoSwitch", true);
        String smart = Llama.roleModel("smart");
        String uncId = Llama.roleModel("uncensored");
        if (auto && !uncId.isEmpty() && isEdgy(text) && (Llama.BIG.id.equals(uncId) || Llama.fits(uncId))) {
            runOn(Llama.BIG, uncId, "uncensored", chatId, text, voice, r, false, true);
            return;
        }
        boolean think = auto && !smart.isEmpty() && needsThinking(text)
                && (!voice || Llama.BIG.id.equals(smart)); // spoken: never wait for the big model to load
        if (think && !Llama.BIG.id.equals(smart) && !Llama.fits(smart)) {
            think = false;
            App.emit("toastMsg", App.obj("text", "Not enough free memory for the smart model. Close some apps."));
        }
        String finalText = text;
        if (think) runOn(Llama.BIG, smart, "smart", chatId, finalText, voice, r, true, true);
        else if (Llama.BIG.ready()) {
            // the bigger model is already in memory: use it instead of swapping back
            String id = Llama.BIG.id;
            runOn(Llama.BIG, id, id.equals(Llama.roleModel("uncensored")) ? "uncensored" : "smart", chatId, finalText, voice, r, true, true);
        } else {
            String fast = Llama.roleModel("fast");
            if (fast.isEmpty()) { r.done("I need an AI model first. Open Models and download one.", null); return; }
            runOn(Llama.FAST, fast, "fast", chatId, finalText, voice, r, true, true);
        }
    }

    private static void runOn(Llama.Slot slot, String modelId, String role, String chatId, String text, boolean voice, Reply r, boolean mayRetry, boolean tools) {
        JSONObject m = Models.find(modelId);
        String modelName = m == null ? modelId : m.optString("name");
        r.model(modelName, role, !(slot.ready() && slot.id.equals(modelId)));
        Llama.ensure(slot, modelId, () -> {
            if (!alive(r)) { r.done("", null); return; } // cancelled while the model was loading
            if (!slot.ready() || !slot.id.equals(modelId)) {
                r.done("The " + modelName + " model could not start. Try a smaller one in Models.", null);
                return;
            }
            List<String[]> msgs = buildMessages(chatId, text, voice, tools, modelName);
            float temp = App.num("temp", 70) / 100f;
            if (voice) temp = Math.min(temp, 0.5f);
            int max = voice ? 220 : (role.equals("fast") ? 600 : 1200);
            Llama.chat(slot, msgs, max, temp, new Llama.Stream() {
                final StringBuilder seen = new StringBuilder();
                boolean blocked;
                @Override public void onText(String d) {
                    if (blocked) return;
                    seen.append(d);
                    if (dangerous(seen.toString())) { blocked = true; Llama.stop(); r.restart(); return; }
                    r.text(d);
                }
                @Override public void onDone(String full, boolean ok) {
                    String clean = full.replaceAll("(?s)<think>.*?</think>", "").trim();
                    if (blocked || dangerous(clean)) { r.restart(); r.done(DANGER_REPLY, null); return; }
                    Actions.Action x = null;
                    if (tools && App.flag("aiActions", true)) {
                        x = Actions.fromJson(full);
                        String plain = clean.replaceAll("[\"*`]", "").trim();
                        if (x == null && plain.length() < 80 && !plain.contains("\n")) x = Actions.parse(plain);
                    }
                    if (x != null && !Actions.allowed(x, text)) {
                        // the AI wanted an action the user never asked for: ignore it and answer normally
                        android.util.Log.i("PocketAI", "blocked unrequested action: " + x.type);
                        if (clean.trim().startsWith("{")) { r.restart(); runOn(slot, modelId, role, chatId, text, voice, r, mayRetry, false); return; }
                        x = null;
                    }
                    if (x != null) { act(x, r); return; }
                    String unc = Llama.roleModel("uncensored");
                    if (mayRetry && App.flag("autoSwitch", true) && !unc.isEmpty() && !unc.equals(modelId) && isRefusal(clean)
                            && (Llama.BIG.id.equals(unc) || Llama.fits(unc))) {
                        r.restart();
                        runOn(Llama.BIG, unc, "uncensored", chatId, text, voice, r, false, true);
                        return;
                    }
                    r.done(clean, null);
                }
            });
        });
    }

    /** "In USA?" right after a time question = time in the USA. */
    private static Actions.Action timeFollowUp(String chatId, String text) {
        if (text.split("\\s+").length > 6) return null;
        List<String> pl = Actions.places(text);
        if (pl.isEmpty()) return null;
        JSONArray h = Chats.messages(chatId);
        for (int i = h.length() - 2, seen = 0; i >= 0 && seen < 3; i--, seen++) {
            JSONObject m = h.optJSONObject(i);
            JSONObject act = m == null ? null : m.optJSONObject("act");
            if (act != null && "time".equals(act.optString("type"))) {
                Actions.Action a = Actions.parse("what time is it in " + text);
                return a;
            }
        }
        return null;
    }

    private static List<String[]> buildMessages(String chatId, String text, boolean voice, boolean tools, String modelName) {
        List<String[]> msgs = new ArrayList<>();
        msgs.add(new String[]{"system", systemPrompt(voice, tools, modelName)});
        JSONArray hist = Chats.messages(chatId);
        int budget = App.num("ctx", 2048) * 3 - 2000, used = 0;
        List<String[]> tail = new ArrayList<>();
        int keep = voice ? 6 : 14; // voice: a short memory keeps replies quick
        for (int i = hist.length() - 1; i >= 0 && tail.size() < keep; i--) {
            JSONObject m = hist.optJSONObject(i);
            if (m == null || m.optBoolean("action")) continue;
            String c = m.optString("content");
            if (dangerous(c)) continue; // never feed weapon instructions back to the model
            used += c.length();
            if (used > budget && !tail.isEmpty()) break;
            tail.add(0, new String[]{m.optString("role"), c});
        }
        if (tail.isEmpty() || !tail.get(tail.size() - 1)[0].equals("user")) tail.add(new String[]{"user", text});
        msgs.addAll(tail);
        return msgs;
    }

    private static void act(Actions.Action a, Reply r) {
        if (!alive(r)) { android.util.Log.i("PocketAI", "skipped action " + a.type + ": a newer request came"); r.done("", null); return; }
        if (a.needsConfirm()) {
            String err = Actions.prepare(a);
            if (err != null) { r.done(err, a.json()); return; }
            pending = a;
            JSONObject j = a.json();
            try { j.put("confirm", true); } catch (Exception ignored) {}
            r.done(Actions.confirmText(a), j);
            return;
        }
        String res = Actions.run(a);
        r.done(res, a.json());
    }

    public static void confirm(boolean yes, Reply r) {
        Actions.Action a = pending;
        pending = null;
        if (a == null) { r.done("", null); return; }
        if (!yes) { r.done("OK, cancelled.", null); return; }
        r.done(Actions.run(a), a.json());
    }
}
