package com.pocketai.assistant;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Web agent: Nova uses the built-in browser step by step (search, open, click, type, scroll, look)
 * until it can answer. It never logs in, pays, buys or posts anything.
 */
public class Agent {
    private static final String TAG = "PocketAI";
    static volatile boolean running, stopFlag;
    static final int MAX_STEPS = 8;

    /** Things Nova must never do for you on a website. */
    private static final Pattern RISKY = Pattern.compile(
            "(?i)\\b(buy|pay|payment|checkout|check out|place order|order now|purchase|add to cart|subscribe|donate|transfer|" +
            "log ?in|sign ?in|sign ?up|register|password|delete account|post|publish|send|submit payment|upi|card number|cvv|otp)\\b");

    // Numbers every visible link/button/field, returns {url,title,text,els[]}
    private static final String OBSERVE =
            "(function(){try{var q='a[href],button,input,textarea,select,[role=button],[role=link],[onclick]';" +
            "var all=[].slice.call(document.querySelectorAll(q));var vh=innerHeight;var vis=[];" +
            "all.forEach(function(e){var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return;var st=getComputedStyle(e);if(st.visibility=='hidden'||st.display=='none')return;" +
            "if(e.type=='hidden')return;vis.push({e:e,top:r.top<0?99999:r.top});});" +
            "vis.sort(function(a,b){return (a.top>vh)-(b.top>vh)||a.top-b.top;});var out=[],n=0;" +
            "document.querySelectorAll('[data-pa]').forEach(function(e){e.removeAttribute('data-pa');});" +
            "for(var i=0;i<vis.length&&n<28;i++){var e=vis[i].e;var t=(e.innerText||e.value||e.placeholder||e.getAttribute('aria-label')||e.title||e.name||'').trim().replace(/\\s+/g,' ').slice(0,70);" +
            "var tag=e.tagName.toLowerCase();if(!t&&tag!='input'&&tag!='textarea')continue;e.setAttribute('data-pa',n);" +
            "out.push(n+': '+(tag=='a'?'link':tag)+(e.type&&tag=='input'?'['+e.type+']':'')+' '+t);n++;}" +
            "var txt=(document.body?document.body.innerText:'').replace(/\\s+/g,' ').slice(0,1400);" +
            "return JSON.stringify({url:location.href,title:document.title,text:txt,els:out});}catch(x){return JSON.stringify({error:''+x});}})()";

    public static boolean isRunning() { return running; }
    public static void stop() { stopFlag = true; Llama.stop(); }

    public static void run(String chatId, String task, boolean voice, Assistant.Reply r) {
        if (running) { r.done("I'm already browsing. Stop the current task first.", null); return; }
        // the brain: a model with eyes if downloaded (it can look at the page), else the smart model, else the fast one
        String vision = Models.visionModel();
        String brain = !vision.isEmpty() ? vision : !Llama.roleModel("smart").isEmpty() ? Llama.roleModel("smart") : Llama.roleModel("fast");
        if (brain.isEmpty()) { r.done("I need an AI model first. Open Models and download one.", null); return; }
        Llama.Slot slot = brain.equals(Llama.roleModel("fast")) && vision.isEmpty() ? Llama.FAST : Llama.BIG;
        JSONObject m = Models.find(brain);
        String brainName = m == null ? brain : m.optString("name");
        boolean canLook = !vision.isEmpty();
        running = true; stopFlag = false;
        r.model(brainName, "agent", !(slot.ready() && slot.id.equals(brain)));
        step(chatId, "Working in the background browser…");
        App.emit("agentStart", App.obj("chat", chatId));
        new Thread(() -> {
            String answer = null;
            try {
                Web b = Web.obtain();
                if (b == null) { answer = "I couldn't open the browser."; return; }
                CountDownLatchHelper.await(l -> Llama.ensure(slot, brain, l::countDown), 120);
                if (!slot.ready()) { answer = "The " + brainName + " model could not start."; return; }
                List<String> done = new ArrayList<>();
                String lastLook = "";
                for (int stepNo = 1; stepNo <= MAX_STEPS && !stopFlag; stepNo++) {
                    JSONObject page = observe(b);
                    String prompt = describe(task, page, done, lastLook, stepNo, canLook);
                    b.setStatus(App.name() + " is thinking… (step " + stepNo + ")");
                    String reply = think(slot, prompt);
                    if (stopFlag) break;
                    JSONObject act = parse(reply);
                    Log.i(TAG, "agent step " + stepNo + ": " + (act == null ? reply : act.toString()));
                    if (act == null) { done.add("(invalid reply, try again with valid JSON)"); continue; }
                    String a = act.optString("action");
                    if (a.equals("answer")) { answer = act.optString("text", "").trim(); break; }
                    String note = doAction(b, act, page, canLook ? slot : null, task);
                    if (a.equals("look")) lastLook = note; else lastLook = "";
                    done.add(a + ": " + note);
                    String shortNote = note.length() > 90 ? note.substring(0, 90) + "…" : note;
                    step(chatId, shortNote);
                    b.setStatus(shortNote);
                }
                if (answer == null) answer = stopFlag ? "Stopped." : summarizeFallback(slot, task);
            } catch (Throwable t) {
                Log.w(TAG, "agent failed", t);
                answer = "Something went wrong while browsing.";
            } finally {
                running = false;
                String fin = answer == null || answer.isEmpty() ? "I couldn't find it." : answer;
                Web b = Web.obtain();
                if (b != null) b.setStatus("Done");
                App.emit("agentEnd", App.obj("chat", chatId));
                App.MAIN.post(() -> r.done(fin, null));
            }
        }, "agent").start();
    }

    private static void step(String chatId, String text) { App.emit("agentStep", App.obj("chat", chatId, "text", text)); }


    private static JSONObject observe(Web b) {
        String raw = b.js(OBSERVE);
        try {
            // evaluateJavascript returns a JSON string literal: decode it twice
            String s = new JSONArray("[" + raw + "]").getString(0);
            return new JSONObject(s);
        } catch (Exception e) { return App.obj("url", "", "title", "", "text", "", "els", new JSONArray()); }
    }

    private static String describe(String task, JSONObject page, List<String> done, String lastLook, int stepNo, boolean canLook) {
        StringBuilder sb = new StringBuilder();
        sb.append("TASK: ").append(task).append("\n\n");
        if (!done.isEmpty()) {
            sb.append("DONE SO FAR:\n");
            for (int i = Math.max(0, done.size() - 5); i < done.size(); i++) {
                String d = done.get(i);
                if (i < done.size() - 1 && d.length() > 160) d = d.substring(0, 160) + "…"; // only the latest result in full
                sb.append("- ").append(d).append('\n');
            }
            sb.append('\n');
        }
        sb.append("STEP ").append(stepNo).append(" of ").append(MAX_STEPS).append(". CURRENT PAGE:\n");
        sb.append("Title: ").append(page.optString("title")).append("\nURL: ").append(page.optString("url")).append('\n');
        if (!lastLook.isEmpty()) sb.append("What the screen shows: ").append(lastLook).append('\n');
        sb.append("Text: ").append(page.optString("text")).append("\n\nCLICKABLE ITEMS:\n");
        JSONArray els = page.optJSONArray("els");
        if (els != null) for (int i = 0; i < els.length(); i++) sb.append(els.optString(i)).append('\n');
        if (stepNo >= MAX_STEPS - 1) sb.append("\nYou are almost out of steps: answer now with what you know.");
        return sb.toString();
    }

    private static String system(boolean canLook) {
        return "You are " + App.name() + "'s web agent. You control a web browser on the user's phone to complete the TASK.\n" +
                "Reply with exactly ONE line of JSON and nothing else. Choose one action:\n" +
                "{\"action\":\"search\",\"query\":\"words to search\"}\n" +
                "{\"action\":\"open\",\"url\":\"https://...\"}\n" +
                "{\"action\":\"click\",\"id\":3}\n" +
                "{\"action\":\"type\",\"id\":5,\"text\":\"what to type\",\"enter\":true}\n" +
                "{\"action\":\"find\",\"text\":\"keyword\"}   (search the WHOLE page for a word, like Ctrl+F, and read the sentences around it)\n" +
                "{\"action\":\"scroll\"}\n" +
                "{\"action\":\"back\"}\n" +
                (canLook ? "{\"action\":\"look\"}   (look at the screen picture when text is not enough)\n" : "") +
                "{\"action\":\"answer\",\"text\":\"the final answer for the user, short and clear\"}\n" +
                "Rules: start with search unless a website was named. You only see the top of the page: if the answer is not in that text, use find with a keyword from the question before answering. " +
                "Only answer with facts you actually read, never guess. " +
                "Click results that clearly match the task. Never log in, enter passwords or personal data, pay, buy, order, post or send anything; " +
                "if the task needs that, answer that the user must do that part themselves.";
    }

    private static String think(Llama.Slot slot, String prompt) throws InterruptedException {
        List<String[]> msgs = new ArrayList<>();
        msgs.add(new String[]{"system", system(Models.isVision(slot.id))});
        msgs.add(new String[]{"user", prompt});
        final String[] out = {""};
        CountDownLatchHelper.await(l -> Llama.chat(slot, msgs, 160, 0.2f, new Llama.Stream() {
            @Override public void onText(String d) {}
            @Override public void onDone(String full, boolean ok) { out[0] = full; l.countDown(); }
        }), 180);
        return out[0];
    }

    static JSONObject parse(String reply) {
        if (reply == null) return null;
        String s = reply.replaceAll("(?s)<think>.*?</think>", "").replaceAll("```(json)?", "");
        int a = s.indexOf('{'), b = s.indexOf('}', a);
        // take the first complete JSON object
        while (a >= 0 && b > a) {
            try { JSONObject o = new JSONObject(s.substring(a, b + 1)); if (o.has("action")) return o; } catch (Exception ignored) {}
            b = s.indexOf('}', b + 1);
        }
        return null;
    }

    /** Runs one action in the browser; returns a short description of what happened. */
    private static String doAction(Web b, JSONObject act, JSONObject page, Llama.Slot eyes, String task) {
        String a = act.optString("action");
        switch (a) {
            case "search": {
                String q = act.optString("query", task);
                b.loadAndWait("https://html.duckduckgo.com/html/?q=" + Uri.encode(q));
                return "Searched for \"" + q + "\"";
            }
            case "open": {
                String url = act.optString("url");
                if (!url.startsWith("http")) url = "https://" + url;
                b.loadAndWait(url);
                return "Opened " + Uri.parse(url).getHost();
            }
            case "click": {
                int id = act.optInt("id", -1);
                String label = label(page, id);
                if (RISKY.matcher(label).find()) return "Did NOT click \"" + label + "\" (I never log in, pay, buy or post for you)";
                String r = b.js("(function(){var e=document.querySelector('[data-pa=\"" + id + "\"]');if(!e)return 'missing';" +
                        "if(e.tagName=='A'&&e.target=='_blank')e.target='_self';e.scrollIntoView({block:'center'});e.click();return 'ok';})()");
                if (r != null && r.contains("missing")) return "Item " + id + " was not found";
                b.settle();
                return "Clicked \"" + label + "\"";
            }
            case "type": {
                int id = act.optInt("id", -1);
                String text = act.optString("text");
                String label = label(page, id);
                if (label.contains("[password]") || RISKY.matcher(label).find()) return "Did NOT type into \"" + label + "\" (no logins or personal data)";
                String js = "(function(){var e=document.querySelector('[data-pa=\"" + id + "\"]');if(!e)return 'missing';e.focus();e.value=" + JSONObject.quote(text) + ";" +
                        "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));" +
                        (act.optBoolean("enter", true) ? "if(e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}else{e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',keyCode:13,bubbles:true}));}" : "") +
                        "return 'ok';})()";
                b.js(js);
                b.settle();
                return "Typed \"" + text + "\"";
            }
            case "find": {
                String kw = act.optString("text").trim();
                if (kw.isEmpty()) return "Nothing to find";
                String raw = b.js("(function(){var t=(document.body?document.body.innerText:'').replace(/\\s+/g,' ');var k=" + JSONObject.quote(kw.toLowerCase()) + ";" +
                        "var l=t.toLowerCase(),out=[],i=0;while(out.length<3){var j=l.indexOf(k,i);if(j<0)break;out.push(t.substring(Math.max(0,j-200),Math.min(t.length,j+300)));i=j+300;}return out.join(' ... ');})()");
                String found = "";
                try { found = new JSONArray("[" + raw + "]").getString(0); } catch (Exception ignored) {}
                return found.isEmpty() ? "\"" + kw + "\" is not on this page" : "Found \"" + kw + "\": " + found;
            }
            case "scroll": b.js("window.scrollBy(0, innerHeight*0.8)"); try { Thread.sleep(500); } catch (InterruptedException ignored) {} return "Scrolled down";
            case "back": b.back(); return "Went back";
            case "look": {
                if (eyes == null) return "Looking is not available (no vision model)";
                byte[] shot = b.screenshot();
                if (shot == null) return "Couldn't take a picture of the page";
                List<String[]> msgs = new ArrayList<>();
                msgs.add(new String[]{"user", Llama.IMAGE_MARKER + "\nThis is a phone screenshot of a web page. In 3 short sentences, say what it shows that helps with: " + task});
                final String[] out = {""};
                try {
                    CountDownLatchHelper.await(l -> Llama.chatImage(eyes, msgs, shot, 150, 0.2f, new Llama.Stream() {
                        @Override public void onText(String d) {}
                        @Override public void onDone(String full, boolean ok) { out[0] = full.trim(); l.countDown(); }
                    }), 180);
                } catch (InterruptedException ignored) {}
                return out[0].isEmpty() ? "Looked at the page" : out[0];
            }
        }
        return "Unknown action " + a;
    }

    private static String label(JSONObject page, int id) {
        JSONArray els = page.optJSONArray("els");
        if (els != null) for (int i = 0; i < els.length(); i++) { String e = els.optString(i); if (e.startsWith(id + ": ")) return e.substring((id + ": ").length()); }
        return "item " + id;
    }

    /** Out of steps: answer from the last page text. */
    private static String summarizeFallback(Llama.Slot slot, String task) throws InterruptedException {
        Web b = Web.obtain();
        if (b == null) return "I couldn't finish.";
        JSONObject page = observe(b);
        List<String[]> msgs = new ArrayList<>();
        msgs.add(new String[]{"system", "Answer the user's question using only this web page text. Be short. If the answer is not there, say you couldn't find it."});
        msgs.add(new String[]{"user", "Question: " + task + "\n\nPage: " + page.optString("title") + "\n" + page.optString("text")});
        final String[] out = {""};
        CountDownLatchHelper.await(l -> Llama.chat(slot, msgs, 200, 0.2f, new Llama.Stream() {
            @Override public void onText(String d) {}
            @Override public void onDone(String full, boolean ok) { out[0] = full.trim(); l.countDown(); }
        }), 180);
        return out[0];
    }

    /** Small helper: run something async and wait for it to call countDown(). */
    static class CountDownLatchHelper {
        interface Starter { void start(java.util.concurrent.CountDownLatch l); }
        static void await(Starter s, int seconds) throws InterruptedException {
            java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
            s.start(l);
            l.await(seconds, java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
