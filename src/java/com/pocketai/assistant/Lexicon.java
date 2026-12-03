package com.pocketai.assistant;

import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The natural voice only says words found in its pronunciation dictionary and silently skips the rest
 * (it even lacks plurals like "applications"). This class:
 *  1. builds an extended dictionary once (plurals, 's, -ed, -ing, -ly, -er forms),
 *  2. turns numbers into words before speaking,
 *  3. invents a phonetic spelling for unknown names (e.g. Indian names) and remembers it.
 */
public class Lexicon {
    private static final String TAG = "PocketAI";
    private static Map<String, String> base;      // word -> phonemes (loaded while the natural voice is in use)
    private static Map<String, String> user;      // words we invented
    private static String baseName = "";

    static File aug(String baseFile) { return new File(Kokoro.dir(), baseFile.replace(".txt", "-plus.txt")); }
    static File userFile() { return new File(Kokoro.dir(), "lexicon-user.txt"); }

    /** Builds the extended dictionary if needed. Takes a few seconds once. */
    public static synchronized void ensureBuilt(String baseFile) throws Exception {
        File out = aug(baseFile);
        if (out.exists() && out.length() > 1_000_000) return;
        long t0 = System.currentTimeMillis();
        Map<String, String> b = load(new File(Kokoro.dir(), baseFile));
        File tmp = new File(out.getPath() + ".tmp");
        int added = 0;
        try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8), 1 << 16)) {
            for (Map.Entry<String, String> e : b.entrySet()) {
                w.write(e.getKey()); w.write(' '); w.write(e.getValue()); w.write('\n');
            }
            for (Map.Entry<String, String> e : b.entrySet()) {
                String wd = e.getKey();
                if (!wd.matches("[a-z]{2,}")) continue;
                for (String[] f : forms(wd, e.getValue())) {
                    if (b.containsKey(f[0])) continue;
                    w.write(f[0]); w.write(' '); w.write(f[1]); w.write('\n');
                    added++;
                }
            }
        }
        if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out); }
        Log.i(TAG, "lexicon built: +" + added + " forms in " + (System.currentTimeMillis() - t0) + " ms");
    }

    static Map<String, String> load(File f) throws Exception {
        Map<String, String> m = new HashMap<>(250_000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                if (sp > 0) m.putIfAbsent(line.substring(0, sp), line.substring(sp + 1));
            }
        }
        return m;
    }

    private static boolean endsWithAny(String p, String... sounds) {
        String last = p.substring(p.lastIndexOf(' ') + 1);
        for (String s : sounds) if (last.equals(s)) return true;
        return false;
    }

    /** Derived spellings with their pronunciation. */
    static String[][] forms(String w, String p) {
        boolean sib = endsWithAny(p, "s", "z", "ʃ", "ʒ", "ʧ", "ʤ");
        boolean voiceless = endsWithAny(p, "p", "t", "k", "f", "θ");
        String sEnd = sib ? " ᵻ z" : voiceless ? " s" : " z";
        String plural = w.matches(".*(s|x|z|ch|sh)") ? w + "es" : w.matches(".*[^aeiou]y") ? w.substring(0, w.length() - 1) + "ies" : w + "s";
        String edEnd = endsWithAny(p, "t", "d") ? " ᵻ d" : voiceless || endsWithAny(p, "s", "ʃ", "ʧ") ? " t" : " d";
        String past = w.endsWith("e") ? w + "d" : w.matches(".*[^aeiou]y") ? w.substring(0, w.length() - 1) + "ied" : w + "ed";
        String ing = w.endsWith("e") && !w.endsWith("ee") && w.length() > 2 ? w.substring(0, w.length() - 1) + "ing" : w + "ing";
        String ly = w.endsWith("y") ? w.substring(0, w.length() - 1) + "ily" : w.endsWith("le") ? w.substring(0, w.length() - 1) + "y" : w + "ly";
        String er = w.endsWith("e") ? w + "r" : w + "er";
        return new String[][]{
                {plural, p + sEnd}, {w + "'s", p + sEnd}, {plural + "'", p + sEnd},
                {past, p + edEnd}, {ing, p + " ɪ ŋ"}, {ly, p + " l i"}, {er, p + " ɚ"}, {er + "s", p + " ɚ z"}};
    }

    /** Lexicon files to load into the voice engine. */
    public static String files(String baseFile) {
        String s = aug(baseFile).getAbsolutePath();
        if (userFile().exists() && userFile().length() > 0) s += "," + userFile().getAbsolutePath();
        return s;
    }

    private static java.util.Set<String> known; // sound symbols the voice model accepts

    /**
     * Turns text into the voice model's sound symbols: numbers become words, every word is looked up
     * (or derived from a base word, or spelled out by rules) so nothing is skipped. No engine reload needed.
     */
    public static synchronized String[] phonemize(String text, String baseFile) {
        String t = numbers(text);
        try {
            if (base == null || !baseName.equals(baseFile)) { base = load(new File(Kokoro.dir(), baseFile)); baseName = baseFile; }
            if (user == null) user = userFile().exists() ? load(userFile()) : new HashMap<>();
            if (known == null) {
                known = new java.util.HashSet<>();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(Kokoro.dir(), "tokens.txt")), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) { int sp = line.lastIndexOf(' '); if (sp >= 0) known.add(line.substring(0, sp)); }
                }
            }
        } catch (Exception e) { Log.w(TAG, "lexicon load", e); return new String[0]; }
        java.util.List<String> out = new java.util.ArrayList<>();
        Map<String, String> fresh = new LinkedHashMap<>();
        Matcher m = Pattern.compile("[A-Za-z][A-Za-z']*|[.,!?;:]").matcher(t);
        while (m.find()) {
            String g = m.group();
            if (g.length() == 1 && ".,!?;:".contains(g)) {
                if (!out.isEmpty() && out.get(out.size() - 1).equals(" ")) out.remove(out.size() - 1);
                out.add(g); out.add(" ");
                continue;
            }
            String w = g.toLowerCase(Locale.ROOT);
            while (w.endsWith("'")) w = w.substring(0, w.length() - 1);
            String ph = base.get(w);
            if (ph == null) ph = user.get(w);
            if (ph == null) ph = derive(w);
            if (ph == null && g.length() <= 4 && g.equals(g.toUpperCase(Locale.ROOT)) && g.length() > 1) { // abbreviation: spell letters
                StringBuilder sb = new StringBuilder();
                for (char c : w.toCharArray()) { String l = base.get(String.valueOf(c)); if (l != null) sb.append(l).append(' '); }
                ph = sb.toString().trim();
            }
            if (ph == null || ph.isEmpty()) { ph = g2p(w); fresh.put(w, ph); user.put(w, ph); }
            for (String tok : ph.split(" ")) if (known.contains(tok)) out.add(tok);
            out.add(" ");
        }
        while (!out.isEmpty() && out.get(out.size() - 1).equals(" ")) out.remove(out.size() - 1);
        if (!fresh.isEmpty()) {
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(userFile(), true), StandardCharsets.UTF_8))) {
                for (Map.Entry<String, String> e : fresh.entrySet()) bw.write(e.getKey() + " " + e.getValue() + "\n");
            } catch (Exception ignored) {}
            Log.i(TAG, "new words for the voice: " + fresh);
        }
        return out.toArray(new String[0]);
    }

    private static String derive(String w) {
        String[][] tries = {{"'s", ""}, {"ies", "y"}, {"es", ""}, {"s", ""}, {"ied", "y"}, {"ed", "e"}, {"ed", ""}, {"d", ""},
                {"ing", "e"}, {"ing", ""}, {"ily", "y"}, {"ly", "le"}, {"ly", ""}, {"er", "e"}, {"er", ""}, {"ers", "e"}, {"ers", ""}};
        for (String[] t : tries) {
            if (!w.endsWith(t[0])) continue;
            String b = w.substring(0, w.length() - t[0].length()) + t[1];
            String bp = b.length() > 1 ? base.get(b) : null;
            if (bp == null) continue;
            for (String[] f : forms(b, bp)) if (f[0].equals(w)) return f[1];
        }
        // doubled consonant: stopped, running, bigger
        Matcher d = Pattern.compile("^(.*([bdgklmnprt]))\\2(ed|ing|er|est)$").matcher(w);
        if (d.find() && base.containsKey(d.group(1))) {
            String bp = base.get(d.group(1));
            switch (d.group(3)) { case "ing": return bp + " ɪ ŋ"; case "er": return bp + " ɚ"; case "est": return bp + " ɪ s t"; default: return bp + (bp.endsWith("t") || bp.endsWith("d") ? " ᵻ d" : " d"); }
        }
        return null;
    }

    private static boolean derivable(String w) {
        String[][] tries = {{"'s", ""}, {"ies", "y"}, {"es", ""}, {"s", ""}, {"ied", "y"}, {"ed", "e"}, {"ed", ""}, {"d", ""},
                {"ing", "e"}, {"ing", ""}, {"ily", "y"}, {"ly", "le"}, {"ly", ""}, {"er", "e"}, {"er", ""}, {"ers", "e"}, {"ers", ""}, {"'", ""}};
        for (String[] t : tries) {
            if (!w.endsWith(t[0])) continue;
            String b = w.substring(0, w.length() - t[0].length()) + t[1];
            if (b.length() > 1 && base.containsKey(b)) {
                for (String[] f : forms(b, base.get(b))) if (f[0].equals(w)) return true;
            }
        }
        return false;
    }

    /** Simple spelling-to-sound rules, tuned for Indian names written in English. */
    static String g2p(String w) {
        String[][] rules = {
                {"aa", "ɑ"}, {"ee", "i"}, {"oo", "u"}, {"ai", "ɛ"}, {"au", "ɔ"}, {"ou", "W"}, {"ei", "A"},
                {"sh", "ʃ"}, {"ch", "ʧ"}, {"th", "t"}, {"dh", "d"}, {"kh", "k"}, {"gh", "ɡ"}, {"bh", "b"}, {"ph", "f"}, {"jh", "ʤ"}, {"ck", "k"}, {"ng", "ŋ"},
                {"a", "ɑ"}, {"e", "ɛ"}, {"i", "ɪ"}, {"o", "O"}, {"u", "u"}, {"y", "j"},
                {"j", "ʤ"}, {"c", "k"}, {"q", "k"}, {"x", "k s"}, {"r", "ɹ"}, {"g", "ɡ"},
                {"b", "b"}, {"d", "d"}, {"f", "f"}, {"h", "h"}, {"k", "k"}, {"l", "l"}, {"m", "m"}, {"n", "n"}, {"p", "p"},
                {"s", "s"}, {"t", "t"}, {"v", "v"}, {"w", "w"}, {"z", "z"}};
        StringBuilder out = new StringBuilder();
        boolean stressed = false;
        int i = 0;
        String s = w.replace("'", "");
        while (i < s.length()) {
            String hit = null, ph = null;
            for (String[] r : rules) if (s.startsWith(r[0], i)) { hit = r[0]; ph = r[1]; break; }
            if (hit == null) { i++; continue; }
            if (hit.equals("y") && i == s.length() - 1) ph = "i";
            if (hit.equals("e") && i == s.length() - 1 && s.length() > 3) { i++; continue; } // silent final e
            boolean vowel = "ɑiuɛɔWAɪO".contains(ph.substring(0, 1)) && !hit.equals("y");
            if (vowel && !stressed) { out.append("ˈ "); stressed = true; }
            out.append(ph).append(' ');
            i += hit.length();
        }
        return out.toString().trim();
    }

    // ---------------- numbers ----------------
    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
            "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};

    static String words(long n) {
        if (n < 0) return "minus " + words(-n);
        if (n < 20) return ONES[(int) n];
        if (n < 100) return TENS[(int) (n / 10)] + (n % 10 > 0 ? " " + ONES[(int) (n % 10)] : "");
        if (n < 1000) return ONES[(int) (n / 100)] + " hundred" + (n % 100 > 0 ? " " + words(n % 100) : "");
        String[] big = {"thousand", "million", "billion"};
        long[] div = {1000, 1_000_000, 1_000_000_000};
        for (int k = 2; k >= 0; k--) if (n >= div[k]) return words(n / div[k]) + " " + big[k] + (n % div[k] > 0 ? " " + words(n % div[k]) : "");
        return String.valueOf(n);
    }

    static String numbers(String t) {
        // times 12:58 -> twelve fifty-eight
        Matcher m = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\b").matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), mi = Integer.parseInt(m.group(2));
            String r = words(h) + (mi == 0 ? " o'clock" : mi < 10 ? " oh " + words(mi) : " " + words(mi));
            m.appendReplacement(sb, r);
        }
        m.appendTail(sb);
        t = sb.toString();
        t = t.replaceAll("(\\d)%", "$1 percent").replaceAll("₹\\s?(\\d)", "$1 rupees ").replaceAll("\\$\\s?(\\d)", "$1 dollars ");
        t = t.replaceAll("(\\d),(\\d{3})", "$1$2").replaceAll("(\\d),(\\d{2}),(\\d{3})", "$1$2$3");
        // mixed letters+digits like i7 or 12700H: split
        t = t.replaceAll("(?<=[A-Za-z])(?=\\d)|(?<=\\d)(?=[A-Za-z])", " ");
        m = Pattern.compile("\\d+(\\.\\d+)?").matcher(t);
        sb = new StringBuffer();
        while (m.find()) {
            String g = m.group(), r;
            try {
                if (g.contains(".")) {
                    String[] p = g.split("\\.");
                    StringBuilder d = new StringBuilder(words(Long.parseLong(p[0])) + " point");
                    for (char c : p[1].toCharArray()) d.append(' ').append(ONES[c - '0']);
                    r = d.toString();
                } else if (g.length() > 12) {
                    StringBuilder d = new StringBuilder();
                    for (char c : g.toCharArray()) d.append(ONES[c - '0']).append(' ');
                    r = d.toString().trim();
                } else r = words(Long.parseLong(g));
            } catch (Exception e) { r = g; }
            m.appendReplacement(sb, r);
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static synchronized void release() { base = null; user = null; baseName = ""; known = null; }
}
