package com.pocketai.assistant;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Speech recognisers write numbers as words ("seven thirty"); this turns them into digits. */
public class Num {
    private static final Map<String, Integer> W = new HashMap<>();
    static {
        String[] ones = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
                "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
        for (int i = 0; i < ones.length; i++) W.put(ones[i], i);
        String[] tens = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
        for (int i = 2; i < tens.length; i++) W.put(tens[i], i * 10);
        W.put("oh", 0); W.put("a", 1); W.put("an", 1); W.put("half", -2); W.put("quarter", -4);
        W.put("ek", 1); W.put("do", 2); W.put("teen", 3); W.put("char", 4); W.put("paanch", 5); W.put("chhe", 6);
        W.put("saat", 7); W.put("aath", 8); W.put("nau", 9); W.put("das", 10);
    }

    /** "set alarm for seven thirty a m" -> "set alarm for 7 30 am". */
    public static String normalize(String s) {
        s = s.replaceAll("\\ba\\.? ?m\\b\\.?", "am").replaceAll("\\bp\\.? ?m\\b\\.?", "pm").replace("o'clock", "oclock").replace("o clock", "oclock");
        String[] t = s.split("\\s+");
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < t.length) {
            Integer v = val(t[i]);
            if (v == null || v < 0 || (t[i].matches("a|an|do|teen|char|das") && !numberNext(t, i))) { out.append(t[i]).append(' '); i++; continue; }
            int total = v; i++;
            if (v >= 20 && v % 10 == 0 && i < t.length) { Integer u = val(t[i]); if (u != null && u > 0 && u < 10 && !t[i].matches("a|an")) { total += u; i++; } }
            if (i < t.length && t[i].equals("hundred")) { total *= 100; i++; Integer r = i < t.length ? val(t[i]) : null; if (r != null && r > 0) { total += r; i++; } }
            out.append(total).append(' ');
        }
        return out.toString().trim();
    }

    private static boolean numberNext(String[] t, int i) {
        return i + 1 < t.length && t[i + 1].matches("minutes?|mins?|hours?|hrs?|seconds?|secs?|ghante?|minute|baje|hundred");
    }

    private static Integer val(String w) {
        if (w.matches("\\d+")) try { return Integer.parseInt(w); } catch (Exception e) { return null; }
        return W.get(w);
    }

    /** Finds a clock time. Returns {hour24, minute} or null. Expects normalize() first. */
    public static int[] time(String s) {
        if (s == null) return null;
        if (s.contains("noon")) return new int[]{12, 0};
        if (s.contains("midnight")) return new int[]{0, 0};
        Matcher m = Pattern.compile("\\b(half past|quarter past|quarter to) (\\d{1,2})\\b").matcher(s);
        if (m.find()) {
            int h = Integer.parseInt(m.group(2));
            int min = m.group(1).startsWith("half") ? 30 : m.group(1).equals("quarter past") ? 15 : 45;
            if (m.group(1).equals("quarter to")) h = (h + 23) % 24;
            return ampm(h, min, s.substring(m.end()));
        }
        m = Pattern.compile("\\b(at|for|by|to)?\\s*(\\d{1,2})(?:[:. ](\\d{2}))?\\s*(am|pm|oclock|baje|in the morning|in the evening|at night|tonight)?\\b").matcher(s);
        while (m.find()) {
            if (m.group(1) == null && m.group(4) == null && m.group(3) == null) continue;
            String after = s.substring(m.end()).trim();
            if (after.matches("^(minutes?|mins?|hours?|hrs?|seconds?|secs?).*")) continue;
            int h = Integer.parseInt(m.group(2));
            int min = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            if (h > 23 || min > 59) continue;
            String suffix = m.group(4) == null ? "" : m.group(4);
            return ampm(h, min, suffix + " " + after);
        }
        return null;
    }

    private static int[] ampm(int h, int min, String rest) {
        rest = rest.trim();
        if (rest.startsWith("pm") || rest.contains("evening") || rest.contains("night") || rest.contains("tonight")) { if (h < 12) h += 12; }
        else if (rest.startsWith("am") || rest.contains("morning")) { if (h == 12) h = 0; }
        else if (h >= 1 && h <= 6) {
            // no am/pm: pick the next time this happens
            java.util.Calendar c = java.util.Calendar.getInstance();
            int now = c.get(java.util.Calendar.HOUR_OF_DAY);
            if (now >= h && now < h + 12) h += 12;
        }
        return new int[]{h % 24, min};
    }

    /** "5 minutes", "1 hour 30 minutes", "half an hour", "90 seconds" -> seconds. */
    public static int duration(String s) {
        if (s == null) return 0;
        int total = 0;
        if (s.matches(".*\\bhalf (an )?hour\\b.*")) total += 1800;
        if (s.matches(".*\\b(a )?quarter (of an )?hour\\b.*")) total += 900;
        Matcher m = Pattern.compile("(\\d+)\\s*(hours?|hrs?|ghante?|minutes?|mins?|minute|seconds?|secs?)").matcher(s);
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            String u = m.group(2);
            total += u.startsWith("h") || u.startsWith("g") ? n * 3600 : u.startsWith("m") ? n * 60 : n;
        }
        if (total > 0 && s.matches(".*\\band a half\\b.*")) total += s.contains("hour") ? 1800 : 30;
        return total;
    }

    public static String say(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(h).append(h == 1 ? " hour " : " hours ");
        if (m > 0) b.append(m).append(m == 1 ? " minute " : " minutes ");
        if (s > 0) b.append(s).append(" seconds");
        return b.toString().trim();
    }
}
